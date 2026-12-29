import unittest

from mu_gateway import routing
from mu_gateway.closures import Closure
from tests.fakes import encode_polyline

PORT_LOUIS = {"lat": -20.1609, "lon": 57.4989}
EBENE = {"lat": -20.2441, "lon": 57.4893}
PORT_MATHURIN = {"lat": -19.6833, "lon": 63.4200}
AGALEGA = {"lat": -10.4, "lon": 56.65}


def square(lon, lat, d=0.005):
    return ((lon, lat), (lon + d, lat), (lon + d, lat - d), (lon, lat - d), (lon, lat))


def closure(cid, lon, lat, d=0.005):
    return Closure(id=cid, kind="flood", rings=(square(lon, lat, d),))


class LanguageTest(unittest.TestCase):
    def test_only_english_and_french(self):
        cases = {"fr": "fr-FR", "fr-FR": "fr-FR", "fr_MU": "fr-FR", "FR": "fr-FR", "en": "en-GB", "en-US": "en-US",
                 "en_us": "en-US", "en-GB": "en-GB", "en-AU": "en-GB", "de-DE": "en-GB", "": "en-GB", None: "en-GB", 5: "en-GB"}
        for given, expected in cases.items():
            self.assertEqual(routing.pick_language(given), expected, given)

    def test_directions_options_language_as_the_app_sends_it(self):
        body = {"locations": [PORT_LOUIS, EBENE], "directions_options": {"language": "fr-FR", "units": "kilometers"}}
        prepared = routing.prepare(body, []).body
        self.assertEqual((prepared["language"], prepared["directions_options"]), ("fr-FR", {"language": "fr-FR", "units": "kilometers"}))
        both = routing.prepare(dict(body, language="en-US", directions_options={"language": "en-US"}), []).body
        self.assertEqual((both["language"], both["directions_options"]["language"]), ("en-US", "en-US"))
        odd = routing.prepare(dict(body, language="fr", directions_options={"language": "es-ES"}), []).body
        self.assertEqual((odd["language"], odd["directions_options"]["language"]), ("en-GB", "en-GB"))
        top = routing.prepare(dict(body, language="fr_MU", directions_options={"units": "kilometers"}), []).body
        self.assertEqual((top["language"], top["directions_options"]["language"]), ("fr-FR", "fr-FR"))

    def test_french_exit_ordinals(self):
        payload = {"routes": [{"legs": [{"steps": [
            {"maneuver": {"instruction": "Au rond-point, prenez la 1er sortie vers Rue du 1er Mai."}},
            {"voiceInstructions": [{"announcement": "Prenez la 3ème sortie"}], "distance": 2}]}]}]}
        steps = routing.localize(payload)["routes"][0]["legs"][0]["steps"]
        self.assertEqual(steps[0]["maneuver"]["instruction"], "Au rond-point, prenez la 1re sortie vers Rue du 1er Mai.")
        self.assertEqual((steps[1]["voiceInstructions"][0]["announcement"], steps[1]["distance"]), ("Prenez la 3e sortie", 2))


class IslandTest(unittest.TestCase):
    def test_same_island_passes(self):
        routing.check_islands({"locations": [PORT_LOUIS, EBENE]})

    def test_different_islands(self):
        with self.assertRaises(routing.RouteRejected) as ctx:
            routing.check_islands({"locations": [PORT_LOUIS, PORT_MATHURIN]})
        self.assertEqual(ctx.exception.reason, "different_islands")

    def test_outside_coverage_wins_over_different_islands(self):
        with self.assertRaises(routing.RouteRejected) as ctx:
            routing.check_islands({"locations": [PORT_LOUIS, PORT_MATHURIN, AGALEGA]})
        self.assertEqual(ctx.exception.reason, "outside_coverage")

    def test_malformed_locations_are_left_to_valhalla(self):
        routing.check_islands({"locations": "nope"})
        routing.check_islands({})


class PrepareTest(unittest.TestCase):
    def body(self, **extra):
        b = {"locations": [PORT_LOUIS, EBENE], "costing": "auto", "language": "de-DE"}
        b.update(extra)
        return b

    def test_language_date_time_and_original_untouched(self):
        original = self.body()
        prepared = routing.prepare(original, [])
        self.assertEqual(prepared.body["language"], "en-GB")
        self.assertEqual(prepared.body["date_time"], {"type": 0})
        self.assertNotIn("exclude_polygons", prepared.body)
        self.assertNotIn("date_time", original)
        self.assertEqual(original["language"], "de-DE")

    def test_date_time_sent_is_kept(self):
        when = {"type": 1, "value": "2026-12-30T08:00"}
        self.assertEqual(routing.prepare(self.body(date_time=when), []).body["date_time"], when)

    def test_closures_are_added_after_caller_polygons(self):
        caller = [[[57.3, -20.3], [57.31, -20.3], [57.31, -20.31], [57.3, -20.3]]]
        prepared = routing.prepare(self.body(exclude_polygons=caller), [closure("a", 57.49, -20.2)])
        self.assertEqual(prepared.body["exclude_polygons"][0], caller[0])
        self.assertEqual(len(prepared.body["exclude_polygons"]), 2)
        self.assertEqual([c.id for c in prepared.applied], ["a"])

    def test_closure_the_caller_already_sent_is_not_added_twice(self):
        a, b = closure("a", 57.49, -20.2), closure("b", 57.60, -20.2)
        # the App's copy of closure a: rounding noise past 6 decimals and no closing point
        mine = [[lon + 4e-8, lat - 4e-8] for lon, lat in square(57.49, -20.2)[:-1]]
        prepared = routing.prepare(self.body(exclude_polygons=[mine]), [a, b])
        self.assertEqual(prepared.body["exclude_polygons"], [mine, [list(p) for p in square(57.60, -20.2)]])
        self.assertEqual([c.id for c in prepared.applied], ["a", "b"])
        self.assertEqual(prepared.caller_polygons, [])  # the copy is closure a's, so probes can open it
        self.assertEqual(routing.probe_body(prepared, [a])["exclude_polygons"], [[list(p) for p in square(57.49, -20.2)]])

    def test_duplicate_closure_fits_any_limit_and_other_rings_still_differ(self):
        a = closure("a", 57.49, -20.2)
        mine = [list(p) for p in square(57.49, -20.2)]
        limits = routing.ExcludeLimits(max_length_m=10_000, max_vertices=5)  # room for the App's copy only
        prepared = routing.prepare(self.body(exclude_polygons=[mine]), [a], limits)
        self.assertEqual(([c.id for c in prepared.applied], prepared.skipped), (["a"], []))
        self.assertEqual(prepared.body["exclude_polygons"], [mine])
        moved = [[lon + 2e-6, lat] for lon, lat in mine]  # 2e-6 survives rounding: a different ring
        self.assertEqual(len(routing.prepare(self.body(exclude_polygons=[moved]), [a]).body["exclude_polygons"]), 2)
        self.assertIsNone(routing.ring_key("nope"))

    def test_geojson_caller_polygons_become_rings(self):
        fc = {"type": "FeatureCollection", "features": [{"type": "Feature", "geometry": {"type": "Polygon", "coordinates": [[[57.3, -20.3], [57.31, -20.3], [57.31, -20.31], [57.3, -20.3]]]}}]}
        prepared = routing.prepare(self.body(exclude_polygons=fc), [])
        self.assertEqual(len(prepared.body["exclude_polygons"]), 1)

    def test_limits_keep_nearest_closures(self):
        near = closure("near", 57.49, -20.17)
        far = closure("far", 57.70, -20.45)
        limits = routing.ExcludeLimits(max_length_m=10_000, max_vertices=6)  # room for one square
        prepared = routing.prepare(self.body(), [far, near], limits)
        self.assertEqual([c.id for c in prepared.applied], ["near"])
        self.assertEqual([c.id for c in prepared.skipped], ["far"])

    def test_length_limit(self):
        big = closure("big", 57.45, -20.2, d=0.05)  # about 21 km around
        prepared = routing.prepare(self.body(), [big])
        self.assertEqual(prepared.applied, [])
        self.assertEqual(len(prepared.skipped), 1)


class AfterValhallaTest(unittest.TestCase):
    def test_is_no_route(self):
        self.assertTrue(routing.is_no_route(400, {"error_code": 442}))
        self.assertTrue(routing.is_no_route(400, {"error_code": 171}))
        self.assertTrue(routing.is_no_route(400, {"code": "NoRoute"}))
        self.assertFalse(routing.is_no_route(400, {"error_code": 154}))
        self.assertFalse(routing.is_no_route(200, {"error_code": 442}))
        self.assertFalse(routing.is_no_route(400, None))

    def test_probe_keeps_caller_polygons_and_closed_ones(self):
        caller = [[[57.3, -20.3], [57.31, -20.3], [57.31, -20.31], [57.3, -20.3]]]
        a, b = closure("a", 57.49, -20.2), closure("b", 57.60, -20.2)
        prepared = routing.prepare(
            {"locations": [PORT_LOUIS, EBENE], "exclude_polygons": caller, "format": "osrm", "voice_instructions": True, "alternates": 2},
            [a, b],
        )
        probe = routing.probe_body(prepared)
        self.assertEqual(probe["exclude_polygons"], caller)
        self.assertEqual(probe["directions_type"], "none")
        for key in ("format", "voice_instructions", "alternates"):
            self.assertNotIn(key, probe)
        self.assertEqual(routing.probe_body(prepared, [b])["exclude_polygons"], caller + b.polygons())

    def test_crossed_closures(self):
        shape = [(57.49, -20.15), (57.49, -20.25)]
        crossed = closure("crossed", 57.488, -20.19)
        aside = closure("aside", 57.60, -20.19)
        self.assertEqual(routing.crossed_closures([crossed, aside], [shape], []), [crossed])
        self.assertEqual(routing.crossed_closures([crossed, aside], [], [(57.605, -20.192)]), [aside])

    def test_find_blocking_follows_each_detour(self):
        north = closure("north", 57.488, -20.19)
        south = closure("south", 57.598, -20.19)
        far = closure("far", 57.70, -20.45)
        prepared = routing.prepare({"locations": [PORT_LOUIS, EBENE]}, [north, south, far], routing.ExcludeLimits(10**6, 10**4))
        roads = {"north": [(57.49, -20.15), (57.49, -20.25)], "south": [(57.60, -20.15), (57.60, -20.25)]}
        calls = []

        def route(body):
            closed = body.get("exclude_polygons") or []
            calls.append(len(closed))
            for name, other in (("north", north), ("south", south)):
                if other.polygons()[0] not in closed:
                    return {"trip": {"legs": [{"shape": encode_polyline(roads[name])}]}}
            return None

        self.assertEqual(routing.find_blocking(prepared, route), ["north", "south"])
        self.assertEqual(calls, [0, 1, 2])
        self.assertIsNone(routing.find_blocking(prepared, lambda body: None))

    def test_find_blocking_falls_back_to_all_applied(self):
        prepared = routing.prepare({"locations": [PORT_LOUIS, EBENE]}, [closure("a", 57.70, -20.45)])
        straight = {"trip": {"legs": [{"shape": encode_polyline([(57.49, -20.15), (57.49, -20.25)])}]}}
        self.assertEqual(routing.find_blocking(prepared, lambda body: straight), ["a"])

    def test_route_shapes_reads_alternates(self):
        best = [(57.49, -20.15), (57.49, -20.25)]
        alt = [(57.50, -20.15), (57.50, -20.25)]
        payload = {"trip": {"legs": [{"shape": encode_polyline(best)}]}, "alternates": [{"trip": {"legs": [{"shape": encode_polyline(alt)}]}}]}
        shapes = routing.route_shapes(payload)
        self.assertEqual(len(shapes), 2)
        self.assertAlmostEqual(shapes[1][0][0], 57.50)
        self.assertEqual(routing.route_shapes(None), [])

    def test_osrm_shaped_error(self):
        body = routing.no_route_body("different_islands", osrm=True)
        self.assertEqual((body["code"], body["error_code"], body["reason"]), ("NoRoute", 442, "different_islands"))
        self.assertEqual(routing.no_route_body("x")["status_code"], 400)


if __name__ == "__main__":
    unittest.main()

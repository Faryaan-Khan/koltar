import json
import unittest
from pathlib import Path

from mu_search import (
    BadRequest,
    LocalIndex,
    PhotonClient,
    PhotonUnavailable,
    SearchService,
    parse_search_params,
)
from mu_search.service import REQUIRED_PROPERTIES
from tests.fake_photon import FakePhoton

FIXTURES = Path(__file__).parent / "fixtures"


def names(collection):
    return [f["properties"]["name"] for f in collection["features"]]


def sources(collection):
    return [f["properties"]["source"] for f in collection["features"]]


class ServiceTestCase(unittest.TestCase):
    def setUp(self):
        self.fake = FakePhoton()
        self.service = SearchService(
            PhotonClient("http://photon.test", fetch=self.fake),
            LocalIndex.load(FIXTURES / "local_resolved.json"),
        )

    def search(self, **query):
        return self.service.search(parse_search_params({k: str(v) for k, v in query.items()}))


class SearchTest(ServiceTestCase):
    def test_contract_shape(self):
        result = self.search(q="caudan")
        self.assertEqual(result["type"], "FeatureCollection")
        self.assertTrue(result["features"])
        for feature in result["features"]:
            self.assertEqual(feature["type"], "Feature")
            self.assertEqual(feature["geometry"]["type"], "Point")
            self.assertEqual(len(feature["geometry"]["coordinates"]), 2)
            for key in REQUIRED_PROPERTIES:
                self.assertIn(key, feature["properties"])
            self.assertIn(feature["properties"]["source"], {"osm", "local"})
            self.assertIn(feature["properties"]["island"], {"mu", "rod"})
        json.dumps(result)  # serialisable as is

    def test_local_first_and_deduplicated(self):
        result = self.search(q="caudan")
        self.assertEqual(names(result)[0], "Caudan")
        self.assertEqual(sources(result)[0], "local")
        ids = [(f["properties"]["osm_type"], f["properties"]["osm_id"]) for f in result["features"]]
        self.assertEqual(len(ids), len(set(ids)))
        self.assertEqual(ids.count(("W", 1001)), 1)
        self.assertIn("Caudan Arts Centre", names(result))

    def test_local_feature_keeps_osm_name(self):
        props = self.search(q="caudan")["features"][0]["properties"]
        self.assertEqual(props["osm_name"], "Le Caudan Waterfront")
        self.assertEqual(props["category"], "shopping")
        self.assertEqual(props["city"], "Port Louis")

    def test_french_names(self):
        self.assertEqual(names(self.search(q="caudan", lang="fr"))[0], "Le Caudan")
        self.assertEqual(names(self.search(q="plaisance", lang="fr"))[0], "Aéroport de Plaisance")
        self.assertEqual(self.fake.calls[-1][1]["lang"], "fr")

    def test_french_alias_found_in_english(self):
        result = self.search(q="aeroport de plaisance", lang="en")
        self.assertEqual(names(result)[0], "Plaisance Airport")

    def test_accent_insensitive_local(self):
        result = self.search(q="ebene")
        self.assertEqual(names(result)[0], "Ebène")
        self.assertEqual(sources(result)[0], "local")
        self.assertIn("Ebène Junction", names(result))

    def test_accent_insensitive_osm(self):
        result = self.search(q="riviere du rempart")
        self.assertEqual(names(result)[0], "Rivière du Rempart")
        self.assertEqual(sources(result)[0], "osm")
        self.assertEqual(result["features"][0]["properties"]["island"], "mu")

    def test_saint_abbreviation(self):
        self.assertIn("Saint-Pierre", names(self.search(q="st pierre")))

    def test_island_filter_passes_bbox_and_filters(self):
        result = self.search(q="airport", island="rod")
        self.assertEqual(names(result)[0], "Rodrigues Airport")
        for feature in result["features"]:
            self.assertEqual(feature["properties"]["island"], "rod")
        self.assertEqual(self.fake.calls[-1][1]["bbox"], "63.25,-19.85,63.55,-19.6")

    def test_contract_bbox_is_passed_in_photon_order(self):
        # The app's default box covers both islands: minLon,minLat,maxLon,maxLat.
        result = self.search(q="airport", bbox="56.5,-20.6,63.6,-19.6", lang="en", limit=8)
        self.assertEqual(self.fake.calls[-1][0], "/api")
        self.assertEqual(self.fake.calls[-1][1]["bbox"], "56.5,-20.6,63.6,-19.6")
        self.assertEqual({f["properties"]["island"] for f in result["features"]}, {"mu", "rod"})

    def test_bbox_filters_local_and_osm_results(self):
        rodrigues = "63.25,-19.85,63.55,-19.6"
        result = self.search(q="airport", bbox=rodrigues)
        self.assertTrue(result["features"])
        for feature in result["features"]:
            lon, lat = feature["geometry"]["coordinates"]
            self.assertTrue(63.25 <= lon <= 63.55 and -19.85 <= lat <= -19.6, feature["properties"]["name"])
        self.assertEqual(names(self.search(q="caudan", bbox=rodrigues)), [])

    def test_bbox_and_island_overlap(self):
        self.search(q="caudan", bbox="57.4,-20.3,57.6,-20.1", island="mu")
        self.assertEqual(self.fake.calls[-1][1]["bbox"], "57.4,-20.3,57.6,-20.1")
        self.search(q="caudan", bbox="56.5,-20.6,63.6,-19.6", island="mu")
        self.assertEqual(self.fake.calls[-1][1]["bbox"], "57.28,-20.56,57.85,-19.8")

    def test_outside_coverage_dropped(self):
        self.assertEqual(self.search(q="agalega")["features"], [])
        self.assertEqual(self.search(q="saint denis")["features"], [])

    def test_location_bias(self):
        near_rodrigues = self.search(q="airport", lat=-19.70, lon=63.40)
        near_mahebourg = self.search(q="airport", lat=-20.40, lon=57.70)
        self.assertEqual(names(near_rodrigues)[0], "Rodrigues Airport")
        self.assertEqual(names(near_mahebourg)[0], "SSR International Airport")
        self.assertEqual(self.fake.calls[-1][1]["lat"], "-20.4")
        self.assertEqual(self.fake.calls[-1][1]["lon"], "57.7")

    def test_limit(self):
        self.assertEqual(len(self.search(q="caudan", limit=1)["features"]), 1)
        self.assertEqual(len(self.search(q="caudan", limit=2)["features"]), 2)

    def test_photon_not_called_when_local_fills_limit(self):
        self.search(q="caudan", limit=1)
        self.assertEqual(self.fake.calls, [])

    def test_weak_local_hits_go_last(self):
        result = self.search(q="agatelle")
        self.assertEqual(names(result), ["Bagatelle"])
        result = self.search(q="ene")
        self.assertEqual(names(result)[-1], "Ebène")
        self.assertEqual(sources(result)[-1], "local")

    def test_photon_down_falls_back_to_local(self):
        self.fake.fail = True
        result = self.search(q="caudan")
        self.assertEqual(names(result), ["Caudan"])

    def test_photon_down_and_nothing_local(self):
        self.fake.fail = True
        with self.assertRaises(PhotonUnavailable):
            self.search(q="quatre bornes")

    def test_photon_garbage(self):
        service = SearchService(PhotonClient(fetch=lambda url, timeout: {"error": "x"}), LocalIndex())
        with self.assertRaises(PhotonUnavailable):
            service.search(parse_search_params({"q": "port louis"}))

    def test_bad_photon_features_skipped(self):
        answer = {"features": [
            {"type": "Feature", "geometry": {"type": "LineString", "coordinates": [[57.5, -20.1]]}, "properties": {}},
            {"type": "Feature", "geometry": {"type": "Point", "coordinates": ["a", "b"]}, "properties": {}},
            {"type": "Feature", "geometry": {"type": "Point", "coordinates": [57.50, -20.16]},
             "properties": {"name": "Place d'Armes", "osm_type": "W", "osm_id": 5}},
        ]}
        service = SearchService(PhotonClient(fetch=lambda url, timeout: answer), LocalIndex())
        result = service.search(parse_search_params({"q": "place d armes"}))
        self.assertEqual(names(result), ["Place d'Armes"])
        props = result["features"][0]["properties"]
        self.assertIsNone(props["city"])
        self.assertEqual(props["source"], "osm")


class ReverseTest(ServiceTestCase):
    def test_nearest_first(self):
        result = self.service.reverse(-20.2446, 57.4896, lang="en")
        self.assertEqual(names(result), ["Royal Road"])
        self.assertEqual(result["features"][0]["properties"]["source"], "osm")
        self.assertEqual(result["features"][0]["properties"]["island"], "mu")

    def test_language_passed(self):
        result = self.service.reverse(-20.4301, 57.6831, lang="fr-FR")
        self.assertEqual(names(result), ["Aéroport international Sir Seewoosagur Ramgoolam"])
        self.assertEqual(self.fake.calls[-1][1]["lang"], "fr")

    def test_rodrigues(self):
        result = self.service.reverse(-19.6831, 63.4201)
        self.assertEqual(names(result), ["Port Mathurin"])
        self.assertEqual(result["features"][0]["properties"]["island"], "rod")

    def test_outside_coverage(self):
        self.assertEqual(self.service.reverse(-20.88, 55.45)["features"], [])
        self.assertEqual(self.fake.calls, [])


class ParamsTest(unittest.TestCase):
    def test_defaults(self):
        p = parse_search_params({"q": "  caudan "})
        self.assertEqual((p.q, p.lang, p.limit, p.island, p.lat, p.lon), ("caudan", "en", 8, None, None, None))

    def test_lang(self):
        self.assertEqual(parse_search_params({"q": "ab", "lang": "fr"}).lang, "fr")
        self.assertEqual(parse_search_params({"q": "ab", "lang": "fr-FR"}).lang, "fr")
        self.assertEqual(parse_search_params({"q": "ab", "lang": "de"}).lang, "en")

    def test_limit_clamped(self):
        self.assertEqual(parse_search_params({"q": "ab", "limit": "0"}).limit, 1)
        self.assertEqual(parse_search_params({"q": "ab", "limit": "99"}).limit, 20)

    def test_bad_requests(self):
        bad = [
            {"q": "a"},
            {},
            {"q": "ab", "limit": "x"},
            {"q": "ab", "island": "agalega"},
            {"q": "ab", "lat": "-20.1"},
            {"q": "ab", "lat": "x", "lon": "57"},
            {"q": "ab", "lat": "-120", "lon": "57"},
            {"q": "ab", "bbox": "56.5,-20.6,63.6"},
            {"q": "ab", "bbox": "63.6,-20.6,56.5,-19.6"},   # min and max swapped
            {"q": "ab", "bbox": "-20.6,56.5,-19.6,63.6"},   # lat,lon order
            {"q": "ab", "bbox": "a,b,c,d"},
            {"q": "ab", "bbox": "nan,-20.6,63.6,-19.6"},
            {"q": "ab", "bbox": "63.3,-19.8,63.5,-19.6", "island": "mu"},
        ]
        for query in bad:
            with self.subTest(query), self.assertRaises(BadRequest):
                parse_search_params(query)

    def test_bbox(self):
        p = parse_search_params({"q": "ab", "bbox": "56.5,-20.6,63.6,-19.6"})
        self.assertEqual((p.bbox.min_lon, p.bbox.min_lat, p.bbox.max_lon, p.bbox.max_lat), (56.5, -20.6, 63.6, -19.6))
        self.assertIsNone(parse_search_params({"q": "ab", "bbox": ""}).bbox)

    def test_island_case(self):
        self.assertEqual(parse_search_params({"q": "ab", "island": "ROD"}).island, "rod")


if __name__ == "__main__":
    unittest.main()

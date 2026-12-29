import unittest
from datetime import UTC, datetime

from mu_gateway.closures import ClosurePoller, ClosureStore, parse_feed
from tests.fakes import FakeBackend

NOW = datetime(2026, 12, 30, 8, 0, tzinfo=UTC)
SQUARE = [[57.50, -20.16], [57.51, -20.16], [57.51, -20.17], [57.50, -20.17], [57.50, -20.16]]


def feature(geometry, **props):
    return {"type": "Feature", "geometry": geometry, "properties": props}


def collection(*features):
    return {"type": "FeatureCollection", "features": list(features)}


class ParseFeedTest(unittest.TestCase):
    def test_polygon_from_the_contract(self):
        closures = parse_feed(collection(feature({"type": "Polygon", "coordinates": [SQUARE]}, id="rpt_123", kind="flood", expires_at="2026-12-30T10:00:00Z")), NOW)
        self.assertEqual(len(closures), 1)
        c = closures[0]
        self.assertEqual((c.id, c.kind), ("rpt_123", "flood"))
        self.assertEqual(c.polygons(), [SQUARE])

    def test_type_until_and_count_from_the_current_feed(self):
        poly = {"type": "Polygon", "coordinates": [SQUARE]}
        closures = parse_feed(collection(
            feature(poly, id="adm_1", type="admin", until="2026-12-30T14:00:00+04:00"),
            feature(poly, id="mrg_1", type="flood", until=None, count=4),
            feature(poly, id="old", type="closure", until="2026-12-30T11:59:00+04:00"),       # 07:59 UTC: ended
            feature(poly, id="legacy", kind="flood", expires_at="2026-12-30T09:00:00Z"),
            feature(poly, id="until_wins", type="closure", until="2026-12-30T07:00:00Z", expires_at="2027-01-01T00:00:00Z"),
            feature(poly, id="odd", type="roadworks", count=True),
        ), NOW)
        got = {c.id: (c.kind, c.count, c.expires_at) for c in closures}
        self.assertEqual(set(got), {"adm_1", "mrg_1", "legacy", "odd"})
        self.assertEqual(got["adm_1"], ("admin", 1, datetime(2026, 12, 30, 10, 0, tzinfo=UTC)))
        self.assertEqual(got["mrg_1"], ("flood", 4, None))
        self.assertEqual(got["legacy"][:2], ("flood", 1))
        self.assertEqual(got["odd"][:2], ("closure", 1))

    def test_open_ring_is_closed_and_holes_are_ignored(self):
        hole = [[57.502, -20.162], [57.503, -20.162], [57.503, -20.163], [57.502, -20.162]]
        c = parse_feed(collection(feature({"type": "Polygon", "coordinates": [SQUARE[:-1], hole]}, id="a")), NOW)[0]
        self.assertEqual(c.polygons(), [SQUARE])

    def test_point_and_line_get_a_buffer(self):
        closures = parse_feed(
            collection(
                feature({"type": "Point", "coordinates": [57.5, -20.16]}, id="p", kind="accident"),
                feature({"type": "LineString", "coordinates": [[57.50, -20.16], [57.51, -20.16], [57.51, -20.17]]}, id="l", kind="closure"),
            ),
            NOW,
        )
        point, line = closures
        self.assertEqual(len(point.rings), 1)
        self.assertEqual(len(point.rings[0]), 9)
        self.assertEqual(len(line.rings), 2)  # one box per segment

    def test_multipolygon(self):
        other = [[p[0] + 0.1, p[1]] for p in SQUARE]
        c = parse_feed(collection(feature({"type": "MultiPolygon", "coordinates": [[SQUARE], [other]]}, id="m")), NOW)[0]
        self.assertEqual(len(c.rings), 2)

    def test_expired_and_broken_features_are_skipped(self):
        closures = parse_feed(
            collection(
                feature({"type": "Polygon", "coordinates": [SQUARE]}, id="old", expires_at="2026-12-30T07:59:59Z"),
                feature({"type": "Polygon", "coordinates": [[[57.5, "x"]]]}, id="bad"),
                feature(None, id="nogeom"),
                "not a feature",
                feature({"type": "Polygon", "coordinates": [SQUARE]}, id="ok", expires_at="not a date"),
            ),
            NOW,
        )
        self.assertEqual([c.id for c in closures], ["ok"])

    def test_unknown_kind_counts_as_closure(self):
        c = parse_feed(collection(feature({"type": "Polygon", "coordinates": [SQUARE]}, id="x", kind="roadworks")), NOW)[0]
        self.assertEqual(c.kind, "closure")

    def test_not_a_collection(self):
        with self.assertRaises(ValueError):
            parse_feed({"type": "Feature"}, NOW)


class Clock:
    def __init__(self):
        self.t = NOW.timestamp()

    def __call__(self):
        return self.t


class StoreTest(unittest.TestCase):
    def test_last_good_copy_is_kept_for_30_minutes(self):
        clock = Clock()
        store = ClosureStore(max_stale_s=1800, clock=clock)
        self.assertEqual(store.active(), [])
        self.assertIsNone(store.age_s())
        store.replace(parse_feed(collection(feature({"type": "Polygon", "coordinates": [SQUARE]}, id="a")), NOW))
        clock.t += 1799
        self.assertEqual(len(store.active()), 1)
        self.assertEqual(int(store.age_s()), 1799)
        clock.t += 2
        self.assertEqual(store.active(), [])

    def test_items_expiring_between_polls_drop_out(self):
        clock = Clock()
        store = ClosureStore(clock=clock)
        store.replace(parse_feed(collection(feature({"type": "Polygon", "coordinates": [SQUARE]}, id="a", expires_at="2026-12-30T08:01:00Z")), NOW))
        self.assertEqual(len(store.active()), 1)
        clock.t += 61
        self.assertEqual(store.active(), [])


class PollerTest(unittest.TestCase):
    def test_poll_from_backend_and_keep_copy_on_failure(self):
        feed = collection(feature({"type": "Polygon", "coordinates": [SQUARE]}, id="rpt_1", kind="flood"))
        with FakeBackend(feed) as backend:
            store = ClosureStore()
            poller = ClosurePoller(backend.url + "/", store, interval_s=60)
            self.assertTrue(poller.poll_once())
            self.assertEqual([c.id for c in store.active()], ["rpt_1"])
            self.assertEqual(backend.requests[-1][1], "/v1/closures.geojson")
            backend.fail = True
            self.assertFalse(poller.poll_once())
            self.assertEqual([c.id for c in store.active()], ["rpt_1"])

    def test_generated_at_is_kept(self):
        feed = dict(collection(feature({"type": "Polygon", "coordinates": [SQUARE]}, id="a", type="flood", until=None)),
                    generatedAt="2026-12-30T08:15:00+04:00")
        with FakeBackend(feed) as backend:
            store = ClosureStore()
            self.assertTrue(ClosurePoller(backend.url, store).poll_once())
            self.assertEqual(store.generated_at, "2026-12-30T08:15:00+04:00")
            backend.feed = dict(feed, generatedAt="yesterday")
            self.assertTrue(ClosurePoller(backend.url, store).poll_once())
            self.assertIsNone(store.generated_at)

    def test_bad_feed_keeps_copy(self):
        with FakeBackend({"nope": 1}) as backend:
            store = ClosureStore()
            self.assertFalse(ClosurePoller(backend.url, store).poll_once())
            self.assertIsNone(store.age_s())

    def test_background_thread_polls(self):
        feed = collection(feature({"type": "Point", "coordinates": [57.5, -20.16]}, id="p"))
        with FakeBackend(feed) as backend:
            store = ClosureStore()
            poller = ClosurePoller(backend.url, store, interval_s=0.05)
            poller.start()
            try:
                for _ in range(100):
                    if len(backend.requests) >= 2:
                        break
                    import time
                    time.sleep(0.02)
            finally:
                poller.stop()
            self.assertGreaterEqual(len(backend.requests), 2)
            self.assertEqual(len(store.active()), 1)


if __name__ == "__main__":
    unittest.main()

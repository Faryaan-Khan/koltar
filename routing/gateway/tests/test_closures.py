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

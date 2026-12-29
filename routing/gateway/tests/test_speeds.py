import unittest

from mu_gateway import speeds


def point(lat=-20.2441, lon=57.4893, t=1767052800):
    return {"lat": lat, "lon": lon, "t": t}


class ParseTest(unittest.TestCase):
    def test_contract_example(self):
        body = {"traces": [{"points": [point(), point(-20.2450, 57.4901, 1767052806)]}]}
        traces, dropped = speeds.parse_traces(body)
        self.assertEqual(dropped, 0)
        self.assertEqual(traces[0].island, "mu")
        self.assertEqual(traces[0].points[1], speeds.TracePoint(-20.2450, 57.4901, 1767052806))

    def test_bad_traces_are_dropped_not_fatal(self):
        body = {"traces": [
            {"points": [point()]},  # too short
            {"points": [point(), point(t=1767052700)]},  # time goes back
            {"points": [point(), point(-19.68, 63.42)]},  # two islands
            {"points": [point(), point(-10.4, 56.65)]},  # outside coverage
            {"points": [point(), {"lat": "x", "lon": 57.5, "t": 1}]},
            {"points": [point(), point(t=True)]},
            "junk",
            {"points": [point(-19.68, 63.42), point(-19.681, 63.421, 1767052810)]},  # Rodrigues, fine
        ]}
        traces, dropped = speeds.parse_traces(body)
        self.assertEqual(dropped, 7)
        self.assertEqual([t.island for t in traces], ["rod"])

    def test_malformed_body(self):
        for body in (None, [], {"traces": {}}, {"points": []}):
            with self.assertRaises(speeds.BadTraces):
                speeds.parse_traces(body)
        with self.assertRaises(speeds.BadTraces):
            speeds.parse_traces({"traces": [{}] * (speeds.MAX_TRACES + 1)})


class SinkTest(unittest.TestCase):
    def test_default_sink(self):
        sink = speeds.load_sink(None, "http://valhalla:8002")
        self.assertIsInstance(sink, speeds.SpeedSink)
        sink.submit([])
        self.assertIsNone(sink.traffic_age_s())

    def test_load_by_name(self):
        sink = speeds.load_sink("mu_gateway.speeds:DiscardingSpeedSink", "http://valhalla:8002")
        self.assertIsInstance(sink, speeds.DiscardingSpeedSink)

    def test_bad_spec(self):
        with self.assertRaises(ValueError):
            speeds.load_sink("no_colon", "x")
        with self.assertRaises(TypeError):
            speeds.load_sink("builtins:dict", "x")


if __name__ == "__main__":
    unittest.main()

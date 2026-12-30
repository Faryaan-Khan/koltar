"""Live traffic status: from a job in the gateway, from the job's status file, or off."""

import json
import sys
import tempfile
import types
import unittest
from pathlib import Path

from mu_gateway.config import Settings
from mu_gateway.traffic import TrafficStatus, load_job

LOADED = "2025-12-30T04:10:00+04:00"  # 1767053400
NOW = 1767053400 + 120


class FakeJob:
    def __init__(self, status=None):
        self._status = status or {"last_load_at": LOADED, "last_run_at": LOADED, "interval_s": 300, "edges": 4,
                                  "posted": 4, "pull_ok": True, "load_ok": True, "post_ok": True, "errors": []}
        self.started = self.closed = False

    def start(self):
        self.started = True

    def status(self):
        return dict(self._status)

    def close(self):
        self.closed = True


class TrafficStatusTest(unittest.TestCase):
    def test_job_in_the_gateway(self):
        job = FakeJob()
        traffic = TrafficStatus(job, clock=lambda: NOW)
        traffic.start()
        report = traffic.report()
        self.assertEqual((report["state"], report["runs_in"], report["age_s"]), ("ok", "gateway", 120))
        self.assertEqual((report["last_load_at"], report["edges"], report["posted"]), (LOADED, 4, 4))
        self.assertEqual(traffic.age_s(), 120)
        traffic.close()
        self.assertTrue(job.started and job.closed)

    def test_status_file_from_a_separate_job(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "traffic.status.json"
            traffic = TrafficStatus(None, str(path), clock=lambda: NOW + 3600)
            self.assertEqual(traffic.report()["state"], "stale")  # no file yet
            self.assertIsNone(traffic.age_s())
            path.write_text(json.dumps(FakeJob().status()))
            report = traffic.report()
            self.assertEqual((report["state"], report["runs_in"], report["age_s"]), ("stale", "file", 3720))
            path.write_text("{not json")
            self.assertIsNone(traffic.age_s())

    def test_never_loaded_is_stale_and_no_job_is_off(self):
        self.assertEqual(TrafficStatus(FakeJob({"last_load_at": None})).report()["state"], "stale")
        report = TrafficStatus().report()
        self.assertEqual((report["state"], report["age_s"], report["last_load_at"]), ("off", None, None))


class LoadJobTest(unittest.TestCase):
    def setUp(self):
        module = types.ModuleType("fake_traffic_job")
        module.good = lambda valhalla_url: FakeJob()
        module.unset = lambda valhalla_url: (_ for _ in ()).throw(ValueError("needs API_URL and INTERNAL_TOKEN"))
        module.wrong = lambda valhalla_url: object()
        sys.modules["fake_traffic_job"] = module
        self.addCleanup(sys.modules.pop, "fake_traffic_job")

    def test_spec(self):
        self.assertIsNone(load_job(None, "http://v"))
        self.assertIsInstance(load_job("fake_traffic_job:good", "http://v"), FakeJob)
        with self.assertLogs("mu_gateway.traffic", "ERROR"):
            self.assertIsNone(load_job("fake_traffic_job:unset", "http://v"))
        with self.assertRaises(TypeError):
            load_job("fake_traffic_job:wrong", "http://v")
        with self.assertRaises(ValueError):
            load_job("fake_traffic_job", "http://v")


class SettingsTest(unittest.TestCase):
    def test_traffic_settings(self):
        s = Settings.from_env({"API_URL": "https://api.example.mu", "TRAFFIC_TAR": "/data/traffic.tar",
                               "TRAFFIC_JOB": "mu_routing.traffic_job:factory"})
        self.assertEqual((s.backend_url, s.traffic_job), ("https://api.example.mu", "mu_routing.traffic_job:factory"))
        self.assertEqual(s.traffic_status, "/data/traffic.status.json")
        s = Settings.from_env({"BACKEND_URL": "https://old.example.mu", "TRAFFIC_STATUS": "/tmp/s.json"})
        self.assertEqual((s.backend_url, s.traffic_status, s.traffic_job), ("https://old.example.mu", "/tmp/s.json", None))


if __name__ == "__main__":
    unittest.main()

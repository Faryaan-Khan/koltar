"""The App's reference route requests (docs/reference-requests) work against our Valhalla setup."""
from __future__ import annotations

import json
from pathlib import Path

import pytest

from conftest import loc

REQUESTS = sorted((Path(__file__).resolve().parents[2] / "docs" / "reference-requests").glob("route-*.json"))


def test_reference_requests_exist():
    names = {p.name for p in REQUESTS}
    assert {"route-auto-en-GB.json", "route-auto-fr-FR.json"} <= names


@pytest.mark.graph
@pytest.mark.parametrize("path", REQUESTS, ids=lambda p: p.stem)
def test_reference_request_gives_guidance(service, points, path):
    request = json.loads(path.read_text())
    request["locations"] = [dict(loc(points, "A"), type="break"), dict(loc(points, "E_END"), type="break")]
    answer = service.call("route", request)
    assert answer["routes"], answer
    steps = answer["routes"][0]["legs"][0]["steps"]
    assert all("bannerInstructions" in s for s in steps)
    announcements = " ".join(v["announcement"] for s in steps for v in s.get("voiceInstructions", []))
    assert announcements
    if request["directions_options"]["language"] == "fr-FR":
        assert "sortie" in announcements.lower(), announcements
    else:
        assert "exit" in announcements.lower(), announcements

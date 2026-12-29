"""Routing on the synthetic Mauritius network: motorway, roundabout, driving side,
one-way street, islands, and the turn-by-turn (OSRM) output the app reads."""
from __future__ import annotations

import pytest

import make_network
from conftest import NETWORK_DIR, edge_names, loc, route_edges
from mu_routing.client import ValhallaError
from mu_routing.closures import route_with_closures
from mu_routing.narrative import localize

pytestmark = pytest.mark.graph


def test_committed_network_matches_generator(tmp_path):
    out = tmp_path / "net.osm"
    out.write_text(make_network.build().to_xml(), encoding="utf-8")
    assert out.read_text(encoding="utf-8") == (NETWORK_DIR / "mauritius-test.osm").read_text(encoding="utf-8")


def _route(service, points, a, b, **extra):
    req = {"locations": [loc(points, a), loc(points, b)], "costing": "auto", "units": "kilometers"}
    req.update(extra)
    return service.route(req)


# (a) route exists and takes the M1
def test_route_uses_m1(service, points):
    route = _route(service, points, "A", "E_END", language="en-GB")
    names = edge_names(service, route)
    assert "M1" in names
    assert "Royal Road" not in names
    instructions = [m["instruction"] for m in route["trip"]["legs"][0]["maneuvers"]]
    assert "Turn right onto M1." in instructions


def test_motorway_ref_in_french(service, points):
    route = _route(service, points, "A", "E_END", language="fr-FR")
    instructions = [m["instruction"] for m in route["trip"]["legs"][0]["maneuvers"]]
    assert any("M1" in i and i.startswith("Tournez à droite") for i in instructions), instructions


# (b) roundabout exit number, English and French (French ordinals corrected by
# mu_routing.narrative: "1re sortie", "3e sortie")
@pytest.mark.parametrize("dest, exit_no, en, fr", [
    ("N_END", 1, "take the 1st exit", "prenez la 1re sortie"),
    ("E_END", 2, "take the 2nd exit", "prenez la 2e sortie"),
    ("S_END", 3, "take the 3rd exit", "prenez la 3e sortie"),
])
def test_roundabout_exit(service, points, dest, exit_no, en, fr):
    for lang, phrase in (("en-GB", en), ("fr-FR", fr)):
        route = localize(_route(service, points, "A", dest, language=lang), lang)
        man = [m for m in route["trip"]["legs"][0]["maneuvers"] if m.get("roundabout_exit_count")]
        assert len(man) == 1
        assert man[0]["roundabout_exit_count"] == exit_no
        assert phrase in man[0]["instruction"], man[0]["instruction"]
        assert phrase in man[0]["verbal_pre_transition_instruction"]


def test_osrm_output_for_turn_by_turn(service, points):
    """format=osrm with banner and voice instructions, as the app's engine reads it."""
    for lang, word in (("en-GB", "exit"), ("fr-FR", "sortie")):
        res = _route(service, points, "A", "E_END", language=lang, format="osrm",
                     banner_instructions=True, voice_instructions=True)
        assert res["code"] == "Ok"
        steps = res["routes"][0]["legs"][0]["steps"]
        assert all(s["driving_side"] == "left" for s in steps)
        assert all(s.get("voiceInstructions") is not None for s in steps[:-1])
        assert all(s.get("bannerInstructions") for s in steps[:-1])
        motorway = [s for s in steps if s["name"] == "M1" or s.get("ref") == "M1"]
        assert motorway, [s["name"] for s in steps]
        rotary = [s for s in steps if s["maneuver"]["type"] in ("rotary", "roundabout")]
        assert rotary and rotary[0]["maneuver"]["exit"] == 2
        spoken = " ".join(v["announcement"] for s in steps for v in s["voiceInstructions"])
        assert word in spoken


# (c) traffic drives on the left on both islands
def test_drive_on_left(service, points):
    for a, b in (("A", "S_END"), ("ROD1", "ROD3")):
        edges = route_edges(service, _route(service, points, a, b))
        assert edges
        assert all(e["drive_on_right"] is False for e in edges)


def test_one_way_street(service, points):
    forward = _route(service, points, "Q1", "A")
    back = _route(service, points, "A", "Q1")
    assert "Desforges Street" in edge_names(service, forward)
    assert "Desforges Street" not in edge_names(service, back)
    assert forward["trip"]["summary"]["length"] == pytest.approx(1.5, abs=0.05)
    assert back["trip"]["summary"]["length"] == pytest.approx(3.5, abs=0.05)


# (f) no road link between the islands
def test_route_between_islands_fails_cleanly(service, points):
    with pytest.raises(ValhallaError) as err:
        _route(service, points, "A", "ROD2")
    assert err.value.status == 400
    assert err.value.error_code == 170  # unconnected regions

    result = route_with_closures(service, {"locations": [loc(points, "A"), loc(points, "ROD2")],
                                           "costing": "auto"}, [])
    assert result.status == 400
    assert result.body["error_code"] == 442
    assert result.body["reason"] == "different_islands"


def test_route_on_rodrigues(service, points):
    route = _route(service, points, "ROD1", "ROD3")
    assert route["trip"]["summary"]["length"] == pytest.approx(3.0, abs=0.05)

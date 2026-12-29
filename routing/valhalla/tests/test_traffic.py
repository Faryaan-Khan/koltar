"""traffic.tar format and live speeds changing routes (e)."""
from __future__ import annotations

import struct
import tarfile

import pytest

from conftest import drive, edge_names, loc
from mu_routing.graphid import GraphId
from mu_routing.traffic import (
    HEADER,
    TrafficFile,
    congestion_for,
    decode_speed,
    encode_speed,
    pack_slot,
    tile_value_from_name,
    unpack_slot,
)


# --- slot layout (baldr/traffictile.h, Valhalla 3.9.3) -------------------------

@pytest.mark.parametrize("field, shift, bits", [
    ("overall_encoded_speed", 0, 7), ("encoded_speed1", 7, 7), ("encoded_speed2", 14, 7),
    ("encoded_speed3", 21, 7), ("breakpoint1", 28, 8), ("breakpoint2", 36, 8),
    ("congestion1", 44, 6), ("congestion2", 50, 6), ("congestion3", 56, 6),
    ("has_incidents", 62, 1), ("spare", 63, 1),
])
def test_bitfield_positions(field, shift, bits):
    top = (1 << bits) - 1
    assert pack_slot(**{field: top}) == top << shift
    assert unpack_slot(top << shift)[field] == top
    with pytest.raises(ValueError):
        pack_slot(**{field: top + 1})


def test_encode_speed():
    f = unpack_slot(encode_speed(37))
    assert f["overall_encoded_speed"] == f["encoded_speed1"] == 18  # 2 km/h steps, rounded
    assert f["breakpoint1"] == f["breakpoint2"] == 255
    assert decode_speed(encode_speed(37)) == 36.0
    assert decode_speed(encode_speed(0)) == 2.0      # never 0: Valhalla ignores 0
    assert decode_speed(encode_speed(400)) == 252.0  # 126 is the top usable value
    assert decode_speed(0) is None                    # skeleton slot: no live speed
    assert decode_speed(pack_slot(overall_encoded_speed=127, breakpoint1=255)) is None


def test_congestion_never_closes_edge():
    assert congestion_for(0, 60) == 62
    assert congestion_for(60, 60) == 1
    assert congestion_for(30, None) == 0
    assert unpack_slot(encode_speed(5, 63))["congestion1"] == 62


def test_graph_id_round_trip():
    gid = GraphId(2, 401269, 17)
    assert GraphId.from_value(gid.value) == gid
    assert gid.tile_value == tile_value_from_name("2/000/401/269.gph")
    assert tile_value_from_name("0/001/589.gph") == 0 | (1589 << 3)


# --- the file built by valhalla_build_extract --with-traffic --------------------

@pytest.mark.graph
def test_traffic_file_matches_tiles(graph):
    with tarfile.open(graph / "valhalla_tiles.tar") as tiles:
        tile_names = sorted(m.name for m in tiles if m.name.endswith(".gph"))
    with tarfile.open(graph / "traffic.tar") as traffic:
        members = traffic.getmembers()
        assert members[0].name == "index.bin"
        names = sorted(m.name for m in members if m.name.endswith(".gph"))
        assert names == tile_names
        for m in members[1:]:
            tile_id, last_update, count, version, _, _ = HEADER.unpack(traffic.extractfile(m).read(HEADER.size))
            assert version == 3
            assert tile_id == tile_value_from_name(m.name)
            assert m.size == HEADER.size + 8 * count
    with TrafficFile(graph / "traffic.tar") as tf:
        assert tf.edge_count > 0
        assert len(tf.tiles) == len(tile_names)


def _m1_edges(service, points):
    trace = drive(points, ["W", "M1", "M2", "M3", "E"], 90, 0)
    res = service.trace_attributes({
        "shape": [{"lat": p["lat"], "lon": p["lon"]} for p in trace], "costing": "auto",
        "shape_match": "map_snap",
        "filters": {"attributes": ["edge.id", "edge.names"], "action": "include"},
    })
    ids = [e["id"] for e in res["edges"]]
    assert ids and all(e["names"] == ["M1"] for e in res["edges"])
    return ids


def _route(service, points):
    return service.route({"locations": [loc(points, "A"), loc(points, "E_END")], "costing": "auto",
                          "date_time": {"type": 0}})


@pytest.mark.graph
def test_slow_live_speed_on_m1_moves_route(service, points, live_traffic):
    before = _route(service, points)
    assert "M1" in edge_names(service, before)

    m1 = _m1_edges(service, points)
    result = live_traffic.replace_all({e: 10 for e in m1}, now=1767052800)
    assert result == {"written": len(m1), "cleared": 0, "unknown": 0}

    # the running service reads the change without a restart
    after = _route(service, points)
    names = edge_names(service, after)
    assert "M1" not in names and "Royal Road" in names

    located = service.locate({"locations": [loc(points, "M2")], "costing": "auto", "verbose": True})
    live = [e["live_speed"] for e in located[0]["edges"] if e["live_speed"]]
    assert live and all(s["overall_speed"] == 10 for s in live)

    # live speeds apply to "leave now" routes; the gateway always sets date_time
    no_time = service.route({"locations": [loc(points, "A"), loc(points, "E_END")], "costing": "auto"})
    assert "M1" in edge_names(service, no_time)

    assert live_traffic.replace_all({}) == {"written": 0, "cleared": len(m1), "unknown": 0}
    assert "M1" in edge_names(service, _route(service, points))


@pytest.mark.graph
def test_fast_live_speed_keeps_route(service, points, live_traffic):
    live_traffic.replace_all({e: 100 for e in _m1_edges(service, points)})
    assert "M1" in edge_names(service, _route(service, points))


@pytest.mark.graph
def test_unknown_edges_counted(live_traffic):
    bogus = GraphId(2, 1, 5).value
    assert live_traffic.replace_all({bogus: 30})["unknown"] == 1
    assert live_traffic.live_speeds() == {}


@pytest.mark.graph
def test_last_update_written(live_traffic, service, points):
    edge = _m1_edges(service, points)[0]
    live_traffic.replace_all({edge: 40}, now=1767052800)
    tile = live_traffic.tiles[GraphId.from_value(edge).tile_value]
    raw = live_traffic.path.read_bytes()[tile.header_offset:tile.header_offset + HEADER.size]
    assert struct.unpack("<2Q4I", raw)[1] == 1767052800
    assert live_traffic.live_speeds() == {edge: 40.0}

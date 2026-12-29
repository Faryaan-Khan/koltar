#!/usr/bin/env python3
"""Generate the synthetic Mauritius test network (mauritius-test.osm).

No real OpenStreetMap extract is needed to test routing: this small network has
the features the engine must handle on the island.

Main island (around 20.25 S, 57.45 E), coordinates in metres:

            Royal Road / Route Royale (A1, secondary, 60 km/h, 11 km)
     (0,1500) +-------------------------------------------+ (8000,1500)
              |                                           |
        W (0,0) +==== M1 motorway (110 km/h, 8 km) =====+ E (8000,0) -- Victoria Avenue --> roundabout
              |                                                 centre (9500,0), arms N, E, S
        Church Street                                           (1st, 2nd, 3rd exit from the west)
              |
  Q1 ----> A (0,-1500)      Desforges Street: one-way, Q1 to A only
   |         |              Corderie Street: two-way detour Q1 - Q3 - Q4 - A
  Q3 ------ Q4

The roundabout is mapped clockwise, as traffic drives on the left.

Rodrigues (around 19.68 S, 63.42 E): a short road with no link to the main island.

Both islands sit inside one admin_level=2 boundary for Mauritius (ISO3166-1=MU),
which is where the routing graph gets driving on the left.

Run:  python3 make_network.py [output.osm]
The output is deterministic; the committed mauritius-test.osm must match it.
"""
from __future__ import annotations

import math
import sys
from pathlib import Path
from xml.sax.saxutils import quoteattr

# Origins of the local metre grids
MU_ORIGIN = (-20.25, 57.45)
ROD_ORIGIN = (-19.68, 63.42)

M_PER_DEG_LAT = 110_574.0


def to_latlon(origin: tuple[float, float], x: float, y: float) -> tuple[float, float]:
    lat0, lon0 = origin
    m_per_deg_lon = 111_320.0 * math.cos(math.radians(lat0))
    return round(lat0 + y / M_PER_DEG_LAT, 7), round(lon0 + x / m_per_deg_lon, 7)


class Network:
    def __init__(self) -> None:
        self.nodes: dict[str, tuple[int, float, float, dict]] = {}
        self.ways: list[tuple[int, list[str], dict]] = []
        self.relations: list[tuple[int, list[tuple[str, int, str]], dict]] = []
        self._next_node = 1000
        self._next_way = 100
        self._next_rel = 10

    def node(self, key: str, origin, x: float, y: float, tags: dict | None = None) -> str:
        lat, lon = to_latlon(origin, x, y)
        self._next_node += 1
        self.nodes[key] = (self._next_node, lat, lon, tags or {})
        return key

    def way(self, keys: list[str], tags: dict) -> int:
        self._next_way += 1
        self.ways.append((self._next_way, keys, tags))
        return self._next_way

    def relation(self, members: list[tuple[str, int, str]], tags: dict) -> int:
        self._next_rel += 1
        self.relations.append((self._next_rel, members, tags))
        return self._next_rel

    def to_xml(self) -> str:
        out = ["<?xml version='1.0' encoding='UTF-8'?>",
               "<osm version=\"0.6\" generator=\"make_network.py\">"]
        for node_id, lat, lon, tags in sorted(self.nodes.values()):
            attrs = f'id="{node_id}" version="1" lat="{lat:.7f}" lon="{lon:.7f}"'
            if tags:
                out.append(f"  <node {attrs}>")
                out += [f"    <tag k={quoteattr(k)} v={quoteattr(v)}/>" for k, v in tags.items()]
                out.append("  </node>")
            else:
                out.append(f"  <node {attrs}/>")
        for way_id, keys, tags in self.ways:
            out.append(f'  <way id="{way_id}" version="1">')
            out += [f'    <nd ref="{self.nodes[k][0]}"/>' for k in keys]
            out += [f"    <tag k={quoteattr(k)} v={quoteattr(v)}/>" for k, v in tags.items()]
            out.append("  </way>")
        for rel_id, members, tags in self.relations:
            out.append(f'  <relation id="{rel_id}" version="1">')
            out += [f'    <member type="{t}" ref="{r}" role="{role}"/>' for t, r, role in members]
            out += [f"    <tag k={quoteattr(k)} v={quoteattr(v)}/>" for k, v in tags.items()]
            out.append("  </relation>")
        out.append("</osm>")
        return "\n".join(out) + "\n"


def build() -> Network:
    n = Network()
    mu, rod = MU_ORIGIN, ROD_ORIGIN

    # --- main island: start street and the one-way street ---
    n.node("A", mu, 0, -1500)
    n.node("W", mu, 0, 0)
    n.node("Q1", mu, -1500, -1500)
    n.node("Q3", mu, -1500, -2500)
    n.node("Q4", mu, 0, -2500)
    n.way(["A", "W"], {"highway": "residential", "name": "Church Street",
                       "name:fr": "Rue de l'Église", "maxspeed": "40"})
    n.way(["Q1", "A"], {"highway": "residential", "name": "Desforges Street",
                        "name:fr": "Rue Desforges", "oneway": "yes", "maxspeed": "40"})
    n.way(["Q1", "Q3", "Q4", "A"], {"highway": "residential", "name": "Corderie Street",
                                    "name:fr": "Rue de la Corderie", "maxspeed": "40"})

    # --- M1 motorway, W to E, with a middle node used by closure tests ---
    for i, x in enumerate((2000, 4000, 6000)):
        n.node(f"M{i + 1}", mu, x, 0)
    n.node("E", mu, 8000, 0)
    n.way(["W", "M1", "M2"], {"highway": "motorway", "ref": "M1", "oneway": "no",
                              "maxspeed": "110", "lanes": "2"})
    n.way(["M2", "M3", "E"], {"highway": "motorway", "ref": "M1", "oneway": "no",
                              "maxspeed": "110", "lanes": "2"})

    # --- Royal Road, the slower parallel road ---
    royal = ["W"]
    for i, (x, y) in enumerate(((0, 1500), (2000, 1500), (4000, 1500), (6000, 1500), (8000, 1500))):
        royal.append(n.node(f"R{i + 1}", mu, x, y))
    royal.append("E")
    n.way(royal, {"highway": "secondary", "ref": "A1", "name": "Royal Road",
                  "name:fr": "Route Royale", "maxspeed": "60"})

    # --- roundabout, centre (9500, 0), radius 60 m, clockwise from the west entry ---
    cx, cy, r = 9500, 0, 60
    ring = []
    for i, deg in enumerate((180, 135, 90, 45, 0, -45, -90, -135)):
        x = cx + r * math.cos(math.radians(deg))
        y = cy + r * math.sin(math.radians(deg))
        ring.append(n.node(f"O{i}", mu, round(x, 2), round(y, 2)))
    n.way(ring + [ring[0]], {"highway": "primary", "junction": "roundabout",
                             "name": "Place d'Armes Roundabout",
                             "name:fr": "Rond-point de la Place d'Armes"})

    # Arms: west (entry from M1 side), north, east, south
    n.way(["E", "O0"], {"highway": "primary", "name": "Victoria Avenue",
                        "name:fr": "Avenue Victoria", "maxspeed": "60"})
    n.node("N_END", mu, 9500, 1000)
    n.node("E_END", mu, 10500, 0)
    n.node("S_END", mu, 9500, -1000)
    n.way(["O2", "N_END"], {"highway": "primary", "name": "Pope Hennessy Street",
                            "name:fr": "Rue Pope Hennessy", "maxspeed": "60"})
    n.way(["O4", "E_END"], {"highway": "primary", "name": "La Chaussée Street",
                            "name:fr": "Rue La Chaussée", "maxspeed": "60"})
    n.way(["O6", "S_END"], {"highway": "primary", "name": "Edith Cavell Street",
                            "name:fr": "Rue Edith Cavell", "maxspeed": "60"})

    # --- Rodrigues: a short road, no link to the main island ---
    n.node("ROD1", rod, 0, 0)
    n.node("ROD2", rod, 2000, 0)
    n.node("ROD3", rod, 2000, 1000)
    n.way(["ROD1", "ROD2", "ROD3"], {"highway": "primary", "name": "Port Mathurin Road",
                                     "name:fr": "Route de Port-Mathurin", "maxspeed": "60"})

    # --- country boundary around both islands ---
    mu_ring = [n.node(f"BM{i}", mu, x, y) for i, (x, y) in
               enumerate(((-3000, -3000), (12000, -3000), (12000, 3000), (-3000, 3000)))]
    rod_ring = [n.node(f"BR{i}", rod, x, y) for i, (x, y) in
                enumerate(((-1000, -1000), (3000, -1000), (3000, 2000), (-1000, 2000)))]
    boundary_tags = {"boundary": "administrative", "admin_level": "2"}
    w_mu = n.way(mu_ring + [mu_ring[0]], boundary_tags)
    w_rod = n.way(rod_ring + [rod_ring[0]], boundary_tags)
    n.relation([("way", w_mu, "outer"), ("way", w_rod, "outer")], {
        "type": "boundary", "boundary": "administrative", "admin_level": "2",
        "name": "Mauritius", "name:en": "Mauritius", "name:fr": "Maurice",
        "ISO3166-1": "MU", "ISO3166-1:alpha2": "MU",
    })
    return n


# Points the tests use, in (lat, lon), derived from the same grid.
def points() -> dict[str, tuple[float, float]]:
    net = build()
    return {k: (lat, lon) for k, (_id, lat, lon, _t) in net.nodes.items()}


def main() -> int:
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).with_name("mauritius-test.osm")
    out.write_text(build().to_xml(), encoding="utf-8")
    print(out)
    return 0


if __name__ == "__main__":
    sys.exit(main())

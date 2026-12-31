#!/usr/bin/env python3
"""Write Koltar's light and dark MapLibre styles for the Mauritius basemap.

Both styles come from one layer list and two palettes, so they never drift
apart. The layer list, filters and road widths follow the Routing team's draft
(routing/tiles/style-draft/make_styles.py), so the tile schema check holds; the
colours, fonts and label weights are Koltar's (design/system/tokens.md).

Run without arguments to refresh design/style/light.json and dark.json. The
options write copies with other tile, sprite or glyph addresses (for example a
web build) or with French labels.

The active route is not part of these styles. The app draws it as its own
layers, inserted before the layer named in metadata "mu:insert-route-before".

Standard library only.
"""
import argparse
import json
import os

FONT_REGULAR = ["Inter Regular"]
FONT_MEDIUM = ["Inter Medium"]
FONT_SEMIBOLD = ["Inter SemiBold"]
FONT_BOLD = ["Inter Bold"]
FONT_STACKS = (FONT_REGULAR, FONT_MEDIUM, FONT_SEMIBOLD, FONT_BOLD)

ATTRIBUTION = '<a href="https://www.openstreetmap.org/copyright" target="_blank">&copy; OpenStreetMap contributors</a>'

# The one vector source. The app replaces its URL with the pack it has loaded.
SOURCE = "base"

DEFAULTS = {
    "tiles": "pmtiles://asset://map/mauritius.pmtiles",
    "sprite": "asset://map/sprite/mu",
    "glyphs": "/fonts/{fontstack}/{range}.pbf",
}

LANGUAGES = ("en", "fr")

# Koltar tokens used below (design/system/tokens.json):
# koltar-900 #1B1E22, koltar-700 #2C3137, koltar-600 #3A4149, koltar-500 #4B535C,
# koltar-300 #8C959E, koltar-200 #C9D0D7, koltar-100 #E6E9EC, koltar-050 #F4F6F7,
# map-land #EEF1F2 / #14171A, map-water #BFDDE4 / #0F2A33, map-green #D6E9D2 / #17261A,
# map-road-minor #FFFFFF / #23282D, map-road-major #FFFFFF / #30363C.
PALETTES = {
    "light": {
        "sea": "#BFDDE4",
        "earth": "#EEF1F2",
        "water": "#BFDDE4",
        "reef": "#D2E8ED",
        "reef_line": "#A9D1DB",
        "waterway": "#9CCAD6",
        "farmland": "#E5ECE4",
        "forest": "#C9E1C4",
        "park": "#D6E9D2",
        "grass": "#DDECD9",
        "scrub": "#D9E6D5",
        "sand": "#E7EAE6",
        "wetland": "#D0E6E0",
        "residential": "#EAEDEF",
        "commercial": "#E8E9EE",
        "industrial": "#E4E6EB",
        "hospital": "#F0E4E4",
        "school": "#E8EAEF",
        "cemetery": "#DCE7D9",
        "airport": "#E4E7EB",
        "parking": "#E6E9EC",
        "rock": "#E2E5E6",
        "building": "#E0E4E7",
        "building_line": "#CDD3D8",
        # White roads; hierarchy comes from width and a casing that darkens with rank.
        "road": {
            "motorway": "#FFFFFF",
            "trunk": "#FFFFFF",
            "primary": "#FFFFFF",
            "secondary": "#FFFFFF",
            "tertiary": "#FFFFFF",
            "minor": "#FFFFFF",
            "service": "#FFFFFF",
            "track": "#F4F6F7",
            "path": "#8C959E",
        },
        "casing": {
            "motorway": "#A7B0B8",
            "trunk": "#B3BBC2",
            "primary": "#C0C7CD",
            "secondary": "#CDD3D8",
            "tertiary": "#D8DDE1",
            "minor": "#E6E9EC",
            "service": "#E6E9EC",
            "track": "#D3D8DC",
            "path": "#8C959E",
        },
        "rail": "#8C959E",
        "boundary": "#A3AAB2",
        "metro": "#7446C9",
        "ferry": "#0B7476",
        "runway": "#DADFE3",
        "text": "#1B1E22",
        "text_soft": "#4B535C",
        "halo": "#FFFFFF",
        "water_text": "#0B6466",
        "water_halo": "#E6F2F5",
        "shield_m_text": "#FFFFFF",
        "shield_a_text": "#1B1E22",
        "shield_b_text": "#1B1E22",
        "poi": {
            "health": "#C4381F",
            "transport": "#0B7476",
            "fuel": "#4B535C",
            "food": "#B35E12",
            "shop": "#7446C9",
            "leisure": "#2E7A52",
            "civic": "#2E4BC9",
            "other": "#6B747D",
        },
        "poi_stroke": "#FFFFFF",
        "oneway": "oneway-day",
    },
    "dark": {
        "sea": "#0F2A33",
        "earth": "#14171A",
        "water": "#0F2A33",
        "reef": "#15353F",
        "reef_line": "#1E4652",
        "waterway": "#1C4350",
        "farmland": "#171D19",
        "forest": "#152A1A",
        "park": "#17261A",
        "grass": "#18241B",
        "scrub": "#182219",
        "sand": "#1D2022",
        "wetland": "#142624",
        "residential": "#181B1F",
        "commercial": "#1A1C21",
        "industrial": "#1A1C22",
        "hospital": "#22191C",
        "school": "#1B1D22",
        "cemetery": "#17211A",
        "airport": "#1A1D22",
        "parking": "#1C2025",
        "rock": "#1D2023",
        "building": "#20252A",
        "building_line": "#2A3036",
        # Dark grey roads, all darker than the dark route strip (koltar-600 #3A4149).
        "road": {
            "motorway": "#363C43",
            "trunk": "#33393F",
            "primary": "#30363C",
            "secondary": "#2C3237",
            "tertiary": "#292E33",
            "minor": "#23282D",
            "service": "#202428",
            "track": "#1E2226",
            "path": "#4B535C",
        },
        "casing": {
            "motorway": "#0A0C0E",
            "trunk": "#0B0D10",
            "primary": "#0C0E11",
            "secondary": "#0D1013",
            "tertiary": "#0E1114",
            "minor": "#101316",
            "service": "#111417",
            "track": "#111417",
            "path": "#4B535C",
        },
        "rail": "#5F6871",
        "boundary": "#4B535C",
        "metro": "#A98BE0",
        "ferry": "#5BC0C2",
        "runway": "#262B30",
        "text": "#E6E9EC",
        "text_soft": "#C9D0D7",
        "halo": "#14171A",
        "water_text": "#5BC0C2",
        "water_halo": "#0F2A33",
        "shield_m_text": "#FFFFFF",
        "shield_a_text": "#1B1E22",
        "shield_b_text": "#1B1E22",
        "poi": {
            "health": "#FF8A70",
            "transport": "#5BC0C2",
            "fuel": "#C9D0D7",
            "food": "#F0A055",
            "shop": "#A98BE0",
            "leisure": "#5DBB86",
            "civic": "#8EA2F2",
            "other": "#8C959E",
        },
        "poi_stroke": "#14171A",
        "oneway": "oneway-night",
    },
}

# Colours the app needs for the layers it draws itself (route strip, traffic).
# Kept here so the style and the app read one source; values are tokens.
OVERLAY = {
    "light": {"route-strip": "#1B1E22", "route-casing": None, "route-centre": "#F2B728",
              "traffic-slow": "#F07A1A", "traffic-stop": "#D8432A", "alternative": "#8C959E"},
    "dark": {"route-strip": "#3A4149", "route-casing": "#C9D0D7", "route-centre": "#F2B728",
             "traffic-slow": "#F07A1A", "traffic-stop": "#FF7A63", "alternative": "#8C959E"},
}

# Water polygons and waterway lines share the water layer, as in Protomaps.
AREA = ["==", ["geometry-type"], "Polygon"]
LINE = ["==", ["geometry-type"], "LineString"]

ROAD_KINDS = ["motorway", "trunk", "primary", "secondary", "tertiary", "minor", "service", "track"]
MINOR_KINDS = ["unclassified", "residential", "living_street", "road", "busway"]
PATH_KINDS = ["footway", "path", "steps", "cycleway", "pedestrian"]

# Line width in pixels at each zoom, per road class (same as the draft).
ZOOMS = [5, 8, 10, 12, 14, 16, 18]
ROAD_WIDTH = {
    "motorway": [0.8, 1.6, 2.5, 4.0, 7.0, 14.0, 30.0],
    "trunk": [0.7, 1.4, 2.2, 3.5, 6.0, 12.0, 26.0],
    "primary": [0.5, 0.8, 1.8, 3.0, 5.5, 11.0, 24.0],
    "secondary": [0.3, 0.5, 1.2, 2.5, 4.5, 9.0, 20.0],
    "tertiary": [0.3, 0.4, 0.6, 2.0, 4.0, 8.0, 18.0],
    "minor": [0.3, 0.3, 0.4, 0.6, 2.5, 6.0, 14.0],
    "service": [0.3, 0.3, 0.3, 0.4, 1.2, 3.5, 8.0],
    "track": [0.3, 0.3, 0.3, 0.4, 1.0, 2.0, 4.0],
}
CASING_EDGE = [0.3, 0.4, 0.5, 0.8, 1.0, 1.5, 2.0]
LINK_FACTOR = 0.6
ROAD_RANK = {kind: len(ROAD_KINDS) - i for i, kind in enumerate(ROAD_KINDS)}


def road_class():
    """Expression folding OSM highway kinds into the style's road classes."""
    return ["match", ["get", "kind"], MINOR_KINDS, "minor", ["to-string", ["get", "kind"]]]


def by_class(values, fallback):
    expr = ["match", road_class()]
    for kind in ROAD_KINDS:
        expr += [kind, values[kind]]
    expr.append(fallback)
    return expr


def road_width(casing=False):
    stops = []
    for i, z in enumerate(ZOOMS):
        per_kind = {k: round(ROAD_WIDTH[k][i] + (2 * CASING_EDGE[i] if casing else 0), 2) for k in ROAD_KINDS}
        width = by_class(per_kind, ROAD_WIDTH["minor"][i])
        stops += [z, ["*", ["case", ["==", ["get", "link"], True], LINK_FACTOR, 1], width]]
    return ["interpolate", ["exponential", 1.5], ["zoom"]] + stops


def label_name(lang):
    return ["coalesce", ["get", f"name:{lang}"], ["get", "name"]]


def is_kind(*kinds):
    return ["match", ["get", "kind"], list(kinds), True, False]


def landuse_colour(p):
    groups = [
        (["farmland", "orchard", "farmyard", "plant_nursery", "meadow"], p["farmland"]),
        (["forest", "wood", "national_park", "protected_area", "nature_reserve"], p["forest"]),
        (["park", "garden", "golf_course", "playground"], p["park"]),
        (["grass", "grassland", "village_green", "recreation_ground", "pitch", "stadium"], p["grass"]),
        (["scrub", "heath"], p["scrub"]),
        (["beach", "sand"], p["sand"]),
        (["wetland", "mangrove"], p["wetland"]),
        (["residential"], p["residential"]),
        (["commercial", "retail"], p["commercial"]),
        (["industrial", "railway", "quarry", "construction", "military"], p["industrial"]),
        (["hospital"], p["hospital"]),
        (["school", "university", "college"], p["school"]),
        (["cemetery"], p["cemetery"]),
        (["aerodrome", "apron"], p["airport"]),
        (["parking"], p["parking"]),
        (["bare_rock", "scree"], p["rock"]),
    ]
    expr = ["match", ["get", "kind"]]
    for kinds, colour in groups:
        expr += [kinds, colour]
    expr.append(p["residential"])
    return expr


def poi_colour(p):
    c = p["poi"]
    return [
        "match", ["get", "kind"],
        ["hospital", "clinic", "pharmacy", "speed_camera"], c["health"],
        ["station", "halt", "tram_stop", "bus_station", "bus_stop", "ferry_terminal", "aerodrome", "terminal",
         "parking", "charging_station"], c["transport"],
        ["fuel"], c["fuel"],
        ["restaurant", "fast_food", "cafe", "marketplace"], c["food"],
        ["supermarket", "mall", "department_store", "convenience", "car_repair", "hardware"], c["shop"],
        ["park", "stadium", "sports_centre", "nature_reserve", "golf_course", "attraction", "museum", "viewpoint",
         "zoo", "theme_park", "beach", "peak", "waterfall"], c["leisure"],
        ["police", "townhall", "post_office", "fire_station"], c["civic"],
        c["other"],
    ]


def text_paint(colour, halo, width=1.4):
    return {"text-color": colour, "text-halo-color": halo, "text-halo-width": width, "text-halo-blur": 0.5}


def layers_for(src, p, lang):
    """All layers that draw the source, bottom to top, grouped by draw stage."""
    road_filter = ["match", road_class(), ROAD_KINDS, True, False]
    not_bridge_tunnel = ["all", ["!=", ["get", "bridge"], True], ["!=", ["get", "tunnel"], True]]
    stages = {}

    stages["fill"] = [
        {"id": "earth", "type": "fill", "source-layer": "earth", "paint": {"fill-color": p["earth"]}},
        {"id": "landuse", "type": "fill", "source-layer": "landuse",
         "paint": {"fill-color": landuse_colour(p),
                   "fill-opacity": ["interpolate", ["linear"], ["zoom"], 6, 0.6, 10, 1]}},
        {"id": "water", "type": "fill", "source-layer": "water",
         "filter": ["all", AREA, ["!=", ["get", "kind"], "reef"]], "paint": {"fill-color": p["water"]}},
        {"id": "water-reef", "type": "fill", "source-layer": "water",
         "filter": ["all", AREA, ["==", ["get", "kind"], "reef"]],
         "paint": {"fill-color": p["reef"], "fill-outline-color": p["reef_line"]}},
        {"id": "waterways", "type": "line", "source-layer": "water", "minzoom": 10, "filter": LINE,
         "layout": {"line-cap": "round", "line-join": "round"},
         "paint": {"line-color": p["waterway"],
                   "line-width": ["interpolate", ["exponential", 1.4], ["zoom"], 10, 0.6, 14,
                                  ["match", ["get", "kind"], ["river", "canal"], 2.5, 1], 18,
                                  ["match", ["get", "kind"], ["river", "canal"], 8, 3]]}},
        {"id": "runways", "type": "line", "source-layer": "transit", "minzoom": 9,
         "filter": is_kind("runway", "taxiway"),
         "paint": {"line-color": p["runway"],
                   "line-width": ["interpolate", ["exponential", 1.6], ["zoom"], 9,
                                  ["match", ["get", "kind"], "runway", 1, 0.3], 14,
                                  ["match", ["get", "kind"], "runway", 14, 3], 18,
                                  ["match", ["get", "kind"], "runway", 80, 16]]}},
        {"id": "buildings", "type": "fill", "source-layer": "buildings", "minzoom": 14,
         "paint": {"fill-color": p["building"], "fill-outline-color": p["building_line"],
                   "fill-opacity": ["interpolate", ["linear"], ["zoom"], 14, 0.5, 16, 1]}},
    ]

    stages["boundaries"] = [
        {"id": "boundaries", "type": "line", "source-layer": "boundaries", "minzoom": 8,
         "filter": ["all", ["!=", ["get", "maritime"], True],
                    ["match", ["get", "kind"], ["region", "county"], True, False]],
         "layout": {"line-join": "round"},
         "paint": {"line-color": p["boundary"], "line-dasharray": [3, 2],
                   "line-width": ["interpolate", ["linear"], ["zoom"], 8, 0.6, 14, 1.4]}},
    ]

    stages["tunnels"] = [
        {"id": "roads-tunnel-casing", "type": "line", "source-layer": "roads",
         "filter": ["all", road_filter, ["==", ["get", "tunnel"], True]],
         "layout": {"line-join": "round", "line-sort-key": by_class(ROAD_RANK, 0)},
         "paint": {"line-color": by_class(p["casing"], p["casing"]["minor"]), "line-width": road_width(True),
                   "line-dasharray": [1, 0.6], "line-opacity": 0.6}},
        {"id": "roads-tunnel", "type": "line", "source-layer": "roads",
         "filter": ["all", road_filter, ["==", ["get", "tunnel"], True]],
         "layout": {"line-join": "round", "line-sort-key": by_class(ROAD_RANK, 0)},
         "paint": {"line-color": by_class(p["road"], p["road"]["minor"]), "line-width": road_width(),
                   "line-opacity": 0.5}},
    ]

    stages["roads"] = [
        {"id": "paths", "type": "line", "source-layer": "roads", "minzoom": 14,
         "filter": ["match", ["get", "kind"], PATH_KINDS, True, False],
         "paint": {"line-color": p["road"]["path"],
                   "line-width": ["interpolate", ["linear"], ["zoom"], 14, 0.8, 18, 2.5],
                   "line-dasharray": [2, 1.5]}},
        {"id": "roads-casing", "type": "line", "source-layer": "roads", "minzoom": 7,
         "filter": ["all", road_filter, not_bridge_tunnel],
         "layout": {"line-cap": "round", "line-join": "round", "line-sort-key": by_class(ROAD_RANK, 0)},
         "paint": {"line-color": by_class(p["casing"], p["casing"]["minor"]), "line-width": road_width(True)}},
        {"id": "roads", "type": "line", "source-layer": "roads",
         "filter": ["all", road_filter, not_bridge_tunnel],
         "layout": {"line-cap": "round", "line-join": "round", "line-sort-key": by_class(ROAD_RANK, 0)},
         "paint": {"line-color": by_class(p["road"], p["road"]["minor"]), "line-width": road_width()}},
        {"id": "rail", "type": "line", "source-layer": "transit", "minzoom": 9,
         "filter": is_kind("rail", "narrow_gauge", "tram", "subway", "monorail"),
         "paint": {"line-color": p["rail"],
                   "line-width": ["interpolate", ["linear"], ["zoom"], 9, 0.8, 14, 1.6, 18, 3]}},
        {"id": "metro", "type": "line", "source-layer": "transit", "minzoom": 9,
         "filter": is_kind("light_rail"),
         "layout": {"line-cap": "round", "line-join": "round"},
         "paint": {"line-color": p["metro"],
                   "line-width": ["interpolate", ["linear"], ["zoom"], 9, 1.2, 14, 3, 18, 6]}},
        {"id": "ferry", "type": "line", "source-layer": "transit", "minzoom": 7,
         "filter": is_kind("ferry"),
         "paint": {"line-color": p["ferry"], "line-dasharray": [3, 2],
                   "line-width": ["interpolate", ["linear"], ["zoom"], 7, 0.8, 14, 1.6]}},
    ]

    stages["bridges"] = [
        {"id": "roads-bridge-casing", "type": "line", "source-layer": "roads", "minzoom": 11,
         "filter": ["all", road_filter, ["==", ["get", "bridge"], True]],
         "layout": {"line-join": "round", "line-sort-key": by_class(ROAD_RANK, 0)},
         "paint": {"line-color": by_class(p["casing"], p["casing"]["minor"]), "line-width": road_width(True)}},
        {"id": "roads-bridge", "type": "line", "source-layer": "roads", "minzoom": 11,
         "filter": ["all", road_filter, ["==", ["get", "bridge"], True]],
         "layout": {"line-join": "round", "line-sort-key": by_class(ROAD_RANK, 0)},
         "paint": {"line-color": by_class(p["road"], p["road"]["minor"]), "line-width": road_width()}},
        {"id": "oneway-arrows", "type": "symbol", "source-layer": "roads", "minzoom": 15,
         "filter": ["match", ["get", "oneway"], [1, -1], True, False],
         "layout": {"symbol-placement": "line", "symbol-spacing": 120, "icon-image": p["oneway"],
                    "icon-rotate": ["match", ["get", "oneway"], -1, 180, 0],
                    "icon-rotation-alignment": "map", "icon-allow-overlap": True, "icon-size": 0.9},
         "paint": {"icon-opacity": 0.8}},
    ]

    stages["labels"] = [
        {"id": "label-waterways", "type": "symbol", "source-layer": "water", "minzoom": 13,
         "filter": ["all", LINE, ["has", "name"]],
         "layout": {"symbol-placement": "line", "text-field": label_name(lang), "text-font": FONT_MEDIUM,
                    "text-size": 11, "text-letter-spacing": 0.08},
         "paint": text_paint(p["water_text"], p["water_halo"], 1.2)},
        {"id": "label-water", "type": "symbol", "source-layer": "water", "minzoom": 11,
         "filter": ["all", AREA, ["has", "name"], ["!=", ["get", "kind"], "reef"]],
         "layout": {"text-field": label_name(lang), "text-font": FONT_MEDIUM, "text-size": 12,
                    "text-letter-spacing": 0.08, "text-max-width": 8},
         "paint": text_paint(p["water_text"], p["water_halo"], 1.2)},
        {"id": "label-roads", "type": "symbol", "source-layer": "roads", "minzoom": 13,
         "filter": ["has", "name"],
         "layout": {"symbol-placement": "line", "text-field": label_name(lang), "text-font": FONT_MEDIUM,
                    "text-size": ["interpolate", ["linear"], ["zoom"], 13, 10, 18, 14],
                    "symbol-sort-key": ["-", 0, by_class(ROAD_RANK, 0)]},
         "paint": text_paint(p["text"], p["halo"])},
        {"id": "road-shields", "type": "symbol", "source-layer": "roads", "minzoom": 8,
         "filter": ["all", ["has", "ref"],
                    ["match", ["get", "kind"], ["motorway", "trunk", "primary", "secondary", "tertiary"], True, False],
                    ["!=", ["get", "link"], True]],
         "layout": {"symbol-placement": "line", "symbol-spacing": ["interpolate", ["linear"], ["zoom"], 8, 250, 14, 450],
                    "text-field": ["get", "ref"], "text-font": FONT_BOLD, "text-size": 10,
                    "text-rotation-alignment": "viewport", "icon-rotation-alignment": "viewport",
                    "icon-image": ["match", ["slice", ["get", "ref"], 0, 1],
                                   "M", "shield-m", "A", "shield-a", "shield-b"],
                    "icon-text-fit": "both", "icon-text-fit-padding": [1, 2, 1, 2],
                    "symbol-sort-key": ["-", 0, by_class(ROAD_RANK, 0)]},
         "paint": {"text-color": ["match", ["slice", ["get", "ref"], 0, 1],
                                  "M", p["shield_m_text"], "A", p["shield_a_text"], p["shield_b_text"]]}},
        {"id": "label-metro", "type": "symbol", "source-layer": "transit", "minzoom": 12,
         "filter": ["all", is_kind("light_rail"), ["has", "name"]],
         "layout": {"symbol-placement": "line", "text-field": label_name(lang), "text-font": FONT_SEMIBOLD,
                    "text-size": 11, "symbol-spacing": 500},
         "paint": text_paint(p["metro"], p["halo"], 1.2)},
        {"id": "pois", "type": "circle", "source-layer": "pois", "minzoom": 12,
         "paint": {"circle-color": poi_colour(p),
                   "circle-radius": ["interpolate", ["linear"], ["zoom"], 12, 3, 16, 5.5],
                   "circle-stroke-color": p["poi_stroke"], "circle-stroke-width": 1.2}},
        {"id": "label-pois", "type": "symbol", "source-layer": "pois", "minzoom": 14,
         "filter": ["has", "name"],
         "layout": {"text-field": label_name(lang), "text-font": FONT_REGULAR, "text-size": 11,
                    "text-anchor": "top", "text-offset": [0, 0.7], "text-max-width": 9, "text-optional": True,
                    "symbol-sort-key": ["match", ["get", "kind"],
                                        ["hospital", "station", "aerodrome", "ferry_terminal"], 1,
                                        ["fuel", "police", "mall", "bus_station"], 2, 5]},
         "paint": text_paint(p["text_soft"], p["halo"], 1.2)},
        {"id": "label-islands", "type": "symbol", "source-layer": "places", "minzoom": 8,
         "filter": ["all", is_kind("island", "islet")],
         "layout": {"text-field": label_name(lang), "text-font": FONT_MEDIUM,
                    "text-size": ["interpolate", ["linear"], ["zoom"], 8,
                                  ["match", ["get", "kind"], "island", 13, 10], 14,
                                  ["match", ["get", "kind"], "island", 18, 13]],
                    "text-letter-spacing": 0.1, "text-max-width": 8},
         "paint": text_paint(p["water_text"], p["water_halo"], 1.2)},
        {"id": "label-places", "type": "symbol", "source-layer": "places",
         "filter": ["!", is_kind("island", "islet")],
         "layout": {"text-field": label_name(lang),
                    "text-font": ["match", ["get", "kind"], ["city", "town"], ["literal", FONT_SEMIBOLD],
                                  ["literal", FONT_MEDIUM]],
                    "text-size": ["interpolate", ["linear"], ["zoom"],
                                  6, ["match", ["get", "kind"], "city", 13, "town", 11, 10],
                                  12, ["match", ["get", "kind"], "city", 18, "town", 15, "village", 13, 11],
                                  16, ["match", ["get", "kind"], "city", 22, "town", 18, "village", 15, 13]],
                    "text-max-width": 8,
                    "symbol-sort-key": ["match", ["get", "kind"], "city", 1, "town", 2, "village", 3,
                                        ["suburb", "quarter"], 4, 5]},
         "paint": {"text-color": ["match", ["get", "kind"], ["city", "town", "village"], p["text"], p["text_soft"]],
                   "text-halo-color": p["halo"], "text-halo-width": 1.6, "text-halo-blur": 0.5}},
    ]

    for layers in stages.values():
        for layer in layers:
            layer["source"] = src
    return stages


def build_style(theme, lang, urls):
    p = PALETTES[theme]
    layers = [{"id": "background", "type": "background", "paint": {"background-color": p["sea"]}}]
    for stage in layers_for(SOURCE, p, lang).values():
        layers.extend(stage)

    label_layers = [
        layer["id"] for layer in layers
        if layer["type"] == "symbol" and isinstance(layer["layout"].get("text-field"), list)
        and layer["layout"]["text-field"][0] == "coalesce"
    ]
    return {
        "version": 8,
        "name": f"Koltar {theme}",
        "metadata": {
            "mu:theme": theme,
            "mu:label-language": lang,
            "mu:label-layers": label_layers,
            "mu:text-field": {code: label_name(code) for code in LANGUAGES},
            "mu:insert-route-before": label_layers[0],
            "mu:overlay-colours": OVERLAY[theme],
        },
        "center": [57.55, -20.25],
        "zoom": 9.5,
        "sprite": urls["sprite"],
        "glyphs": urls["glyphs"],
        "sources": {
            SOURCE: {"type": "vector", "url": urls["tiles"], "attribution": ATTRIBUTION},
        },
        "layers": layers,
    }


def main():
    here = os.path.dirname(os.path.abspath(__file__))
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--out", default=here, help="folder for light.json and dark.json")
    parser.add_argument("--lang", choices=LANGUAGES, default="en", help="label language (default en)")
    parser.add_argument("--tiles", default=DEFAULTS["tiles"],
                        help="URL of the pack for the base source (default %(default)s)")
    parser.add_argument("--sprite", default=DEFAULTS["sprite"], help="sprite URL without extension")
    parser.add_argument("--glyphs", default=DEFAULTS["glyphs"], help="glyph URL template")
    args = parser.parse_args()

    urls = {"tiles": args.tiles, "sprite": args.sprite, "glyphs": args.glyphs}
    os.makedirs(args.out, exist_ok=True)
    for theme in PALETTES:
        style = build_style(theme, args.lang, urls)
        path = os.path.join(args.out, f"{theme}.json")
        with open(path, "w", encoding="utf-8") as f:
            json.dump(style, f, indent=2, ensure_ascii=False)
            f.write("\n")
        print(f"wrote {path} ({len(style['layers'])} layers)")


if __name__ == "__main__":
    main()

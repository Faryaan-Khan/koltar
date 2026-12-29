#!/usr/bin/env python3
"""Write the draft day and night MapLibre styles for the Mauritius basemap.

Both styles come from the same layer list with two colour palettes, so they
never drift apart. Run without arguments to refresh tiles/style-draft/day.json
and tiles/style-draft/night.json; use the options to write copies with other
tile, sprite or font addresses (for example a web build) or with French labels.

The styles draw one vector source named `base`, the name the app expects.
The app points it at the pack it has loaded.

Standard library only.
"""
import argparse
import json
import os

# Label fonts: the stacks tiles/fonts/build_glyphs.sh builds from Inter.
with open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "fonts", "fontstacks.json"),
          encoding="utf-8") as _f:
    FONT_STACKS = json.load(_f)["stacks"]
FONT_REGULAR = [FONT_STACKS["regular"]]
FONT_BOLD = [FONT_STACKS["bold"]]
FONT_MEDIUM = [FONT_STACKS["medium"]]
FONT_SEMIBOLD = [FONT_STACKS["semibold"]]

ATTRIBUTION = '<a href="https://www.openstreetmap.org/copyright" target="_blank">&copy; OpenStreetMap contributors</a>'

# The one vector source. The app replaces its URL with the pack it has loaded.
SOURCE = "base"

DEFAULTS = {
    "tiles": "pmtiles://asset://map/mauritius.pmtiles",
    "sprite": "asset://map/sprite/mu",
    # {gateway} is filled in by the app with the routing gateway's address (or an asset:// folder
    # holding the offline glyph pack); the gateway serves /fonts/{fontstack}/{range}.pbf.
    "glyphs": "{gateway}/fonts/{fontstack}/{range}.pbf",
}

LANGUAGES = ("en", "fr")

PALETTES = {
    "day": {
        "sea": "#9fcfe3",
        "earth": "#eef0ea",
        "water": "#9fcfe3",
        "reef": "#bfe2ec",
        "reef_line": "#8ec5d9",
        "waterway": "#86bfd8",
        "farmland": "#e3ead2",
        "forest": "#c5dab7",
        "park": "#d2e6c4",
        "grass": "#dbeacd",
        "scrub": "#d6e2c4",
        "sand": "#f1e7c8",
        "wetland": "#cfe2d6",
        "residential": "#e6e7e2",
        "commercial": "#ebe4e1",
        "industrial": "#e2e0e8",
        "hospital": "#f2dfdf",
        "school": "#eee8d8",
        "cemetery": "#d8e2d3",
        "airport": "#e2e4ea",
        "parking": "#e3e3e1",
        "rock": "#e0ddd6",
        "building": "#dcddd7",
        "building_line": "#c9cac4",
        "road": {
            "motorway": "#2f6f9f",
            "trunk": "#4a8bbd",
            "primary": "#f0c24b",
            "secondary": "#ffffff",
            "tertiary": "#ffffff",
            "minor": "#ffffff",
            "service": "#ffffff",
            "track": "#e8e0cb",
            "path": "#a8977a",
        },
        "casing": {
            "motorway": "#1c4a6c",
            "trunk": "#2d6992",
            "primary": "#c3962a",
            "secondary": "#b6bcc2",
            "tertiary": "#c2c7cb",
            "minor": "#cdd1d4",
            "service": "#d4d7da",
            "track": "#cbc2ab",
            "path": "#a8977a",
        },
        "rail": "#8c8d96",
        "boundary": "#a7a2b5",
        "metro": "#7a4fa3",
        "ferry": "#3d7da7",
        "runway": "#cdd2d9",
        "text": "#262c31",
        "text_soft": "#4d555c",
        "halo": "#ffffff",
        "water_text": "#2e6c8b",
        "shield_m_text": "#ffffff",
        "shield_a_text": "#2b220a",
        "shield_b_text": "#262c31",
        "poi": {
            "health": "#c4473f",
            "transport": "#3d7da7",
            "fuel": "#55657a",
            "food": "#c9812a",
            "shop": "#8456ad",
            "leisure": "#2f8a62",
            "civic": "#3a4f87",
            "other": "#757d84",
        },
        "poi_stroke": "#ffffff",
        "oneway": "oneway-day",
    },
    "night": {
        "sea": "#0f1d29",
        "earth": "#1a2229",
        "water": "#0f1d29",
        "reef": "#163242",
        "reef_line": "#1f4558",
        "waterway": "#1d3a4d",
        "farmland": "#1d2620",
        "forest": "#1b2b21",
        "park": "#1d2d22",
        "grass": "#1e2a22",
        "scrub": "#1e2822",
        "sand": "#2a2a24",
        "wetland": "#1a2a2a",
        "residential": "#1e252c",
        "commercial": "#22252c",
        "industrial": "#22232d",
        "hospital": "#2b2226",
        "school": "#26262a",
        "cemetery": "#1e2823",
        "airport": "#20252d",
        "parking": "#21272d",
        "rock": "#24262a",
        "building": "#262e36",
        "building_line": "#2f3842",
        "road": {
            "motorway": "#4b92c7",
            "trunk": "#3d7cad",
            "primary": "#c69c3a",
            "secondary": "#56626e",
            "tertiary": "#4c5761",
            "minor": "#3c4650",
            "service": "#343d46",
            "track": "#3a3a33",
            "path": "#5a5446",
        },
        "casing": {
            "motorway": "#163955",
            "trunk": "#143049",
            "primary": "#5e4a1c",
            "secondary": "#2a323a",
            "tertiary": "#262d34",
            "minor": "#222930",
            "service": "#20262c",
            "track": "#23231f",
            "path": "#5a5446",
        },
        "rail": "#5d6370",
        "boundary": "#4f5566",
        "metro": "#9c78c4",
        "ferry": "#3f7fa9",
        "runway": "#2c333c",
        "text": "#d9e0e6",
        "text_soft": "#a3adb6",
        "halo": "#10161b",
        "water_text": "#7fb3cf",
        "shield_m_text": "#ffffff",
        "shield_a_text": "#2b220a",
        "shield_b_text": "#262c31",
        "poi": {
            "health": "#d0625b",
            "transport": "#5a9ac4",
            "fuel": "#8193a8",
            "food": "#d29546",
            "shop": "#a080c4",
            "leisure": "#4ba37b",
            "civic": "#6b80bd",
            "other": "#8f979e",
        },
        "poi_stroke": "#10161b",
        "oneway": "oneway-night",
    },
}

# Water polygons and waterway lines share the water layer, as in Protomaps.
AREA = ["==", ["geometry-type"], "Polygon"]
LINE = ["==", ["geometry-type"], "LineString"]

ROAD_KINDS = ["motorway", "trunk", "primary", "secondary", "tertiary", "minor", "service", "track"]
MINOR_KINDS = ["unclassified", "residential", "living_street", "road", "busway"]
PATH_KINDS = ["footway", "path", "steps", "cycleway", "pedestrian"]

# Line width in pixels at each zoom, per road class.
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


def halo(p, width=1.4):
    return {"text-color": p["text"], "text-halo-color": p["halo"], "text-halo-width": width, "text-halo-blur": 0.5}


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
                    "text-size": 11, "text-letter-spacing": 0.05},
         "paint": {"text-color": p["water_text"], "text-halo-color": p["halo"], "text-halo-width": 1}},
        {"id": "label-water", "type": "symbol", "source-layer": "water", "minzoom": 11,
         "filter": ["all", AREA, ["has", "name"], ["!=", ["get", "kind"], "reef"]],
         "layout": {"text-field": label_name(lang), "text-font": FONT_MEDIUM, "text-size": 12,
                    "text-max-width": 8},
         "paint": {"text-color": p["water_text"], "text-halo-color": p["halo"], "text-halo-width": 1}},
        {"id": "label-roads", "type": "symbol", "source-layer": "roads", "minzoom": 13,
         "filter": ["has", "name"],
         "layout": {"symbol-placement": "line", "text-field": label_name(lang), "text-font": FONT_REGULAR,
                    "text-size": ["interpolate", ["linear"], ["zoom"], 13, 10, 18, 14],
                    "symbol-sort-key": ["-", 0, by_class(ROAD_RANK, 0)]},
         "paint": halo(p)},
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
         "layout": {"symbol-placement": "line", "text-field": label_name(lang), "text-font": FONT_BOLD,
                    "text-size": 11, "symbol-spacing": 500},
         "paint": {"text-color": p["metro"], "text-halo-color": p["halo"], "text-halo-width": 1.2}},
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
         "paint": {"text-color": p["text_soft"], "text-halo-color": p["halo"], "text-halo-width": 1.2}},
        {"id": "label-islands", "type": "symbol", "source-layer": "places", "minzoom": 8,
         "filter": ["all", is_kind("island", "islet")],
         "layout": {"text-field": label_name(lang), "text-font": FONT_MEDIUM,
                    "text-size": ["interpolate", ["linear"], ["zoom"], 8,
                                  ["match", ["get", "kind"], "island", 13, 10], 14,
                                  ["match", ["get", "kind"], "island", 18, 13]],
                    "text-letter-spacing": 0.1, "text-max-width": 8},
         "paint": {"text-color": p["water_text"], "text-halo-color": p["halo"], "text-halo-width": 1.2}},
        {"id": "label-places", "type": "symbol", "source-layer": "places",
         "filter": ["!", is_kind("island", "islet")],
         "layout": {"text-field": label_name(lang),
                    "text-font": ["match", ["get", "kind"], ["city", "town"], ["literal", FONT_BOLD],
                                  ["literal", FONT_REGULAR]],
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
        "name": f"Mauritius basemap ({theme})",
        "metadata": {
            "mu:theme": theme,
            "mu:label-language": lang,
            "mu:label-layers": label_layers,
            "mu:text-field": {code: label_name(code) for code in LANGUAGES},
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
    parser.add_argument("--out", default=here, help="folder for day.json and night.json")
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

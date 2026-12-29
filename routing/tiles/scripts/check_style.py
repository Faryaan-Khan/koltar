#!/usr/bin/env python3
"""Check that the draft map styles match the tile schema and the sprite.

- the schema has exactly the Protomaps basemap v4 layers
- every source-layer a style draws is a layer in tiles/schema/basemap.yml
- every attribute a style reads with get/has is produced for that layer
- every icon a style names is in the sprite
- day.json and night.json are what make_styles.py writes (no hand edits)
- both styles draw one vector source named `base`
- both styles credit OpenStreetMap contributors and label with name:en / name:fr

Needs PyYAML:  python3 -m pip install pyyaml
"""
import json
import os
import subprocess
import sys
import tempfile

import yaml

TILES = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
SCHEMA = os.path.join(TILES, "schema", "basemap.yml")
STYLE_DIR = os.path.join(TILES, "style-draft")
THEMES = ("day", "night")
PROTOMAPS_LAYERS = {"earth", "water", "landuse", "roads", "buildings", "places", "pois", "boundaries", "transit"}


def schema_attributes():
    with open(SCHEMA, encoding="utf-8") as f:
        schema = yaml.safe_load(f)
    out = {}
    for layer in schema["layers"]:
        keys = out.setdefault(layer["id"], set())
        for feature in layer["features"]:
            for attr in feature.get("attributes", []):
                keys.add(attr["key"])
    return out


def walk(expr, found):
    """Collect attribute names read by ["get", k] / ["has", k] anywhere in an expression."""
    if isinstance(expr, list):
        if len(expr) >= 2 and expr[0] in ("get", "has", "!has") and isinstance(expr[1], str) and len(expr) == 2:
            found.add(expr[1])
        for item in expr:
            walk(item, found)
    elif isinstance(expr, dict):
        for item in expr.values():
            walk(item, found)


def icon_names(expr, found):
    if isinstance(expr, str):
        found.add(expr)
    elif isinstance(expr, list) and expr and expr[0] == "match":
        # ["match", input, label, output, ..., fallback]: outputs are the odd positions after input
        for i, item in enumerate(expr[2:]):
            if i % 2 == 1 or i == len(expr) - 3:
                icon_names(item, found)


def main():
    problems = []
    attrs = schema_attributes()
    if set(attrs) != PROTOMAPS_LAYERS:
        extra, missing = sorted(set(attrs) - PROTOMAPS_LAYERS), sorted(PROTOMAPS_LAYERS - set(attrs))
        problems.append(f"schema layers differ from the Protomaps v4 set (extra {extra}, missing {missing})")

    with open(os.path.join(STYLE_DIR, "sprite", "mu.json"), encoding="utf-8") as f:
        sprite = set(json.load(f))

    with tempfile.TemporaryDirectory() as tmp:
        subprocess.run([sys.executable, os.path.join(STYLE_DIR, "make_styles.py"), "--out", tmp],
                       check=True, stdout=subprocess.DEVNULL)
        for theme in THEMES:
            path = os.path.join(STYLE_DIR, f"{theme}.json")
            with open(path, encoding="utf-8") as f:
                committed = f.read()
            with open(os.path.join(tmp, f"{theme}.json"), encoding="utf-8") as f:
                fresh = f.read()
            if committed != fresh:
                problems.append(f"{theme}.json differs from make_styles.py output; run tiles/style-draft/make_styles.py")
            style = json.loads(committed)

            if list(style["sources"]) != ["base"]:
                problems.append(f"{theme}: sources are {sorted(style['sources'])}, expected only 'base'")
            for name, src in style["sources"].items():
                if "OpenStreetMap contributors" not in src.get("attribution", ""):
                    problems.append(f"{theme}: source '{name}' has no OpenStreetMap attribution")

            fields = style.get("metadata", {}).get("mu:text-field", {})
            for lang in ("en", "fr"):
                if f"name:{lang}" not in json.dumps(fields.get(lang)):
                    problems.append(f"{theme}: metadata mu:text-field has no {lang} entry using name:{lang}")
            layer_ids = {layer["id"] for layer in style["layers"]}
            for lid in style.get("metadata", {}).get("mu:label-layers", []):
                if lid not in layer_ids:
                    problems.append(f"{theme}: mu:label-layers names unknown layer '{lid}'")

            for layer in style["layers"]:
                source_layer = layer.get("source-layer")
                if layer["type"] == "background":
                    continue
                if source_layer not in attrs:
                    problems.append(f"{theme}: layer '{layer['id']}' reads unknown source-layer '{source_layer}'")
                    continue
                used = set()
                walk(layer.get("filter"), used)
                walk(layer.get("layout"), used)
                walk(layer.get("paint"), used)
                for key in sorted(used - attrs[source_layer]):
                    problems.append(f"{theme}: layer '{layer['id']}' reads '{key}', not in schema layer '{source_layer}'")
                icon = layer.get("layout", {}).get("icon-image")
                if icon is not None:
                    names = set()
                    icon_names(icon, names)
                    for missing in sorted(names - sprite):
                        problems.append(f"{theme}: layer '{layer['id']}' uses icon '{missing}' missing from the sprite")

    for p in problems:
        print(f"FAIL {p}", file=sys.stderr)
    if not problems:
        print(f"OK styles {', '.join(THEMES)} match the schema ({len(attrs)} layers) and the sprite")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())

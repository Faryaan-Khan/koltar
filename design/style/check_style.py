#!/usr/bin/env python3
"""Check Koltar's light and dark map styles.

Same checks as routing/tiles/scripts/check_style.py, pointed at design/style/,
plus the checks the design system asks for:

- every source-layer a style draws is a layer in the tile schema
- every attribute a style reads with get/has is produced for that layer
- every icon a style names is in the sprite
- light.json and dark.json are what make_styles.py writes (no hand edits)
- both styles draw one vector source named `base`, with the placeholder URL
- the sprite and glyph addresses are the agreed ones, and fonts are the four Inter stacks
- both styles credit OpenStreetMap contributors and label with name:en / name:fr
- every label colour has at least 4.5:1 contrast against its halo
- shield text has at least 4.5:1 contrast against the shield it sits on
- the layer list matches the Routing draft (same ids, same order)
- basic style-spec shape: version 8, unique ids, known layer types

Needs PyYAML. Pillow is optional (shield contrast is skipped without it).
Usage: python3 design/style/check_style.py [--schema PATH] [--draft PATH]
"""
import argparse
import json
import os
import subprocess
import sys
import tempfile

import yaml

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, "..", ".."))
DEFAULT_SCHEMA = os.path.join(ROOT, "routing", "tiles", "schema", "basemap.yml")
DEFAULT_DRAFT = os.path.join(ROOT, "routing", "tiles", "style-draft", "day.json")
THEMES = ("light", "dark")
PROTOMAPS_LAYERS = {"earth", "water", "landuse", "roads", "buildings", "places", "pois", "boundaries", "transit"}
EXPECTED = {
    "tiles": "pmtiles://asset://map/mauritius.pmtiles",
    "sprite": "asset://map/sprite/mu",
    "glyphs": "/fonts/{fontstack}/{range}.pbf",
}
FONTS = {"Inter Regular", "Inter Medium", "Inter SemiBold", "Inter Bold"}
LAYER_TYPES = {"background", "fill", "line", "symbol", "circle", "fill-extrusion", "raster", "hillshade", "heatmap"}
TEXT_MIN = 4.5


def schema_attributes(path):
    with open(path, encoding="utf-8") as f:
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
        for i, item in enumerate(expr[2:]):
            if i % 2 == 1 or i == len(expr) - 3:
                icon_names(item, found)


def match_outputs(expr):
    """Literal outputs of a value or a match expression (labels are skipped)."""
    if isinstance(expr, str):
        return [expr]
    if isinstance(expr, list) and expr and expr[0] == "match":
        rest = expr[2:]
        outs = [rest[i] for i in range(1, len(rest) - 1, 2)] + [rest[-1]]
        found = []
        for o in outs:
            found += match_outputs(o)
        return found
    return []


def fonts_in(expr, found):
    if isinstance(expr, list):
        if expr and expr[0] == "literal" and len(expr) == 2 and isinstance(expr[1], list):
            found.update(expr[1])
            return
        if expr and all(isinstance(x, str) for x in expr) and expr[0] not in ("match", "get", "literal"):
            found.update(expr)
            return
        if expr and expr[0] == "match":
            rest = expr[2:]
            for item in [rest[i] for i in range(1, len(rest) - 1, 2)] + [rest[-1]]:
                fonts_in(item, found)
            return
        for item in expr:
            fonts_in(item, found)


def luminance(hex_colour):
    h = hex_colour.lstrip("#")
    rgb = [int(h[i:i + 2], 16) / 255 for i in (0, 2, 4)]
    lin = [c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4 for c in rgb]
    return 0.2126 * lin[0] + 0.7152 * lin[1] + 0.0722 * lin[2]


def contrast(a, b):
    la, lb = sorted((luminance(a), luminance(b)), reverse=True)
    return (la + 0.05) / (lb + 0.05)


def shield_fills(sprite_dir):
    try:
        from PIL import Image
    except ImportError:
        return None
    with open(os.path.join(sprite_dir, "mu@2x.json"), encoding="utf-8") as f:
        index = json.load(f)
    img = Image.open(os.path.join(sprite_dir, "mu@2x.png")).convert("RGB")
    out = {}
    for name in ("shield-m", "shield-a", "shield-b"):
        e = index[name]
        r, g, b = img.getpixel((e["x"] + e["width"] // 2, e["y"] + e["height"] // 2))
        out[name] = f"#{r:02X}{g:02X}{b:02X}"
    return out


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--schema", default=DEFAULT_SCHEMA)
    parser.add_argument("--draft", default=DEFAULT_DRAFT, help="Routing draft style to compare layer ids with")
    args = parser.parse_args()

    problems, notes = [], []
    attrs = schema_attributes(args.schema)
    if set(attrs) != PROTOMAPS_LAYERS:
        extra, missing = sorted(set(attrs) - PROTOMAPS_LAYERS), sorted(PROTOMAPS_LAYERS - set(attrs))
        problems.append(f"schema layers differ from the Protomaps v4 set (extra {extra}, missing {missing})")

    sprite_dir = os.path.join(HERE, "..", "..", "routing", "tiles", "style-draft", "sprite")
    with open(os.path.join(sprite_dir, "mu.json"), encoding="utf-8") as f:
        sprite = set(json.load(f))
    fills = shield_fills(sprite_dir)

    draft_ids = None
    if os.path.exists(args.draft):
        with open(args.draft, encoding="utf-8") as f:
            draft_ids = [layer["id"] for layer in json.load(f)["layers"]]

    with tempfile.TemporaryDirectory() as tmp:
        subprocess.run([sys.executable, os.path.join(HERE, "make_styles.py"), "--out", tmp],
                       check=True, stdout=subprocess.DEVNULL)
        for theme in THEMES:
            path = os.path.join(HERE, f"{theme}.json")
            with open(path, encoding="utf-8") as f:
                committed = f.read()
            with open(os.path.join(tmp, f"{theme}.json"), encoding="utf-8") as f:
                fresh = f.read()
            if committed != fresh:
                problems.append(f"{theme}.json differs from make_styles.py output; run design/style/make_styles.py")
            style = json.loads(committed)

            if style.get("version") != 8:
                problems.append(f"{theme}: version is not 8")
            if list(style["sources"]) != ["base"]:
                problems.append(f"{theme}: sources are {sorted(style['sources'])}, expected only 'base'")
            base = style["sources"].get("base", {})
            if base.get("type") != "vector" or base.get("url") != EXPECTED["tiles"]:
                problems.append(f"{theme}: base source must be vector with url {EXPECTED['tiles']}")
            if "OpenStreetMap contributors" not in base.get("attribution", ""):
                problems.append(f"{theme}: source 'base' has no OpenStreetMap attribution")
            for key in ("sprite", "glyphs"):
                if style.get(key) != EXPECTED[key]:
                    problems.append(f"{theme}: {key} is {style.get(key)!r}, expected {EXPECTED[key]!r}")

            meta = style.get("metadata", {})
            fields = meta.get("mu:text-field", {})
            for lang in ("en", "fr"):
                if f"name:{lang}" not in json.dumps(fields.get(lang)):
                    problems.append(f"{theme}: metadata mu:text-field has no {lang} entry using name:{lang}")
            ids = [layer["id"] for layer in style["layers"]]
            if len(ids) != len(set(ids)):
                problems.append(f"{theme}: duplicate layer ids")
            for lid in meta.get("mu:label-layers", []):
                if lid not in ids:
                    problems.append(f"{theme}: mu:label-layers names unknown layer '{lid}'")
            if meta.get("mu:insert-route-before") not in ids:
                problems.append(f"{theme}: mu:insert-route-before names no layer")
            if draft_ids is not None and ids != draft_ids:
                problems.append(f"{theme}: layer ids differ from the Routing draft")

            worst = (99.0, "")
            for layer in style["layers"]:
                lid = layer["id"]
                if layer["type"] not in LAYER_TYPES:
                    problems.append(f"{theme}: layer '{lid}' has unknown type {layer['type']}")
                if layer["type"] == "background":
                    continue
                if layer.get("source") != "base":
                    problems.append(f"{theme}: layer '{lid}' does not draw source 'base'")
                source_layer = layer.get("source-layer")
                if source_layer not in attrs:
                    problems.append(f"{theme}: layer '{lid}' reads unknown source-layer '{source_layer}'")
                    continue
                used = set()
                walk(layer.get("filter"), used)
                walk(layer.get("layout"), used)
                walk(layer.get("paint"), used)
                for key in sorted(used - attrs[source_layer]):
                    problems.append(f"{theme}: layer '{lid}' reads '{key}', not in schema layer '{source_layer}'")
                layout, paint = layer.get("layout", {}), layer.get("paint", {})
                icon = layout.get("icon-image")
                if icon is not None:
                    names = set()
                    icon_names(icon, names)
                    for missing in sorted(names - sprite):
                        problems.append(f"{theme}: layer '{lid}' uses icon '{missing}' missing from the sprite")
                if "text-font" in layout:
                    used_fonts = set()
                    fonts_in(layout["text-font"], used_fonts)
                    for bad in sorted(used_fonts - FONTS):
                        problems.append(f"{theme}: layer '{lid}' uses font '{bad}', not one of the Inter stacks")

                if layer["type"] != "symbol" or "text-field" not in layout:
                    continue
                colours = match_outputs(paint.get("text-color"))
                if lid == "road-shields":
                    if fills:
                        icons = match_outputs(layout["icon-image"])
                        for icon_name, colour in zip(icons, colours):
                            r = contrast(colour, fills[icon_name])
                            if r < TEXT_MIN:
                                problems.append(f"{theme}: {icon_name} text {colour} on {fills[icon_name]} is {r:.2f}:1")
                            notes.append(f"{theme}: {icon_name} text {colour} on {fills[icon_name]} {r:.2f}:1")
                    continue
                halo = paint.get("text-halo-color")
                if not isinstance(halo, str) or not colours:
                    problems.append(f"{theme}: layer '{lid}' needs a literal text and halo colour to check contrast")
                    continue
                for colour in colours:
                    r = contrast(colour, halo)
                    if r < TEXT_MIN:
                        problems.append(f"{theme}: layer '{lid}' text {colour} on halo {halo} is {r:.2f}:1")
                    if r < worst[0]:
                        worst = (r, f"{lid} {colour} on {halo}")
            notes.append(f"{theme}: lowest label contrast {worst[0]:.2f}:1 ({worst[1]})")

    for n in notes:
        print(f"note {n}")
    for p in problems:
        print(f"FAIL {p}", file=sys.stderr)
    if not problems:
        print(f"OK styles {', '.join(THEMES)} match the schema ({len(attrs)} layers), the sprite and the contrast rules")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())

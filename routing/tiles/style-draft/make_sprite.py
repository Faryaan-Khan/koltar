#!/usr/bin/env python3
"""Draw the basemap sprite: road number shields and oneway arrows.

Writes mu.png / mu.json (1x) and mu@2x.png / mu@2x.json next to this file
(or into --out). Shapes are drawn at 4x and scaled down for smooth edges.

Needs Pillow:  python3 -m pip install pillow
"""
import argparse
import json
import os

from PIL import Image, ImageDraw

SUPERSAMPLE = 4

# name: (width, height, fill, border) in 1x pixels. Shields stretch around the text.
SHIELDS = {
    "shield-m": (20, 16, "#2f6f9f", "#ffffff"),  # motorways M1, M2, M3
    "shield-a": (20, 16, "#f0c24b", "#5c4a12"),  # A roads
    "shield-b": (20, 16, "#ffffff", "#5d6670"),  # B roads and others
}
ARROWS = {
    "oneway-day": (12, 8, "#7d8790"),
    "oneway-night": (12, 8, "#93a0ad"),
}


def draw_shield(w, h, fill, border, scale):
    s = scale * SUPERSAMPLE
    img = Image.new("RGBA", (w * s, h * s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.rounded_rectangle([0, 0, w * s - 1, h * s - 1], radius=4 * s, fill=border)
    inset = int(1.5 * s)
    d.rounded_rectangle([inset, inset, w * s - 1 - inset, h * s - 1 - inset], radius=3 * s, fill=fill)
    out = img.resize((w * scale, h * scale), Image.LANCZOS)
    meta = {
        "width": w * scale,
        "height": h * scale,
        "pixelRatio": scale,
        # Only the flat middle stretches, so the rounded corners keep their shape.
        "stretchX": [[5 * scale, (w - 5) * scale]],
        "stretchY": [[5 * scale, (h - 5) * scale]],
        "content": [4 * scale, 3 * scale, (w - 4) * scale, (h - 3) * scale],
    }
    return out, meta


def draw_arrow(w, h, colour, scale):
    s = scale * SUPERSAMPLE
    img = Image.new("RGBA", (w * s, h * s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    mid = h * s / 2
    # Shaft and head pointing right, the direction the line is drawn in.
    d.rectangle([1 * s, mid - 0.75 * s, (w - 4) * s, mid + 0.75 * s], fill=colour)
    d.polygon([((w - 5) * s, 1 * s), (w * s - 1, mid), ((w - 5) * s, h * s - 1 * s)], fill=colour)
    out = img.resize((w * scale, h * scale), Image.LANCZOS)
    return out, {"width": w * scale, "height": h * scale, "pixelRatio": scale}


def build(scale):
    images = []
    for name, (w, h, fill, border) in SHIELDS.items():
        images.append((name, *draw_shield(w, h, fill, border, scale)))
    for name, (w, h, colour) in ARROWS.items():
        images.append((name, *draw_arrow(w, h, colour, scale)))

    # Simple row packing with a 2 px gap; the sheet is small.
    gap = 2 * scale
    width = sum(img.width for _, img, _ in images) + gap * (len(images) + 1)
    height = max(img.height for _, img, _ in images) + gap * 2
    sheet = Image.new("RGBA", (width, height), (0, 0, 0, 0))
    index = {}
    x = gap
    for name, img, meta in images:
        sheet.paste(img, (x, gap))
        entry = {"x": x, "y": gap}
        entry.update(meta)
        index[name] = entry
        x += img.width + gap
    return sheet, index


def main():
    here = os.path.dirname(os.path.abspath(__file__))
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--out", default=os.path.join(here, "sprite"), help="output folder")
    args = parser.parse_args()
    os.makedirs(args.out, exist_ok=True)
    for scale, suffix in ((1, ""), (2, "@2x")):
        sheet, index = build(scale)
        sheet.save(os.path.join(args.out, f"mu{suffix}.png"), optimize=True)
        with open(os.path.join(args.out, f"mu{suffix}.json"), "w", encoding="utf-8") as f:
            json.dump(index, f, indent=2, sort_keys=True)
            f.write("\n")
    print(f"sprite written to {args.out}")


if __name__ == "__main__":
    main()

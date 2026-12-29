# Draft map styles

These day and night styles are a working draft. Map styling belongs to the
Design team, which adopts or replaces them with `style/light.json` and
`style/dark.json`. They are kept here so the tile schema can be checked against
a real style and so the packs can be looked at before the final styles land.

| File | What it is |
|---|---|
| `make_styles.py` | Writes `day.json` and `night.json` from one layer list and two palettes |
| `day.json`, `night.json` | Generated styles (never edit by hand) |
| `make_sprite.py` | Draws the road shields and oneway arrows (needs Pillow) |
| `sprite/` | Sprite sheet `mu.png`, `mu@2x.png` and their `.json` index |

Both styles draw one vector source named `base`. Its URL is a placeholder
(`pmtiles://asset://map/mauritius.pmtiles`) that the app replaces at runtime with the
pack it has loaded. Labels read `name:en` or `name:fr` and fall back to `name`.

`tiles/scripts/check_style.py` checks these files against
`tiles/schema/basemap.yml` and the sprite, and fails when the JSON and the
generator disagree. Refresh after an edit:

```sh
python3 tiles/style-draft/make_styles.py
python3 tiles/style-draft/make_sprite.py   # only after changing a shield or arrow
python3 tiles/scripts/check_style.py
```

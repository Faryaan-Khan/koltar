# Koltar map styles

Light and dark MapLibre styles for the Mauritius and Rodrigues basemap. They replace the Routing team's drafts in `routing/tiles/style-draft/` and keep the same layer list, source, sprite and label rules, so the app switches by changing the style path and nothing else.

| File | What it is |
|---|---|
| `make_styles.py` | Writes `light.json` and `dark.json` from one layer list and two palettes. Standard library only |
| `light.json`, `dark.json` | Generated styles. Never edit by hand; change the generator and run it again |
| `check_style.py` | Checks both styles against the tile schema, the sprite in `routing/tiles/style-draft/sprite/` and the contrast rules (needs PyYAML; Pillow for the shield check) |

## What the styles share with the draft

- One vector source named `base`, URL `pmtiles://asset://map/mauritius.pmtiles`. The app replaces the URL at runtime with the pack it has loaded.
- Sprite `asset://map/sprite/mu`, the same path and the same five images (`shield-m`, `shield-a`, `shield-b`, `oneway-day`, `oneway-night`).
- The same 29 layers in the same order, with the same ids, filters and road widths.
- Labels read `name:en` or `name:fr` and fall back to `name`. `metadata["mu:text-field"]` holds both expressions and `metadata["mu:label-layers"]` lists the layers to switch.

## What is Koltar's

- **Glyphs** at `/fonts/{fontstack}/{range}.pbf`, with four Inter stacks: `Inter Regular` (place of interest labels), `Inter Medium` (road, water, village and suburb labels), `Inter SemiBold` (city and town labels, Metro line) and `Inter Bold` (road numbers in shields). There is no italic; water and island names are told apart by colour and letter spacing.
- **Light:** cool grey land (map-land #EEF1F2), lagoon-blue water (map-water #BFDDE4), soft green parks (map-green #D6E9D2). Every road is white; rank shows through width and a casing that runs from koltar-100 #E6E9EC on minor roads to #A7B0B8 on motorways. No road is tinted, so the koltar-900 route strip is the darkest line on the map.
- **Dark:** land #14171A, water #0F2A33, parks #17261A. Roads are dark grey, #23282D for minor roads up to #363C43 for motorways, all darker than the dark route strip (koltar-600 #3A4149), which the app draws with its #C9D0D7 casing.
- **Road numbers:** M1, M2 and M3 on the blue M shield, A roads on the yellow shield, B roads and the rest on the white shield, as in the draft. Shield text is white on M (5.39:1) and koltar-900 on A (9.98:1) and B (16.73:1).
- **Label contrast:** every label colour is at least 4.5:1 against its halo. The lowest are the Metro line labels: 6.07:1 on light, 6.39:1 on dark. The check prints every figure.

## What the app draws itself

The active route is not in these styles. The app adds its own layers (koltar-900 strip with a dashed paint-yellow centre line on light; koltar-600 strip with a 2 dp koltar-200 casing on dark) and inserts them before the layer named in `metadata["mu:insert-route-before"]` (`label-waterways`, the first label layer), so road and place names stay on top of the route. `metadata["mu:overlay-colours"]` gives the route and traffic colours for each theme, taken from the tokens.

## Regenerate and check

```sh
python3 design/style/make_styles.py
python3 design/style/check_style.py
```

Options for `make_styles.py`: `--lang fr` writes French labels by default, `--tiles`, `--sprite` and `--glyphs` write copies with other addresses (for a web build, for example), `--out` writes them to another folder. `check_style.py` takes `--schema` and `--draft` if the Routing files move.

## Switching the app from the draft

Change the style path from `routing/tiles/style-draft/day.json` and `night.json` to `design/style/light.json` and `dark.json`. The source name, the source URL placeholder, the sprite path and the label metadata are the same, so nothing else changes.

One thing to confirm on the app side: the glyph address is a path on the gateway, not a full URL. If MapLibre Native on either platform does not resolve it against the gateway, the app (or a build step running `make_styles.py --glyphs https://<gateway>/fonts/{fontstack}/{range}.pbf`) fills in the host, in the same place it fills in the tile URL.

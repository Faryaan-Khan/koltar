# Map tiles

The basemap is two vector tile packs built from OpenStreetMap with
[Planetiler](https://github.com/onthegomap/planetiler) and drawn with MapLibre:

| Pack | Area | Box (min lon, min lat, max lon, max lat) |
|---|---|---|
| `mauritius.pmtiles` | Mauritius main island and its islets (Coin de Mire to Île aux Aigrettes, Round and Serpent islands) | `57.20,-20.62,57.90,-19.75` |
| `rodrigues.pmtiles` | Rodrigues and its lagoon islets | `63.20,-19.90,63.60,-19.55` |

Agaléga and St Brandon are outside both boxes and are not built. The two islands
have no road link, so each pack works on its own.

```
tiles/
  build.sh               build both packs from a country extract
  schema/basemap.yml     Planetiler schema: which OSM features go into which layer
  style-draft/           draft day and night styles, sprite and their generator
                         (the Design team owns the final styles; see its README)
  fonts/build_glyphs.sh  label glyphs and the offline glyph pack from the label fonts
  fonts/glyphs.py        its helper: font names, range choice, checks, zip
  fonts/fontstacks.json  the font stacks the styles use
  scripts/check_pmtiles.py  checks a built pack (layers, bounds, values)
  scripts/check_style.py    checks the draft styles against the schema and the sprite
  scripts/make_manifest.py  writes manifest.json, the list of packs the app downloads
  tests/                 unit tests and a synthetic extract for an end-to-end build
```

## Build locally

You need Java 21 or newer, `curl` and Python 3.

```sh
# downloads the Geofabrik extract, the OSM land polygons (about 700 MB, once)
# and Planetiler into data/osm/ and build/cache/, then builds and checks both packs
tiles/build.sh --download

# or with files you already have
tiles/build.sh --input ~/osm/mauritius-latest.osm.pbf --land ~/osm/land-polygons-split-3857.zip

# one island only
tiles/build.sh --island rod
```

Output goes to `build/tiles/`: `mauritius.pmtiles`, `rodrigues.pmtiles` and a JSON
summary of each (`mauritius.json`, `rodrigues.json`: size, tile count per zoom,
features and attribute keys per layer).
Planetiler needs about 2 GB of memory for the country (`JAVA_OPTS=-Xmx2g`, the
default) and takes a minute or two; most of the time goes into reading the
world land polygon file.

Expected sizes, to be replaced by the numbers from the first weekly build: the
Mauritius extract is a few tens of MB, `mauritius.pmtiles` should land in the
same range (most of it is buildings at zoom 14) and `rodrigues.pmtiles` a few MB.

`build.sh` runs `scripts/check_pmtiles.py` on each pack and stops if a pack is
empty, is not a vector tileset, lies outside its box, misses a layer, has a
layer outside the Protomaps v4 set, or if the Mauritius pack has no road with
ref `M1` or no `name:fr` on its places.

To test the whole pipeline without real data:

```sh
python3 -m pip install -r tiles/requirements.txt
tiles/tests/smoke.sh          # builds tiles/tests/fixtures/sample.osm into build/test-tiles/
python3 -m unittest discover -s tiles/tests
python3 tiles/scripts/check_style.py
```

## Manifest

With `--island all`, `build.sh` ends by writing `tiles/manifest.json` (or the
file given with `--manifest`). The app reads it to know which packs exist and
whether its copy is current:

```json
{"regions": [
  {"id": "mu", "name_en": "Mauritius", "name_fr": "Maurice", "version": "2026-12-28",
   "url": "@RELEASE_URL@/mauritius.pmtiles", "sha256": "…", "bytes": 41234567,
   "bbox": [57.3061, -20.5258, 57.8133, -19.9709]},
  {"id": "rod", "name_en": "Rodrigues", "name_fr": "Rodrigues", "version": "2026-12-28",
   "url": "@RELEASE_URL@/rodrigues.pmtiles", "sha256": "…", "bytes": 2345678,
   "bbox": [63.3255, -19.7581, 63.5003, -19.6590]}
]}
```

- `version` is the date of the OpenStreetMap data, read from the extract's
  header (`osmosis_replication_timestamp`); `--version YYYY-MM-DD` overrides it.
- `sha256` and `bytes` are those of the built file; `bbox` is the pack's own
  bounds from its PMTiles header, rounded outwards to 4 decimals.
- `url` holds the placeholder `@RELEASE_URL@` until the release step runs
  `make_manifest.py fill-url manifest.json --base-url <release download address>`.

The manifest is a build output and is not committed.

## Where the packs live

`.pmtiles`, `.osm.pbf` and `build/` are in `.gitignore`. The packs are never
committed: the `Map tiles` workflow (`.github/workflows/tiles.yml`) rebuilds them
every Monday from the latest Geofabrik extract, and on manual runs, and uploads
them with their manifest as workflow artifacts. A manual run with `publish`
ticked also creates the release `tiles-<data date>` with both packs and the
manifest, its URLs pointing at that release's downloads.
The same run refreshes the rolling release `tiles-current` (created on first use) with the
same packs and a manifest whose URLs point at `tiles-current`'s own downloads, so the apps
always read `https://github.com/Faryaan-Khan/koltar/releases/download/tiles-current/manifest.json`.
Neither tiles release is marked latest, so the app releases stay latest.

The workflow also runs on pull requests that touch `tiles/`: it checks the
styles, runs Planetiler's schema examples (`planetiler.jar verify`) and builds
the synthetic extract, without downloading the country.

## How the app loads a pack

A PMTiles file is one archive with an index, read with byte-range requests, so
the same file works offline and over HTTP.

- **Offline (Android app)**: download `mauritius.pmtiles` (and `rodrigues.pmtiles` when the
  user wants Rodrigues) from the release assets into the app's files folder, then
  point the style's `base` source at it before loading the style:
  `sources.base.url = "pmtiles://file:///data/user/0/<app>/files/maps/mauritius.pmtiles"`.
  MapLibre Native reads `pmtiles://` sources directly in recent releases (11.8
  and later).
- **Over HTTP (web map, or before the download finishes)**: serve the file from
  any host that supports `Range` requests and set
  `sources.base.url = "pmtiles://https://<tiles host>/mauritius.pmtiles"`. MapLibre GL JS
  needs the `pmtiles` package registered once:
  `maplibregl.addProtocol("pmtiles", new pmtiles.Protocol().tile)`. Browsers also
  need CORS headers, which GitHub release downloads do not send, so the web map
  needs its own static host for the files.

The draft styles use `pmtiles://asset://map/mauritius.pmtiles` as a placeholder
that the app always replaces. To write copies with real addresses:

```sh
python3 tiles/style-draft/make_styles.py --out dist/style \
  --tiles "pmtiles://https://tiles.example.org/mauritius.pmtiles" \
  --sprite https://tiles.example.org/sprite/mu \
  --glyphs "https://tiles.example.org/fonts/{fontstack}/{range}.pbf"
```

The draft sprite (`style-draft/sprite/`) ships in the app under `assets/map/sprite/`, which
is what the default `asset://map/sprite/mu` points at. Labels use Inter Regular, Medium,
SemiBold and Bold (the stack names are in `fonts/fontstacks.json`). The default glyph
address, `{gateway}/fonts/{fontstack}/{range}.pbf`, is a placeholder: the app puts the routing
gateway's address in place of `{gateway}`, or the folder where it unpacked the offline glyph pack
(see [Label fonts](#label-fonts)).

## Label language

Every label layer reads `name:en` or `name:fr` and falls back to `name` (in
Mauritius `name` is usually the French form). The draft styles label in
English. Two ways to switch:

1. **At runtime (what the app does)**: the style's `metadata` lists the label
   layers in `mu:label-layers` and the `text-field` expression for each language
   in `mu:text-field`. On a language change, set that expression on each listed
   layer. No reload, the map keeps its position.

   ```kotlin
   // MapLibre Native Android. styleJson is the style text the app loaded.
   val meta = JSONObject(styleJson).getJSONObject("metadata")
   val field = meta.getJSONObject("mu:text-field").getJSONArray(lang).toString() // "en" or "fr"
   val ids = meta.getJSONArray("mu:label-layers")
   for (i in 0 until ids.length()) {
       (style.getLayer(ids.getString(i)) as? SymbolLayer)
           ?.setProperties(PropertyFactory.textField(Expression.raw(field)))
   }
   ```

   ```js
   // MapLibre GL JS
   const meta = map.getStyle().metadata;
   for (const id of meta["mu:label-layers"]) {
     map.setLayoutProperty(id, "text-field", meta["mu:text-field"][lang]);
   }
   ```

2. **A style file per language**: `make_styles.py --lang fr --out dist/fr`
   writes French `day.json` and `night.json`.

Road shields show the `ref` as signed (M1, A1, B28) in every language.

## Label fonts

Map labels are drawn from signed distance field glyphs, one file per font stack and range of
256 code points (`{fontstack}/{range}.pbf`), which MapLibre fetches as labels need them. The
labels use Inter Regular, Medium, SemiBold and Bold (SIL Open Font License 1.1), chosen by the
Design team. The four static font files and their `OFL.txt` are kept in `fonts/inter/`; no other
font files are kept here (`fonts/.gitignore`).

### Build

You need Python 3 and, once, Rust's `cargo` and a C compiler to install the glyph builder.

```sh
# installs the pinned builder into build/cache/glyph-tools/ the first time
tiles/fonts/build_glyphs.sh --install-builder --fonts tiles/fonts/inter/ --version 2027.01.0
```

- The font folder holds one static `.ttf` or `.otf` per style and the licence text (`OFL.txt`,
  `LICENSE*` or `COPYING*`; or pass `--license FILE`). Variable fonts and `.ttc` collections are
  skipped or refused: use the static instances.
- Each font's stack name is its family and style from the font's name table, for example
  `Inter Regular`. Only the styles in `--styles` (default
  `Regular,Medium,SemiBold,Bold`) are built, and the build fails unless every stack in
  `fonts/fontstacks.json` comes out.
- The builder is [build_pbf_glyphs](https://crates.io/crates/build_pbf_glyphs) 1.5.1 by Stadia
  Maps (BSD-3-Clause), pinned in the script (`BUILD_PBF_GLYPHS_VERSION`). It renders every range;
  the script keeps four:

  | Range | Unicode blocks | Why |
  |---|---|---|
  | `0-255` | Basic Latin, Latin-1 Supplement | English, and French é è ê ë à â ç î ï ô û ù ü ÿ, « », ° |
  | `256-511` | Latin Extended-A | œ Œ Ÿ (Cœur, Œuvre) |
  | `8192-8447` | General Punctuation, Currency Symbols | ’ “ ” – — …, the narrow no-break space French puts before ; : ! ?, € |
  | `8448-8703` | Letterlike Symbols, Arrows | № ℃ ™ and ← ↑ → ↓ |

  A label character outside these ranges (a Hindi or Chinese shop name, say) is left out of the
  label; the rest is drawn. Add a range with `--ranges` if the data needs one.
- Every stack must have a glyph for each character of a sample of French and English place
  names (Rivière du Rempart, Mahébourg, Île aux Cerfs, Cœur, €, French quotes and more, in
  `fonts/glyphs.py`); the build stops and names any missing character. `glyphs.py check DIR`
  runs the same check on any glyph folder.

Output in `build/glyphs/` (not committed):

```
fonts/<stack>/<range>.pbf          what the gateway serves
glyphs.json                        version, stacks, ranges, glyph count per range, builder
koltar-glyphs-<version>.zip        the offline pack: fonts/, glyphs.json, LICENSES/
koltar-glyphs-<version>.zip.sha256
```

The zip has fixed dates and order, so the same fonts give the same checksum.

To try the pipeline without the label fonts, build any freely licensed font with `--any-font`,
which drops the `fontstacks.json` requirement:

```sh
mkdir -p /tmp/test-fonts && cp /usr/share/fonts/truetype/liberation/LiberationSans-{Regular,Bold}.ttf /tmp/test-fonts/
tiles/fonts/build_glyphs.sh --install-builder --any-font --styles Regular,Bold --fonts /tmp/test-fonts \
  --license /usr/share/doc/fonts-liberation/copyright --version test --out /tmp/test-glyphs
```

### Serve and ship

- **Online**: the gateway serves `GET /fonts/{fontstack}/{range}.pbf` from `GLYPHS_DIR`
  (`build/glyphs/fonts`); `deploy/compose.yml` mounts `GLYPHS_PATH` (default `../build/glyphs`)
  into it. See [`gateway/README.md`](../gateway/README.md#map-label-glyphs).
- **Offline**: the app downloads `koltar-glyphs-<version>.zip` from the `glyphs-<version>`
  release (or bundles it), checks it against the `.sha256`, unpacks it into its files folder and
  sets the style's `glyphs` to that folder, for example
  `file:///data/user/0/<app>/files/glyphs/fonts/{fontstack}/{range}.pbf`.
- **CI**: `.github/workflows/glyphs.yml` (repository root) runs the tests and the build on changes to the pipeline, the
  styles or `tiles/fonts/inter/`, and on a manual run with `publish` creates the release.

### Licence

The OFL lets the fonts and glyphs made from them ship with the app, provided the licence goes with
them:

- **In the glyph pack**: the build copies the licence text into the zip under `LICENSES/` and
  fails when it finds none. Keep the `OFL.txt` that comes with the fonts, unchanged, with its
  copyright line.
- **In the app**: the licences screen (Android and iOS) lists "Inter" with
  its copyright line and the full SIL Open Font License 1.1 text.
- If the copyright line in `OFL.txt` declares a Reserved Font Name, settle with the Design team
  before the first release whether the glyph stacks may keep that name, since the OFL limits the
  name on modified versions.
- The fonts and the glyphs are never sold on their own.

## Draft style

The final styles come from the Design team; `style-draft/` holds a working draft
used to check the schema. Both draft styles come from
`style-draft/make_styles.py`; edit the palettes or layers there
and run it, never edit the JSON by hand (`check_style.py` fails when the JSON and
the generator disagree). Look: sea and lagoon blue background, land in a pale
grey green, sugar cane fields, forest and beaches in their own tones, reefs as a
lighter band in the lagoon. Motorways are deep blue with white `M` shields, A
roads amber with `A` shields, B roads white with `B` shields. The Metro Express
line is drawn in its own colour, ferries as dashed blue lines. The night style
keeps the same layers with dark land and brighter roads.

Each style has one vector source, `base`, and the same layers draw whichever
pack the app points it at.

Attribution: each source carries "© OpenStreetMap contributors", and so does
each pack's metadata. The map must show it on screen.

To refresh the sprite after changing a shield: `python3 tiles/style-draft/make_sprite.py`
(needs Pillow).

## Schema

`schema/basemap.yml` is a Planetiler custom map schema. The layers are exactly
the Protomaps basemap v4 set (earth, water, landuse, roads, buildings, places,
pois, boundaries, transit), so any Protomaps-compatible style can draw the packs.
Attribute names follow Protomaps, with extra attributes on roads for driving.
`check_style.py` fails if the schema gains or loses a layer, and `build.sh`
fails if a built pack holds a layer outside that set. Zoom levels are the lowest zoom a feature appears at; tiles go up to
zoom 14 and MapLibre overzooms past that.

| Layer | Features | Attributes |
|---|---|---|
| `earth` | land (OSM land polygons) | `kind` |
| `water` | polygons: lakes, reservoirs, river areas, coral reefs (`kind=reef`); lines: rivers, streams, canals, drains (`kind` is the `waterway` value, names from z12) | `kind`, `water`, `name`, `name:en`, `name:fr` |
| `landuse` | farmland (`crop=sugarcane`), forest, beach, parks, towns, airports, national parks | `kind` (OSM value), `category` (OSM key), `crop` |
| `buildings` | buildings, z14 | `kind` |
| `roads` | `highway=*` from motorway (z5) to paths (z14) | `kind` (highway class, `_link` removed), `link`, `ref` (z7+, several refs joined with ` / `), `oneway` (1 with the drawn direction, -1 against, 0 both ways; set on roundabouts and motorways), `roundabout`, `bridge`, `tunnel`, `layer`, `unpaved`, names from z11 |
| `boundaries` | administrative borders as lines: country (z0), Rodrigues and other level 3-4 areas (z6), districts (z8), municipalities and village councils (z10) | `kind` (`country`, `region`, `county`, `locality`), `kind_detail` (`admin_level`), `maritime` |
| `transit` | rail and Metro Express (`kind=light_rail`), ferry routes (`kind=ferry`), runways and taxiways | `kind`, `bridge`, `tunnel`, names |
| `pois` | fuel, hospitals, police, Metro and bus stations, ferry terminals, malls, supermarkets, beaches, peaks, speed cameras and more | `kind`, `category`, `station` (`light_rail` for Metro Express stations), `ele`, names |
| `places` | city (z6), towns and islands (z8), villages (z10), suburbs and islets (z12), localities (z13) | `kind`, `population`, `capital`, names |

Names are `name`, `name:en` and `name:fr`. Unnamed places are dropped.
Planetiler's YAML schema reads tags on ways, not relation membership, so a
border shows only where its ways carry `boundary=administrative` and
`admin_level`; borders mapped only on relations need a Java profile. Test cases
for the schema sit at the end of the file under `examples:` and run with
`java -jar planetiler.jar verify tiles/schema/basemap.yml`.

Data © OpenStreetMap contributors, available under the Open Database License.

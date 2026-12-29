# Place search

As-you-type search and reverse lookup for Mauritius and Rodrigues, in English and French.

Two pieces:

- **Photon** answers search and reverse lookups from an index built from OpenStreetMap.
- **`mu_search`** (Python 3.11+, standard library only) is what the gateway calls. It asks Photon, adds our own list of everyday place names (`local-names.csv`), removes duplicates, tags every result with `source` and `island`, and returns the GeoJSON described in [`docs/api.md`](../docs/api.md), sections 2 and 3.

| Path | What it is |
|---|---|
| `Dockerfile` | Photon image with the Mauritius index inside (port 2322) |
| `build.sh` | Downloads Photon and the index, builds the image, runs sample queries, resolves local names |
| `local-names.csv` | Everyday names (Caudan, Jumbo Phoenix, Plaisance Airport...) and the OSM object each one means |
| `mu_search/` | Search merge module, the `resolve` command, the `aliases` export and the Photon dump writer (`photon_dump`) |
| `tests/` | Unit tests (no network), plus `tests/e2e/run.sh` for the build script and image |
| `ci/search-index.yml` | Weekly rebuild workflow (goes in `.github/workflows/`) |

## Quick start

```sh
cd search
python3 -m pytest -q             # or: python3 -m unittest discover -s tests -t .
./build.sh all                   # fetch, image, check
docker run --rm -p 2322:2322 mu-photon:local
curl 'http://localhost:2322/api?q=caudan&lang=fr'
```

## Building the index

### Route A: per-country Photon index (default)

GraphHopper publishes ready-made Photon indexes per country, rebuilt from OpenStreetMap. Country code `mu` covers the whole Republic of Mauritius; `mu_search` keeps only results on the main island and Rodrigues (Agaléga and St Brandon are outside coverage).

`./build.sh fetch` downloads:

- `photon.jar` from the Photon release named by `PHOTON_VERSION` (default `0.7.0`),
- `photon-db-mu-latest.tar.bz2` from `PHOTON_DB_URL` (default under `download1.graphhopper.com/public/extracts/by-country-code/mu/`), checked against the published `.md5` when there is one.

The index format follows the Photon version, so the jar and the index must come from the same generation. When bumping `PHOTON_VERSION`, check the Photon README for the matching index location and update `PHOTON_DB_URL` if it moved. Pin the jar with `PHOTON_JAR_SHA256` (`fetch` prints the checksum).

The archive is listed before it is unpacked; anything outside `photon_data/` or any `..` in a path stops the build. Downloads go into a fresh `build/download/` folder, which is removed afterwards.

The bundled index carries English and French names (`name:en`, `name:fr`) where OSM has them; the image serves only `en` and `fr` (`-languages en,fr`).

### Route B: own import through Nominatim

Use this when the index must be fresher than the published one, or when we add our own data to the import.

1. Download the Mauritius extract from Geofabrik (Africa section, `mauritius-latest.osm.pbf`).
2. Import it into Nominatim, for example with the `mediagis/nominatim` image (`PBF_PATH` pointing at the file).
3. Run Photon's import against that database:
   ```sh
   java -jar photon.jar -nominatim-import \
     -host localhost -port 5432 -database nominatim -user nominatim -password '...' \
     -languages en,fr -country-codes mu
   ```
   This writes `photon_data/`. Newer Photon releases move these flags under an `import` command; `java -jar photon.jar -h` lists the right form.
4. Put `photon.jar` and `photon_data/` in `build/context/` (plus a `DATA_INFO` text file) and continue with `./build.sh image`.

Route B needs a PostgreSQL server for the import (roughly 2 to 4 GB RAM and a few GB of disk for a country this size), so it suits a CI runner, not the small server that serves search.

### Route C: alias places inside Photon (JSON dump import)

The app calls Photon directly, so the alias list has to be in Photon's index for a plain `/api?q=jumbo` to find "Jumbo Phoenix". Photon has no call that adds a single document to a running index; places go in through an import. Route C rebuilds the index from Photon's JSON dump with our alias places appended:

```sh
./build.sh fetch && ./build.sh image && ./build.sh check      # resolves names, writes data/aliases.json
PHOTON_DUMP_URL=<photon-dump-…jsonl.zst covering Mauritius> ./build.sh import
./build.sh image && ./build.sh check                          # image now holds the alias places
```

`import` writes `data/aliases.json` as Photon `Place` records (`python3 -m mu_search.photon_dump`), streams the upstream dump followed by those records into `java -jar photon.jar -nominatim-import -import-file - -languages en,fr -country-codes mu`, and swaps the new `photon_data/` into `build/context/`. Each alias place carries `name`, `name:en`, `name:fr`, the other aliases in `alt_name` (`;`-separated), category `koltar.alias`, `country_code` `mu` and the OSM position as `centroid`.

What was confirmed, and where:

- JSON dump import with `-import-file` (a file name, or `-` for standard input) and the `-country-codes` and `-languages` filters: Photon usage documentation, `docs/usage.md` in the komoot/photon repository.
- Photon 0.7 added JSON export and re-import as an experimental feature; the format became stable with a published specification in Photon 1.0: Photon 0.7.0 release notes, and "Photon 1.0.0 released" on nominatim.org (11 Feb 2026). Release 0.7.2 fixed a mismatch between the JSON writer and reader.
- The piped form `zstd --stdout -d photon-dump-*.jsonl.zst | java -jar photon.jar -nominatim-import -import-file -`, and that upstream publishes `photon-dump-*.jsonl.zst` files for the planet, continents and country extracts on download1.graphhopper.com: "Photon exports renewed" on nominatim.org (13 Aug 2025). The same post says smaller countries no longer get a ready-made database, so `PHOTON_DB_URL` may need to point at a regional file.
- The record layout (`NominatimDumpFile` header, `Place` objects whose `content` is an array, `centroid` as `[lon, lat]`, OSM name keys, dotted categories): JSON dump format specification 0.1.0, `docs/json-dump-format-0.1.0.md` in the Photon repository.
- Importing replaces any existing database, so the alias places cannot be added to the ready-made index in place.

Not confirmed: that Photon 0.7's experimental reader accepts records in the 0.1.0 layout (the specification belongs to 1.0), and that an `alt_name` holding several `;`-separated names is searchable word by word. Neither could be run here. Until a build with the real dump shows `/api?q=jumbo` returning the alias place, the merge in `mu_search` stays the way local names reach search results, and Route C stays an opt-in step.

## Running

```sh
docker run -d --name photon -p 2322:2322 mu-photon:local
```

- Port 2322, endpoints `/api` and `/reverse` (Photon's own API). Only the gateway should reach it.
- Heap is set by `JAVA_OPTS` (default `-Xms256m -Xmx512m`).
- Runs as a non-root user; the index sits in `/photon/photon_data` and must stay writable by it.

### Memory and disk

Estimates for a country this small; `build.sh` prints the real index size, image size and memory in use so the numbers can be updated after the first CI run.

| | Route A | Route B (import only) |
|---|---|---|
| RAM | 1 GB container (512 MB heap) | 2 to 4 GB during import |
| Disk | Index well under 1 GB; image about 400 MB plus the index | A few GB during import |

## The gateway side: `mu_search`

```python
from mu_search import LocalIndex, PhotonClient, SearchService, parse_search_params, BadRequest, PhotonUnavailable

service = SearchService(
    PhotonClient("http://photon:2322", timeout=2.0),
    LocalIndex.load("local-names.resolved.json"),   # missing file = Photon only
)

params = parse_search_params(request.query)   # BadRequest -> HTTP 400
result = service.search(params)               # PhotonUnavailable -> HTTP 503
result = service.reverse(lat, lon, lang="fr")
```

Search results, in order:

1. Local names that match strongly: the whole name, its start, or every typed word starting a word of the name ("phoenix jum" finds "Jumbo Phoenix"). Ties go to the nearest when `lat`/`lon` are sent.
2. Photon's results in Photon's order, skipping any OSM object already listed.
3. Local names that only contain the typed text ("agatelle" in "Bagatelle"), if there is room.

Details:

- Matching ignores accents, case and punctuation: "ebene" finds "Ebène", "riviere du rempart" finds "Rivière du Rempart". "St" and "Ste" match "Saint" and "Sainte".
- Both the English and French alias of a local name match in either language; `lang` picks which one is shown (`name`). The OSM name is kept in `osm_name`.
- `island=mu|rod` is sent to Photon as a bounding box and checked again on every result. Results outside both islands are always dropped.
- Parameters are Photon's own, so the gateway also answers at Photon's path: `/api?q=&lang=&limit=&bbox=&lat=&lon=` and `/reverse?lat=&lon=&lang=`. `bbox` is `minLon,minLat,maxLon,maxLat`, as in Photon; it is passed on and checked on every result, local names included. With `island` the overlap of both boxes is used. A box with min above max, or one that misses both islands (for example a box sent as lat,lon), is refused.
- `lang` other than `en`/`fr` falls back to `en` (`fr-FR` counts as `fr`). `limit` is clamped to 1 to 20. `q` needs 2 characters or more.
- If Photon is down, search still answers from local names; with no local match it raises `PhotonUnavailable`. Reverse needs Photon.
- Reverse outside both islands returns an empty collection without asking Photon.

## Local names

`local-names.csv` lists names people use that OSM does not have or spells differently. It holds no coordinates: `python3 -m mu_search.resolve` looks each row up in the freshly built index and writes `build/local-names.resolved.json` with OSM ids and positions. `./build.sh check` runs it.

| Column | Meaning |
|---|---|
| `alias` | The name people type, as shown in English |
| `alias_fr` | French form when it differs (shown when `lang=fr`) |
| `osm_name` | Name of the OSM object to find; partial names work ("Jeetoo" finds "Dr. A. G. Jeetoo Hospital") |
| `osm_id` | Optional `N123`, `W123` or `R123` to pin one OSM object when the name is ambiguous |
| `osm_tag` | Optional Photon tag filter, `key` or `key:value` (`aeroway:aerodrome`) |
| `locality` | Optional town that must appear in the result's address, to tell apart places with the same name |
| `category` | `airport`, `education`, `government`, `health`, `landmark`, `nature`, `place`, `road`, `shopping`, `sport`, `transport` |
| `island` | `mu` or `rod` |
| `confidence` | `high`, `medium` or `low`: how sure we are that the OSM object exists under that name |
| `note` | Short hint for whoever checks the row |

Rows that do not resolve are listed in the build log and left out. An unresolved `high` row fails the build (`--strict` fails on any). To fix a row, look the place up on openstreetmap.org and correct `osm_name` or add `osm_id`. Several rows may point to the same OSM object; search shows it once.

### Alias list for the app: `data/aliases.json`

`./build.sh check` then runs `python3 -m mu_search.aliases`, which turns the resolved file into the list the app ships and Photon loads (repository root, `data/aliases.json`; set `ALIASES_OUT` to write elsewhere):

```json
[{"id": "ssr-international-airport",
  "names": {"en": "SSR International Airport", "fr": "Aéroport international SSR"},
  "aliases": ["Plaisance Airport", "Aéroport de Plaisance"],
  "lat": -20.43, "lng": 57.683, "kind": "airport"}]
```

- One entry per OSM object. The first CSV row for that object gives `names` (`fr` is `alias_fr`, or `alias` when the row has none); the other rows' names become `aliases`.
- `lat`/`lng` are the OSM object's position as Photon returns it. Nothing is typed in by hand.
- `kind` is the row's `category`; `id` is the English name in lower case with dashes, made unique with `-2`, `-3`.
- Rows that did not resolve are left out and listed in `build/aliases.unresolved.txt`. An unresolved `high` row fails the step (`--strict` fails on any), after the file and the report are written so they can be reviewed.

The file is a build output (git ignores it) and ships with the weekly `search-data` release.

## Weekly refresh

`ci/search-index.yml` runs every Monday at 01:30 UTC and on demand:

1. Unit tests and `tests/e2e/run.sh` (also on pull requests touching `search/`).
2. `build.sh fetch`, `image`, `check` against the latest published index.
3. Pushes `ghcr.io/<owner>/mu-photon:<date>` and `:latest` to GitHub Packages.
4. Uploads `local-names.resolved.json` and `data/aliases.json` to the `search-data` release and as a workflow artifact; the gateway image and the app pick them up from there.

Set the repository variable `PHOTON_JAR_SHA256` to pin the jar.

## Test plan

After each rebuild, try these against the gateway (or Photon directly for the OSM part):

| Query | lang | Expect |
|---|---|---|
| `caudan` | en | "Caudan" (local) first, then other Caudan places from OSM |
| `caudan` | fr | "Le Caudan" first |
| `plaisance` | fr | "Aéroport de Plaisance" (local), pointing at SSR International Airport |
| `aeroport` | fr | Airports, French names where OSM has them |
| `ebene` | en | "Ebène" without typing the accent |
| `riviere du rempart` | fr | "Rivière du Rempart" village and district |
| `st pierre` | en | "Saint-Pierre" |
| `4 bornes` | en | Quatre Bornes |
| `jumbo phoenix` | en | Jumbo at Phoenix (if the row resolved) |
| `airport`, `island=rod` | en | Rodrigues airport only |
| `airport`, `lat=-19.70&lon=63.40` | en | Rodrigues airport before SSR |
| `port mathurin` | fr | Port Mathurin, `island: rod` |
| `agalega` | en | No results (outside coverage) |
| reverse `-20.16, 57.50` | fr | A Port Louis street or place, French name where OSM has one |
| reverse `-19.68, 63.42` | en | Port Mathurin area, `island: rod` |

Also check that every result has `source` and `island`, and that no OSM id appears twice.

## Licences and attribution

- Photon: Apache-2.0 (komoot). The image adds no changes to it.
- Map data and the search index: © OpenStreetMap contributors, under the Open Database Licence (ODbL 1.0). Any screen that shows search results shows this attribution.
- `local-names.resolved.json` and `data/aliases.json` combine our names with OSM ids and positions, so they are derived databases and are published under ODbL with the same attribution.
- `local-names.csv` and `mu_search`: this repository's licence.

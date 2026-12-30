# Place search

As-you-type search and reverse lookup for Mauritius and Rodrigues, in English and French.

Two pieces:

- **Photon** answers search and reverse lookups from an index built from OpenStreetMap.
- **`mu_search`** (Python 3.11+, standard library only) is what the gateway calls. It asks Photon, adds our own list of everyday place names (`local-names.csv`), removes duplicates, tags every result with `source` and `island`, and returns the GeoJSON described in [`docs/api.md`](../docs/api.md), sections 2 and 3.

| Path | What it is |
|---|---|
| `Dockerfile` | Photon image with the Mauritius index inside (port 2322) |
| `build.sh` | Downloads Photon, finds and imports the JSON dump, builds the image, runs sample queries, resolves local names |
| `local-names.csv` | Everyday names (Caudan, Jumbo Phoenix, Plaisance Airport...) and the OSM object each one means |
| `mu_search/` | Search merge module, the `resolve` command, the `aliases` export, the Photon dump writer (`photon_dump`) and the dump picker (`photon_export`) |
| `tests/` | Unit tests (no network), plus `tests/e2e/run.sh` for the build script and image |
| `../../.github/workflows/search-index.yml` | Weekly rebuild workflow |

## Quick start

```sh
cd routing/search
python3 -m pytest -q             # or: python3 -m unittest discover -s tests
./build.sh all                   # fetch, discover, import, image, check, import with aliases, image, smoke
docker run --rm -p 2322:2322 mu-photon:local
curl 'http://localhost:2322/api?q=caudan&lang=fr'
```

`build.sh all` needs Java 21, `zstd`, `curl`, Docker and Python 3.11+.

## Building the index

Photon 1.3.0 builds its own index from a Photon JSON dump: the export server no longer offers a ready-made database for a country this small, and Photon 1.x cannot read databases from 0.7 or older.

| Step | What it does |
|---|---|
| `fetch` | Downloads `photon-1.3.0.jar` from the Photon release on GitHub into `build/context/` and checks its sha256 (pinned in `build.sh` for 1.3.0; `PHOTON_JAR_SHA256` overrides it). |
| `discover` | Reads `<PHOTON_EXPORT_BASE>/africa/mauritius/index.html` and `<PHOTON_EXPORT_BASE>/africa/index.html`, prints every link, and writes the chosen dump address to `build/dump-url`. |
| `import` | Downloads the dump, prints its sha256 (checked when `PHOTON_DUMP_SHA256` is set), streams it through `zstd -dc` into `java -jar photon.jar import -import-file - -country-codes mu -languages en,fr` inside a fresh `build/import/` folder, and moves the new `photon_data/` into `build/context/`. When `data/aliases.json` exists, its places are appended after the dump (`--no-aliases` leaves them out). The dump is deleted afterwards unless `KEEP_DUMP=1`. |
| `image` | `docker build` from `build/context/` (`photon.jar`, `photon_data/`, `DATA_INFO`). |
| `check` | Starts the image, runs the sample queries, resolves `local-names.csv` and writes `data/aliases.json`. |
| `smoke` | Starts the image, runs the sample queries, and looks up one alias place (`jumbo` when the alias list has it, otherwise the first alias, or `SMOKE_ALIAS`) with `osm_tag=koltar`. |

`all` runs them in this order: fetch, discover, import without aliases, image, check, import with aliases, image, smoke. The second pass uses `smoke`, not `check`, so local names are never resolved against our own alias records. The dump is kept between the two imports and removed after the second.

### How the dump is chosen

`discover` (`mu_search/photon_export.py`, run with `python3 -I` on the saved listing pages) picks:

1. The Mauritius dump when the Mauritius page lists one, otherwise the Africa dump.
2. Among those, the dump whose version is the Photon major.minor (`1.3` for 1.3.0), otherwise the newest with the same major version (`1.x`).

It accepts only links named `photon-dump-<area>-<major>.<minor>-latest.jsonl.zst` that are https, on the export host and under its base path. Relative links are resolved against the page. If nothing fits, it stops and prints the listings. Set `PHOTON_DUMP_URL` to skip discovery (a plain `.jsonl` file also works, which the end-to-end test uses).

An Africa dump is much larger than the Mauritius part kept from it. The workflows print `df -h` before and after the import; `PHOTON_IMPORT_JAVA_OPTS` (for example `-Xmx6g`) sets the import's JVM options.

### Alias places inside Photon

The app calls Photon directly, so the alias list has to be in Photon's index for a plain `/api?q=jumbo` to find "Jumbo Phoenix". Photon has no call that adds one document to a running index; places go in through an import, which replaces the database. So the second import streams the upstream dump followed by `python3 -m mu_search.photon_dump data/aliases.json` output. Each alias place carries `name`, `name:en`, `name:fr`, the other aliases in `alt_name` (`;`-separated), `osm_key` `koltar`, category `koltar.alias`, `country_code` `mu` and the OSM position as `centroid`. Its `place_id` is `koltar-<id>`, or `koltar_<n>` when the id would break Photon's rule.

Through Photon these places come back with `osm_key` `koltar` and `osm_type` `X`; the gateway still merges `local-names.resolved.json` as before.

### What was confirmed, and where (read 30 Dec 2026)

- Photon 1.3.0 is the latest release (7 Aug 2026); 1.0.0 moved to OpenSearch, needs Java 21 and cannot use 0.7 databases; 1.1.0 changed the dump, which older readers cannot load: Photon releases page, github.com/komoot/photon/releases.
- The jar is `photon-1.3.0.jar` with sha256 `a89707c0045e4807b2a1180e132e68e108d998709f48b6c94b98a6e281f571a5`: the asset list of the 1.3.0 release page, and `build.gradle` at tag 1.3.0 (shadow jar named `photon-<version>.jar`).
- `import -import-file -` (standard input), `-country-codes`, `-languages`; `serve -listen-ip -listen-port`; the database is `photon_data` in the working directory unless `-data-dir` is given: `docs/usage.md`, and `cli/` and `config/` sources at tag 1.3.0. Serve also accepts `-languages`, `-data-dir` and `-cors-any`, but the image does not need them (the gateway fronts Photon, so there is no CORS).
- Dump layout: one `NominatimDumpFile` header first, version `0.1.0`, then `CountryInfo` and `Place` records; `content` of a Place may be an array of places; `centroid` is `[lon, lat]`; name keys follow OSM, and `alt_name` is read: `docs/json-dump-format-0.1.0.md`, and `json/JsonReader.java`, `NominatimDumpHeader.java` and `NominatimPlaceDocument.java` at tag 1.3.0.
- Appending our records after the dump is valid: the reader takes the header from the first record only and then reads records until the input ends; our lines carry no header (the specification forbids a second one; Photon 1.3 would skip it with a warning). A string `place_id` must match `[0-9a-zA-Z_-]{1,60}` or the import fails; the country filter is applied to our records too, so they must say `mu`: same sources.
- Export layout `public/<continent>/<country>/index.html`, JSON dumps for the planet, continents and countries, database dumps only for some, example name `photon-dump-europe-0.7-latest.jsonl.zst`: "Photon exports renewed" on nominatim.org (13 Aug 2025). The Photon README shows `photon-db-planet-1.0-latest.tar.bz2` for 1.x.

Not confirmed (the export server cannot be reached from where this was written): the exact 1.x dump names and whether Mauritius has a country dump. The first CI run prints the listings and the chosen file; if it stops, set `PHOTON_DUMP_URL` from the printed links.

### Own import through Nominatim

For data fresher than the weekly export: import the Geofabrik extract (`africa/mauritius-latest.osm.pbf`) into Nominatim (for example the `mediagis/nominatim` image), then run Photon's import against it:

```sh
java -jar photon.jar import -host localhost -port 5432 -database nominatim -user nominatim -password '...' \
  -languages en,fr -country-codes mu
```

This writes `photon_data/` in the working directory; put it in `build/context/` with `photon.jar` and a `DATA_INFO` file and continue with `./build.sh image`. It needs a PostgreSQL server (roughly 2 to 4 GB RAM and a few GB of disk), so it suits a CI runner, not the small server that serves search.

## Running

```sh
docker run -d --name photon -p 2322:2322 mu-photon:local
```

- The image runs `photon.jar serve -listen-ip 0.0.0.0 -listen-port 2322` in `/photon`, where `photon_data/` sits. Endpoints `/api` and `/reverse` (Photon's own API). Only the gateway should reach it.
- Heap is set by `JAVA_OPTS` (default `-Xms256m -Xmx512m`).
- Runs as a non-root user; the index must stay writable by it.
- `DATA_INFO` in the image records the Photon version, jar checksum, dump address and checksum, and the number of alias places.

### Memory and disk

Estimates for a country this small; `build.sh` prints the real index size, image size, memory in use and free disk, so the numbers can be updated after the first CI run.

| | Serving | Import |
|---|---|---|
| RAM | 1 GB container (512 MB heap) | JVM default heap (a quarter of the runner's memory) unless `PHOTON_IMPORT_JAVA_OPTS` says otherwise |
| Disk | Index well under 1 GB; image about 400 MB plus the index | The downloaded dump (a continent dump can be several GB) plus the index |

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

`./build.sh check` then runs `python3 -m mu_search.aliases`, which turns the resolved file into the list the app ships and Photon loads (`routing/data/aliases.json`; set `ALIASES_OUT` to write elsewhere):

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

`.github/workflows/search-index.yml` runs every Monday at 01:30 UTC and on demand:

1. Unit tests and `tests/e2e/run.sh` (also on pull requests touching `routing/search/`).
2. `build.sh fetch`, `discover`, `import --no-aliases`, `image`, `check`, `import`, `image`, `smoke` against the latest Photon export, with Java 21 and `zstd` on the runner.
3. Pushes `ghcr.io/<owner>/mu-photon:<date>` and `:latest` to GitHub Packages.
4. Uploads `local-names.resolved.json` and `data/aliases.json` to the `search-data` release and as a workflow artifact; the gateway image and the app pick them up from there.

`.github/workflows/routing-data.yml` runs `build.sh all` for the routing server images. The jar checksum is pinned in `build.sh` for 1.3.0; when moving to another Photon release, update `PHOTON_VERSION` in both workflows and the pin.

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

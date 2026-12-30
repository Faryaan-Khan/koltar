"""Write ``data/aliases.json`` as Photon JSON dump records, so Photon can index them.

Photon imports places from a dump in concatenated JSON (one object per line):
one ``NominatimDumpFile`` header first, then ``Place`` objects. Upstream
publishes the OSM data in that format; appending these lines after it, before
the import, makes every alias a place of its own, found by a plain
``/api?q=jumbo``.

    cd search && python3 -m mu_search.photon_dump ../data/aliases.json build/aliases.jsonl

Records follow Photon's dump specification 0.1.0 (docs/json-dump-format-0.1.0.md
in the Photon repository), which Photon 1.x reads: ``content`` is an array of
place objects, each with a ``centroid`` of ``[lon, lat]``, a ``name``
dictionary using OSM name keys and ``categories`` of dot-separated labels.
``place_id`` keeps to letters, digits, ``-`` and ``_``, at most 60 characters,
which Photon checks.

The specification allows only one header per file, as the first object, so the
lines written for appending carry none. ``--header`` adds one for a dump made
of aliases alone.
"""

from __future__ import annotations

import argparse
import datetime as dt
import json
import re
import sys
from pathlib import Path

from .islands import island_for

DUMP_VERSION = "0.1.0"
OBJECT_TYPE = "X"  # not an OSM object: one of the project's own names
# Photon ranks by importance (0 to 1); aliases sit in the upper half so the
# names people type come near the top.
IMPORTANCE = 0.6
_LABEL = re.compile(r"[^a-zA-Z0-9_-]+")
# Photon refuses a string place_id outside this pattern.
_PLACE_ID = re.compile(r"[0-9a-zA-Z_-]{1,60}")


def _label(text: str) -> str:
    return _LABEL.sub("_", text).strip("_") or "other"


def header(generated_at: dt.datetime | None = None) -> dict:
    stamp = (generated_at or dt.datetime.now(dt.timezone.utc)).replace(microsecond=0).isoformat()
    return {
        "type": "NominatimDumpFile",
        "content": {"version": DUMP_VERSION, "generator": "koltar-aliases", "data_timestamp": stamp},
    }


def place_id(entry_id: str, index: int) -> str:
    """``koltar-<id>``, or ``koltar_<index>`` when the id would not pass Photon's check."""
    candidate = f"koltar-{entry_id}"
    return candidate if _PLACE_ID.fullmatch(candidate) else f"koltar_{index}"


def place_record(entry: dict, index: int) -> dict:
    """One Photon ``Place`` object for one aliases.json entry."""
    lat, lng = float(entry["lat"]), float(entry["lng"])
    if island_for(lat, lng) is None:
        raise ValueError(f"{entry.get('id')}: {lat},{lng} is outside Mauritius and Rodrigues")
    names = entry["names"]
    name = {"name": names["en"], "name:en": names["en"], "name:fr": names["fr"]}
    others = [a for a in entry.get("aliases", []) if a not in name.values()]
    if others:
        # OSM keeps several alternative names in one value separated by ";".
        name["alt_name"] = ";".join(others)
    return {
        "type": "Place",
        "content": [{
            "place_id": place_id(str(entry["id"]), index),
            "object_type": OBJECT_TYPE,
            "object_id": index,
            "osm_key": "koltar",
            "osm_value": _label(entry.get("kind") or "place"),
            "categories": ["koltar.alias", f"koltar.kind.{_label(entry.get('kind') or 'place')}"],
            "address_type": "other",
            "importance": IMPORTANCE,
            "name": name,
            "country_code": "mu",
            "centroid": [lng, lat],
        }],
    }


def records(entries: list[dict]) -> list[dict]:
    return [place_record(entry, i) for i, entry in enumerate(entries, start=1)]


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("aliases", type=Path, help="data/aliases.json")
    parser.add_argument("out", type=Path, help="JSON lines to append to the Photon dump")
    parser.add_argument("--header", action="store_true", help="start with a NominatimDumpFile header")
    args = parser.parse_args(argv)

    entries = json.loads(args.aliases.read_text(encoding="utf-8"))
    try:
        lines = ([header()] if args.header else []) + records(entries)
    except (KeyError, TypeError, ValueError) as exc:
        print(f"bad alias entry: {exc}", file=sys.stderr)
        return 1
    args.out.parent.mkdir(parents=True, exist_ok=True)
    with open(args.out, "w", encoding="utf-8") as handle:
        for obj in lines:
            handle.write(json.dumps(obj, ensure_ascii=False, separators=(",", ":")) + "\n")
    print(f"{len(entries)} alias places -> {args.out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())

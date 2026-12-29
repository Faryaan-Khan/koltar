"""Turn the resolved local names into ``data/aliases.json``, the list the app ships.

Input is ``local-names.resolved.json`` from ``mu_search.resolve``, so every
position comes from OpenStreetMap through Photon; nothing here invents a
coordinate. Rows that point to the same OSM object become one entry: the first
row gives the English and French names, the other rows become ``aliases``.

    cd search && python3 -m mu_search.aliases build/local-names.resolved.json ../data/aliases.json \\
        --report build/aliases.unresolved.txt

Output shape (one object per place):

    [{"id": "jumbo-phoenix", "names": {"en": "Jumbo Phoenix", "fr": "Jumbo Phoenix"},
      "aliases": ["jumbo"], "lat": -20.284, "lng": 57.497, "kind": "shopping"}]

Rows that did not resolve are left out and listed in the report. Exit code 2
when one of them is marked ``high`` confidence (with ``--strict``, any row).
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

from .local_names import LocalPlace
from .normalize import fold


def slug(text: str) -> str:
    return "-".join(fold(text).split()) or "place"


def build_aliases(places: list[LocalPlace]) -> list[dict]:
    """One entry per OSM object, in the order the objects first appear."""
    groups: dict[tuple[str, int], list[LocalPlace]] = {}
    for place in places:
        groups.setdefault(place.key, []).append(place)

    entries: list[dict] = []
    used_ids: set[str] = set()
    for members in groups.values():
        first = members[0]
        names = {"en": first.alias, "fr": first.alias_fr or first.alias}
        seen = {fold(n) for n in names.values()}
        aliases: list[str] = []
        for member in members:
            for text in (member.alias, member.alias_fr):
                key = fold(text)
                if key and key not in seen:
                    seen.add(key)
                    aliases.append(text)

        base = slug(names["en"])
        entry_id, n = base, 2
        while entry_id in used_ids:
            entry_id, n = f"{base}-{n}", n + 1
        used_ids.add(entry_id)

        entries.append({
            "id": entry_id,
            "names": names,
            "aliases": aliases,
            "lat": first.lat,
            "lng": first.lon,
            "kind": first.category,
        })
    return entries


def report_lines(unresolved: list[dict]) -> list[str]:
    lines = ["# Local names left out of aliases.json: no matching OSM object was found.",
             "# Fix osm_name or add osm_id in local-names.csv.",
             "# confidence\talias\tosm_name\treason"]
    for row in unresolved:
        lines.append("\t".join(str(row.get(k) or "") for k in ("confidence", "alias", "osm_name", "reason")))
    return lines


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("resolved", type=Path, help="local-names.resolved.json from mu_search.resolve")
    parser.add_argument("out", type=Path, help="aliases.json to write")
    parser.add_argument("--report", type=Path, help="where to list the rows left out (default: next to out)")
    parser.add_argument("--strict", action="store_true", help="fail when any row is unresolved")
    args = parser.parse_args(argv)

    data = json.loads(args.resolved.read_text(encoding="utf-8"))
    places = [LocalPlace.from_json(item) for item in data.get("places", [])]
    unresolved = list(data.get("unresolved", []))
    entries = build_aliases(places)

    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(json.dumps(entries, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    report = args.report or args.out.with_name(args.out.stem + ".unresolved.txt")
    report.parent.mkdir(parents=True, exist_ok=True)
    report.write_text("\n".join(report_lines(unresolved)) + "\n", encoding="utf-8")
    print(f"{len(entries)} places from {len(places)} names -> {args.out}; {len(unresolved)} left out -> {report}")

    # A row without a confidence is treated as high, so a gap is never shipped silently.
    blocking = unresolved if args.strict else [r for r in unresolved if r.get("confidence", "high") == "high"]
    if blocking:
        for row in blocking:
            print(f"MISS  {row.get('alias')} [{row.get('confidence', 'high')}] {row.get('reason', '')}", file=sys.stderr)
        print(f"{len(blocking)} row(s) must be fixed in local-names.csv", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())

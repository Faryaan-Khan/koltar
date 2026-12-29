"""Fill local-names.csv rows with ids and coordinates from the Photon index.

Run against the freshly built Photon (build.sh does this):

    cd search && python3 -m mu_search.resolve local-names.csv build/local-names.resolved.json \
        --photon http://localhost:2322

Coordinates always come from OSM via Photon; the CSV holds none. Exit code 2
when a row marked ``high`` confidence cannot be resolved (with ``--strict``,
any row), so CI stops instead of shipping a list with gaps.
"""

from __future__ import annotations

import argparse
import datetime as dt
import json
import sys
from dataclasses import dataclass
from pathlib import Path

from . import matching
from .islands import ISLANDS, island_for
from .local_names import LocalPlace, NameRow, read_csv
from .normalize import normalize
from .photon import PhotonClient, PhotonUnavailable

_CONTEXT_FIELDS = ("name", "city", "district", "locality", "county", "state", "street")


@dataclass
class Outcome:
    row: NameRow
    place: LocalPlace | None
    reason: str = ""
    ambiguous: int = 0


def _locality_matches(props: dict, locality: str) -> bool:
    wanted = normalize(locality)
    return any(wanted and wanted in normalize(props.get(field)) for field in _CONTEXT_FIELDS)


def resolve_row(row: NameRow, photon: PhotonClient) -> Outcome:
    query = row.osm_name or row.alias
    try:
        features = photon.search(
            query,
            lang="en",
            limit=15,
            bbox=ISLANDS[row.island].as_photon_param(),
            osm_tag=row.osm_tag or None,
        )
    except PhotonUnavailable as exc:
        return Outcome(row, None, f"photon error: {exc}")

    candidates = []
    for feature in features:
        lon, lat = feature["geometry"]["coordinates"][:2]
        if island_for(lat, lon) != row.island:
            continue
        props = feature["properties"]
        osm_type = str(props.get("osm_type") or "").upper()[:1]
        try:
            osm_id = int(props.get("osm_id"))
        except (TypeError, ValueError):
            continue
        if row.osm_ref is not None:
            if (osm_type, osm_id) != row.osm_ref:
                continue
            tier = 3
        else:
            name_score = matching.score(row.osm_name, props.get("name"))
            if name_score == matching.EXACT:
                tier = 2
            elif name_score >= matching.WORD_PREFIX:
                tier = 1
            else:
                continue
        if row.locality and row.osm_ref is None and not _locality_matches(props, row.locality):
            continue
        candidates.append((tier, osm_type, osm_id, lat, lon, props))

    if not candidates:
        return Outcome(row, None, "no matching OSM object")

    best_tier = max(c[0] for c in candidates)
    top = [c for c in candidates if c[0] == best_tier]
    _, osm_type, osm_id, lat, lon, props = top[0]  # Photon's own ranking breaks ties
    distinct = {(c[1], c[2]) for c in top}
    place = LocalPlace(
        alias=row.alias,
        alias_fr=row.alias_fr,
        category=row.category,
        island=row.island,
        confidence=row.confidence,
        osm_type=osm_type,
        osm_id=osm_id,
        osm_key=props.get("osm_key") or "",
        osm_value=props.get("osm_value") or "",
        osm_name=props.get("name") or "",
        lat=lat,
        lon=lon,
        city=props.get("city"),
        district=props.get("district"),
    )
    return Outcome(row, place, ambiguous=len(distinct) - 1)


def resolve_all(rows: list[NameRow], photon: PhotonClient) -> list[Outcome]:
    return [resolve_row(row, photon) for row in rows]


def main(argv: list[str] | None = None, photon: PhotonClient | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("csv", type=Path)
    parser.add_argument("out", type=Path)
    parser.add_argument("--photon", default="http://localhost:2322")
    parser.add_argument("--strict", action="store_true", help="fail when any row is unresolved")
    args = parser.parse_args(argv)

    rows = read_csv(args.csv)
    outcomes = resolve_all(rows, photon or PhotonClient(args.photon, timeout=10.0))

    resolved = [o for o in outcomes if o.place]
    unresolved = [o for o in outcomes if not o.place]
    for o in outcomes:
        if o.place:
            flag = f"  ({o.ambiguous} other candidates)" if o.ambiguous else ""
            print(f"ok    {o.row.alias:<34} -> {o.place.osm_type}{o.place.osm_id} {o.place.osm_name}{flag}")
        else:
            print(f"MISS  {o.row.alias:<34} [{o.row.confidence}] {o.reason}")

    args.out.parent.mkdir(parents=True, exist_ok=True)
    payload = {
        "generated_at": dt.datetime.now(dt.timezone.utc).replace(microsecond=0).isoformat(),
        "source_csv": args.csv.name,
        "places": [o.place.to_json() for o in resolved],
        "unresolved": [
            {"alias": o.row.alias, "osm_name": o.row.osm_name, "confidence": o.row.confidence, "reason": o.reason}
            for o in unresolved
        ],
    }
    args.out.write_text(json.dumps(payload, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(f"\n{len(resolved)} resolved, {len(unresolved)} unresolved -> {args.out}")

    blocking = unresolved if args.strict else [o for o in unresolved if o.row.confidence == "high"]
    if blocking:
        print(f"{len(blocking)} row(s) must be fixed in {args.csv.name}", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())

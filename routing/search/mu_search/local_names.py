"""The project's own list of everyday place names.

``local-names.csv`` holds the names people use and the OSM object each one
points to. It has no coordinates: ``resolve.py`` looks each row up in the
Photon index at build time and writes ``local-names.resolved.json``, which is
what this module loads at run time.
"""

from __future__ import annotations

import csv
import json
from dataclasses import dataclass, field
from pathlib import Path
from typing import Iterable

from . import matching
from .islands import island_for

CSV_COLUMNS = [
    "alias",
    "alias_fr",
    "osm_name",
    "osm_id",
    "osm_tag",
    "locality",
    "category",
    "island",
    "confidence",
    "note",
]
CATEGORIES = {
    "airport",
    "education",
    "government",
    "health",
    "landmark",
    "nature",
    "place",
    "road",
    "shopping",
    "sport",
    "transport",
}
CONFIDENCE = {"high", "medium", "low"}


@dataclass(frozen=True)
class NameRow:
    """One row of local-names.csv."""

    alias: str
    alias_fr: str
    osm_name: str
    osm_id: str
    osm_tag: str
    locality: str
    category: str
    island: str
    confidence: str
    note: str = ""

    @property
    def osm_ref(self) -> tuple[str, int] | None:
        """("N"|"W"|"R", id) when the row pins an OSM object, else None."""
        if not self.osm_id:
            return None
        return parse_osm_ref(self.osm_id)


def parse_osm_ref(value: str) -> tuple[str, int]:
    value = value.strip()
    kind, digits = value[:1].upper(), value[1:]
    if kind not in {"N", "W", "R"} or not digits.isdigit():
        raise ValueError(f"osm_id must look like N123, W123 or R123, got {value!r}")
    return kind, int(digits)


def read_csv(path: str | Path) -> list[NameRow]:
    """Read and check local-names.csv. Raises ValueError on a bad row."""
    rows: list[NameRow] = []
    with open(path, newline="", encoding="utf-8") as handle:
        reader = csv.DictReader(handle)
        if reader.fieldnames != CSV_COLUMNS:
            raise ValueError(f"columns must be {CSV_COLUMNS}, got {reader.fieldnames}")
        for line_no, raw in enumerate(reader, start=2):
            row = NameRow(**{k: (raw.get(k) or "").strip() for k in CSV_COLUMNS})
            problems = []
            if not row.alias:
                problems.append("alias is empty")
            if not row.osm_name and not row.osm_id:
                problems.append("needs osm_name or osm_id")
            if row.osm_id:
                try:
                    parse_osm_ref(row.osm_id)
                except ValueError as exc:
                    problems.append(str(exc))
            if row.category not in CATEGORIES:
                problems.append(f"unknown category {row.category!r}")
            if row.island not in {"mu", "rod"}:
                problems.append(f"island must be mu or rod, got {row.island!r}")
            if row.confidence not in CONFIDENCE:
                problems.append(f"confidence must be one of {sorted(CONFIDENCE)}")
            if problems:
                raise ValueError(f"{path}:{line_no}: " + "; ".join(problems))
            rows.append(row)
    return rows


@dataclass(frozen=True)
class LocalPlace:
    """A local name with the coordinates and ids of the OSM object it points to."""

    alias: str
    alias_fr: str
    category: str
    island: str
    confidence: str
    osm_type: str
    osm_id: int
    osm_key: str
    osm_value: str
    osm_name: str
    lat: float
    lon: float
    city: str | None = None
    district: str | None = None
    extra: dict = field(default_factory=dict, compare=False)

    @property
    def key(self) -> tuple[str, int]:
        return (self.osm_type, self.osm_id)

    def display_name(self, lang: str) -> str:
        if lang == "fr" and self.alias_fr:
            return self.alias_fr
        return self.alias

    def match_score(self, query: str) -> int:
        return max(
            matching.score(query, self.alias),
            matching.score(query, self.alias_fr),
        )

    def to_json(self) -> dict:
        return {
            "alias": self.alias,
            "alias_fr": self.alias_fr,
            "category": self.category,
            "island": self.island,
            "confidence": self.confidence,
            "osm_type": self.osm_type,
            "osm_id": self.osm_id,
            "osm_key": self.osm_key,
            "osm_value": self.osm_value,
            "osm_name": self.osm_name,
            "lat": self.lat,
            "lon": self.lon,
            "city": self.city,
            "district": self.district,
        }

    @classmethod
    def from_json(cls, data: dict) -> "LocalPlace":
        lat, lon = float(data["lat"]), float(data["lon"])
        island = island_for(lat, lon) or data.get("island", "")
        return cls(
            alias=data["alias"],
            alias_fr=data.get("alias_fr") or "",
            category=data.get("category") or "place",
            island=island,
            confidence=data.get("confidence") or "medium",
            osm_type=data["osm_type"],
            osm_id=int(data["osm_id"]),
            osm_key=data.get("osm_key") or "",
            osm_value=data.get("osm_value") or "",
            osm_name=data.get("osm_name") or "",
            lat=lat,
            lon=lon,
            city=data.get("city"),
            district=data.get("district"),
        )


@dataclass(frozen=True)
class LocalHit:
    place: LocalPlace
    score: int


class LocalIndex:
    """In-memory list of resolved local names. Small enough to scan per request."""

    def __init__(self, places: Iterable[LocalPlace] = ()):
        self.places = [p for p in places if p.island in {"mu", "rod"}]

    def __len__(self) -> int:
        return len(self.places)

    @classmethod
    def load(cls, path: str | Path) -> "LocalIndex":
        """Load local-names.resolved.json. A missing file gives an empty index."""
        path = Path(path)
        if not path.exists():
            return cls()
        with open(path, encoding="utf-8") as handle:
            data = json.load(handle)
        return cls(LocalPlace.from_json(item) for item in data.get("places", []))

    def find(self, query: str, island: str | None = None) -> list[LocalHit]:
        """Best-scoring alias per OSM object, highest score first."""
        best: dict[tuple[str, int], LocalHit] = {}
        for place in self.places:
            if island and place.island != island:
                continue
            s = place.match_score(query)
            if s <= matching.NONE:
                continue
            current = best.get(place.key)
            if current is None or s > current.score:
                best[place.key] = LocalHit(place, s)
        return sorted(best.values(), key=lambda hit: -hit.score)

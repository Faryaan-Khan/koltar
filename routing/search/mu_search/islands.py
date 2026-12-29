"""Coverage areas. Agaléga and St Brandon are outside coverage."""

from __future__ import annotations

import math
from dataclasses import dataclass


@dataclass(frozen=True)
class BBox:
    min_lon: float
    min_lat: float
    max_lon: float
    max_lat: float

    def contains(self, lat: float, lon: float) -> bool:
        return self.min_lat <= lat <= self.max_lat and self.min_lon <= lon <= self.max_lon

    def as_photon_param(self) -> str:
        """Photon's bbox parameter: minLon,minLat,maxLon,maxLat."""
        return f"{self.min_lon},{self.min_lat},{self.max_lon},{self.max_lat}"

    @classmethod
    def from_photon_param(cls, text: str) -> "BBox":
        """Read Photon's bbox order, minLon,minLat,maxLon,maxLat. Raises ValueError."""
        parts = text.split(",")
        if len(parts) != 4:
            raise ValueError("bbox must be minLon,minLat,maxLon,maxLat")
        min_lon, min_lat, max_lon, max_lat = (float(p) for p in parts)
        if not all(math.isfinite(v) for v in (min_lon, min_lat, max_lon, max_lat)):
            raise ValueError("bbox values must be numbers")
        if not (-180 <= min_lon < max_lon <= 180 and -90 <= min_lat < max_lat <= 90):
            raise ValueError("bbox must be minLon,minLat,maxLon,maxLat with min below max")
        return cls(min_lon=min_lon, min_lat=min_lat, max_lon=max_lon, max_lat=max_lat)

    def intersection(self, other: "BBox") -> "BBox | None":
        min_lon, min_lat = max(self.min_lon, other.min_lon), max(self.min_lat, other.min_lat)
        max_lon, max_lat = min(self.max_lon, other.max_lon), min(self.max_lat, other.max_lat)
        if min_lon >= max_lon or min_lat >= max_lat:
            return None
        return BBox(min_lon=min_lon, min_lat=min_lat, max_lon=max_lon, max_lat=max_lat)


# Generous boxes that include the offshore islets (Round Island and Serpent Island
# to the north, Île aux Cerfs to the east; the lagoon islets around Rodrigues).
ISLANDS: dict[str, BBox] = {
    "mu": BBox(min_lon=57.28, min_lat=-20.56, max_lon=57.85, max_lat=-19.80),
    "rod": BBox(min_lon=63.25, min_lat=-19.85, max_lon=63.55, max_lat=-19.60),
}


def island_for(lat: float | None, lon: float | None) -> str | None:
    """Island id for a point, or None when the point is outside coverage."""
    if lat is None or lon is None:
        return None
    for island_id, box in ISLANDS.items():
        if box.contains(lat, lon):
            return island_id
    return None


def distance_m(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    """Great-circle distance in metres."""
    r = 6_371_000.0
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp = p2 - p1
    dl = math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * r * math.asin(math.sqrt(a))

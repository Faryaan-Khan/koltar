"""Which island a point is on. Same boxes as the search service."""
from __future__ import annotations

from typing import Iterable, Mapping

# min_lon, min_lat, max_lon, max_lat; generous boxes that include offshore islets
ISLANDS: dict[str, tuple[float, float, float, float]] = {
    "mu": (57.28, -20.56, 57.85, -19.80),
    "rod": (63.25, -19.85, 63.55, -19.60),
}


def island_for(lat: float, lon: float) -> str | None:
    for island, (min_lon, min_lat, max_lon, max_lat) in ISLANDS.items():
        if min_lat <= lat <= max_lat and min_lon <= lon <= max_lon:
            return island
    return None


def route_islands(locations: Iterable[Mapping]) -> list[str | None]:
    return [island_for(float(loc["lat"]), float(loc["lon"])) for loc in locations]


def coverage_problem(locations: Iterable[Mapping]) -> str | None:
    """`outside_coverage`, `different_islands`, or None when a route can be tried.

    Valhalla answers a cross-island route with error 170 (unconnected regions);
    checking first lets the gateway answer 442 with a clear reason instead.
    """
    islands = route_islands(locations)
    if any(i is None for i in islands):
        return "outside_coverage"
    if len(set(islands)) > 1:
        return "different_islands"
    return None

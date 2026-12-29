# 0002. Valhalla for routing and live traffic

Date: 2026-12-30 · Status: Accepted

## Context
Koltar must route around closures and flooded roads reported minutes ago, learn live speeds from drivers, and give instructions in English and French. OSRM is fast but cannot avoid arbitrary areas per request. GraphHopper can, but Ferrostar's first-class backend is Valhalla.

## Decision
Use Valhalla, with `exclude_polygons` for closures and floods, map matching for shared speed points, live traffic speeds loaded every five minutes, and car and motorcycle costing.

## Consequences
- Every route request carries the current closures, capped and merged so requests stay small.
- Valhalla needs an always-on container host; the graph for both islands is small.
- The same engine can run on the phone later for offline routing.

# 0001. Assemble the app from open-source components

Date: 2026-12-30 · Status: Accepted

## Context
No maintained open-source navigation app combines live driver reports, live traffic and rerouting. Organic Maps and its fork CoMaps (Apache-2.0) are excellent offline map apps but have no traffic or crowd reports, and their large C++ core is hard to connect to a live server. OsmAnd is GPLv3 with artwork under a non-commercial, no-derivatives licence, so a fork would have to stay GPL and redraw every asset.

## Decision
Build Koltar from separate, permissively licensed parts: Ferrostar for navigation, MapLibre Native for the map, Valhalla for routing, Photon for search, Planetiler for tiles, and our own API for reports, warnings and traffic.

## Consequences
- All parts are MIT, BSD or Apache-2.0, so the project can stay Apache-2.0.
- We own the integration work between parts, so contracts between them are written down in the docs.
- Each part can be swapped without rewriting the others.

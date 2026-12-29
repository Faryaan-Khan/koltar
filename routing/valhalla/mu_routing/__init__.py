"""Routing engine helpers for Mauritius and Rodrigues, used by the gateway.

- closures: turn the closures feed into Valhalla exclude_polygons, detect routes
  blocked by closures
- traffic: read and write Valhalla's live traffic file (traffic.tar)
- speeds: map-match driver traces and keep median speeds per road segment
- islands: which island a point is on
- client: small HTTP client for valhalla_service

Standard library only.
"""

__version__ = "0.1.0"

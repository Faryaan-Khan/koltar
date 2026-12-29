# Reference route requests

These are the requests the App sends through Ferrostar's Valhalla adapter (contract section 2). The App team and
the routing tests both use them, so a change to the request profile shows up on both sides.

- Start: Port Louis. End: Mahébourg.
- `costing`: `auto`, `motorcycle` or `bus`; `directions_options.language`: `en-GB` or `fr-FR`; kilometres.
- `format: "osrm"` with `banner_instructions` and `voice_instructions` is what Ferrostar reads.
- The App does not send `exclude_polygons`: the gateway adds active closures from the backend. Polygons a caller
  does send are kept and de-duplicated against the backend's.

Valhalla limits for closure polygons on our server (above Valhalla's defaults):
`max_exclude_polygons_length` 200,000 m and `max_exclude_polygons_vertices` 5,000.

`valhalla/tests/test_reference_requests.py` sends each file (with the locations moved onto the test network) to
Valhalla and checks the answer has routes, banner instructions and voice instructions in the requested language.

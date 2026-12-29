# Fixtures

- `route-port-louis-mahebourg.osrm.json`: a real `POST /route` answer from the gateway in front of
  Valhalla, for the App's route parsing tests (Ferrostar's Valhalla adapter reads this shape). The
  request is `docs/reference-requests/route-auto-en-GB.json`. Its locations are moved onto the
  synthetic test network (points `A` and `E_END` in `test/network`), which stands in for Port Louis
  and Mahébourg: the route turns onto the M1 and leaves a roundabout, with banner and voice
  instructions in British English. Regenerate it with
  `VALHALLA_BIN=/path/to/valhalla/bin python3 test/fixtures/capture_route.py`.

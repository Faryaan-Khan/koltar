# Architecture

Koltar is assembled from proven open-source parts, with its own code where nothing fits: live driver reports, official warnings and live traffic.

```mermaid
flowchart LR
  subgraph Phone
    iOS[iPhone app\nSwiftUI] --> Core
    And[Android app\nCompose] --> Core
    Core[Shared module\nKotlin Multiplatform] --> FS[Ferrostar core\nroute tracking, rerouting, voice cues]
    iOS --> MLi[MapLibre Native]
    And --> MLa[MapLibre Native]
  end
  Core -->|reports, votes, warnings, closures| API[Koltar API\nCloudflare Workers + D1]
  FS -->|route requests| VH[Valhalla\nrouting, map matching, live traffic]
  Core -->|search| PH[Photon\nsearch]
  MLi & MLa -->|vector tiles| PM[(PMTiles\nMauritius, Rodrigues)]
  API -->|closures as exclude polygons| VH
  VH -->|matched speeds| API
  MMS[Mauritius Meteorological Services] -->|warnings| API
  API -->|push| FCM[Firebase Cloud Messaging]
  OSM[(OpenStreetMap)] -->|weekly build| PM & VH & PH
```

## Parts

| Part | Choice | Licence | Notes |
|---|---|---|---|
| iPhone UI | SwiftUI, iOS 26+ | — | System Liquid Glass materials |
| Android UI | Jetpack Compose | — | Same design language from shared tokens |
| Shared logic | Kotlin Multiplatform | — | API client, report rules, settings, string keys |
| Navigation | Ferrostar | BSD-3-Clause | Rust core with Swift and Kotlin SDKs |
| Map rendering | MapLibre Native | BSD-2-Clause | Vector tiles, custom styles |
| Map tiles | Planetiler + PMTiles | Apache-2.0 / BSD-3-Clause | One file per island, rebuilt weekly |
| Routing | Valhalla | MIT | Exclude polygons, map matching, live traffic |
| Search | Photon | Apache-2.0 | Plus a list of local place names |
| API | Cloudflare Workers + D1 | — | Reports, votes, warnings, closures, traffic intake |
| Push | Firebase Cloud Messaging | — | Data messages only; text is rendered on the phone |
| Map data | OpenStreetMap | ODbL | Credited on every map |

## Data flow for a report
1. A driver taps a report; the phone sends it with the GPS fix at the time of the tap.
2. The API scores it from nearby reports, measured speeds and the reporter's record, and publishes it when the score is high enough.
3. Drivers near it are pushed a notice; drivers on a route through it see it ahead and can confirm or clear it.
4. Closures and impassable floods become areas Valhalla avoids on every new route and reroute.

## Privacy
- Driving needs no account; reports use anonymous sign-in.
- Speed sharing is off by default. Shared points carry a trip id that changes every 10 minutes, never the account, and the first and last 300 m of each trip are dropped.
- Raw speed points are deleted within 15 minutes, once matched to roads.

See the decision records in [docs/adr](adr/).

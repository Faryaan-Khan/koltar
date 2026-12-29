<div align="center">

# Koltar

**Crowd-powered navigation built for Mauritius and Rodrigues.**
Live reports from drivers, rerouting around jams, closures and flooded roads, and official cyclone and rain warnings, in English and French.

[![CI](https://github.com/Faryaan-Khan/koltar/actions/workflows/ci.yml/badge.svg)](https://github.com/Faryaan-Khan/koltar/actions/workflows/ci.yml)
[![License: Apache-2.0](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)

[Architecture](docs/architecture.md) · [Roadmap](docs/roadmap.md) · [Contributing](CONTRIBUTING.md) · [Version française](#en-français)

</div>

> [!NOTE]
> Koltar is in early development. Version 0.1.0 (map, search and routes) is being built now.

Koltar is the Mauritian Creole word for the tarred road. The app is made for the island's own roads: the motorways, the roundabouts at Phoenix and Caudan, the Port Louis rush, the Metro Express crossings, and the flash floods and cyclones that close roads every summer.

## What it does

- **Drive with others:** drivers report jams, accidents, police, hazards, flooded roads, closures, traffic lights that are out and speed cameras with one tap. Other drivers confirm or clear them.
- **Live rerouting:** routes avoid closures and impassable floods, and use live speeds shared by drivers who opt in.
- **Turn-by-turn voice:** in English or French, with roundabout exits and the M1, M2 and M3 motorways as they are signed.
- **Official warnings:** cyclone warning classes and heavy or torrential rain warnings from the Mauritius Meteorological Services, shown on the map and pushed to the phone.
- **Mauritius and Rodrigues:** both islands, with offline maps for areas without signal.
- **Privacy first:** no account needed to drive; speed sharing is off until you turn it on, and trips are never linked to you.

## Platforms

| Platform | UI | Map and navigation |
|---|---|---|
| iPhone (iOS 26+) | SwiftUI | MapLibre Native, Ferrostar |
| Android | Jetpack Compose | MapLibre Native, Ferrostar |
| Shared | Kotlin Multiplatform module | API client, report rules, settings |

The servers are Valhalla (routing and live traffic), Photon (search) and a Cloudflare Workers API for reports and warnings. See [docs/architecture.md](docs/architecture.md).

## Repository layout

```
ios/        iPhone app (SwiftUI)
android/    Android app (Jetpack Compose)
shared/     Kotlin Multiplatform module and the English and French string catalogue
backend/    Reports, warnings, closures and traffic API (Cloudflare Workers)
routing/    Valhalla and Photon configuration, map tile build (Planetiler)
design/     Design tokens, icons, logo and map styles
docs/       Architecture, decisions (ADRs), roadmap and guides
```

## Roadmap

| Version | Scope |
|---|---|
| 0.1.0 | Map, search and routes in English and French |
| 0.2.0 | Turn-by-turn navigation with voice and rerouting |
| 0.3.0 | Driver reports with confirm and clear |
| 0.4.0 | Cyclone and rain warnings, closures and floods avoided |
| 0.5.0 | Live traffic from shared speeds |
| 0.6.0 | Offline maps and routing |
| 1.0.0 | Public release |

Progress is tracked in [milestones](https://github.com/Faryaan-Khan/koltar/milestones) and the project board.

## Contributing

Issues and pull requests are welcome. Road knowledge counts as much as code: if a turn, a name or a speed limit is wrong, open a road data issue. Read [CONTRIBUTING.md](CONTRIBUTING.md) first.

## Map data

Map data © [OpenStreetMap](https://www.openstreetmap.org/copyright) contributors, available under the Open Database License.

## En français

Koltar est une application de navigation communautaire conçue pour Maurice et Rodrigues. Les conducteurs signalent bouchons, accidents, contrôles de police, dangers, routes inondées et fermetures ; l'itinéraire évite les routes fermées et suit le trafic en direct. Le guidage vocal est disponible en anglais et en français, avec les avis de cyclone et de fortes pluies des services météorologiques de Maurice.

## License

[Apache License 2.0](LICENSE).

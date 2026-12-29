# Koltar for iPhone

SwiftUI app for iOS 26 and later, with Liquid Glass controls over a MapLibre map.
Routing and turn-by-turn guidance come from [Ferrostar](https://github.com/stadiamaps/ferrostar)
0.61.0 against Koltar's routing gateway (Valhalla); search, closures, route options and route
error reasons come from the shared Kotlin module (`../shared`) as the `KoltarShared`
XCFramework. The map styles and sprite come from the routing workspace (`../routing/tiles/style-draft`).

## Build

You need a Mac with Xcode 26, Java 21 and [XcodeGen](https://github.com/yonaskolb/XcodeGen).

1. Build the shared framework and the string catalogue (from the repository root):

   ```sh
   KOLTAR_SHARED_ONLY=true ./gradlew :shared:assembleKoltarSharedXCFramework :shared:generateStrings
   ```

   This writes `shared/build/XCFrameworks/release/KoltarShared.xcframework`, which
   `project.yml` links, and `ios/Koltar/Localizable.xcstrings`. Never edit the catalogue
   by hand: change `shared/strings` and run the task again.

2. Set the endpoints. Copy `Config/Local.xcconfig.example` to `Config/Local.xcconfig`
   and fill in `TILES_URL` (the folder that holds `mu.pmtiles` and `rod.pmtiles`), `API_URL`,
   `ROUTING_URL` (the routing gateway, which also serves the label glyphs) and `SEARCH_URL`.
   Without it the app builds with the `example.invalid` placeholders from
   `Config/Koltar.xcconfig`.

3. Generate the Xcode project and build:

   ```sh
   cd ios
   xcodegen generate
   xcodebuild -project Koltar.xcodeproj -scheme Koltar \
     -destination 'platform=iOS Simulator,name=iPhone 17' test
   ```

`Koltar.xcodeproj` is generated and not committed.

## Try a route without driving

In Debug builds, the launch argument `-KoltarSimulatedDrive YES` (Scheme > Run >
Arguments) starts the car in Port Louis and plays the chosen route back at twice the
speed. Search for Mahébourg, pick the route and press Start.

## Layout

| Folder | What is in it |
|---|---|
| `Koltar/App` | App entry, `AppModel` (search to preview to guidance), build configuration |
| `Koltar/Core` | Language, string lookup, distance and time formatting, debounce, recent places |
| `Koltar/Shared` | The only file that imports `KoltarShared`, behind small protocols |
| `Koltar/Theme` | Colour, size and motion tokens from the design brief; glass buttons |
| `Koltar/Location` | Location permission state |
| `Koltar/Permission` | Location explanation screen and the banner shown after a refusal |
| `Koltar/Map` | Home map, bottom panel, map style loading, route and closure drawing |
| `Koltar/Search` | Search sheet and its view model |
| `Koltar/Route` | Route preview panel, view model and the Ferrostar route engine |
| `Koltar/Navigation` | Turn-by-turn screen |
| `KoltarTests` | Swift Testing unit tests for the pure logic, view models and route parsing |
| `KoltarTests/Fixtures` | Sample answers the tests read, such as a Valhalla OSRM route |

## Map tiles and style

The app bundles `day.json` (light) and `night.json` (dark) and the `sprite` folder from
`../routing/tiles/style-draft`; `project.yml` references them in place, so a change there reaches
the app with the next build. Before MapLibre loads a style, `MapStyleProvider` rewrites it:

- Sources `mu` (Mauritius) and `rod` (Rodrigues) read
  `pmtiles://file://<Application Support>/maps/<id>.pmtiles` when that pack is on the
  phone, otherwise `pmtiles://` + `TILES_URL` + `/<id>.pmtiles`.
- `glyphs` becomes `ROUTING_URL/fonts/{fontstack}/{range}.pbf` and `sprite` the bundled
  `sprite/mu` file.
- Every layer listed in the style's `mu:label-layers` metadata gets the `text-field`
  expression for the app language from `mu:text-field`.

The result goes to the temporary folder and MapLibre gets its file URL; the map reloads
the style when the appearance or the app language changes. "© OpenStreetMap contributors"
stays on screen on every map.

## Closures and route errors

The routing gateway adds every active closure and flooded road to each route request, so
the app sends none. It still fetches `/v1/closures.geojson` to draw the closed areas under
the route; when that fails the map shows none. When the gateway refuses a route, the
answer body is read by the shared module's `RouteError` and the preview shows its message
(no road link between the islands, a closure in the way, outside coverage, or a general
failure).

## Strings

All user-facing text comes from `Localizable.xcstrings` through `L10n.string("key")`,
with the same keys as `shared/strings`. Placeholders are `%@` and every argument is
passed as text. The app follows the language chosen for Koltar in iOS Settings
(English or French). Location permission texts live in `Koltar/InfoPlist.xcstrings`.

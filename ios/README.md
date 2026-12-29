# Koltar for iPhone

SwiftUI app for iOS 26 and later, with Liquid Glass controls over a MapLibre map.
Routing and turn-by-turn guidance come from [Ferrostar](https://github.com/stadiamaps/ferrostar)
0.61.0 against Koltar's Valhalla server; search, closures and route options come from the
shared Kotlin module (`../shared`) as the `KoltarShared` XCFramework.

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
   and fill in `TILES_URL`, `API_URL`, `ROUTING_URL` and `SEARCH_URL`. Without it the app
   builds with the `example.invalid` placeholders from `Config/Koltar.xcconfig`.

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
| `Koltar/Map` | Home map, bottom panel, map style loading, route drawing |
| `Koltar/Search` | Search sheet and its view model |
| `Koltar/Route` | Route preview panel, view model and the Ferrostar route engine |
| `Koltar/Navigation` | Turn-by-turn screen |
| `Koltar/Resources/MapStyle` | Light and dark MapLibre styles for the Protomaps v4 tile schema |
| `KoltarTests` | Swift Testing unit tests for the pure logic and view models |

## Map tiles and style

The styles in `Resources/MapStyle` use the source name `base`. At start-up the app fills
in `pmtiles://` plus `TILES_URL`, the glyph URL and the label language (`name:fr` or
`name:en`, falling back to `name`), writes the result to the temporary folder and hands
the file URL to MapLibre. "© OpenStreetMap contributors" stays on screen on every map.

## Strings

All user-facing text comes from `Localizable.xcstrings` through `L10n.string("key")`,
with the same keys as `shared/strings`. Placeholders are `%@` and every argument is
passed as text. The app follows the language chosen for Koltar in iOS Settings
(English or French). Location permission texts live in `Koltar/InfoPlist.xcstrings`.

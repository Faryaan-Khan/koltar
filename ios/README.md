# Koltar for iPhone

SwiftUI app for iOS 26 and later, with Liquid Glass controls over a full-screen MapLibre map.
Routing and turn-by-turn guidance come from [Ferrostar](https://github.com/stadiamaps/ferrostar)
0.61.0 against Koltar's routing gateway (Valhalla); search, closures, route options, route
error reasons and reports come from the shared Kotlin module (`../shared`) as the `KoltarShared`
XCFramework. The map styles come from Design (`../design/style`) and the sprite from the routing
workspace (`../routing/tiles/style-draft/sprite`).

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
   and fill in `TILES_URL` (the folder that holds `mauritius.pmtiles` and `rodrigues.pmtiles`), `API_URL`,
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
| `Koltar/App` | App entry, `AppModel` (search to preview to guidance), theme and glass rules at the root |
| `Koltar/Core` | Language, string lookup, formatting, settings, Home and Work, connectivity, sunset, hyphenation |
| `Koltar/Shared` | The only folder that imports `KoltarShared`, behind small protocols: search, route options, closures and reports |
| `Koltar/Theme` | Generated tokens, colour roles, type, motion, the four glass levels, icons and shared controls |
| `Koltar/Location` | Location permission state |
| `Koltar/Permission` | Location explanation screen |
| `Koltar/Map` | Home map, search capsule, shortcuts, banners, busy-map check, style loading, route and closure drawing |
| `Koltar/Search` | Search sheet and its view model |
| `Koltar/Route` | Route sheet, route list, route reveal, view model and the Ferrostar route engine |
| `Koltar/Navigation` | Turn-by-turn: instruction panel, speed, trip bar, Drive details, Sound, overview, arrival |
| `Koltar/Report` | Report sheet, the Undo bar and its chips, and the report flow behind `ReportSubmitting` |
| `Koltar/Settings` | Menu panel, Saved places, Settings, Map display, Voice and sound, Language, Help, About and licences |
| `KoltarTests` | Swift Testing unit tests for the pure logic, view models and route parsing; the route tests read the gateway answer in `../routing/test/fixtures` |
| `scripts` | `generate-tokens` and `import-icons` |

## Design tokens

`Koltar/Theme/KoltarTokens.swift` is generated from `design/system/tokens.json` and is never edited
by hand. After a change to the tokens, run from the repository root:

```sh
ios/scripts/generate-tokens            # writes the Swift file
ios/scripts/generate-tokens --check    # exits 1 when the Swift file is out of date
```

Token names keep their design spelling in camel case: `koltar-900` is `KoltarPalette.koltar900`,
`manoeuvre-distance` is `KoltarTypeScale.manoeuvreDistance`, `snappy` is `KoltarSprings.snappy`.
Views use the colour roles in `KoltarColor` (ink, ink secondary, page, surface, tinted fill),
which are built from those tokens, and `.koltarText(_:)` for type: the system font at the
token size, scaled with Dynamic Type from the style's anchor and capped at its largest factor.

## Glass

Every floating control is drawn with `.koltarGlass(_:in:)` at one of the four levels from
`design/system/materials.md`:

| Level | Drawn with |
|---|---|
| clear, regular | `glassEffect(.regular.interactive(), in:)`. Apple's `Glass.clear` is for photos and video and would need a dimming layer over the map, so it is not used |
| thick | `.regular.tint(...)`: white at 35% in light, koltar-700 at 45% in dark |
| solid | the solid twin (white, koltar-700 in dark, or the surface's own fill) with the glass edge and shadow; `Glass.identity` keeps the layout |

A control steps up one level while the route, a closure or a label lies under its bounds
(checked with MapLibre's `visibleFeatures(in:styleLayerIdentifiers:)` at most every 500 ms and
held for 2 s), and while the car moves faster than 10 km/h. Everything goes
solid with Reduce Transparency, Low Power Mode, a serious thermal state, or Settings > Map
display > Solid controls; with Increase Contrast, text surfaces go solid and glyph-only ones
thick. Controls that grow into sheets share one `GlassEffectContainer` and a `glassEffectID`.

## Icons

Glyphs are referenced by their design file names through `KoltarIcon`. When the cleaned icon set
is in `design/icons`, build the asset catalogue:

```sh
ios/scripts/import-icons           # writes Koltar/Icons.xcassets
ios/scripts/import-icons --check   # exits 1 when the catalogue is out of date
```

Each SVG becomes a vector image set with the file's name. Glyphs are template images; badges,
pins and the location puck keep their colours. Until the catalogue exists, each icon draws an
SF Symbol stand-in with the same meaning.

## Trying the report flow

The first tap on a badge sends the report with its type alone, through the shared
`ReportQueue` (which applies the backend's rules on the phone and keeps reports made with no
signal) and `ReportsService`. The Undo bar's chips come from `ReportSheet`, and each chip
refines the report with `ReportsService.refine`; a queued report is refined once it has gone up.
A closure offers "Towards" chips for the nearest town ahead and behind (`TowardsPlaces`), turned
into a side by `ReportSheet.closureTowards`, and "Both directions".

Release builds show Report once driver sign-in is in place: until then the driver credentials
are empty and the backend refuses driver calls. Debug builds with endpoints configured send to
the backend; the launch argument `-KoltarPreviewReports YES` uses a sender that keeps
everything on the phone instead, to try the sheet and the Undo bar.

## Map tiles and style

The app bundles `light.json` and `dark.json` from `../design/style` and the `sprite` folder from
`../routing/tiles/style-draft`; `project.yml` references them in place, so a change there reaches
the app with the next build. Before MapLibre loads a style, `MapStyleProvider` rewrites it:

- The styles have one vector source, `base`, which reads the Mauritius pack. The app adds
  `base_rod` for the Rodrigues pack and, right after every layer that reads `base`, a copy
  that reads `base_rod` with `-rod` added to its id.
- Packs are keyed by their tiles manifest id (`mu`, `rod`); their files keep the manifest's
  file names (`mauritius.pmtiles` and `rodrigues.pmtiles` until the manifest is read). A pack
  reads `pmtiles://file://<Application Support>/maps/<file name>` when it is on the phone,
  otherwise `pmtiles://` + its address in the tiles release, or `pmtiles://` + `TILES_URL` +
  `/<file name>` before the manifest has been read. The URL never comes from the source id.
- At start the app reads `TILES_MANIFEST_URL`, the `manifest.json` of the rolling
  `tiles-current` release (while that does not exist, it finds the newest dated `tiles-`
  release), and on Wi-Fi fetches
  each pack that is missing or out of date, checked against the manifest's size and SHA-256.
- `glyphs` becomes `ROUTING_URL/fonts/{fontstack}/{range}.pbf` and `sprite` the bundled
  `sprite/mu` file.
- Every layer listed in the style's `mu:label-layers` metadata, and its Rodrigues copy, gets
  the `text-field` expression for the app language from `mu:text-field`.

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
passed as text. The app speaks the language picked in Settings > Language, or the one chosen
for Koltar in iOS Settings; picking a language in the app switches the text, the map labels and
the voice at once. Long French words in narrow columns (report badges and subtypes) get soft
hyphens from the system's hyphenation dictionary, so they break with a hyphen instead of being
cut. Location permission texts live in `Koltar/InfoPlist.xcstrings`.

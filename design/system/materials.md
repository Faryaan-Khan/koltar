# Koltar materials: glass over the map

Koltar's controls float over the map as glass in the iOS 26 manner: the map runs edge to edge under everything, and the controls are translucent, blurred, slightly refractive layers that let the roads show through. Glass is a material for controls. It never sits behind content as a glow, a haze or a coloured halo. The map, the route strip and the report pins are content and are never glass.

Numbers here are the target for Android, the web map and every mockup. On iOS the system draws the glass (see Implementation) and these numbers are what the result must still meet when measured.

## Levels

Four levels. Each control has a resting level, and steps up one level when the map behind it gets busy (see the legibility rule).

| Level | Used for | Blur | Light tint | Dark tint | Saturation | What may sit on it |
|---|---|---|---|---|---|---|
| clear | Icon-only map buttons over a calm map: Layers, Locate, compass | 12 | #FFFFFF at 45% | koltar-700 #2C3137 at 62% | 1.4 | Glyphs only, no text |
| regular | Search capsule ("Where are you going?"), route preview top bar, Undo snackbar, map buttons when busy | 24 | #FFFFFF at 80% | koltar-700 at 84% | 1.4 | Neutral text and glyphs. No accent-coloured text |
| thick | Expanded sheets (search, report, settings), the alert sheet, any glass when the map is busy, Increase Contrast on | 32 | #FFFFFF at 90% | koltar-700 at 92% | 1.2 | All neutral text. Accent colour for glyphs only |
| solid | Driving instruction panel, Then row, End button, MMS banners, every fallback | none | koltar-900 at 100% (Then row koltar-700) | same | none | Everything. Driving text 7:1 |

Blur is the Gaussian radius in pt/dp. Saturation lifts the colour of the blurred map slightly so the glass does not look grey and dead. The driving panel is solid in both themes because it is the one surface read at speed; it keeps the glass family's shape, edge and shadow so it still belongs.

### Worst-case contrast
Measured on the tint alone, ignoring blur, with the darkest thing that can pass under a light control (the koltar-900 route strip) and the lightest under a dark control (a white label or the #C9D0D7 route casing, taken as white). Blur only makes the case on screen better.

| Level | Light: koltar-900 | Light: koltar-500 | Dark: white | Dark: koltar-200 |
|---|---|---|---|---|
| clear | 4.41 (glyphs, needs 3) | 2.06, so no text | 4.02 (glyphs, needs 3) | 2.58, so no text |
| regular | 11.05 | 5.15 | 7.87 | 5.05 |
| thick | 13.66 | 6.37 | 10.27 | 6.59 |
| solid | 16.73 (white on koltar-900) | 10.74 (koltar-200 on koltar-900) | same | same |

Accent text fails on glass in the worst case (flamboyant-ink 3.53 and lagoon-ink 3.68 on light regular, lagoon-300 3.66 on dark regular), which is why accent text goes on solid surfaces only. Typical case for regular over plain land: koltar-500 7.61, white on dark 13.89.

## Edge, shadow and refraction
- **Edge highlight:** a 1 pt inner stroke that catches light from above. Light: white 70% at the top fading to white 20% at the bottom. Dark: white 22% to white 6%. Light theme also gets an outer 0.5 pt hairline of koltar-900 at 8%, so a white control still separates from a white road.
- **Shadow:** a soft dark shadow that lifts the control off the map. Light: `0 1 2 rgba(27,30,34,.12), 0 4 16 rgba(27,30,34,.16)`. Dark: `0 1 2 rgba(0,0,0,.30), 0 4 16 rgba(0,0,0,.40)`. Never coloured, never spread outward as light.
- **Refraction:** iOS draws it (the lens bend at the edges of Liquid Glass). Android and web do not fake it with shaders; blur, saturation and the edge highlight carry the look. If a later Haze release gives a cheap refraction effect on Android (its `haze-glass` module exists; its cost and look are not yet checked), test it then.
- **Interaction:** a pressed glass control scales to 0.96 and its tint rises by 8 points for the press (light regular 80% becomes 88%). iOS gives this with `.interactive()`.

## Shape
- Corners are concentric with the phone's corners: inner radius = outer radius minus inset, never below 12, capsule when height / 2 is smaller (rules in `tokens.md`).
- Search field, buttons and chips are capsules. Map buttons are 52 circles, Report a 64 circle.
- The resting bottom sheet floats 8 from the sides and bottom. Its bottom corners are concentric with the screen corners; its top corners are 28. Expanded, it meets the screen edges and keeps 28 top corners.
- **Proposal for the screens team:** the instruction panel becomes a floating solid panel, 8 from the sides, just under the status bar, with 28 corners on all sides, instead of a full-width slab behind the status bar. That is how iOS 26 places floating chrome, and it lets the map show at the top corners. Keep the full-width slab only if the screens team finds it needed for the lane row.

## Controls shrink when you move
- Home map: when the sheet is dragged up or its list scrolls, the search capsule shrinks to a 52 search circle at the top right, morphing with spring `morph` (`motion.md`).
- Driving (above 10 km/h): the map button column collapses to Voice and Report; Layers and Locate fold into Report's long-press menu. The bottom trip bar shrinks to arrival time only; tapping it opens the full bar for 6 s.
- Stopped for more than 5 s: everything returns.
- iOS tab bars are not used in Koltar. If a tab bar is ever added, use `.tabBarMinimizeBehavior(.onScrollDown)`.

## Legibility rule: busy map behind glass
A control steps up one level (clear to regular, regular to thick) when any of these is true:
- The route strip, a report pin or a label passes under the control's bounds. Android and iOS: MapLibre's `queryRenderedFeatures` on the control's rectangle for the route, pin and label layers, at most every 500 ms.
- Satellite or terrain imagery is on.
- The phone moves faster than 10 km/h (driving mode).
- The user has Increase Contrast (iOS) or a raised contrast level (Android 14+) on: everything goes to thick, and text-bearing surfaces go to solid.

To stop flicker, a raised control stays raised for at least 2 s after the cause leaves, and the change crossfades over 200 ms. Thick is the top of the glass range; a thick surface that is still not legible goes solid.

## Fallback: solid
Every glass surface has a solid twin with the same shape, edge and shadow. Light: white #FFFFFF. Dark: koltar-700 #2C3137. The driving panel is solid already.

Use the solid twin when:
- **iOS:** Reduce Transparency is on (`@Environment(\.accessibilityReduceTransparency)`), which the system also applies to its own glass; Low Power Mode is on (`ProcessInfo.processInfo.isLowPowerModeEnabled`); or `ProcessInfo.processInfo.thermalState` is `.serious` or `.critical` during a long drive.
- **Android:** the phone runs Android 11 or older (API 30 and below), where backdrop blur is not available; `WindowManager.isCrossWindowBlurEnabled()` returns false (the system turns blur off in battery saver, when the user disables "Allow window-level blurs", or on GPUs that cannot blur), listening with `addCrossWindowBlurEnabledListener`; `PowerManager.isPowerSaveMode()` is true; `PowerManager.getCurrentThermalStatus()` reaches `THERMAL_STATUS_SEVERE`; or the Android 14+ contrast level (`UiModeManager.getContrast()`) is above 0. Note: the window-blur flag is about window blurs, not our in-app blur; we use it as the system's signal that blur is unwelcome right now.
- **Both:** the in-app setting Settings > Map display > Solid controls is on (new row for the screens team; EN "Solid controls", FR "Commandes opaques").
- **Web:** `@supports not (backdrop-filter: blur(1px))`, `prefers-reduced-transparency: reduce`, or `prefers-contrast: more`.

## Implementation

### iOS (SwiftUI, iOS 26)
Use the system's Liquid Glass so Koltar gets the genuine refraction, motion and accessibility behaviour. API names checked against Apple's documentation pages on Dec 29 2026, except where marked.

| Need | API | Status |
|---|---|---|
| Glass behind a control | `func glassEffect(_ glass: Glass = .regular, in shape: some Shape = DefaultGlassEffectShape()) -> some View` (default shape is a capsule) | confirmed |
| Variants | `Glass.regular`, `Glass.clear`, `Glass.identity` | confirmed |
| Tint, press response | `Glass.tint(_ color: Color?)`, `Glass.interactive(_:)` | confirmed |
| Morphing group | `GlassEffectContainer(spacing:content:)` | confirmed |
| Morph identity | `glassEffectID(_:in:)` with a `@Namespace` | name from Apple's index; its page did not load, signature from a secondary reference |
| Merge distant shapes | `glassEffectUnion(id:namespace:)` | secondary reference only |
| Glass buttons | `.buttonStyle(.glass)` (confirmed), `.buttonStyle(.glassProminent)` | `.glass` confirmed; `.glassProminent` from forum threads and references |
| Concentric shapes | `ConcentricRectangle`, `.rect(corners: .concentric(minimum: 12), isUniform: false)`, `containerShape(_:)` | confirmed |
| Accessibility | `@Environment(\.accessibilityReduceTransparency)`, `@Environment(\.colorSchemeContrast)` | standard, not rechecked this pass |

Mapping:
- clear and regular both map to `Glass.regular` with `.interactive()`. Apple's `Glass.clear` is meant for controls over photos and video and needs a dimming layer to stay legible, so Koltar does not use it over the map. Our "clear" level on iOS is the system regular glass on icon-only controls.
- thick maps to `Glass.regular.tint(Color.white.opacity(0.35))` in light and `.tint(Color(koltar700).opacity(0.45))` in dark. How strongly `tint` raises legibility is not documented; QA measures it over the worst map tiles and adjusts the opacity.
- solid is a plain `ConcentricRectangle` (or `RoundedRectangle`) filled with the token colour, with the edge and shadow from this file. No glass effect.
- Put all map buttons in one `GlassEffectContainer(spacing: 12)` so they morph into each other when the column collapses while driving.

```swift
GlassEffectContainer(spacing: 12) {
    VStack(spacing: 12) {
        MapButton("layers").glassEffect(.regular.interactive(), in: .circle)
        MapButton("locate").glassEffect(.regular.interactive(), in: .circle)
    }
}
```

### Android (Jetpack Compose)
Compose's own `Modifier.blur()` and `RenderEffect` (`BlurEffect`) blur a composable's own content, not what lies behind it, so they cannot make glass on their own. Two ways:

1. **Haze** (recommended). `dev.chrisbanes.haze`, Apache License 2.0, by Chris Banes; Android API 24+, blurs on Android 12+ and draws a translucent scrim on Android 11 and below unless asked otherwise. Modules: `haze`, `haze-blur`, `haze-blur-materials`, `haze-glass`; keep every module on the same version. Its current docs (2.3) show the pattern below; earlier 1.x releases used `hazeEffect`/`HazeStyle` instead, so pin the version and check names against it.

```kotlin
val hazeState = rememberHazeState()
Box {
    MapLibreMap(Modifier.fillMaxSize().hazeSource(state = hazeState))
    SearchCapsule(
        Modifier.hazeBlur(
            input = HazeInput.Backdrop(hazeState),
            style = koltarGlass(level = GlassLevel.Regular, dark = isSystemInDarkTheme()),
        )
    )
}
```
`koltarGlass(...)` is our own function that returns the Haze blur style built from this file's blur radius, tint and alpha. Haze's own presets (`HazeMaterials.thin()`, `regular()` and so on) are not used, since their tints are not ours.

   Open check: MapLibre Native draws into a `SurfaceView` or `TextureView`. Haze can only blur what Compose draws, so the map view must be in `TextureView` mode for its pixels to reach the blur (MapLibre's `textureMode` option). Test the frame cost on a mid-range phone; if it is too slow, use option 2 for the map buttons and keep Haze for the sheet.

2. **Snapshot blur** (fallback if Haze plus TextureView is too slow): every 250 ms while the map moves, take MapLibre's snapshot of the area under each control, blur it on a background thread, and draw it as the control's background. Cheaper, slightly late during fast pans.

Fallback order: Haze glass, then tinted glass without blur, then the solid twin. All three are drawn by the same composable, so layout never changes between them.

**Android default for now: tinted glass without blur (`noBlur` in `tokens.json`).** The App team reports that the map behind the panels cannot be blurred yet, so every glass level on Android ships as its `noBlur` version: the level's tint at a slightly higher alpha (light clear 56%, regular 88%, thick 94%; dark 72%, 90%, 95%), a 1 dp top edge highlight (white 70% light, 22% dark) and a vertical white sheen that starts at 6% (4% in dark) and fades out by 60% of the height. Worst-case text contrast is higher than with blur, since the tint is denser (regular: koltar-500 6.14:1 on light, koltar-200 5.47:1 on dark). The `blur` version (Android 12+, Haze) becomes the default once the TextureView test passes; the `solid` twin and its triggers are unchanged.

### Web and mockups
`glass-reference.html` in this folder is the reference: a busy-map backdrop with each level on it, the busy-map step-up, and the solid fallback via `@supports` and the media queries above. The screens team can copy its CSS custom properties and classes into `screens.html`.

## What glass never does
- No blur behind the hero or behind text blocks as decoration, no coloured glows, no halos round the puck or pins.
- No glass on content: the map, the route strip, pins and list rows are content.
- No glass on glass: a sheet that opens over the search capsule replaces it (the capsule morphs into the sheet).
- No sections that fade as you scroll; content scrolls under the glass edges at full strength.

# Koltar motion

Motion in Koltar is springy and direct, the way iOS 26 moves: things follow the finger, settle with a little give, and the element you touched is the one that changes. While the car moves, motion gets calmer: no overshoot, fewer things moving, one thing in focus.

Built from the UI checklist's tips (`../ui-checklist.md`). Never used: sections that fade in on scroll, looping pulses, glows that breathe.

## Springs
One spring is described two ways. iOS: `.spring(response:dampingFraction:)`. Compose: `spring(dampingRatio = ..., stiffness = ...)`. Stiffness is worked out from the response as (2 pi / response)^2, mass 1, so both platforms settle in the same time. Damping fraction and damping ratio are the same number.

| Name | iOS response / damping | Compose stiffness / damping | Used for |
|---|---|---|---|
| snappy | 0.30 / 0.86 | 440 / 0.86 | press release, toggles, chips, small moves |
| standard | 0.40 / 0.85 | 250 / 0.85 | sheet detents, map buttons collapsing, snackbar in and out |
| morph | 0.45 / 0.82 | 195 / 0.82 | a control growing into its sheet and back |
| confirm | 0.32 / 0.55 | 385 / 0.55 | the confirm pulse only |
| driving | 0.35 / 1.0 | 320 / 1.0 | anything that moves above 10 km/h: no overshoot |

iOS 17+ also takes `.spring(duration:bounce:)`; the same springs are roughly duration = response and bounce = 1 - damping (0.14, 0.15, 0.18, 0.45, 0). Use one form throughout the codebase; the table above is the source.

Timed curves, for things that are not physical:

| Name | Duration | Curve | Used for |
|---|---|---|---|
| press | 80 ms | ease-out | pressed state appears |
| crossfade-blur | 180 ms | ease-in-out | icon swaps |
| focus-shift | 200 ms | ease-in-out | staged focus changes, glass level changes |
| sheet-mask | 250 ms | ease-out | sheet content reveal |
| route-reveal | 500 ms | ease-out | route drawing along the road |
| reduce-motion fade | 150 ms | linear | every Reduce Motion replacement |

ease-out = `cubic-bezier(0.2, 0, 0, 1)`; ease-in-out = `cubic-bezier(0.4, 0, 0.2, 1)`. Compose: `CubicBezierEasing(0.2f, 0f, 0f, 1f)` and `CubicBezierEasing(0.4f, 0f, 0.2f, 1f)`.

## The ten tips, applied

### Pulse to confirm
A single pulse says "that landed". It plays once and stops.
- **Report sent:** the sheet closes back into the Report button (see expand below); as it lands, the button scales 1.0 to 1.12 and back with spring `confirm`, together with a success haptic. The new pin drops onto the map with the same pulse, 1.0 to 1.15 to 1.0, anchored at its tip.
- **Route started:** Start scales 0.96 on press, then on release the button pulses once (1.0 to 1.06 to 1.0) as the sheet hands over to the driving panel.
- **Still there / Gone on an alert:** the pressed button pulses once, then the alert sheet leaves.
- Haptics: iOS `.sensoryFeedback(.success, trigger:)`; Android `view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)` (Android 11+, `VIRTUAL_KEY` below).
- Not allowed: a ring that keeps pulsing, a pulse on the puck, a pulse on anything the user did not just touch.

### Expand the same element
The control you tap becomes the thing it opens, so the eye never has to find a new object.
- **Search capsule to search sheet:** the "Where are you going?" capsule grows upward into the full-height search sheet with spring `morph`; its text becomes the focused field in place and the keyboard rises with it. Back reverses it.
- **Report button to report sheet:** the 64 yellow circle widens and rises into the report sheet with spring `morph`; the yellow drains to the sheet surface over the first 120 ms; the seven badges grow out from where the button was. Cancel or a sent report collapses it back into the button.
- **Route time label to route sheet:** tapping an alternative's time label on the map grows that label into the route sheet's header.
- iOS: put the source and the sheet in one `GlassEffectContainer` and give both the same `glassEffectID(_:in:)` so the glass morphs; for full-screen sheets use `.matchedTransitionSource(id:in:)` with `.navigationTransition(.zoom(sourceID:in:))`.
- Compose: `SharedTransitionLayout` with `Modifier.sharedBounds(rememberSharedContentState(key), animatedVisibilityScope)` on the button and the sheet container, `boundsTransform` set to spring `morph`.

### Crossfade icons with blur
When a glyph changes meaning, the old one blurs out as the new one blurs in, in place. 180 ms: outgoing goes opacity 1 to 0, scale 1 to 0.8, blur 0 to 6; incoming the reverse.
- Voice on and off, Locate and Follow, the manoeuvre glyph as each step passes, Start becoming the spinner-free loading strip, play and pause in the voice preview.
- iOS: `.transition(.blurReplace)` on the swapping view, or `.contentTransition(.symbolEffect(.replace))` where a system symbol is used.
- Compose: `AnimatedContent` with `(fadeIn() + scaleIn(initialScale = 0.8f)) togetherWith (fadeOut() + scaleOut(targetScale = 0.8f))` and an animated `Modifier.blur()` from 6.dp to 0 (Android 12+; below that the same transition without blur).
- While driving, the manoeuvre glyph swap also uses spring `driving` for its scale part.

### Rubber band past the edge
Everything we own that drags or scrolls gives way past its end and springs back.
- Formula while dragging past the edge: `offset = (1 - 1 / (x * 0.55 / d + 1)) * d`, where x is how far the finger is past the edge and d is the view's height along the drag. Release: spring `standard` back to the edge (spring `driving` while moving).
- Applies to the bottom sheet past its top and bottom detents, the report sheet, search results, settings, and the route alternatives strip.
- iOS: native `ScrollView` and sheets already do this; use the formula only for custom drags (the bottom sheet if it is ours rather than a system sheet).
- Android: sheets use the formula on an `AnchoredDraggableState`. For lists, Compose's default on Android 12+ is the stretch effect. To keep one feel on both phones, replace it with our rubber band through Compose's custom `OverscrollEffect` support; check the API in the Compose version the app pins (it changed across 1.7 to 1.8).

### Reveal with masks
New content is uncovered by a moving edge, not faded up from nothing.
- **Route drawing along the road:** in route preview, the chosen route strip draws from origin to destination in 500 ms, ease-out, centre line included, as if paint were being laid. Alternatives appear 120 ms later with a 150 ms fade, not drawn. Rerouting redraws only the changed part, from the point where it leaves the old route.
  - Map side: MapLibre can draw part of a line with a line gradient on `line-progress`. Whether MapLibre Native supports animating a trim offset on a line layer is not confirmed. Fallback that works everywhere: update the route's GeoJSON source with a growing slice of the line (about 30 updates over the 500 ms).
- **Sheet content:** when a sheet morphs open, its content is revealed by a clip that grows down from the top edge with the sheet, 250 ms ease-out. Content does not fade or slide in by itself.
- **Undo bar timer:** the dashed timer shortens under a mask from right to left over 5 s, linear.

### Stage the focus
One thing at a time has the driver's attention.
- While driving, the next instruction is the focus. The instruction panel is the only large, solid, high-contrast object; the map buttons collapse to Voice and Report (materials.md); the trip bar shows arrival time only.
- The Then row appears only when the next manoeuvre is within 500 m, sliding down from under the panel with spring `driving`.
- When an alert ahead appears, it takes the bottom of the screen and the trip bar steps aside; the instruction panel stays as it is, because the road still comes first. Only one alert shows at a time; the rest wait in a queue.
- Focus changes take 200 ms. Nothing dims text to show focus: a dimmed label would fall under the contrast floor. Focus is shown by size, position and what is hidden.
- While parked, focus returns to the map and the search capsule.

### Fitts's law
Big targets, near the hand.
- Every control used while moving is at least 64 pt/dp: Report, Voice, End, Still there, Gone, report badges (108 tall tiles), Undo (64 by 48 minimum).
- The Report button sits low on the screen within thumb reach of a phone in a mount.
- **Decided:** driving controls stay on the right edge. In a left-hand-traffic country the driver sits on the right, so a centre-mounted phone is to the driver's left and its right edge is nearest the hand.

### Hick's law
Few choices per screen.
- At most 7 report types (jam, police, accident, hazard, flood, closed, signal). The MMS cyclone warning is official information, not a report, so it is not an eighth choice.
- Alerts offer exactly two answers: Still there and Gone.
- Route preview offers two actions: Leave later and Start.
- Settings rows are grouped so no group shows more than 7 rows at once.

### Doherty threshold
Every tap answers within 400 ms, and visibly within 100 ms.
- Pressed state within 80 ms of touch down, on every control.
- Route request: the moment Go is tapped, the camera fits origin and destination, both pins drop, and the sheet shows the destination and the loading strip: a short koltar-900 tarmac bar whose dashed yellow centre line slides along while the route is computed. When the route arrives it replaces the strip and draws along the road. If the route takes more than 3 s, a line of text appears under the strip ("Still finding the fastest way", FR "Recherche du trajet le plus rapide").
- Report tap: the pin appears and the Undo bar shows at once, before the server answers; a failure later turns the bar into a retry line.
- Search: results update within 250 ms debounce plus network; while waiting, the last results stay in place rather than clearing.

### Tip 10
Left open.

## Shrinking controls
- Home: dragging the sheet up or scrolling its list shrinks the search capsule to a 52 circle with spring `standard`; reaching the top again restores it.
- Driving above 10 km/h: map buttons fold into each other (iOS: one `GlassEffectContainer`, so the glass shapes merge) with spring `driving`; stopping for 5 s unfolds them.

## Reduce Motion
Read the setting: iOS `@Environment(\.accessibilityReduceMotion)`; Android `Settings.Global.ANIMATOR_DURATION_SCALE` equal to 0 ("Remove animations"), read once at start and on resume. Whether Compose's own animations already honour that setting on every API level is not confirmed, so the app reads it itself and branches.

| Motion | With Reduce Motion |
|---|---|
| Springs (all) | 150 ms linear crossfade to the end state |
| Expand the same element | the sheet crossfades in over the control; no growth |
| Crossfade with blur | plain 150 ms crossfade, no scale, no blur |
| Confirm pulse | no scale; haptic only, plus the button colour flashes for 150 ms |
| Route drawing | the whole route appears at once |
| Sheet mask reveal | content crossfades in |
| Loading strip | static strip with the text line from the start |
| Rubber band | kept while the finger drags (it follows the finger); release is critically damped |
| Shrinking controls | swap with a crossfade |
| Camera moves while driving | kept, since the map must follow the car, but with no zoom bounce |

## Where motion is never used
- No section or list item fades in as it scrolls into view.
- No looping animation on the map except the moving car itself (and the loading strip while a route is being found).
- No pulse or glow on the location puck. It rotates with heading and moves; nothing else.

# Koltar visual system

One page on how Koltar looks and moves on iPhone and Android. The detail is in the files listed at the end.

## The look
Koltar follows the iOS 26 design language on both phones: the map runs edge to edge, and every control floats over it as glass, translucent and blurred so the roads show through, with capsule shapes, corners concentric with the screen and spring motion. What stays Koltar's own: the tarmac route strip with its dashed paint-yellow centre line, the koltar greys, paint-yellow for the main action, and our own icons. Backgrounds are cool grey, never cream. Glass is a material for controls, never a glow behind content.

## Glass
Four levels: **clear** (icon-only map buttons over a calm map), **regular** (search capsule, snackbar), **thick** (open sheets, alerts, anything over a busy map) and **solid** (the driving instruction panel and every fallback). A control steps up one level when the route strip, a pin or labels pass under it, when imagery is on, or when the car moves. Every level was checked for its worst case, the darkest route strip under light glass and white labels under dark glass: text on regular glass stays at 5.05:1 or better, and accent-coloured text goes on solid surfaces only.

iOS uses Apple's own Liquid Glass (`glassEffect`, `GlassEffectContainer`). Android uses the Haze library (Apache 2.0) to blur the map behind controls on Android 12+. On Android 11 and older, in battery saver, under heat, with raised contrast, with Reduce Transparency on iOS, or with the in-app "Solid controls" setting, each surface swaps for its solid twin with the same shape, so nothing moves.

## Type and colour
SF Pro (the system font) on iPhone, Inter on Android, tabular figures for every number. Atkinson Hyperlegible is retired. Distance 44, street 24, arrival 28, body 17 pt / 16 sp. Driving text scales with Dynamic Type up to a cap so the panel stays readable; everything else scales freely and wraps, never truncates.

The palette keeps the koltar tokens and adds text-safe shades: flamboyant-ink, lagoon-ink and lagoon-300 from the screens team, plus flamboyant-300 and traffic-stop-dark to fix two dark-mode failures found in this pass. Every text pair is 4.5:1 or better, driving text 7:1 or better, graphics 3:1 or better, with the ratio written next to it.

## Motion
Five springs (snappy, standard, morph, confirm, driving) given as both iOS response and damping and Compose stiffness and damping. The tapped control grows into its sheet; icons swap with a blurred crossfade; drags rubber-band past the edge; the route draws itself along the road; one pulse confirms a sent report; while driving only the next instruction holds focus and nothing overshoots. Every tap shows a response within 80 ms and a result or a skeleton within 400 ms. Reduce Motion swaps each motion for a short crossfade.

## Icons
Added a cyclone glyph, badge and pin (arms spiral clockwise, as cyclones turn south of the equator). The jam badge now uses a koltar-900 glyph (5.98:1; white was 2.80:1). The accident badge is redrawn as one filled car hitting an impact star, so it reads at 40 px. Stroke weight matches SF Symbols at medium weight.

## Still open
- iOS: `glassEffectID`, `glassEffectUnion` and `.glassProminent` are named from secondary references, not Apple's own pages, and how much `Glass.tint` raises legibility is undocumented; QA measures it.
- Android: Haze needs the map in MapLibre's TextureView mode to blur it; the frame cost is untested. Haze's API names changed between 1.x and 2.x; pin the version.
- Map: whether MapLibre Native can animate a line trim for the route reveal is unconfirmed; a GeoJSON fallback is specified.
- Layout questions for the screens team: a floating instruction panel, a "Solid controls" settings row, a short dash for stopped traffic so it does not rely on colour. Driving controls stay on the right edge: the phone sits to the driver's left, so its right edge is nearest the hand.
- Inter's tracking formula and its disambiguation stylistic set need one check against Inter's current documentation.

## Files
| File | What it holds |
|---|---|
| `materials.md` | glass levels, worst-case contrast, edge and shadow, legibility rule, fallbacks, iOS and Android code |
| `tokens.md` | type scale, Dynamic Type, colour tokens, every contrast pair, shape rules |
| `tokens.json` | the same tokens for code generators |
| `motion.md` | springs, durations, the ten tips applied, Reduce Motion |
| `glass-reference.html` | CSS glass classes over a busy map, light, dark and solid fallback |

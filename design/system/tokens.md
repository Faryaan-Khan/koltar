# Koltar tokens: type, colour, contrast

The machine-readable copy is `tokens.json` in this folder. If the two ever differ, fix both in the same change.

## Type

### Families
- **iOS:** the system font (SF Pro). Use `Font.system(...)` and text styles, never a bundled copy: Apple's licence lets SF Pro ship only as the system font on Apple platforms.
- **Android:** Inter 4, variable, bundled in `res/font/` (SIL Open Font License 1.1, free for apps). Inter was drawn for screens and has the same tall x-height and open shapes as SF Pro, so the two apps read alike.
- **Web (live map, admin):** `-apple-system, "Inter", system-ui, sans-serif`.
- **Figures:** tabular on every time, distance and speed, so numbers do not jitter as they count down. iOS: `.monospacedDigit()`. Android: `fontFeatureSettings = "tnum"` on the `TextStyle`. CSS: `font-variant-numeric: tabular-nums`.

**Atkinson Hyperlegible is dropped.** It was a good choice for an Android-only app. Now the app has to feel like iOS on both platforms, and a third family would look foreign next to system menus, alerts and share sheets on iPhone. SF Pro and Inter already separate the glyphs that matter on a dashboard (1, l and I; 0 and O; 6, 8 and 9) at 24 pt and up. One check stays open: Inter's disambiguation stylistic set (believed to be `ss02` in Inter 4; confirm in the font's feature list before using it) can be turned on for the street-name line if testing shows confusion.

**SF Pro Rounded is not used.** Inter has no rounded cut, so the big figures would look different on the two phones. Same shapes on both was judged more important than the softer figures.

### Scale
Sizes are pt on iOS and sp on Android. "Anchor" is the iOS text style the size scales with. "Max" is the largest Dynamic Type or font-scale factor before the size stops growing.

| Role | iOS size/line | Android size/line | Weight | Anchor | Max | Inter tracking |
|---|---|---|---|---|---|---|
| Manoeuvre distance | 44/48 | 44/48 | Bold 700 | largeTitle | 1.35x | -0.022 em |
| Instruction (street) | 24/30 | 24/30 | Semibold 600 | title2 | 1.5x | -0.019 em |
| Arrival time | 28/32 | 28/32 | Bold 700 | title | 1.4x | -0.021 em |
| Speed figure | 24/28 | 24/28 | Bold 700 | title2 | 1.2x | -0.019 em |
| Sheet title | 22/28 | 22/28 | Bold 700 | title2 | none | -0.018 em |
| Headline (row name) | 17/22 | 16/22 | Semibold 600 | headline | none | -0.011 em |
| Body | 17/22 | 16/22 | Regular 400 | body | none | -0.011 em |
| Secondary | 15/20 | 14/20 | Regular 400 | subheadline | none | -0.006 em |
| Label | 13/18 | 13/18 | Semibold 600 | footnote | none | -0.003 em |
| Caption (attribution) | 12/16 | 12/16 | Semibold 600 | caption | 1.6x | 0 |
| Road shield | 12/14 | 12/14 | Bold 700 | caption | 1.3x | 0 |
| Button | 17/22 | 16/22 | Semibold 600 | headline | none | -0.011 em |
| Driving button | 18/24 | 18/24 | Bold 700 | headline | 1.3x | -0.014 em |

Body and headline are 17 on iOS and 16 on Android on purpose: each matches its platform's default reading size, and Inter at 16 sp sits close to SF Pro at 17 pt on screen.

SF Pro sets its own tracking by size, so iOS needs no tracking values. Inter's tracking above comes from the formula Inter's author publishes for its "dynamic metrics" (tracking = -0.0223 + 0.185 x e^(-0.1745 x size), in em); check it against the current Inter documentation once before shipping.

### Dynamic Type and font scale
- **iOS:** fixed sizes scale with `@ScaledMetric(relativeTo: .largeTitle) var distanceSize = 44` (and so on with each anchor). Rows and sheets use the text styles directly (`.font(.body)`). Cap the driving panel with `.dynamicTypeSize(...DynamicTypeSize.accessibility1)` on that view only; everything else scales fully.
- **Android:** `sp` follows the system font scale, including Android 14's non-linear scaling up to 200%. Where the table gives a max, clamp in the composable: `val scale = LocalDensity.current.fontScale.coerceAtMost(1.35f)` and size from it. Lists and sheets are not clamped.
- **Both:** when text grows, containers grow and text wraps. No label is ever cut with an ellipsis. The driving panel moves the distance onto its own line when distance and street no longer fit side by side. Test at iOS AX3 and Android 200%, in French.

## Colour

### Tokens
| Token | Hex | Use |
|---|---|---|
| koltar-900 | #1B1E22 | brand dark, route strip on light map, driving panel, text on light |
| koltar-700 | #2C3137 | dark-mode surfaces, Then row, glass tint in dark |
| koltar-600 | #3A4149 | dark-mode route strip, discs on dark, lane tile in use (was an unnamed value in the spec) |
| koltar-500 | #4B535C | secondary text on light |
| koltar-300 | #8C959E | disabled, alternative routes, outlines; graphics only, never body text |
| koltar-200 | #C9D0D7 | secondary text on dark, dark route casing (was an unnamed value in the spec) |
| koltar-100 | #E6E9EC | dividers, minor roads, switch track off |
| koltar-050 | #F4F6F7 | light app background, cool grey |
| white | #FFFFFF | light surfaces |
| paint-yellow | #F2B728 | route centre line, primary action fill, focus ring on dark |
| paint-yellow-ink | #1B1E22 | text and glyphs on paint-yellow |
| lagoon | #0E8A8C | flood badge, water accent; graphics only |
| **lagoon-ink** | #0B7476 | new: links, selected radio, switch on, any lagoon text on light |
| **lagoon-300** | #5BC0C2 | new: links and selected state on dark |
| flamboyant | #D8432A | accident badge, stopped traffic on light map; graphics only |
| **flamboyant-ink** | #C4381F | new: End button fill, class 3 and 4 banner, over-limit figure on light |
| **flamboyant-300** | #FF8A70 | new: over-limit figure and error text on dark |
| traffic-slow | #F07A1A | slow segments, jam badge fill |
| traffic-stop | #D8432A | stopped segments on the light route strip |
| **traffic-stop-dark** | #FF7A63 | new: stopped segments on the dark route strip |
| report-police | #2E4BC9 | police badge |
| report-signal | #7446C9 | broken-light badge |
| map-land | #EEF1F2 / #14171A | light / dark |
| map-water | #BFDDE4 / #0F2A33 | light / dark |
| map-green | #D6E9D2 / #17261A | light / dark |

The three proposals from the screens spec are adopted as tokens: flamboyant-ink, lagoon-ink and lagoon-300 all pass (numbers below). flamboyant-300 and traffic-stop-dark are added because the checks found two failures in dark mode: red text on koltar-700 (#C4381F gives 2.46:1) and the stopped centre line on the dark route strip (#D8432A on #3A4149 gives 2.34:1).

### Rules
- Text needs 4.5:1 against what is behind it, 7:1 on anything read while driving (instruction panel, Then row, alert title, speed figures). Glyphs, outlines, focus rings and map lines need 3:1.
- The base colours lagoon, flamboyant and traffic-slow are for fills and lines. Text in those hues uses the -ink shade on light and the -300 shade on dark.
- No accent-coloured text sits on glass. Over a busy map the worst case drops below 4.5:1 (see `materials.md`). Accent text goes on solid surfaces only. Accent glyphs on regular or thick glass are fine (3:1 or more).
- Focus: 2 dp koltar-900 ring on light surfaces (16.73:1), 2 dp paint-yellow ring on dark surfaces (9.22:1 on koltar-900, 7.23:1 on koltar-700). paint-yellow on white is 1.81:1 and is never a focus ring.
- Stopped and slow traffic differ by more than colour: orange and red are close in lightness (contrast between them about 1.1:1), so a reader with red-green colour blindness may not tell them apart. Proposal for the map style: the stopped centre line uses a short dash (3 on 3 dp) where slow uses the normal dash. Flagged to the map style owner.

### Contrast, every pair in use
Recomputed with the WCAG 2.x relative-luminance formula (`/tmp/koltar_tools/contrast.py` during this pass). All values are ratio:1.

**Text on light**
| Text | Background | Ratio | Where |
|---|---|---|---|
| koltar-900 | white | 16.73 | body, titles |
| koltar-900 | koltar-050 | 15.43 | app background |
| koltar-900 | map-land | 14.74 | map labels |
| koltar-500 | white | 7.80 | secondary text |
| koltar-500 | koltar-050 | 7.20 | secondary on background |
| koltar-500 | koltar-100 | 6.40 | text on pressed rows |
| flamboyant-ink | white | 5.34 | over-limit figure, errors |
| flamboyant-ink | koltar-050 | 4.93 | errors on background |
| lagoon-ink | white | 5.56 | links, selected |
| lagoon-ink | koltar-050 | 5.13 | links on background |
| lagoon-ink | koltar-100 | 4.57 | link on pressed row |
| paint-yellow-ink | paint-yellow | 9.22 | Start, Go, class 1 and 2 banner |
| white | flamboyant-ink | 5.34 | End button, class 3 and 4 banner |
| white | lagoon-ink | 5.56 | text on a lagoon fill |
| white | report-police | 7.08 | |
| white | report-signal | 6.07 | |

**Text on dark**
| Text | Background | Ratio | Where |
|---|---|---|---|
| white | koltar-900 | 16.73 | driving panel (7:1 met) |
| white | koltar-700 | 13.11 | dark surfaces, Then row (7:1 met) |
| white | koltar-600 | 10.33 | discs, lane tiles |
| koltar-200 | koltar-900 | 10.74 | secondary in the driving panel (7:1 met) |
| koltar-200 | koltar-700 | 8.42 | secondary on dark surfaces |
| koltar-200 | koltar-600 | 6.64 | secondary on discs |
| paint-yellow | koltar-900 | 9.22 | Undo, yellow labels on dark |
| paint-yellow | koltar-700 | 7.23 | |
| lagoon-300 | koltar-700 | 6.10 | links on dark |
| lagoon-300 | koltar-900 | 7.78 | |
| lagoon-300 | map-land dark | 8.36 | |
| flamboyant-300 | koltar-700 | 5.70 | over-limit and errors on dark |
| flamboyant-300 | koltar-900 | 7.27 | over-limit in the driving panel (7:1 met) |
| koltar-900 | lagoon-300 | 7.78 | text on a lagoon-300 fill |

**Attribution over the map** (85% plate, worst case is the route strip under it)
| Text | Plate | Ratio |
|---|---|---|
| koltar-500 | white 85% over koltar-900 | 5.75 |
| koltar-500 | white 85% over map-land | 7.66 |
| koltar-200 | #14171A 85% over white | 7.36 |

**Graphics (3:1)**
| Glyph or line | Behind | Ratio | Where |
|---|---|---|---|
| koltar-900 | traffic-slow | 5.98 | jam badge glyph (was white, 2.80) |
| white | flamboyant | 4.42 | accident badge glyph |
| white | lagoon | 4.17 | flood badge glyph |
| paint-yellow | koltar-900 | 9.22 | cyclone badge glyph, centre line on the light strip |
| paint-yellow | koltar-600 | 5.70 | centre line on the dark strip |
| traffic-slow | koltar-900 | 5.98 | slow centre line, light |
| traffic-slow | koltar-600 | 3.69 | slow centre line, dark |
| traffic-stop | koltar-900 | 3.79 | stopped centre line, light |
| traffic-stop-dark | koltar-600 | 4.04 | stopped centre line, dark |
| koltar-300 | white | 3.04 | outlines, alternative route labels' outline |
| koltar-300 | koltar-700 | 4.31 | lane arrow not in use |
| koltar-500 | koltar-100 | 6.40 | switch thumb off |
| koltar-900 | white | 16.73 | focus ring on light |

**Rejected pairs**
| Pair | Ratio | Replaced by |
|---|---|---|
| white on traffic-slow | 2.80 | koltar-900 glyph |
| white text on flamboyant | 4.42 | flamboyant-ink fill (5.34) |
| lagoon text on white | 4.17 | lagoon-ink (5.56) |
| paint-yellow ring on white | 1.81 | koltar-900 ring |
| traffic-stop on koltar-600 | 2.34 | traffic-stop-dark (4.04) |
| flamboyant-ink text on koltar-700 | 2.46 | flamboyant-300 (5.70) |
| koltar-300 as text on white | 3.04 | koltar-500 (disabled text is exempt, but we do not rely on that) |

## Shape and spacing
- 4 pt/dp grid. Edge inset for floating controls 8; content inset inside surfaces 16.
- Capsules for fields and buttons (radius = height / 2), as iOS 26 draws them.
- Corners are concentric: an inner shape's radius is the outer radius minus the inset between them, never below 12. When that leaves less than height / 2, use a capsule. iOS: `ConcentricRectangle` or `.rect(corners: .concentric(minimum: 12), isUniform: false)` inside a `containerShape`. Android: read the screen's corner from `WindowInsets.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_LEFT)` (Android 12+), else use 24.
- Sheet top corners 28. Floating panels 28. Map buttons 52 circles, Report 64 circle. Snackbar 22.
- Targets at least 48; while driving at least 64.

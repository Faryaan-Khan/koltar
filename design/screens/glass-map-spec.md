# Koltar glass map screens: spec

Companion to `glass-map.html`. iPhone sizes are pt at 393 by 852; the Android home map is dp at 360 by 800, and every other screen maps across one to one with Android text at 16 sp body and 14 sp secondary. Glass levels are the four in `../system/materials.md` (clear, regular, thick, solid); motion names are the springs and curves in `../system/motion.md`; colours are token names from `../system/tokens.md`. Every time, distance, count, date and place in the mockups is example data, not a measured figure.

Mauritius drives on the left and roundabouts go clockwise. The map control column stays on the right edge on every screen, because the phone is mounted to the driver's left and its right edge is nearest the hand.

## Shared parts

| Part | Size | Glass level | Tokens | Motion |
|---|---|---|---|---|
| Map button | 52 circle, 24 glyph, column centred 40 in from the right edge, 12 apart | clear; regular when the route, a pin or a label passes under, or while driving | glyph koltar-900 (white in dark) | press 80 ms to 0.96, release snappy |
| Report button | 64 circle, 28 glyph, 8 from the right edge | none: solid paint-yellow fill | report.svg in koltar-900, glass shadow | press, then confirm pulse when a report lands |
| Search capsule | 56 tall, 8 from the sides, capsule corners; Menu target (48) inside its right end behind a hairline divider | regular; thick when busy | prompt 17 pt semibold, divider koltar-300 at 35% | morph into the search sheet; the Menu target morphs into the menu panel |
| Home and Work shortcuts | 48 tall capsules, side by side, 8 apart; in French the pair needs about 373 of the 377 available, so at larger text each drops its glyph first, then its time (kept in the accessibility label) | regular | name 17 pt semibold, time 15 pt koltar-500 (koltar-200 in dark); a plus glyph in place of the time when not set | press, snappy |
| Resting sheet (place card, route preview, actions) | 8 from sides and bottom, top corners 28, bottom corners 47 (screen corner 55 minus 8) | regular at rest; thick at the large detent | handle 36 by 5, ink-2 at 45% | standard between detents, rubber band past the ends |
| Full sheet (search, route list, leave later, add a stop) | meets the screen edges, top corners 28 | thick | content inset 16 | morph from its source, sheet-mask reveal |
| Floating banner | 8 from the sides, under the status bar, 28 corners | thick | title 17 pt semibold, body 15 pt | standard in and out |
| Instruction panel while driving | 8 from the sides, 28 corners | solid koltar-900 | distance 44 pt bold, street 24 pt semibold, white | driving |
| Tinted fill inside glass (secondary buttons, discs, fields) | as the control | none: koltar-900 at 7% (white at 12% in dark) on the glass, never a second glass layer | | press |
| Primary button | 56 tall capsule | none: solid | paint-yellow fill, koltar-900 17 pt semibold; only Go and Start | press, confirm pulse on Start |
| Strong secondary button | 56 tall capsule | none: solid | koltar-900 fill, white 17 pt semibold (Save planned drive, selected chip, selected segment) | press |
| Attribution | 12 pt semibold | 85% plate, not glass | koltar-500 on white 85% (koltar-200 on #14171A 85% in dark) | none |
| Location puck | 44 | none | location-puck.svg; ghosted to 45% when the fix is old | rotates with heading; no pulse, no halo |

Text on glass is neutral only (ink and ink-2). Accent colours appear on glass as glyphs or fills, never as text; that is why Delete in the saved place actions keeps a neutral label with a flamboyant glyph. French text runs about 20% longer, so no label has a line limit or an ellipsis; containers grow and text wraps.

## Home map, light

- Components: full-bleed map, puck, report pins (pin-*.svg, tip on the point), Layers (top right), Locate and Report (above the shortcuts), attribution (bottom left), Home and Work shortcuts, search capsule with a Menu target at its right end.
- Glass: Layers and Locate clear; shortcuts and capsule regular. Any of them steps up one level while the route strip, a pin or a label lies under its bounds (MapLibre queryRenderedFeatures on the control's rectangle, at most every 500 ms), holds it for 2 s, and crossfades the change over 200 ms (focus-shift).
- Motion: capsule tap, morph into the search sheet. Menu target opens the main menu panel. Locate tapped twice switches to follow mode, its glyph swapping with crossfade-blur.
- States: Home or Work not set shows a plus glyph in place of the time, with "Set home" or "Set work" as its accessibility label. A text label there would not fit: in French, “Domicile” plus “Définir le domicile” runs to about 290 pt against 184 pt for the capsule. Drive times need a connection until offline routing in v0.6.0.
- No resting sheet on the home map: the floating capsule, with the Menu target inside it, and the two shortcut capsules are all there is over the map, so nothing shrinks when a sheet is dragged here. The 52 search circle rule in materials.md and motion.md does not apply to the home map.

## Home map, dark

- Same components and sizes. Dark map tokens (land #14171A, water #0F2A33, green #17261A, roads #30363C); dark glass tints (clear koltar-700 at 62%, regular at 84%, thick at 92%), dark edge and shadow.
- Theme switch crossfades over 200 ms. Report keeps paint-yellow with a koltar-900 glyph.

## Home map, Android

- Same layout as the iPhone, with Inter 4 bundled: body 16 sp, secondary 14 sp, labels 13 sp. Status bar 32 dp, drawn edge to edge. Gesture handle in place of the home indicator.
- Glass by Haze over MapLibre in TextureView mode, levels from our own koltarGlass function. Solid twin on Android 11 and older, battery saver, thermal status severe, raised contrast, or Solid controls on.
- Back: system back, with predictive back on Android 14+, reverses the morph of whatever sheet is open; from the home map it leaves the app. The search sheet has no Cancel text button on Android; back.svg sits at the field's left end.
- Screen corner from WindowInsets.getRoundedCorner (Android 12+), else 24 dp, for any concentric corner.

## Search, empty

- Components: thick full sheet from 8 under the status bar; field (56, tinted fill, 2 pt koltar-900 focus ring); Cancel text button (iOS only); five category discs (52) with labels; Home and Work rows (64); Recent heading (17 pt semibold, sentence case); recent rows (64); system keyboard with the return key set to search.
- Categories: Petrol, Parking, Hospital, Pharmacy, Supermarket, in that order, no more than six ever. They fit the width at 76 apart in English. Labels may wrap to two lines; “Station-service” breaks after its hyphen. “Supermarché” is about 80 pt at 13 pt semibold, wider than the 76 column, so in French each column grows to its label plus 8 and the row scrolls and rubber-bands, as it does at large text sizes.
- Motion: opens by morph from the capsule, content revealed by sheet-mask. Dragging the list lowers the keyboard (iOS scrollDismissesKeyboard, Android imeNestedScroll). Cancel or back reverses the morph.
- Recents are kept on the phone only and removed with touch and hold.

## Search, typing

- Components: field with typed text and Clear (20 disc, white close glyph, 48 target); result rows (64) with a type glyph in a 40 disc, name with the typed part in semibold, type and area in 15 pt, distance in 15 pt semibold.
- Behaviour: 250 ms debounce, Mauritius and Rodrigues only, previous results stay until new ones arrive. Names as signed in OpenStreetMap (name, and name:fr in French where present); the type line is translated.
- Pressed row: tinted fill for the length of the press. Tap: morph from the row into the place card.

## Place card

- Components: resting sheet with name (22 pt bold), type and area (15 pt), drive time and distance (17 pt), opening hours when OSM has opening_hours, Close (32 tinted circle, 48 target), Go (primary), Save (tinted capsule with star.svg), Share (tinted 56 circle with share.svg).
- Width: Go keeps at least 128. In French “Enregistrer” with its star takes about 177, which would squeeze Go to about 90, so Save drops its label and becomes a 56 tinted circle like Share, keeping “Enregistrer” as its accessibility label.
- Glass: regular at rest, thick at the large detent.
- Motion: morph from the tapped row or map label; camera moves on standard; place pin drops on snappy. Save: star crossfade-blur to filled, one confirm pulse on the button, success haptic. Close or a downward flick reverses the morph.
- Hours line hidden when OSM has none. Phone number shown as a row at the large detent when OSM has one.

## Long-press pin menu

- Trigger: 500 ms touch and hold on the map, parked only. Pin drops on snappy with a light haptic.
- Components: menu (thick, 24 corners, at least 260 wide, as wide as its longest French label); header with street and locality (17 pt semibold) and "Dropped pin" with the distance (15 pt); three 52 tall rows with glyph and 17 pt label.
- Motion: menu scales 0.8 to 1 from the pin's tip on snappy; tapping outside reverses it and the pin lifts away.
- Placement: the side of the pin with room, never over the right-edge column.

## Route preview, map

- Components: top bar (regular, back target 48, From and To with origin and destination dots); Layers and the list button on the right edge; chosen route as the tarmac strip (8 pt koltar-900, 2.5 pt paint-yellow dash 7 on 7 off, orange where slow, red short dash where stopped); alternatives (7 pt koltar-300, white edge); time labels on the map (chosen: koltar-900 fill, white 15 pt bold; others: white fill, koltar-900 text, 1.5 pt koltar-300 outline); report pins at 80%; resting sheet (regular) with arrival time, summary, reason, report count with 24 pt badges, Leave later and Start.
- Motion: route-reveal 500 ms for the chosen route, alternatives fade in 120 ms later over 150 ms; tapping an alternative swaps the strip on snappy; tapping the chosen time label morphs it into the sheet header. While the route loads, the loading strip shows in the sheet; after 3 s the line "Still finding the fastest way" appears under it.
- Two actions only: Leave later and Start (Hick's law).

## Route preview, list

- Components: thick sheet at the large detent; title (22 pt bold) and a Map capsule; one row per route, at least 96 tall, hairline dividers, no card: selection mark (28; selected koltar-900 with white check, others a 2 pt koltar-300 ring), drive time 22 pt bold, "Fastest" 15 pt semibold beside the best, arrival time with main road and distance (15 pt), reports on that route as 22 pt badges with names (15 pt); Leave later and Start pinned at the bottom.
- More than three reports collapse to the count. No reports shows "No reports on this route".
- Motion: list button opens the sheet on standard; selecting a row swaps the strip on snappy; Map returns to the map view on standard.

## Leave later and arrive by

- Components: thick sheet, title, Close; segmented controls (48 tall) Leave at / Arrive by and Today / Tomorrow, with a date row for later days that opens the system date picker; wheel time picker in 5 minute steps; one result line (15 pt); Save planned drive (koltar-900 capsule, full width).
- The result line calls the time an estimate until v0.5.0 brings traffic history; no figure is presented as a prediction.
- Motion: morph from the Leave later button; segments slide on snappy; save gives one confirm pulse and morphs back into the button.

## Add a stop, during a drive

- Components: instruction panel (solid), collapsed map buttons (Voice regular, Report), thick sheet with title and Close (64 target), category chips (Petrol, Parking, Food; 56 tall, 64 hit area; chosen koltar-900), up to four results along the route, each a 72 tall row with name, distance ahead, side of the road and added time, and an Add capsule; one line that search opens when the car is stopped.
- Chip widths: the three chips share the row in equal thirds (about 115 each). In French, “Station-service”, “Parking” and “Repas” with glyphs would need about 440, so a label that does not fit wraps to two lines inside its capsule and that chip drops its glyph. The row never scrolls while the car moves.
- Side of the road: "on your side" means the left-hand side in the direction of travel, so the stop needs no turn across oncoming traffic. A station on the right still shows, and its added time includes the right turn across traffic.
- Map: matching stations as koltar-900 32 discs with a white petrol glyph and a white 2 pt edge.
- Motion: everything on spring driving while the car moves (no overshoot). Adding a stop redraws only the changed part of the route (route-reveal from the point of change) and closes the sheet into the trip bar.
- One stop per trip in v1; it can be removed from drive details.

## Saved places

- Components: page on koltar-050, plain white list; Back and Add as 44 regular glass circles; title 28 pt bold; rows 72 tall (glyph in 40 koltar-050 disc, name 17 pt semibold, area 15 pt koltar-500, More target 48); one footer line.
- Home and Work always first. Touch and hold lifts a row (scale 1.02, glass shadow) to reorder; the list rubber-bands at its ends.
- Places stay on the phone (no account in v1).

## Saved place actions

- Components: koltar-900 scrim at 30%; resting sheet (thick) with name and area; five rows (56 tall): Rename, Set as Home, Set as Work, Share location, Delete; Cancel (tinted, full width).
- Delete removes at once and shows the Undo bar for 5 s. Set as Home and Set as Work hide on the place that already holds that role.
- Motion: morph from the More button; Cancel reverses it.

## Planned drives

- Components: same page frame as Saved places; rows 96 tall with calendar glyph, day and arrive-by or leave-at time (17 pt semibold), destination (17 pt), computed leave or arrival time (15 pt koltar-500); one footer line.
- Swipe left reveals Delete (flamboyant-ink, solid, white 17 pt semibold, 88 wide); full swipe deletes and shows the Undo bar. Tap opens the Leave later sheet to edit.
- Empty state: one line pointing to Leave later. Leave-by reminders arrive with v0.5.0 and are not drawn here.

## No signal

- Components: thick banner (no-signal glyph, title, two lines); Layers moves below it on standard; shortcuts drop their times.
- Map keeps working from the offline tiles. Report pins and traffic colouring are removed while offline. New reports queue and send by themselves when the connection returns.
- Until v0.6.0, Go and Start show one line saying routes need a connection.

## No GPS

- Components: thick banner (location-off glyph, title, two lines, Location settings capsule when the cause is the permission or Location Services); ghosted puck at 45% with the fix's age as a map label.
- Report is disabled without a fix and says why in a one-line snackbar.
- Motion: when a fix returns, the puck crossfades to full strength (focus-shift) and moves on standard; the banner leaves on standard. No pulse at any point.

## Strings

French typography: no-break space before ? ! : and inside « »; decimal comma ("11,8 km"); numbers and times formatted by the locale, not inside the string. Place names stay as signed (OSM name, or name:fr when present); "Port Louis" in English, "Port-Louis" in French. Names already in `spec.md` (where_to, shortcut_home, cancel, start, leave_later and the like) keep their existing keys and are repeated here only where this screen set uses them.

### Home map (all three)

| Name | English | Français |
|---|---|---|
| where_to | Where are you going? | Où allez-vous ? |
| cd_menu | Menu | Menu |
| shortcut_home | Home | Domicile |
| shortcut_work | Work | Travail |
| shortcut_minutes | %1$d min | %1$d min |
| cd_set_home | Set home | Définir le domicile |
| cd_set_work | Set work | Définir le travail |
| cd_map_layers | Map layers | Couches de la carte |
| cd_locate | Show my location | Afficher ma position |
| cd_report | Report | Signaler |
| osm_attribution | © OpenStreetMap contributors | © les contributeurs d’OpenStreetMap |
| map_label_port_louis | Port Louis | Port-Louis |

### Search

| Name | English | Français |
|---|---|---|
| search_placeholder | Search places in Mauritius | Rechercher un lieu à Maurice |
| cancel | Cancel | Annuler |
| cd_clear | Clear | Effacer |
| cat_petrol | Petrol | Station-service |
| cat_parking | Parking | Parking |
| cat_hospital | Hospital | Hôpital |
| cat_pharmacy | Pharmacy | Pharmacie |
| cat_supermarket | Supermarket | Supermarché |
| recent_heading | Recent | Récents |
| place_area_minutes | %1$s, %2$d min | %1$s, %2$d min |
| place_supermarket | Supermarket | Supermarché |
| place_roundabout_on | Roundabout on the %1$s | Rond-point sur la %1$s |
| place_mall | Shopping centre | Centre commercial |
| place_bus_station | Bus station | Gare routière |
| place_town | Town | Ville |
| place_type_area | %1$s, %2$s | %1$s, %2$s |
| search_no_results | No places found in Mauritius for “%1$s”. | Aucun lieu trouvé à Maurice pour « %1$s ». |
| recent_remove | Remove from recents | Retirer des récents |

Example data in the mockups: Rose-Hill, Ebène, Caudan Waterfront, Bagatelle Mall, Flic en Flac beach (FR "plage de Flic en Flac" only if OSM has name:fr), Jumbo Phoenix, Phoenix roundabout, Phoenix Mall, Phoenix bus terminal, Vacoas-Phoenix.

### Place card

| Name | English | Français |
|---|---|---|
| place_time_distance | %1$d min, %2$s km | %1$d min, %2$s km |
| place_open_until | Open until %1$s | Ouvert jusqu’à %1$s |
| place_closed_opens | Closed, opens at %1$s | Fermé, ouvre à %1$s |
| go | Go | Y aller |
| save | Save | Enregistrer |
| saved | Saved | Enregistré |
| share | Share | Partager |
| cd_close | Close | Fermer |

### Long-press pin menu

| Name | English | Français |
|---|---|---|
| pin_dropped_distance | Dropped pin, %1$s km away | Repère placé, à %1$s km |
| pin_drive_here | Drive here | Conduire jusqu’ici |
| pin_save_place | Save place | Enregistrer le lieu |
| pin_report_map_issue | Report a map issue here | Signaler une erreur de carte ici |

Example data: "Royal Road, Beau Bassin", 2.6 km.

### Route preview, map and list

| Name | English | Français |
|---|---|---|
| route_from | From | De |
| route_to | To | À |
| arrival_label | arrival | arrivée |
| route_summary | %1$d min, %2$s km, via %3$s | %1$d min, %2$s km, par la %3$s |
| route_summary_named | %1$d min, %2$s km, via %3$s | %1$d min, %2$s km, par %3$s |
| route_reason_fastest_slower | Fastest now, %1$d min slower than usual at %2$s | Le plus rapide en ce moment, %1$d min de plus que d’habitude à %2$s |
| route_reports, one | %1$d report on this route | %1$d signalement sur ce trajet |
| route_reports, other | %1$d reports on this route | %1$d signalements sur ce trajet |
| route_no_reports | No reports on this route | Aucun signalement sur ce trajet |
| route_loading_slow | Still finding the fastest way | Recherche du trajet le plus rapide |
| cd_route_list | Show routes as a list | Afficher les trajets en liste |
| routes_to | Routes to %1$s | Trajets vers %1$s |
| route_map | Map | Carte |
| route_fastest | Fastest | Le plus rapide |
| route_arrive_at | Arrive %1$s | Arrivée à %1$s |
| route_via_distance | via %1$s, %2$s km | par la %1$s, %2$s km |
| route_via_distance_named | via %1$s, %2$s km | par %1$s, %2$s km |
| list_and | %1$s, %2$s | %1$s, %2$s |
| leave_later | Leave later | Partir plus tard |
| start | Start | Démarrer |
| report_accident | Accident | Accident |
| report_jam | Traffic jam | Embouteillage |
| report_police | Police | Police |

Example data: Rose-Hill to Caudan, Port Louis; 08:36, 21 min, 11.2 km via M1; 24 min via A1, 9.6 km; 27 min via Moka, 13.8 km; slow traffic at Pailles. The "_named" variants drop the article for a named road ("par Moka").

### Leave later and arrive by

| Name | English | Français |
|---|---|---|
| leave_later_title | Leave later | Partir plus tard |
| leave_at | Leave at | Partir à |
| arrive_by | Arrive by | Arriver avant |
| day_today | Today | Aujourd’hui |
| day_tomorrow | Tomorrow | Demain |
| day_pick | Choose a day | Choisir un jour |
| leave_result_leave | Leave around %1$s. The drive time is an estimate and is checked again before you go. | Départ vers %1$s. La durée du trajet est une estimation, vérifiée de nouveau avant le départ. |
| leave_result_arrive | Arrive around %1$s. The drive time is an estimate and is checked again before you go. | Arrivée vers %1$s. La durée du trajet est une estimation, vérifiée de nouveau avant le départ. |
| save_planned_drive | Save planned drive | Enregistrer le trajet prévu |

### Add a stop

| Name | English | Français |
|---|---|---|
| instr_keep_left_toward | Keep left toward %1$s | Serrez à gauche vers %1$s |
| add_stop_title | Add a stop | Ajouter un arrêt |
| stop_cat_petrol | Petrol | Station-service |
| stop_cat_parking | Parking | Parking |
| stop_cat_food | Food | Repas |
| stop_heading_petrol | Petrol stations along your route | Stations-service sur votre trajet |
| stop_heading_parking | Parking along your route | Parkings sur votre trajet |
| stop_heading_food | Places to eat along your route | Restauration sur votre trajet |
| stop_place_petrol | Petrol station, %1$s | Station-service, %1$s |
| stop_ahead_your_side | %1$s km ahead, on your side, adds %2$d min | À %1$s km, de votre côté, %2$d min de plus |
| stop_ahead | %1$s km ahead, adds %2$d min | À %1$s km, %2$d min de plus |
| stop_add | Add | Ajouter |
| stop_search_when_stopped | Search opens when the car is stopped. | La recherche s’ouvre quand le véhicule est à l’arrêt. |
| cd_voice_on | Voice on | Voix activée |

Example data: 800 m, Port Louis, Coromandel, 1.4 km and 2 min, 4.9 km and 4 min.

### Saved places and actions

| Name | English | Français |
|---|---|---|
| saved_places_title | Saved places | Lieux enregistrés |
| cd_back | Back | Retour |
| cd_add_place | Add a place | Ajouter un lieu |
| cd_more_actions | More actions for %1$s | Plus d’actions pour %1$s |
| saved_footer | Saved places are kept on this phone only. Touch and hold a place to change the order. | Les lieux enregistrés restent uniquement sur ce téléphone. Touchez longuement un lieu pour changer l’ordre. |
| action_rename | Rename | Renommer |
| action_set_home | Set as Home | Définir comme domicile |
| action_set_work | Set as Work | Définir comme travail |
| action_share_location | Share location | Partager la position |
| action_delete | Delete | Supprimer |
| deleted_place | You deleted %1$s from saved places. | Vous avez supprimé %1$s de vos lieux enregistrés. |
| undo | Undo | Annuler |

Example data: Home (Rose-Hill), Work (Ebène), Caudan Waterfront, Bagatelle Mall, Flic en Flac beach, Gym (a name the user typed; never translated).

### Planned drives

| Name | English | Français |
|---|---|---|
| planned_title | Planned drives | Trajets prévus |
| cd_plan_drive | Plan a drive | Prévoir un trajet |
| planned_arrive_by | %1$s, arrive by %2$s | %1$s, arrivée avant %2$s |
| planned_leave_at | %1$s, leave at %2$s | %1$s, départ à %2$s |
| planned_leave_around | Leave around %1$s | Départ vers %1$s |
| planned_arrive_around | Arrive around %1$s | Arrivée vers %1$s |
| planned_tomorrow | Tomorrow | Demain |
| planned_footer | Tap a drive to change its time or place. | Touchez un trajet pour modifier l’heure ou la destination. |
| planned_empty | No planned drives yet. Choose Leave later on any route to plan one. | Aucun trajet prévu pour l’instant. Choisissez Partir plus tard sur un trajet pour en prévoir un. |
| action_delete | Delete | Supprimer |

Dates come from the locale's formatter: "Friday 2 January" in English, "Vendredi 2 janvier" at the start of a French line (lower case inside a sentence). Example data: tomorrow 08:30 to Work, Ebène; Friday 2 January 10:00 to Jumbo Phoenix; Sunday 4 January 07:00 to Flic en Flac beach.

### No signal and No GPS

| Name | English | Français |
|---|---|---|
| offline_title | No mobile signal or Wi-Fi | Pas de réseau mobile ni de Wi-Fi |
| offline_body | The map still works. Reports and live traffic are paused, and your reports will send when you are back online. | La carte fonctionne toujours. Les signalements et le trafic en direct sont en pause, et vos signalements partiront dès le retour du réseau. |
| offline_route_needs_connection | Routes need a connection for now. | Les itinéraires nécessitent une connexion pour le moment. |
| report_queued | Your report is saved and will send when you are back online. | Votre signalement est enregistré et partira dès le retour du réseau. |
| nogps_title | Can’t find your location | Impossible de trouver votre position |
| nogps_body | Showing where you were %1$d min ago. Move away from tall buildings, or check that Location is on. | Affichage de votre position d’il y a %1$d min. Éloignez-vous des grands bâtiments, ou vérifiez que la localisation est activée. |
| nogps_settings_ios | Location settings | Réglages de localisation |
| nogps_settings_android | Location settings | Paramètres de localisation |
| nogps_age | %1$d min ago | il y a %1$d min |
| nogps_report_needs_fix | Reports need your location. Try again once it is found. | Un signalement a besoin de votre position. Réessayez une fois qu’elle est trouvée. |

## Glyphs used that are not in ../icons/ yet

Drawn inline in the mockup in the icon set's style (24 grid, 2 pt stroke, round caps and joins, currentColor), and needed as files by the icon team: menu, petrol, parking, hospital, pharmacy, supermarket, food, place pin, bus, shopping bag, roundabout (place type), town, plus, more (three dots), pencil, trash, calendar, flag (map issue), drive-here, no-signal, location-off, check, list, map, clock. The dropped pin and the destination pin (koltar-900 drop with a white edge and a paint-yellow centre) are drawn inline too and want files beside pin-*.svg.

## Decided (Dec 30, design lead)

- Home map: the floating capsule with the Menu target inside its right end, and no resting sheet. The capsule-shrinks-when-the-sheet-is-dragged rule no longer applies to the home map; materials.md and motion.md still state it and need the same change.
- Search prompt: “Where are you going?” / « Où allez-vous ? », replacing the two-word “Where to?”. The key stays where_to.
- Petrol category: “Petrol” / « Station-service ».
- Map controls stay on the right edge. Mauritius drives on the left, so a centre-mounted phone sits to the driver’s left and its right edge is nearest the hand.

## Open questions

- Leave later before v0.5.0: the result line uses the routing engine's normal drive time and says it is an estimate. Confirm the App team is fine with no traffic-aware figure until then.
- Add a stop while moving: chips and rows meet the 64 target rule, but the sheet still asks for attention at speed. Proposal: above 30 km/h, only the chips and the first result show, and the voice reads the first result. Needs App and safety review.
- Delete in the actions sheet keeps a neutral label because accent text is not allowed on glass. If the iOS convention of a red Delete label matters more, the actions sheet goes solid (white, koltar-700 in dark) so flamboyant-ink text can sit on it.
- Android search: back.svg inside the field replaces Cancel. Confirm with the App team that predictive back covers every exit from the sheet.
- No signal: should report pins stay on the map, greyed, rather than be removed while offline? Removing them avoids showing stale hazards as current; greying keeps context.

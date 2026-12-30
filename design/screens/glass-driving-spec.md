# Koltar driving screens in glass: spec

Companion to `glass-driving.html`. Sizes are pt on iPhone and dp on Android; text sizes are pt and sp. Colour names are tokens from `../system/tokens.md`, glass levels are the four in `../system/materials.md` (clear, regular, thick, solid), and motion names are the springs and timed curves in `../system/motion.md`. Icons are files in `../icons/` unless a line says the glyph is drawn inline for now.

Figures in the mockups (times, distances, speeds, counts, coordinates, bulletin text) are example data. Values that change at run time are shown with an example in the tables and come from the formatter, not the string.

French typography: a no-break space (U+00A0) sits before ? ! : and inside « », and it is already in the French strings below. French uses the decimal comma (13,6 km) and ordinals 1re, 2e, 3e. Place names follow OSM `name:fr` where it exists, so Port Louis is Port-Louis in French.

## Turn-by-turn

### Turn-by-turn at Phoenix roundabout, English

- Components: Floating solid instruction panel with manoeuvre glyph, distance, instruction, lane row; Then capsule (solid koltar-700); Voice map button, Report button; Speed limit sign and current speed disc; Trip capsule (arrival time); OSM attribution; Route strip 16 pt, report pin, location puck.
- Tokens: koltar-900 panel, koltar-700 Then row, koltar-600 lane in use, paint-yellow lane ring and Report, flamboyant sign ring, koltar-900 route strip with paint-yellow centre line (9 on 9 off). The km/h unit and the "arrival" label use glass-ink, not glass-ink-2: koltar-500 on regular glass is 5.15:1 and on thick 6.37:1 in the worst case, under the 7:1 floor for text read while driving; koltar-900 gives 11.05:1 and 13.66:1.
- Glass: solid for panel, Then row; regular for Voice, current speed; thick for trip capsule (regular stepped up, driving).
- Motion: driving spring for the Then row and anything that moves; crossfade-blur for the manoeuvre glyph; morph from trip capsule to Drive details; press 80 ms on every control.
- Example values shown: 08:42 arrival, 300 m, limit 80, speed 72 (example data).

| English | Français |
|---|---|
| 300 m | 300 m |
| Take the 2nd exit onto M1 | Prenez la 2e sortie vers la M1 |
| Then keep left toward Port Louis | Puis serrez à gauche vers Port-Louis |
| arrival | arrivée |
| © OpenStreetMap contributors | © les contributeurs d’OpenStreetMap |
| km/h | km/h |
| Speed limit %1$d km/h | Limitation à %1$d km/h |
| Current speed %1$d km/h | Vitesse actuelle %1$d km/h |
| Use the left lane | Prenez la voie de gauche |
| Voice on | Voix activée |
| Report | Signaler |
| Arrival at 08:42, opens drive details | Arrivée à 08:42, ouvre les détails du trajet |

### Turn-by-turn in French, over the speed limit

- Components: As English turn-by-turn; Current speed disc, speeding state.
- Tokens: as English, plus flamboyant ring, flamboyant-300 figure, koltar-200 unit on koltar-900.
- Glass: solid for panel, Then row, speeding disc; regular for Voice; thick for trip capsule.
- Motion: focus-shift (200 ms) for the disc changing state; otherwise as English.
- Example values shown: limit 80, speed 92 (example data).

| English | Français |
|---|---|
| 300 m | 300 m |
| Take the 2nd exit onto M1 | Prenez la 2e sortie vers la M1 |
| Then keep left toward Port Louis | Puis serrez à gauche vers Port-Louis |
| arrival | arrivée |
| © OpenStreetMap contributors | © les contributeurs d’OpenStreetMap |
| Speed limit %1$d km/h | Limitation à %1$d km/h |
| Current speed %1$d km/h | Vitesse actuelle %1$d km/h |
| Over the speed limit | Au-dessus de la limitation |

### Turn-by-turn on Android, dark map

- Components: As iPhone turn-by-turn, Android status bar and gesture handle.
- Tokens: map-land dark #14171A, koltar-600 route strip, koltar-200 casing, koltar-700 glass tint, Inter 4.
- Glass: solid for panel, Then row; regular for Voice, current speed; thick for trip capsule. Solid twin fallback as in materials.md.
- Motion: Compose springs from motion.md: driving (stiffness 320, damping 1.0) for the Then row; AnimatedContent crossfade-blur for the glyph.
- Example values shown: as English.

| English | Français |
|---|---|
| 300 m | 300 m |
| Take the 2nd exit onto M1 | Prenez la 2e sortie vers la M1 |
| Then keep left toward Port Louis | Puis serrez à gauche vers Port-Louis |
| arrival | arrivée |
| © OpenStreetMap contributors | © les contributeurs d’OpenStreetMap |

### Speed limit sign and current speed, four states

- Components: Speed limit sign; Current speed disc, normal and speeding, light and dark.
- Tokens: flamboyant ring, koltar-900, flamboyant-300, koltar-200.
- Glass: regular for the normal disc; solid for the speeding disc and the sign.
- Motion: focus-shift (200 ms) between states; no blinking.
- Example values shown: 80, 72, 92 (example data).

| English | Français |
|---|---|
| km/h | km/h |
| Speed limit %1$d km/h | Limitation à %1$d km/h |
| Current speed %1$d km/h | Vitesse actuelle %1$d km/h |
| Over the speed limit | Au-dessus de la limitation |

## Drive details, overview and rerouting

### Drive details, opened from the arrival time

- Components: Thick glass sheet with handle; Arrival, time left, destination; Route strip with report badges; Rows: Share drive, Add a stop, Route overview, Sound; End capsule.
- Tokens: koltar-900 strip, paint-yellow centre line, badge-jam and badge-accident, flamboyant-ink End.
- Glass: thick for sheet; solid for instruction panel, End; regular for current speed.
- Motion: morph from the trip capsule; sheet-mask for content; driving spring to close after 6 s while moving; rubber band past the top detent.
- Ending a drive: while the car moves, End lives only in this sheet, so ending takes two taps (trip capsule, then End) and a stray touch cannot end the drive. Once the car has been stopped for 5 s, the trip capsule widens into the full trip bar (arrival, time left, End as a 64 flamboyant-ink capsule), so ending takes one tap. End never asks for confirmation.
- Example values shown: 08:42, 19 min, 13.6 km, 2 reports (example data).

| English | Français |
|---|---|
| arrival | arrivée |
| 19 min left, 13.6 km | Encore 19 min, 13,6 km |
| Caudan Waterfront, Port Louis | Caudan Waterfront, Port-Louis |
| via M1 | par la M1 |
| 2 reports on your route | 2 signalements sur votre trajet |
| Share drive | Partager le trajet |
| Add a stop | Ajouter un arrêt |
| Petrol, parking or food on the way | Station-service, parking ou repas en chemin |
| Route overview | Vue d’ensemble du trajet |
| Sound | Son |
| Voice on | Voix activée |
| End | Arrêter |
| 2.4 km | 2,4 km |
| Continue on M1 | Continuez sur la M1 |

### Route overview while driving

- Components: Compact solid instruction panel; Whole-route map with passed part, report pins, puck, destination; Thick bottom bar with arrival and Re-centre.
- Tokens: koltar-300 passed route, koltar-900 strip, traffic-slow centre line, koltar-900 Re-centre.
- Glass: solid for compact panel, Re-centre; thick for bottom bar.
- Motion: standard spring for the camera fit; driving spring for the panel changing size; auto-return after 10 s.
- Example values shown: as Drive details.

| English | Français |
|---|---|
| 2.4 km | 2,4 km |
| Continue on M1 | Continuez sur la M1 |
| arrival | arrivée |
| 19 min left, 13.6 km | Encore 19 min, 13,6 km |
| Re-centre | Recentrer |
| © OpenStreetMap contributors | © les contributeurs d’OpenStreetMap |

### Faster route offer

- Components: Compact panel; Map with current and offered routes and a time label; Offer card with timer, two buttons.
- Tokens: traffic-stop short dash, koltar-300 alternative, paint-yellow primary, koltar-900 timer.
- Glass: thick for card; solid for compact panel; regular for current speed.
- Motion: standard spring for the camera; driving spring for the card in and out; timer mask linear 10 s; confirm pulse on the pressed button, then the new route draws with route-reveal from the point where it leaves the old one.
- Example values shown: 6 min saved (example data).

| English | Français |
|---|---|
| Faster route found | Trajet plus rapide trouvé |
| It saves 6 min by going through Rose-Hill and Beau Bassin. An accident is slowing the M1 at Pailles. | Vous gagnez 6 min en passant par Rose-Hill et Beau Bassin. Un accident ralentit la M1 à Pailles. |
| Take faster route | Prendre ce trajet |
| Keep my route | Garder mon trajet |
| 6 min faster | 6 min de moins |
| 2.4 km | 2,4 km |
| Continue on M1 | Continuez sur la M1 |
| © OpenStreetMap contributors | © les contributeurs d’OpenStreetMap |

### Sound quick sheet

- Components: Sound sheet with three rows and a check; Voice button (source of the morph).
- Tokens: koltar-900 text and check, koltar-500 secondary text.
- Glass: thick for sound sheet.
- Motion: morph from and back to the Voice button; crossfade-blur on the button glyph; driving spring for the auto-close.

| English | Français |
|---|---|
| Sound | Son |
| Voice on | Voix activée |
| Every turn and every alert | Chaque instruction et chaque alerte |
| Alerts only | Alertes seulement |
| Reports, cameras and warnings, without the turns | Signalements, radars et avertissements, sans les instructions |
| Mute | Muet |
| No sound until you turn it back on | Aucun son jusqu’à ce que vous le réactiviez |
| The voice speaks the app language. | La voix parle la langue de l’application. |

## Reporting

### Report sheet

- Components: Dim layer; Thick glass report sheet: title, safety line, close; Grid of seven report badges with labels; Emergency call capsule.
- Tokens: badge colours from the brief (jam #F07A1A, police #2E4BC9, accident #D8432A, hazard #F2B728, flood #0E8A8C, closed #1B1E22, signal #7446C9), koltar-900 dim at 24%.
- Glass: thick for sheet; solid for instruction panel and Then row above the dim.
- Motion: morph from the Report button (expand the same element); sheet-mask for the grid; rubber band on drag; press 80 ms.
- French fit: each grid column is about 103 wide inside the sheet, and “Embouteillage” at 16 semibold is about 107, so labels hyphenate in French (iOS hyphenationFactor, Android hyphenationFrequency normal, CSS hyphens: auto with lang="fr") and wrap to at most two lines.

| English | Français |
|---|---|
| What do you see? | Que voyez-vous ? |
| Only tap if it’s safe, or ask a passenger. | Touchez seulement si c’est sans danger, ou demandez à une autre personne à bord. |
| Traffic jam | Embouteillage |
| Police | Police |
| Accident | Accident |
| Hazard on road | Danger sur la route |
| Flooded road | Route inondée |
| Road closed | Route fermée |
| Broken traffic light | Feu en panne |
| Emergency call | Appel d’urgence |
| Close | Fermer |

### Report sent bar with subtypes, traffic jam

- Components: New report pin; Thick sent bar: badge, sent line, Undo, question, subtype capsules, timer.
- Tokens: badge-jam, koltar-900 Undo and chosen capsule, koltar-900 dashed timer on light, paint-yellow on dark.
- Glass: thick for sent bar; solid for Undo, chosen capsule.
- Motion: confirm pulse on the Report button, the pin and a tapped capsule; timer mask 5 s linear; driving spring for the bar leaving; failure later turns the bar into a retry line.

| English | Français |
|---|---|
| Traffic jam reported on M1. | Embouteillage signalé sur la M1. |
| Undo | Annuler |
| How heavy is the traffic? | Quelle est l’intensité du trafic ? |
| Moderate | Modéré |
| Heavy | Dense |
| Standstill | À l’arrêt |
| Police reported on M1. | Police signalée sur la M1. |
| Which side of the road? | De quel côté de la route ? |
| My side | Mon côté |
| Other side | En face |
| Accident reported on M1. | Accident signalé sur la M1. |
| How serious is it? | Quelle est la gravité ? |
| Minor | Léger |
| Major | Grave |
| Other side | En face |
| Flooded road reported on M1. | Route inondée signalée sur la M1. |
| Can cars get through? | Les voitures peuvent-elles passer ? |
| Water on road | Eau sur la route |
| Road impassable | Route impraticable |
| Broken traffic light reported here. | Feu en panne signalé ici. |

### Report sent bar in French, hazard with Pothole chosen

- Components: As the traffic jam bar, with a two-by-two subtype grid.
- Tokens: badge-hazard, koltar-900 chosen capsule.
- Glass: thick for bar; solid for Undo, chosen capsule.
- Motion: confirm pulse on the chosen capsule; timer mask continues.

| English | Français |
|---|---|
| Hazard reported on M1. | Danger signalé sur la M1. |
| What is it? | De quoi s’agit-il ? |
| Object | Objet |
| Pothole | Nid-de-poule |
| Vehicle stopped | Véhicule arrêté |
| Animal | Animal |
| Undo | Annuler |

### Closure direction picker

- Components: Sent line with closed badge and Undo; Question; Mini map with two carriageways and arrows; Three direction capsules; Note; Timer.
- Tokens: badge-closed, koltar-900 chosen arrow and capsule, koltar-300 other arrow.
- Glass: thick for sheet. The mini map is content and is not glass.
- Motion: morph from the Report sheet's Closed badge; confirm pulse on the chosen capsule; timer mask 5 s.

| English | Français |
|---|---|
| Road closure reported on M1. | Fermeture de route signalée sur la M1. |
| Undo | Annuler |
| Which way is closed? | Quel sens est fermé ? |
| Towards Port Louis | Vers Port-Louis |
| Towards Curepipe | Vers Curepipe |
| Both directions | Dans les deux sens |
| If you don’t choose, your own direction is sent. | Sans choix de votre part, votre sens de circulation est envoyé. |
| Port Louis | Port-Louis |
| Curepipe | Curepipe |

## Alerts ahead and report pins

### Alert ahead, accident (example data)

- Components: Alert card: badge, title, age and confirmations, Still there, Gone, timer.
- Tokens: badge-accident, koltar-900 Still there, koltar-900 timer.
- Glass: thick for card; solid for Still there.
- Motion: driving spring in and out; timer mask 8 s linear; confirm pulse on the pressed button.
- Example values shown: 600 m, 12 min, 4 drivers (example data).

| English | Français |
|---|---|
| Accident ahead in 600 m | Accident à 600 m |
| Reported 12 min ago, confirmed by 4 drivers | Signalé il y a 12 min, confirmé par 4 automobilistes |
| Still there | Toujours là |
| Gone | Plus là |
| 300 m | 300 m |
| Take the 2nd exit onto M1 | Prenez la 2e sortie vers la M1 |

### Speed camera alert

- Components: Camera alert card with badge, title, body and limit sign; Camera marker on the route.
- Tokens: koltar-900 badge, flamboyant sign ring.
- Glass: thick for card. The marker and sign are solid.
- Motion: driving spring in and out; no timer.
- Example values shown: 400 m, 60 km/h (example data).

| English | Français |
|---|---|
| Speed camera in 400 m | Radar fixe à 400 m |
| The limit at the camera is 60 km/h. | La limitation au radar est de 60 km/h. |
| Speed limit %1$d km/h | Limitation à %1$d km/h |

### Road feature alert, Metro Express level crossing (example place)

- Components: Feature alert card with badge, title, body; Crossing marker; Rail line on the map.
- Tokens: koltar-900 badge with white glyph, koltar-500 rail.
- Glass: thick for card.
- Motion: driving spring in; stays until crossed; driving spring out.
- Example values shown: 300 m, 1.1 km, 40, 36 (example data).

| English | Français |
|---|---|
| Level crossing in 300 m | Passage à niveau à 300 m |
| Metro Express line. This alert stays until you have crossed. | Ligne du Metro Express. Cette alerte reste affichée jusqu’à ce que vous ayez traversé. |
| 1.1 km | 1,1 km |
| Continue toward Beau Bassin | Continuez vers Beau Bassin |

### Speed bump alert card

- Components: Feature alert card, speed bump.
- Tokens: paint-yellow badge, koltar-900 glyph.
- Glass: thick for card.
- Motion: driving spring in and out.
- Example values shown: 150 m (example data).

| English | Français |
|---|---|
| Speed bump in 150 m | Ralentisseur à 150 m |
| Slow down before you reach it. | Ralentissez avant de l’atteindre. |

### Report pin card, tapped on the map (example data)

- Components: Selected pin at 1.25 scale; Pin card: badge, type, place and distance, age and confirmations, Close, Still there, Gone; Layers, Locate, Report.
- Tokens: badge-accident, koltar-900 Still there.
- Glass: thick for card; clear for Layers; regular for Locate.
- Motion: snappy spring for the pin growing; standard spring for the card; confirm pulse on the pressed button; rubber band on drag down to close.
- Example values shown: 1.4 km, 12 min, 4 drivers (example data).

| English | Français |
|---|---|
| Accident | Accident |
| M1 towards Port Louis, 1.4 km from you | M1 vers Port-Louis, à 1,4 km de vous |
| Reported 12 min ago, confirmed by 4 drivers | Signalé il y a 12 min, confirmé par 4 automobilistes |
| Still there | Toujours là |
| Gone | Plus là |
| Close | Fermer |
| Map layers | Couches de la carte |
| Show my location | Afficher ma position |
| Report | Signaler |
| © OpenStreetMap contributors | © les contributeurs d’OpenStreetMap |

## Emergency and weather

### Emergency call sheet (numbers to check before release)

- Components: Dim; Thick sheet: title, Close, intro line, place, GPS, accuracy, Copy location; Three call capsules; Note.
- Tokens: koltar-900 call capsules with white text (16.73:1).
- Glass: thick for sheet; solid for call capsules.
- Motion: morph from the report sheet; press 80 ms; confirm pulse on Copy location with a light haptic.
- Example values shown: 999, 114, 115 (to check before release); place and GPS are example data.

| English | Français |
|---|---|
| Emergency call | Appel d’urgence |
| If they ask where you are, read this out: | Si on vous demande où vous êtes, lisez ceci : |
| M1 northbound, at Phoenix roundabout, Vacoas-Phoenix | M1 direction nord, au rond-point de Phoenix, Vacoas-Phoenix |
| GPS 20.2869 S, 57.4980 E | GPS 20.2869 S, 57.4980 E |
| Accurate to 8 m, updated just now | Précision de 8 m, mise à jour à l’instant |
| Copy location | Copier la position |
| Police | Police |
| Ambulance (SAMU) | Ambulance (SAMU) |
| Fire and rescue | Pompiers |
| Call 999 | Appeler le 999 |
| Call 114 | Appeler le 114 |
| Call 115 | Appeler le 115 |
| Your phone shows the number and asks before it dials. | Votre téléphone affiche le numéro et demande confirmation avant d’appeler. |
| Close | Fermer |

### MMS warning class 2 while driving

- Components: Instruction panel without lanes; MMS banner class 2.
- Tokens: paint-yellow fill, koltar-900 text and glyph.
- Glass: solid for banner, panel.
- Motion: driving spring in; swipe up to collapse (class 1 and 2) with rubber band; no pulsing.
- Example values shown: 64 km/h (example data).

| English | Français |
|---|---|
| Cyclone warning class 2 in force. Stay home unless you must travel. | Avis de cyclone de classe 2 en vigueur. Restez chez vous sauf si vous devez vous déplacer. |
| Details | Détails |
| 800 m | 800 m |
| Take the 2nd exit onto M1 | Prenez la 2e sortie vers la M1 |

### MMS warning class 3 on the home map

- Components: MMS banner class 3; Layers, Locate, Report; Home and Work shortcut capsules; search capsule with the Menu target inside its right end, as in glass-map.html. No resting sheet on the home map.
- Tokens: flamboyant-ink fill, white text and glyph.
- Glass: solid for banner; clear for Layers, Locate; regular for shortcuts and search capsule.
- Motion: standard spring for the banner arriving; the search capsule morphs into the search sheet when tapped.
- Example values shown: 14 min, 19 min (example data).

| English | Français |
|---|---|
| Cyclone warning class 3 in force. Stay indoors and keep off the roads. | Avis de cyclone de classe 3 en vigueur. Restez à l’intérieur et ne prenez pas la route. |
| Details | Détails |
| Where are you going? | Où allez-vous ? |
| Menu | Menu |
| Home | Domicile |
| Work | Travail |
| 14 min | 14 min |
| 19 min | 19 min |
| Map layers | Couches de la carte |
| Show my location | Afficher ma position |
| © OpenStreetMap contributors | © les contributeurs d’OpenStreetMap |

### MMS bulletin page (example bulletin)

- Components: Navigation bar with Back; Title, in-force line, source; Class band; On the roads; Bulletin text and next bulletin; Read aloud, Open the MMS website; Last checked.
- Tokens: koltar-050 page, flamboyant-ink band, koltar-500 secondary text (7.20:1 on koltar-050), koltar-100 outlines.
- Glass: regular for Back circle. Everything else is solid.
- Motion: standard push transition; page content scrolls under the glass bar at full strength, nothing fades on scroll.
- Example values shown: bulletin 9, 10:00, 13:00, 230 km, 15 km/h (example data).

| English | Français |
|---|---|
| Cyclone warning | Avis de cyclone |
| Cyclone warning class 3 | Avis de cyclone de classe 3 |
| In force since 10:00, Wednesday 13 January | En vigueur depuis 10:00, mercredi 13 janvier |
| Issued by the Mauritius Meteorological Services | Émis par les services météorologiques de Maurice (MMS) |
| Cyclone warning class 3 in force. Stay indoors and keep off the roads. | Avis de cyclone de classe 3 en vigueur. Restez à l’intérieur et ne prenez pas la route. |
| On the roads | Sur la route |
| Stay indoors and keep off the roads. If you must drive, Koltar shows flooded and closed roads and routes around them. | Restez à l’intérieur et ne prenez pas la route. Si vous devez conduire, Koltar affiche les routes inondées et fermées et vous fait passer ailleurs. |
| Bulletin 9, issued at 10:00 | Bulletin n° 9, publié à 10:00 |
| Intense tropical cyclone (example name) was about 230 km north-east of Mauritius at 10:00, moving south-west at about 15 km/h. | Le cyclone tropical intense (nom d’exemple) se trouvait à environ 230 km au nord-est de Maurice à 10:00 et se déplace vers le sud-ouest à environ 15 km/h. |
| Next bulletin expected around 13:00. | Prochain bulletin prévu vers 13:00. |
| Read aloud | Lire à voix haute |
| Open the MMS website | Ouvrir le site des MMS |
| Checked with MMS at 10:04. | Vérifié auprès des MMS à 10:04. |
| Back | Retour |

### MMS warning push notification on the lock screen

- Components: Lock screen with clock; System notification with app icon, title, text, time.
- Tokens: system-drawn; app icon placeholder in koltar-900 and paint-yellow.
- Glass: system notification material (drawn here as dark regular glass).
- Motion: system.
- Example values shown: 10:00, 10:01 (example data).

| English | Français |
|---|---|
| Cyclone warning class 3 | Avis de cyclone de classe 3 |
| In force from 10:00. Stay indoors and keep off the roads. Tap for the MMS bulletin. | En vigueur depuis 10:00. Restez à l’intérieur et ne prenez pas la route. Touchez pour lire le bulletin des MMS. |
| now | maintenant |
| Wednesday 13 January | mercredi 13 janvier |

## Sharing and arrival

### Share drive sheet

- Components: Thick sheet: title, Close, explanation, status line; Send link; Copy link, Stop sharing.
- Tokens: koltar-900 Send link, koltar-900 text on thick glass.
- Glass: thick for sheet; solid for Send link.
- Motion: morph from the Share drive row; confirm pulse on Copy link; the status line updates with focus-shift.
- Example values shown: 1 person, 2 min (example data).

| English | Français |
|---|---|
| Share your drive | Partager votre trajet |
| Anyone with the link can see where you are and when you’ll arrive, until you get there. They don’t need the app or an account. | Toute personne qui a le lien voit où vous êtes et votre heure d’arrivée, jusqu’à ce que vous arriviez. Pas besoin de l’application ni d’un compte. |
| Opened by 1 person, 2 min ago | Ouvert par 1 personne il y a 2 min |
| Send link | Envoyer le lien |
| Copy link | Copier le lien |
| Stop sharing | Arrêter le partage |
| Close | Fermer |

### Shared drive, the page the watcher sees (example data)

- Components: Browser address bar (placeholder domain); Whole-route map with puck and reports; Card: destination, arrival, left, updated, note, footer, language link; OSM attribution.
- Tokens: koltar-900 strip, koltar-300 passed route, thick glass card.
- Glass: thick for card (backdrop-filter on the web, with the solid fallback from glass-reference.html).
- Motion: the puck moves to each new position over 1 s ease-out; no other animation.
- Example values shown: 08:42, 19 min, 13.6 km, 5 s (example data).

| English | Français |
|---|---|
| On the way to Caudan Waterfront, Port Louis | En route vers Caudan Waterfront, Port-Louis |
| Arriving around 08:42 | Arrivée vers 08:42 |
| 19 min and 13.6 km to go | Encore 19 min et 13,6 km |
| Updated 5 s ago | Mis à jour il y a 5 s |
| This page stops updating when the drive ends. | Cette page cesse de se mettre à jour à la fin du trajet. |
| Shared from Koltar, driving directions for Mauritius and Rodrigues. | Partagé depuis Koltar, l’itinéraire en voiture pour Maurice et Rodrigues. |
| Français | English |
| This drive has ended. | Ce trajet est terminé. |
| koltar.example | koltar.example |
| © OpenStreetMap contributors | © les contributeurs d’OpenStreetMap |

### Arrival card

- Components: Arrive disc, title, place; Trip summary; Child reminder line; Mark parking spot, Done; Locate, Report.
- Tokens: koltar-900 disc and Done, koltar-500 summary.
- Glass: thick for card; clear for Locate.
- Motion: morph from the trip capsule; the panel leaves with spring standard; confirm pulse on Mark parking spot.
- Example values shown: 08:41, 19 min, 13.6 km (example data).

| English | Français |
|---|---|
| You’re at your destination | Vous voici à destination |
| Caudan Waterfront, Port Louis | Caudan Waterfront, Port-Louis |
| Arrived at 08:41 after 19 min and 13.6 km | Arrivée à 08:41, après 19 min et 13,6 km |
| Check the back seat before you lock the car. | Vérifiez la banquette arrière avant de verrouiller la voiture. |
| Mark parking spot | Noter ma place |
| Done | Terminé |
| Show my location | Afficher ma position |
| © OpenStreetMap contributors | © les contributeurs d’OpenStreetMap |

## Lock screen navigation

### iPhone Live Activity on the lock screen

- Components: Live Activity: manoeuvre, distance, instruction, progress bar with reports, arrival, left.
- Tokens: koltar-900 background, white and koltar-200 text, koltar-300 driven part, koltar-600 track, paint-yellow line.
- Glass: no glass; the Live Activity is solid koltar-900.
- Motion: system content transitions; no custom animation.
- Example values shown: 08:23, 08:42, 19 min, 13.6 km (example data).

| English | Français |
|---|---|
| 300 m | 300 m |
| Take the 2nd exit onto M1 | Prenez la 2e sortie vers la M1 |
| arrival | arrivée |
| 19 min, 13.6 km | 19 min, 13,6 km |
| Wednesday 13 January | mercredi 13 janvier |
| 2 reports on your route | 2 signalements sur votre trajet |

### Dynamic Island, compact and expanded

- Components: Dynamic Island compact, minimal, expanded.
- Tokens: system black island, white text, koltar-200 secondary.
- Glass: no glass; the island is the system's own black.
- Motion: system.
- Example values shown: as the Live Activity.

| English | Français |
|---|---|
| 300 m | 300 m |
| Take the 2nd exit onto M1 | Prenez la 2e sortie vers la M1 |
| arrival | arrivée |
| 19 min, 13.6 km | 19 min, 13,6 km |

### Android ongoing notification on the lock screen

- Components: Ongoing notification: header, manoeuvre, title, text, progress, Mute, End.
- Tokens: koltar-900 colorized background, koltar-200 secondary, flamboyant-ink End.
- Glass: no glass; the system draws the notification.
- Motion: system.
- Example values shown: 08:23, 08:42, 19 min (example data).

| English | Français |
|---|---|
| 300 m, take the 2nd exit onto M1 | 300 m, prenez la 2e sortie vers la M1 |
| Arrival 08:42, 19 min left | Arrivée 08:42, encore 19 min |
| Mute | Couper le son |
| End | Arrêter |
| Turn-by-turn navigation | Navigation pas à pas |
| Wednesday 13 January | mercredi 13 janvier |

## String resource names

For the App team: every string above with its resource name. Strings starting `cd_` are accessibility labels (contentDescription on Android, accessibilityLabel on iOS) and are spoken, not shown. `%1$d` is a number filled in by the app.

| Name | English | Français |
|---|---|---|
| tbt_dist | 300 m | 300 m |
| instr_rbt | Take the 2nd exit onto M1 | Prenez la 2e sortie vers la M1 |
| then_keep_left | Then keep left toward Port Louis | Puis serrez à gauche vers Port-Louis |
| arrival_label | arrival | arrivée |
| osm | © OpenStreetMap contributors | © les contributeurs d’OpenStreetMap |
| speed_unit | km/h | km/h |
| cd_speed_limit | Speed limit %1$d km/h | Limitation à %1$d km/h |
| cd_current_speed | Current speed %1$d km/h | Vitesse actuelle %1$d km/h |
| cd_lanes | Use the left lane | Prenez la voie de gauche |
| cd_voice_on | Voice on | Voix activée |
| cd_report | Report | Signaler |
| cd_drive_details | Arrival at 08:42, opens drive details | Arrivée à 08:42, ouvre les détails du trajet |
| cd_speeding | Over the speed limit | Au-dessus de la limitation |
| time_left | 19 min left, 13.6 km | Encore 19 min, 13,6 km |
| dd_dest | Caudan Waterfront, Port Louis | Caudan Waterfront, Port-Louis |
| dd_via | via M1 | par la M1 |
| dd_reports | 2 reports on your route | 2 signalements sur votre trajet |
| dd_share | Share drive | Partager le trajet |
| dd_add_stop | Add a stop | Ajouter un arrêt |
| dd_add_stop_sub | Petrol, parking or food on the way | Station-service, parking ou repas en chemin |
| dd_overview | Route overview | Vue d’ensemble du trajet |
| dd_sound | Sound | Son |
| dd_sound_value | Voice on | Voix activée |
| end | End | Arrêter |
| ov_dist | 2.4 km | 2,4 km |
| instr_continue_m1 | Continue on M1 | Continuez sur la M1 |
| ov_recentre | Re-centre | Recentrer |
| fr_title | Faster route found | Trajet plus rapide trouvé |
| fr_body | It saves 6 min by going through Rose-Hill and Beau Bassin. An accident is slowing the M1 at Pailles. | Vous gagnez 6 min en passant par Rose-Hill et Beau Bassin. Un accident ralentit la M1 à Pailles. |
| fr_take | Take faster route | Prendre ce trajet |
| fr_keep | Keep my route | Garder mon trajet |
| fr_label | 6 min faster | 6 min de moins |
| snd_title | Sound | Son |
| snd_on | Voice on | Voix activée |
| snd_on_sub | Every turn and every alert | Chaque instruction et chaque alerte |
| snd_alerts | Alerts only | Alertes seulement |
| snd_alerts_sub | Reports, cameras and warnings, without the turns | Signalements, radars et avertissements, sans les instructions |
| snd_mute | Mute | Muet |
| snd_mute_sub | No sound until you turn it back on | Aucun son jusqu’à ce que vous le réactiviez |
| snd_lang | The voice speaks the app language. | La voix parle la langue de l’application. |
| report_title | What do you see? | Que voyez-vous ? |
| report_safety | Only tap if it’s safe, or ask a passenger. | Touchez seulement si c’est sans danger, ou demandez à une autre personne à bord. |
| report_jam | Traffic jam | Embouteillage |
| report_police | Police | Police |
| report_accident | Accident | Accident |
| report_hazard | Hazard on road | Danger sur la route |
| report_flood | Flooded road | Route inondée |
| report_closed | Road closed | Route fermée |
| report_signal | Broken traffic light | Feu en panne |
| emergency_call | Emergency call | Appel d’urgence |
| cd_close | Close | Fermer |
| sent_jam | Traffic jam reported on M1. | Embouteillage signalé sur la M1. |
| undo | Undo | Annuler |
| q_jam | How heavy is the traffic? | Quelle est l’intensité du trafic ? |
| sub_jam_moderate | Moderate | Modéré |
| sub_jam_heavy | Heavy | Dense |
| sub_jam_standstill | Standstill | À l’arrêt |
| sent_police | Police reported on M1. | Police signalée sur la M1. |
| q_police | Which side of the road? | De quel côté de la route ? |
| sub_police_mine | My side | Mon côté |
| sub_police_other | Other side | En face |
| sent_accident | Accident reported on M1. | Accident signalé sur la M1. |
| q_accident | How serious is it? | Quelle est la gravité ? |
| sub_acc_minor | Minor | Léger |
| sub_acc_major | Major | Grave |
| sub_acc_other | Other side | En face |
| sent_flood | Flooded road reported on M1. | Route inondée signalée sur la M1. |
| q_flood | Can cars get through? | Les voitures peuvent-elles passer ? |
| sub_flood_water | Water on road | Eau sur la route |
| sub_flood_impassable | Road impassable | Route impraticable |
| sent_signal | Broken traffic light reported here. | Feu en panne signalé ici. |
| sent_hazard | Hazard reported on M1. | Danger signalé sur la M1. |
| q_hazard | What is it? | De quoi s’agit-il ? |
| sub_haz_object | Object | Objet |
| sub_haz_pothole | Pothole | Nid-de-poule |
| sub_haz_vehicle | Vehicle stopped | Véhicule arrêté |
| sub_haz_animal | Animal | Animal |
| sub_haz_fog | Fog | Brouillard |
| sub_haz_slippery | Slippery road | Chaussée glissante |
| sub_haz_lane | Lane blocked | Voie bloquée |
| cl_sent | Road closure reported on M1. | Fermeture de route signalée sur la M1. |
| cl_q | Which way is closed? | Quel sens est fermé ? |
| cl_to_pl | Towards Port Louis | Vers Port-Louis |
| cl_to_cp | Towards Curepipe | Vers Curepipe |
| cl_both | Both directions | Dans les deux sens |
| cl_both_sent | Road closed in both directions | Route fermée dans les deux sens |
| cl_note | If you don’t choose, your own direction is sent. | Sans choix de votre part, votre sens de circulation est envoyé. |
| map_port_louis | Port Louis | Port-Louis |
| map_curepipe | Curepipe | Curepipe |
| ahead_accident | Accident ahead in 600 m | Accident à 600 m |
| alert_reported | Reported 12 min ago, confirmed by 4 drivers | Signalé il y a 12 min, confirmé par 4 automobilistes |
| still_there | Still there | Toujours là |
| gone | Gone | Plus là |
| cam_title | Speed camera in 400 m | Radar fixe à 400 m |
| cam_body | The limit at the camera is 60 km/h. | La limitation au radar est de 60 km/h. |
| lx_title | Level crossing in 300 m | Passage à niveau à 300 m |
| lx_body | Metro Express line. This alert stays until you have crossed. | Ligne du Metro Express. Cette alerte reste affichée jusqu’à ce que vous ayez traversé. |
| lx_dist | 1.1 km | 1,1 km |
| instr_continue_bb | Continue toward Beau Bassin | Continuez vers Beau Bassin |
| bump_title | Speed bump in 150 m | Ralentisseur à 150 m |
| bump_body | Slow down before you reach it. | Ralentissez avant de l’atteindre. |
| pin_title | Accident | Accident |
| pin_where | M1 towards Port Louis, 1.4 km from you | M1 vers Port-Louis, à 1,4 km de vous |
| cd_layers | Map layers | Couches de la carte |
| cd_locate | Show my location | Afficher ma position |
| em_title | Emergency call | Appel d’urgence |
| em_intro | If they ask where you are, read this out: | Si on vous demande où vous êtes, lisez ceci : |
| em_place | M1 northbound, at Phoenix roundabout, Vacoas-Phoenix | M1 direction nord, au rond-point de Phoenix, Vacoas-Phoenix |
| em_gps | GPS 20.2869 S, 57.4980 E | GPS 20.2869 S, 57.4980 E |
| em_acc | Accurate to 8 m, updated just now | Précision de 8 m, mise à jour à l’instant |
| em_copy | Copy location | Copier la position |
| em_police | Police | Police |
| em_samu | Ambulance (SAMU) | Ambulance (SAMU) |
| em_fire | Fire and rescue | Pompiers |
| em_call_999 | Call 999 | Appeler le 999 |
| em_call_114 | Call 114 | Appeler le 114 |
| em_call_115 | Call 115 | Appeler le 115 |
| em_note | Your phone shows the number and asks before it dials. | Votre téléphone affiche le numéro et demande confirmation avant d’appeler. |
| mms_class_2 | Cyclone warning class 2 in force. Stay home unless you must travel. | Avis de cyclone de classe 2 en vigueur. Restez chez vous sauf si vous devez vous déplacer. |
| mms_details | Details | Détails |
| tbt_dist_800 | 800 m | 800 m |
| mms_class_3 | Cyclone warning class 3 in force. Stay indoors and keep off the roads. | Avis de cyclone de classe 3 en vigueur. Restez à l’intérieur et ne prenez pas la route. |
| where_to | Where are you going? | Où allez-vous ? |
| cd_menu | Menu | Menu |
| shortcut_home | Home | Domicile |
| shortcut_work | Work | Travail |
| shortcut_minutes | %1$d min | %1$d min |
| b_nav | Cyclone warning | Avis de cyclone |
| b_title | Cyclone warning class 3 | Avis de cyclone de classe 3 |
| b_since | In force since 10:00, Wednesday 13 January | En vigueur depuis 10:00, mercredi 13 janvier |
| b_source | Issued by the Mauritius Meteorological Services | Émis par les services météorologiques de Maurice (MMS) |
| b_roads_h | On the roads | Sur la route |
| b_roads | Stay indoors and keep off the roads. If you must drive, Koltar shows flooded and closed roads and routes around them. | Restez à l’intérieur et ne prenez pas la route. Si vous devez conduire, Koltar affiche les routes inondées et fermées et vous fait passer ailleurs. |
| b_bulletin_h | Bulletin 9, issued at 10:00 | Bulletin n° 9, publié à 10:00 |
| b_text | Intense tropical cyclone (example name) was about 230 km north-east of Mauritius at 10:00, moving south-west at about 15 km/h. | Le cyclone tropical intense (nom d’exemple) se trouvait à environ 230 km au nord-est de Maurice à 10:00 et se déplace vers le sud-ouest à environ 15 km/h. |
| b_next | Next bulletin expected around 13:00. | Prochain bulletin prévu vers 13:00. |
| b_read | Read aloud | Lire à voix haute |
| b_open | Open the MMS website | Ouvrir le site des MMS |
| b_checked | Checked with MMS at 10:04. | Vérifié auprès des MMS à 10:04. |
| cd_back | Back | Retour |
| p_title | Cyclone warning class 3 | Avis de cyclone de classe 3 |
| p_body | In force from 10:00. Stay indoors and keep off the roads. Tap for the MMS bulletin. | En vigueur depuis 10:00. Restez à l’intérieur et ne prenez pas la route. Touchez pour lire le bulletin des MMS. |
| p_time | now | maintenant |
| lock_date | Wednesday 13 January | mercredi 13 janvier |
| sh_title | Share your drive | Partager votre trajet |
| sh_body | Anyone with the link can see where you are and when you’ll arrive, until you get there. They don’t need the app or an account. | Toute personne qui a le lien voit où vous êtes et votre heure d’arrivée, jusqu’à ce que vous arriviez. Pas besoin de l’application ni d’un compte. |
| sh_status | Opened by 1 person, 2 min ago | Ouvert par 1 personne il y a 2 min |
| sh_send | Send link | Envoyer le lien |
| sh_copy | Copy link | Copier le lien |
| sh_stop | Stop sharing | Arrêter le partage |
| w_title | On the way to Caudan Waterfront, Port Louis | En route vers Caudan Waterfront, Port-Louis |
| w_eta | Arriving around 08:42 | Arrivée vers 08:42 |
| w_left | 19 min and 13.6 km to go | Encore 19 min et 13,6 km |
| w_updated | Updated 5 s ago | Mis à jour il y a 5 s |
| w_note | This page stops updating when the drive ends. | Cette page cesse de se mettre à jour à la fin du trajet. |
| w_footer | Shared from Koltar, driving directions for Mauritius and Rodrigues. | Partagé depuis Koltar, l’itinéraire en voiture pour Maurice et Rodrigues. |
| w_lang | Français | English |
| w_ended | This drive has ended. | Ce trajet est terminé. |
| w_addr | koltar.example | koltar.example |
| ar_title | You’re at your destination | Vous voici à destination |
| ar_place | Caudan Waterfront, Port Louis | Caudan Waterfront, Port-Louis |
| ar_summary | Arrived at 08:41 after 19 min and 13.6 km | Arrivée à 08:41, après 19 min et 13,6 km |
| ar_child | Check the back seat before you lock the car. | Vérifiez la banquette arrière avant de verrouiller la voiture. |
| ar_park | Mark parking spot | Noter ma place |
| ar_done | Done | Terminé |
| la_left | 19 min, 13.6 km | 19 min, 13,6 km |
| an_title | 300 m, take the 2nd exit onto M1 | 300 m, prenez la 2e sortie vers la M1 |
| an_text | Arrival 08:42, 19 min left | Arrivée 08:42, encore 19 min |
| an_mute | Mute | Couper le son |
| an_end | End | Arrêter |
| an_channel | Turn-by-turn navigation | Navigation pas à pas |

## Decided (Dec 30, design lead)

- End stays inside Drive details while the car moves (two taps: trip capsule, then End) and is one tap on the full trip bar once the car has been stopped for 5 s.
- Search prompt: “Where are you going?” / « Où allez-vous ? », replacing the two-word “Where to?”.
- Map controls stay on the right edge while driving. Mauritius drives on the left, so a centre-mounted phone sits to the driver’s left and its right edge is nearest the hand; the speed cluster stays bottom left.
- The home map has no resting sheet: the floating capsule holds the Menu target, with the Home and Work shortcut capsules above it.

## Open questions

- Class 3 and 4 banners while driving: white on flamboyant-ink is 5.34:1, under the 7:1 driving floor (the mockup shows class 3 only on the parked home map, where 4.5:1 applies). Proposal for tokens.md: a darker shade, #9E2E19, for the banner while the car moves (white on it 7.35:1). Design lead to decide.
- Trip capsule while moving shows the arrival time only, as materials.md says. Check with drivers that time left is not missed; the fallback is arrival plus minutes left in the same capsule.
- Sound sheet has three modes (Voice on, Alerts only, Mute). The feature inventory proposed a fourth, fewer prompts. This needs a product decision.
- Undo window: the sent bar shows for 5 s, with the timer mask, and then hides. The server still lets the driver refine or withdraw the report for 60 s after it arrives (editableUntil), which also covers reports sent late from the offline queue.
- Subtypes: settled by Backend (docs/api.md). POST sends no subtype (stored as null, shown with the type's own label); the Undo bar refines it with PATCH /v1/reports/{id} {subtype?, side?}, allowed within 60 s. Police side my_side or other_side, Accident other_side, default my_side. Hazard also takes fog (Fog / Brouillard), slippery (Slippery road / Chaussée glissante) and blocked_lane (Lane blocked / Voie bloquée); the hazard subtype grid shows object, pothole, vehicle stopped, animal first, with fog, slippery and lane blocked on a second row.
- Closure is sent at the first tap for the driver's own direction and the picker refines it. This keeps one-tap sending but needs App team sign-off, as the inventory noted.
- New glyphs for the icon team, drawn inline in the mockups for now: add-stop, overview, phone, bell (alerts only), check, copy, parking, lock (web address bar), and three badges: speed camera, speed bump, level crossing. The app icon in the notifications is a placeholder until the logo concept is chosen.
- Emergency numbers 999, 114 and 115 must be checked against official sources before release, and whether 112 also connects on Mauritian networks.
- MMS warnings use the time-sensitive level on iOS. Critical alerts would need an Apple entitlement that has not been requested.
- Android 16 Notification.ProgressStyle and the promoted ongoing request are named from memory and need checking against the Android 16 documentation before the App team builds on them.
- The share link domain is a placeholder (koltar.example) until a domain is chosen.
- French arrival: the inventory's voice line « Vous êtes arrivé » assumes a man. The card uses « Vous voici à destination »; the voice should use the same.
- The compact instruction panel (route overview, faster route offer) is a new state with a 28 pt distance. Check it at arm's length in a mount.
- Thresholds to test with drivers: speeding at 5 km/h over the limit, the faster-route minimum saving, and speaking speed bump alerts only above 30 km/h.
- Times are shown 24-hour in both languages from the phone's formatter. If the formatter gives « 10 h 00 » in French, the strings follow it.

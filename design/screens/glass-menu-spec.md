# Koltar menu, settings and onboarding: spec

Companion to `glass-menu.html`. iPhone sizes are pt at 393 by 852; Android sizes are dp and sp at 360 by 800. Colours are token names from `../system/tokens.md`; glass levels from `../system/materials.md`; spring and timing names from `../system/motion.md`; icons from `../icons/`. Counts, places, times and phone details in the mockups are example data. The logo shown is concept A, Road K (`../logo/concept-a-icon.svg`), and is provisional until a logo is chosen.

This file adds to `spec.md`. Where the two differ, the newer system files win: `spec.md` still names Atkinson Hyperlegible and Android-only sizes, which `system/` has replaced.

## Shared rules for these screens

### Platform look
- **iPhone:** SwiftUI `NavigationStack` with large titles and `List` in `.insetGrouped` style, tinted with Koltar tokens. Toolbar buttons (Back, Close) are 44 circles on glass inside a 48 target, as iOS 26 draws them. Font: the system font.
- **Android:** Compose `LazyColumn` of Material 3 `ListItem`s, flat on the page with no cards, in Koltar tokens and Inter. Large top app bar (`LargeTopAppBar`) with a Back arrow. Material 3 supplies the list structure only; colour, type, shape and motion are Koltar's. This matches the brief's rule that Material 3 is not the visual base.
- Same content, order and strings on both phones.

### Page and list tokens
| Part | Light | Dark |
|---|---|---|
| Page background | koltar-050 | koltar-900 |
| Row surface (iOS groups, Android onboarding rows) | white | koltar-700 |
| Row text | koltar-900 (16.73:1 on white) | white (13.11:1 on koltar-700) |
| Secondary text, values, footers, group headings | koltar-500 (7.80:1 on white, 7.20:1 on koltar-050) | koltar-200 (8.42:1 on koltar-700, 10.74:1 on koltar-900) |
| Divider | koltar-100, 1 px, inset to the text | koltar-600 |
| Disclosure chevron (iOS only) | koltar-300, 9 by 15 (3.04:1) | koltar-300 (4.31:1) |
| Checkmark on the chosen row | lagoon-ink, 22 (5.56:1) | lagoon-300 (6.10:1) |
| Action row text (Clear history) | lagoon-ink | lagoon-300 |
| Destructive row text | flamboyant-ink (5.34:1) | flamboyant-300 (5.70:1) |
| Switch on | lagoon-ink track, white 24 thumb | lagoon-300 track, koltar-900 24 thumb (7.78:1) |
| Switch off | koltar-100 track, 2 px koltar-300 ring, koltar-500 16 thumb | koltar-600 track, koltar-300 ring, koltar-200 thumb |
| Segmented track / selected | koltar-100 / koltar-900 with white text | koltar-700 / white with koltar-900 text |
| Radio (Android) | lagoon-ink ring and dot when chosen, koltar-500 ring when not | lagoon-300, koltar-200 |

### Sizes
- iOS rows 52 (60 with a second line, 64 on onboarding), 16 inset, glyph 24 (report badges 30), label 17/22, second line 15/20. Groups have 24 corners and 16 side margins; group headings 13/18 semibold in sentence case, never capitals; footers 13/18.
- Android rows 56 (72 with supporting text, 64 on onboarding), 16 inset, glyph 24, headline 16/22, supporting 14/20. Section headers 13/18 semibold, sentence case. No chevrons.
- Switch 52 by 32 on both phones. Segmented control 48 tall capsule. Slider target 48, track 4, thumb 28.
- Buttons: capsules 56 tall (64 when the car may be moving). The main button on these screens is solid koltar-900 with white text (16.73:1). Paint-yellow stays reserved for Start, Go and Report, so a yellow fill always means a driving action. Plain buttons are koltar-900 text with no fill. Destructive confirm is a solid flamboyant-ink capsule with white text.

### Glass on these screens
- Lists, rows, onboarding pages and form fields are content and are never glass.
- iOS Back and Close circles: **regular**. Menu panel, reporting-blocked sheet, map issue sheet, delete alert: **thick**, because they are open sheets or alerts over a busy map or page. Map buttons left showing over the map: **clear**, stepping up by the legibility rule.
- No accent-coloured text sits on glass. The delete button is a solid flamboyant-ink capsule for that reason.
- A full-height sheet is opaque on iOS 26, so Report an app problem uses the solid twin.
- Solid controls (Map display) and every system fallback swap these surfaces for their solid twins with the same shape; nothing moves.
- Android list pages do not use Haze; the top app bar is solid koltar-050 and turns white with a 1 dp koltar-100 line once content scrolls under it.

### Motion on these screens
- Toggles, checkmarks and segmented controls: spring **snappy**. Checkmark and label swaps: **crossfade-blur**. Sheet detents and snackbars: spring **standard**. A control that opens a panel or sheet grows into it: spring **morph**, with content uncovered by **sheet-mask**. Pressed rows: **press**. Theme and glass-level changes: **focus-shift**.
- Page push: the system push on iOS; Material shared-axis X (300 ms) on Android. Lists rubber-band at both ends with the motion.md formula; Android replaces the stretch overscroll.
- Reduce Motion: every one of these becomes **reduce-motion fade**.
- Never used here: fade on scroll, looping animation, pulses on anything the driver did not just touch.

### Copy rules
Sentence case. None of the banned words or patterns in `../ui-checklist.md`: no two-word sentences, no dots or bullets between words (commas instead), no arrows on buttons (iOS row chevrons are the platform's disclosure mark), no labels in small capitals above headings, no numbered headings. French: a no-break space (U+00A0) before ? ! : ; and inside « », decimal comma, “Port-Louis” and “Rose-Hill” with hyphens in French text; place names on the map stay as OSM names them. Times are formatted by the phone's locale, never written into the string.

### Proposed tokens
- **Page title:** iOS large title 34/41 bold (system `.largeTitle`); Android 28/36 Inter bold (large top app bar). Not in `tokens.md` yet.
- **Onboarding heading:** 28/34 bold (iOS `.title`), 28/36 on Android.

### Glyphs drawn inline (proposed for `../icons/`)
`menu` (three lines), `chevron-right` (iOS disclosure only), `check`, `calendar` (Planned drives), `help` (question mark in a circle), `info` (i in a circle), `bell` (Notifications), `lock` (Privacy), `gauge` (Speedometer), `map-issue` (pin with an exclamation mark), `app-issue` (phone with an exclamation mark), `phone` (emergency calls), `arrow-back` (Android Back). All on the 24 grid, 2 px stroke, round caps and joins, `currentColor`, drawn in the page's inline sprite until the icon team adds them.

Shared accessibility strings:

| Name | English | Français |
|---|---|---|
| cd_back | Back | Retour |
| cd_back_to | Back to %1$s | Retour à %1$s |
| cd_close | Close | Fermer |
| cd_open_menu | Open menu | Ouvrir le menu |
| cd_close_menu | Close menu | Fermer le menu |
| cd_selected | Selected | Sélectionné |
| cd_switch_on | On | Activé |
| cd_switch_off | Off | Désactivé |
## Main menu panel

- **Components:** Menu target (48) inside the right end of the “Where are you going?” capsule on the home map (no resting sheet there); panel with drag handle 36 by 5, header (logo mark 36, “Koltar” 22/28 bold, Close 44 circle), six 56 rows with 24 glyph, label and chevron; Planned drives has a second line for the next drive.
- **Tokens:** Panel text glass-ink (koltar-900 light, white dark), second line glass-ink-2; chevrons glass-ink-2 (koltar-300 is 2.48:1 on light thick glass over the route strip, under the 3:1 floor for glyphs); dividers koltar-300 at 35%.
- **Glass:** Panel **thick**, floating 8 from the sides and bottom, 28 top corners, 47 bottom corners (concentric with a 55 screen corner). Close **regular**. Layers stays on **clear**.
- **Motion:** The Menu target grows into the panel with **morph**; rows uncovered by **sheet-mask**; close reverses to the Menu target. Rows pushed with the system push. Reduce Motion: **reduce-motion fade**.
- **Notes:** Home and Work are not repeated in the menu, since the home sheet already has them. Report an app problem lives under Help and Settings.

| Name | English | Français |
|---|---|---|
| menu_saved_places | Saved places | Lieux enregistrés |
| menu_planned_drives | Planned drives | Trajets prévus |
| menu_next_drive | %1$s %2$s, arrive by %3$s | %1$s %2$s, arrivée avant %3$s |
| example | Ebène tomorrow, arrive by 08:30 | Ebène demain, arrivée avant 08:30 |
| menu_your_reports | Your reports | Vos signalements |
| menu_settings | Settings | Paramètres |
| menu_help | Help | Aide |
| menu_about | About and licences | À propos et licences |

## Your reports (example data)

- **Components:** Large title; segmented control (Last 30 days, All time); group of three count rows; By type group with seven badge rows; footer.
- **Tokens:** Figures 17 pt semibold tabular, koltar-900; labels koltar-900; second line and footer koltar-500; segmented koltar-100 track, koltar-900 selected.
- **Glass:** Back **regular**; everything else solid content.
- **Motion:** Segment change **snappy**; figures swap with **crossfade-blur**; list rubber-bands.
- **Notes:** No points, levels, ranks, streaks or scoreboard. Counts come from the phone's own record of what it sent and the server's confirmation counts for those reports.

| Name | English | Français |
|---|---|---|
| your_reports_title | Your reports | Vos signalements |
| range_30_days | Last 30 days | 30 derniers jours |
| range_all_time | All time | Depuis le début |
| count_sent | Reports you sent | Signalements envoyés |
| count_confirmed | Confirmed by other drivers | Confirmés par d’autres automobilistes |
| count_answers | Your answers on reports ahead | Vos réponses aux signalements sur la route |
| count_answers_sub | Still there or Gone | Toujours là ou Plus là |
| by_type | By type | Par type |
| report_jam … report_signal | (the seven report names from spec.md) | (les sept noms de signalement de spec.md) |
| your_reports_footer | These counts stay on this phone and start again if you delete Koltar’s data. Other drivers never see who sent a report. | Ces chiffres restent sur ce téléphone et repartent de zéro si vous supprimez les données de Koltar. Les autres automobilistes ne voient jamais qui a envoyé un signalement. |

## Settings

- **Components:** Large title; four groups: Language (value row); Driving (Map display, Voice and sound, Navigation, Alerts and reports, Speedometer); On this phone (Notifications, Privacy); Help and information (Help, Report an app problem, About and licences); OSM line as the last footer.
- **Tokens:** As the shared list tokens; glyphs koltar-900; Language value koltar-500.
- **Glass:** Back **regular**; list solid. On scroll the large title folds into the inline title under the iOS 26 scroll edge effect.
- **Motion:** System push to sub-pages; rubber band; Reduce Motion **reduce-motion fade**.
- **Notes:** This replaces the single-page Settings in `screens.html`; its rows move into the sub-pages below. The old Units row is dropped: km and km/h are fixed and need no row.

| Name | English | Français |
|---|---|---|
| settings | Settings | Paramètres |
| settings_language | Language | Langue |
| group_driving | Driving | Conduite |
| settings_map_display | Map display | Affichage de la carte |
| settings_voice_sound | Voice and sound | Voix et son |
| settings_navigation | Navigation | Navigation |
| settings_alerts_reports | Alerts and reports | Alertes et signalements |
| settings_speedometer | Speedometer | Compteur de vitesse |
| group_on_this_phone | On this phone | Sur ce téléphone |
| settings_notifications | Notifications | Notifications |
| settings_privacy | Privacy | Confidentialité |
| group_help_info | Help and information | Aide et informations |
| settings_help | Help | Aide |
| settings_app_problem | Report an app problem | Signaler un problème dans l’application |
| settings_about | About and licences | À propos et licences |
| osm_attribution | © OpenStreetMap contributors | © les contributeurs d’OpenStreetMap |

## Map display

- **Components:** Theme segmented (Auto, Light, Dark) with footer; Map view segmented (3D, Flat) with footer; Show reports on map switch with footer; Solid controls switch with footer. Drawn in the dark theme with Dark chosen.
- **Tokens:** Dark list tokens (page koltar-900, rows koltar-700, text white, secondary koltar-200, dividers koltar-600); dark segmented (koltar-700 track, white selected, koltar-900 text); dark switch (lagoon-300 track, koltar-900 thumb).
- **Glass:** Back **regular** (dark tint koltar-700 at 84%); list solid. Solid controls turns every glass level into its solid twin.
- **Motion:** Segments and switches **snappy**; theme change **focus-shift** across the screen; Solid controls change crossfades over 200 ms.
- **Notes:** Theme also changes the app's lists, not only the map. The feature inventory suggests a fourth choice, Same as phone; see open questions.

| Name | English | Français |
|---|---|---|
| settings_map_display | Map display | Affichage de la carte |
| theme | Theme | Thème |
| theme_auto | Auto | Auto |
| theme_light | Light | Clair |
| theme_dark | Dark | Sombre |
| theme_footer | Auto switches to dark at sunset and back at sunrise where you are. | Auto passe en sombre au coucher du soleil et revient en clair au lever, là où vous êtes. |
| map_view | Map view | Vue de la carte |
| map_view_3d | 3D | 3D |
| map_view_flat | Flat | À plat |
| map_view_footer | 3D tilts the map ahead of you while you drive. Flat keeps it seen from above. | La 3D incline la carte devant vous pendant la conduite. À plat, elle reste vue du dessus. |
| show_reports_on_map | Show reports on map | Afficher les signalements sur la carte |
| show_reports_footer | Turn off to hide report pins while you browse. Alerts ahead still come if they are on in Alerts and reports. | Désactivez pour masquer les signalements quand vous consultez la carte. Les alertes sur votre route restent actives si elles le sont dans Alertes et signalements. |
| solid_controls | Solid controls | Commandes opaques |
| solid_controls_footer | Draws the map buttons, search bar and sheets as solid surfaces instead of see-through glass. Easier to read in bright sun. | Affiche les boutons de la carte, la barre de recherche et les volets en surfaces pleines plutôt qu’en verre transparent. Plus lisible en plein soleil. |

## Voice and sound

- **Components:** Voice choice list (Voice on, Alerts only with a second line, Mute; the same names as the quick sound sheet while driving); read-only Voice language row with footer; Volume slider between volume-off and volume-on glyphs; Play over other audio switch with footer.
- **Tokens:** Checkmark lagoon-ink; slider track koltar-100, fill koltar-900, thumb white with the glass shadow.
- **Glass:** Back **regular**; list solid.
- **Motion:** Checkmark **crossfade-blur**; switch **snappy**; slider follows the finger, release settles with **snappy** and plays a sample prompt.

| Name | English | Français |
|---|---|---|
| settings_voice_sound | Voice and sound | Voix et son |
| voice | Voice | Voix |
| voice_on | Voice on | Voix activée |
| voice_alerts_only | Alerts only | Alertes seulement |
| voice_alerts_only_sub | Reports, cameras and warnings, without the turns | Signalements, radars et avertissements, sans les instructions |
| voice_mute | Mute | Muet |
| voice_language | Voice language | Langue de la voix |
| voice_language_footer | The voice speaks the app language. Change it in Language. | La voix parle la langue de l’application. Changez-la dans Langue. |
| volume | Volume | Volume |
| cd_volume | Volume, %1$d percent | Volume, %1$d pour cent |
| play_over_audio | Play over other audio | Parler par-dessus les autres sons |
| play_over_audio_footer | Music and podcasts get softer while Koltar speaks, then come back. When off, they pause instead. | La musique et les podcasts baissent pendant que Koltar parle, puis reprennent. Si c’est désactivé, ils se mettent en pause. |

## Navigation

- **Components:** Routes group (Avoid motorways off, Avoid unpaved roads on) with footer; Vehicle choice list (Car, Motorbike, Van or lorry) with footer.
- **Tokens:** Shared list tokens; checkmark lagoon-ink.
- **Glass:** Back **regular**; list solid.
- **Motion:** Switches **snappy**; checkmark **crossfade-blur**; an open route preview recomputes and redraws with **route-reveal**.
- **Notes:** The feature inventory keeps unpaved roads as three choices (don't allow, allow, avoid long ones) and adds Avoid difficult junctions; this brief asked for a switch. See open questions. Van or lorry needs Valhalla's truck costing, which plan.md lists as later than car and motorbike.

| Name | English | Français |
|---|---|---|
| settings_navigation | Navigation | Navigation |
| routes | Routes | Itinéraires |
| avoid_motorways | Avoid motorways | Éviter les autoroutes |
| avoid_unpaved | Avoid unpaved roads | Éviter les routes non goudronnées |
| no_toll_footer | There are no toll roads in Mauritius or Rodrigues, so there is no toll setting. | Il n’y a pas de péage à Maurice ni à Rodrigues, donc pas de réglage pour les péages. |
| vehicle | Vehicle | Véhicule |
| vehicle_car | Car | Voiture |
| vehicle_motorbike | Motorbike | Moto |
| vehicle_van_lorry | Van or lorry | Camionnette ou camion |
| vehicle_footer | Routes and arrival times are worked out for the vehicle you pick. | Les itinéraires et les heures d’arrivée sont calculés pour le véhicule choisi. |

## Alerts and reports

- **Components:** One group, seven rows in the report sheet's order: badge 30, name, state value, chevron; footer.
- **Tokens:** Values koltar-500: On, Off, Map only, Alerts only.
- **Glass:** Back **regular**; list solid.
- **Motion:** System push to a type page; value text swaps with **crossfade-blur** on return if it changed.
- **Notes:** The state is a value, not a switch, so a row has one action. Broken traffic light shows Off only as an example of the off state.

| Name | English | Français |
|---|---|---|
| settings_alerts_reports | Alerts and reports | Alertes et signalements |
| report_types | Report types | Types de signalement |
| type_state_on | On | Activé |
| type_state_off | Off | Désactivé |
| type_state_map_only | Map only | Carte seulement |
| type_state_alerts_only | Alerts only | Alertes seulement |
| report_types_footer | Each type has its own page for showing it on the map and alerting you while you drive. | Chaque type a sa page pour l’afficher sur la carte et vous alerter pendant la conduite. |

## Alerts and reports, Police

- **Components:** Badge 56 under the large title; two switches (Show on map; Alert me while driving with a second line); Alert distance choice list (300 m, 500 m, 1 km) with footer.
- **Tokens:** Shared list tokens. Disabled group: text koltar-500, glyphs koltar-300, no taps.
- **Glass:** Back **regular**; list solid.
- **Motion:** Switches **snappy**; the distance group dims and undims with **focus-shift**.
- **Notes:** Every type page has this layout with its own badge and name. The motorway floor is a proposal; confirm with the App team.

| Name | English | Français |
|---|---|---|
| type_police | Police | Police |
| show_on_map | Show on map | Afficher sur la carte |
| alert_while_driving | Alert me while driving | M’alerter pendant la conduite |
| alert_while_driving_sub | A card and a spoken alert | Un encadré et une annonce vocale |
| alert_distance | Alert distance | Distance d’alerte |
| alert_distance_m | %1$d m ahead | À %1$d m |
| alert_distance_km | %1$s km ahead | À %1$s km |
| alert_distance_footer | On motorways the alert comes earlier, at least 20 seconds before you reach the report. | Sur autoroute, l’alerte arrive plus tôt, au moins 20 secondes avant le signalement. |

## Speedometer

- **Components:** Two switches (Show my speed, Warn when over the limit) with footer; Warn me from choice list (At the limit, 5 km/h over, 10 km/h over); Play a sound switch with footer.
- **Tokens:** Shared list tokens. The driving over-limit figure: flamboyant-ink on light (5.34:1), flamboyant-300 on dark (5.70:1).
- **Glass:** Back **regular**; list solid.
- **Motion:** Switches **snappy**; dependent rows dim with **focus-shift**.
- **Notes:** The inventory proposes +5 % and +10 %; fixed km/h steps were chosen because a driver reads km/h on the dashboard, not a percentage.

| Name | English | Français |
|---|---|---|
| settings_speedometer | Speedometer | Compteur de vitesse |
| show_my_speed | Show my speed | Afficher ma vitesse |
| warn_over_limit | Warn when over the limit | Avertir en cas de dépassement de la limite |
| speed_limit_footer | Speed limits come from the map and can be wrong. The sign on the road always wins. | Les limitations viennent de la carte et peuvent être fausses. Le panneau sur la route fait toujours foi. |
| warn_from | Warn me from | M’avertir à partir de |
| warn_at_limit | At the limit | À la limite |
| warn_over_kmh | %1$d km/h over | %1$d km/h au-dessus |
| play_sound | Play a sound | Émettre un son |
| play_sound_footer | The speed figure turns red at the level you pick. The sound plays once each time. | Le chiffre de vitesse passe au rouge au niveau choisi. Le son retentit une fois à chaque dépassement. |

## Notifications

- **Components:** Two switches with second lines (MMS weather warnings on, Leave-by reminders off); footer. Spec-only state when the phone blocks Koltar's notifications: one row with a button to the phone's settings.
- **Tokens:** Shared list tokens.
- **Glass:** Back **regular**; list solid.
- **Motion:** Switches **snappy**; a refused permission slides the switch back off with **snappy**.
- **Notes:** The feature inventory also lists floods and closures on saved routes, and report confirmed or cleared. They are left out here as asked; see open questions.

| Name | English | Français |
|---|---|---|
| settings_notifications | Notifications | Notifications |
| notif_mms | MMS weather warnings | Avis météo des MMS |
| notif_mms_sub | Cyclone and heavy rain warnings | Avis de cyclone et de fortes pluies |
| notif_leave_by | Leave-by reminders | Rappels de départ |
| notif_leave_by_sub | For your planned drives | Pour vos trajets prévus |
| notif_footer | Leave-by reminders need your location while Koltar is closed, to check traffic before you leave. Koltar asks for that when you turn them on. | Les rappels de départ ont besoin de votre position quand Koltar est fermé, pour vérifier le trafic avant votre départ. Koltar vous le demande quand vous les activez. |
| notif_blocked | Notifications are off for Koltar | Les notifications sont désactivées pour Koltar |
| open_phone_settings | Open phone settings | Ouvrir les réglages du téléphone |

## Privacy

- **Components:** Share anonymous speeds switch with footer; History group (Keep drive history switch, Clear history action row) with footer; Delete all data on this phone (destructive row, alone) with footer.
- **Tokens:** Action row lagoon-ink; destructive row flamboyant-ink; otherwise shared list tokens.
- **Glass:** Back **regular**; list solid.
- **Motion:** Switches **snappy**. Clear history: a one-line confirmation snackbar with spring **standard**. Delete opens the alert with **morph**.

| Name | English | Français |
|---|---|---|
| settings_privacy | Privacy | Confidentialité |
| settings_share_speeds | Share anonymous speeds | Partager les vitesses anonymes |
| settings_share_speeds_sub | Your speed on each road, with no name or trip history, helps everyone see traffic. | Votre vitesse sur chaque route, sans nom ni historique de trajet, aide tout le monde à voir le trafic. |
| history | History | Historique |
| keep_history | Keep drive history | Garder l’historique des trajets |
| clear_history | Clear history | Effacer l’historique |
| history_cleared | History cleared from this phone. | Historique effacé de ce téléphone. |
| history_footer | History is kept on this phone only, so recent places show up first in search. | L’historique reste uniquement sur ce téléphone, pour que vos lieux récents apparaissent en premier dans la recherche. |
| delete_all_data | Delete all data on this phone | Supprimer toutes les données sur ce téléphone |
| delete_footer | Koltar has no accounts. Saved places, history, settings and your report counts live on this phone, and deleting them also unlinks your past reports from it. | Koltar n’a pas de compte. Vos lieux enregistrés, votre historique, vos réglages et vos chiffres de signalement sont sur ce téléphone ; les supprimer détache aussi vos anciens signalements de ce téléphone. |

## Privacy, delete confirmation

- **Components:** Scrim; alert with title, body, Delete all data capsule, Cancel capsule.
- **Tokens:** Scrim koltar-900 at 40%; title glass-ink 17/22 semibold; body glass-ink-2 15/20; Delete flamboyant-ink fill with white text (5.34:1); Cancel koltar-900 text.
- **Glass:** Alert **thick**, 32 corners, 16 from the screen sides. Delete button solid, since accent never goes on glass as text.
- **Motion:** Grows from the tapped row with **morph**; Cancel reverses it. Success haptic after delete; no pulse.
- **Notes:** After delete the app clears the anonymous ID on the server's side as contracts.md defines, then opens the onboarding language picker.

| Name | English | Français |
|---|---|---|
| delete_title | Delete all Koltar data on this phone? | Supprimer toutes les données Koltar de ce téléphone ? |
| delete_body | Saved places, history, settings and report counts are removed, and your past reports are no longer linked to this phone. This can’t be undone. | Les lieux enregistrés, l’historique, les réglages et les chiffres de signalement sont supprimés, et vos anciens signalements ne sont plus liés à ce téléphone. Impossible d’annuler cette action. |
| delete_confirm | Delete all data | Tout supprimer |
| cancel | Cancel | Annuler |

## Language

- **Components:** Two rows (English, Français), each in its own language, checkmark on the chosen one; footer.
- **Tokens:** Shared list tokens.
- **Glass:** Back **regular**; list solid.
- **Motion:** Language switches in place: labels swap with **crossfade-blur**, scroll position kept.
- **Notes:** `lang_english` and `lang_french` are not translated. iOS also offers the system per-app language page; both set the same value. Android uses the per-app locale API (`AppCompatDelegate.setApplicationLocales`).

| Name | English | Français |
|---|---|---|
| settings_language | Language | Langue |
| lang_english | English | English |
| lang_french | Français | Français |
| language_footer | Menus, the voice and the turn instructions follow this language. Street names stay as signed. | Les menus, la voix et les instructions de direction suivent cette langue. Les noms de rue restent ceux des panneaux. |

## Help

- **Components:** Using Koltar group (five topic rows); Tell us group (Report a map issue, Report an app problem, with glyphs); Emergency calls group (three rows with phone glyph and number as the value, no chevron) with footer.
- **Tokens:** Shared list tokens.
- **Glass:** Back **regular**; list solid.
- **Motion:** System push to a topic page; an emergency row hands over to the phone's dialer at once.
- **Notes:** Numbers shown: Police 999, SAMU 114, Fire and rescue 115, from the feature inventory, which asks for them to be checked before release.

| Name | English | Français |
|---|---|---|
| settings_help | Help | Aide |
| help_using | Using Koltar | Utiliser Koltar |
| help_getting_started | Getting started | Premiers pas |
| help_routes_traffic | Routes and traffic | Itinéraires et trafic |
| help_reports | Making and answering reports | Faire et confirmer des signalements |
| help_warnings | Cyclone and rain warnings | Avis de cyclone et de pluie |
| help_no_signal | Using Koltar without signal | Utiliser Koltar sans réseau |
| help_tell_us | Tell us | Dites-le-nous |
| help_map_issue | Report a map issue | Signaler une erreur de carte |
| settings_app_problem | Report an app problem | Signaler un problème dans l’application |
| help_emergency | Emergency calls | Appels d’urgence |
| call_police | Police | Police |
| call_samu | Ambulance (SAMU) | Ambulance (SAMU) |
| call_fire | Fire and rescue | Pompiers |
| help_emergency_footer | Tapping a number starts a call from your phone. | Touchez un numéro pour appeler depuis votre téléphone. |

## About and licences

- **Components:** Header (app icon 88, name, version); Map data group (OSM row with licence line); Open-source licences group; On our servers group; Terms of use and Privacy notice rows; footer.
- **Tokens:** Name 22/28 bold koltar-900; version 15/20 koltar-500; licence names as values koltar-500.
- **Glass:** Back **regular**; header sits on the page background, no card; list solid.
- **Motion:** System push to each licence text; rubber band.
- **Notes:** Licences listed, from plan.md: in the app, Ferrostar (BSD-3-Clause), MapLibre Native (BSD-2-Clause), Protomaps basemaps (BSD-3-Clause), and on Android only Haze (Apache-2.0) and Inter (SIL Open Font License 1.1); on our servers, Valhalla (MIT) and Photon (Apache-2.0). Product names are not translated. The final list comes from the build's dependency report, not from this file. The app icon is concept A and provisional.

| Name | English | Français |
|---|---|---|
| settings_about | About and licences | À propos et licences |
| version | Version %1$s | Version %1$s |
| map_data | Map data | Données cartographiques |
| osm_attribution | © OpenStreetMap contributors | © les contributeurs d’OpenStreetMap |
| osm_licence | Map data, Open Database License 1.0 | Données cartographiques, Open Database License 1.0 |
| oss_licences | Open-source licences | Licences open source |
| on_our_servers | On our servers | Sur nos serveurs |
| terms | Terms of use | Conditions d’utilisation |
| privacy_notice | Privacy notice | Politique de confidentialité |
| about_footer | Koltar is the Creole word for tarmac. | Koltar est le mot créole qui désigne le bitume. |

## Map issue form

- **Components:** Long-press pin left visible on the map; sheet with handle, header (Close circle, title), nearest street line, What's wrong here choice list (four rows, one with a second line), optional note field 80 tall, footer, Send capsule.
- **Tokens:** Sheet text glass-ink; groups white; checkmark lagoon-ink (on a white row, so allowed); Send solid koltar-900 with white text, disabled koltar-100 fill with koltar-500 text.
- **Glass:** Sheet **thick**, 28 top corners, 652 detent; Close **regular**; groups and Send solid.
- **Motion:** Sheet rises with **standard**, content by **sheet-mask**. On Send the sheet closes onto the pin, the pin plays one **confirm** pulse with a success haptic, and the snackbar shows with **standard**.
- **Notes:** Parked only. It becomes an issue for the map team with the coordinates, the choice and the note; no account and no reply inbox. The inventory's longer type list (wrong address, missing roundabout, wrong speed limit) is an open question.

| Name | English | Français |
|---|---|---|
| map_issue_title | Map issue | Erreur de carte |
| map_issue_near | Near %1$s, %2$s | Près de %1$s, %2$s |
| example | Near Royal Road, Pailles | Près de Royal Road, Pailles |
| map_issue_question | What’s wrong here? | Qu’est-ce qui ne va pas ici ? |
| issue_turn | Wrong turn restriction | Interdiction de tourner erronée |
| issue_turn_sub | A turn is allowed or banned on the map but not on the road | Un virage est autorisé ou interdit sur la carte mais pas sur la route |
| issue_missing_road | Missing road | Route manquante |
| issue_wrong_name | Wrong name | Nom erroné |
| issue_other | Other | Autre |
| issue_note | Note, optional | Remarque, facultative |
| issue_note_hint | Tell us what you see on the road | Dites-nous ce que vous voyez sur la route |
| issue_footer | Sent with this spot and no name. The people who look after Koltar’s map check it and fix the map. | Envoyé avec cet endroit et sans nom. Les personnes qui entretiennent la carte de Koltar le vérifient et corrigent la carte. |
| send | Send | Envoyer |
| issue_sent | Thanks, your map issue was sent. | Merci, votre erreur de carte a été envoyée. |
| issue_queued | No signal now, so your map issue will be sent when you’re back online. | Pas de réseau pour l’instant, votre erreur de carte sera envoyée dès le retour du réseau. |

## Report an app problem

- **Components:** Full-height sheet: header (Close circle, title), What went wrong choice list (five rows), What happened text field 120 tall (required), Add phone and app details switch with the details as its second line, footer, Send capsule.
- **Tokens:** Sheet koltar-050 (solid twin); groups white; checkmark lagoon-ink; Send koltar-900.
- **Glass:** Close **regular**; the sheet itself is solid because a full-height iOS 26 sheet is opaque.
- **Motion:** Rises with **standard**; on Send it closes with **morph** and the snackbar shows with **standard**.
- **Notes:** Goes to the project's issue intake with the choice, the text and, if allowed, the details. Send is disabled until the text field has text.

| Name | English | Français |
|---|---|---|
| app_problem_title | Report an app problem | Signaler un problème dans l’application |
| app_problem_question | What went wrong? | Qu’est-ce qui n’a pas marché ? |
| problem_route | Directions or route | Guidage ou itinéraire |
| problem_reports | Reports and alerts | Signalements et alertes |
| problem_voice | Voice | Voix |
| problem_map | Map display | Affichage de la carte |
| problem_other | Something else | Autre chose |
| what_happened | What happened | Ce qui s’est passé |
| what_happened_hint | Describe what happened | Décrivez ce qui s’est passé |
| example | The voice said the 3rd exit at Phoenix roundabout, but the road I needed was the 2nd. | La voix a dit la 3e sortie au rond-point de Phoenix, mais la route qu’il me fallait était la 2e. |
| add_details | Add phone and app details | Ajouter les infos du téléphone et de l’application |
| details_value | %1$s, %2$s, Koltar %3$s | %1$s, %2$s, Koltar %3$s |
| example | iPhone 16, iOS 26.2, Koltar 0.1.0 | iPhone 16, iOS 26.2, Koltar 0.1.0 |
| app_problem_footer | There are no accounts, so we can’t write back to you. Fixes arrive in app updates. | Il n’y a pas de compte, donc nous ne pouvons pas vous répondre. Les corrections arrivent avec les mises à jour. |
| send | Send | Envoyer |
| app_problem_sent | Thanks, we got your message. | Merci, nous avons bien reçu votre message. |

## Reporting blocked

- **Components:** Sheet from the Report button: handle, report glyph 28 in a 56 koltar-100 disc, title with the time the block lifts, two body paragraphs, OK capsule 64 tall.
- **Tokens:** Title 22/28 bold glass-ink; body 17/22 glass-ink; OK koltar-900 with white text 18 bold.
- **Glass:** Sheet **thick**, floating 8 from the edges, 28 top corners; OK solid.
- **Motion:** Report button grows into the sheet with **morph**, or **driving** above 10 km/h; OK reverses it. Closes by itself after 8 s while moving. No pulse, no haptic.
- **Notes:** The time comes from `retryAt` in the server's 429 reply (backend docs/api.md), formatted by the locale. Two cases: `report_cooldown` blocks new reports of one type only (that type's button greys out until retryAt, votes still work); `rate_limited` pauses reports and Still there / Gone answers together, and the sheet uses the paused strings below. No count of reports and no rule is quoted, so the copy stays right whatever numbers Backend sets. Not spoken while driving.

| Name | English | Français |
|---|---|---|
| blocked_title | You can report again at %1$s | Vous pourrez signaler à nouveau à %1$s |
| example | You can report again at 08:40 | Vous pourrez signaler à nouveau à 08:40 |
| blocked_body | Lots of reports came from this phone in a short time, so new ones are paused for a while. Alerts ahead and directions keep working as usual. | Beaucoup de signalements sont partis de ce téléphone en peu de temps, alors les nouveaux sont en pause un moment. Les alertes et le guidage continuent normalement. |
| blocked_thanks | Thanks for helping other drivers. | Merci d’aider les autres automobilistes. |
| blocked_type_title | You can report this again at %1$s | Vous pourrez le signaler à nouveau à %1$s |
| paused_title | Reports and answers are paused until %1$s | Les signalements et les réponses sont en pause jusqu’à %1$s |
| paused_body | Alerts ahead and directions keep working as usual. | Les alertes et le guidage continuent normalement. |
| ok | OK | OK |

## Onboarding, language

- **Components:** Logo 72; heading in English with the French heading under it; two 64 rows; Continue capsule.
- **Tokens:** Page koltar-050; heading koltar-900 28/34 bold; French line koltar-500 22/28 semibold; rows white; checkmark lagoon-ink; Continue koltar-900.
- **Glass:** None; onboarding is page content.
- **Motion:** Checkmark **crossfade-blur**; Continue label swaps with **crossfade-blur**; next step by the system push.
- **Notes:** Both headings always show, whatever language is chosen. The selection is preset from the phone's language.

| Name | English | Français |
|---|---|---|
| choose_language | Choose your language | Choisissez votre langue |
| lang_english | English | English |
| lang_french | Français | Français |
| continue | Continue | Continuer |

## Onboarding, what Koltar does

- **Components:** Skip text button top right; drawing (tarmac strip through a clockwise roundabout, M1 shield, location puck); heading; body; slide marker (two tarmac bars); Next capsule.
- **Tokens:** Strip koltar-900 with a 3 px dashed paint-yellow centre line (9 on 8); unused arm koltar-200; heading koltar-900; body koltar-500; marker current koltar-900 with yellow dash, other koltar-300.
- **Glass:** None.
- **Motion:** Centre line draws once with **route-reveal** on first show; slides page with the finger and rubber-band; no loop.

| Name | English | Français |
|---|---|---|
| skip | Skip | Passer |
| ob1_title | Directions made for Mauritius and Rodrigues | Un guidage pensé pour Maurice et Rodrigues |
| ob1_body | Turn-by-turn guidance on the left side of the road, with roundabouts taken clockwise and roads named as signed. Traffic, closures and MMS warnings change your route as they happen. | Un guidage pas à pas qui roule à gauche, prend les ronds-points dans le sens des aiguilles d’une montre et nomme les routes comme sur les panneaux. Le trafic, les fermetures et les avis des MMS modifient votre itinéraire en direct. |
| next | Next | Suivant |
| cd_slide | Slide %1$d of %2$d | Page %1$d sur %2$d |

## Onboarding, how reports work

- **Components:** Skip; drawing (tarmac strip with jam, flood and police pins); heading; body; slide marker (second current); Next.
- **Tokens:** As the first slide; pins from `../icons/pin-*.svg`.
- **Glass:** None.
- **Motion:** Pins appear with the slide; no pulse, since nothing was tapped.

| Name | English | Français |
|---|---|---|
| ob2_title | Drivers warn each other | Les automobilistes s’avertissent mutuellement |
| ob2_body | Tap Report to mark a jam, police, a flooded road and more. Drivers who pass later answer Still there or Gone, so old reports clear. Nobody sees who sent a report. | Touchez Signaler pour indiquer un embouteillage, la police, une route inondée et plus encore. Les automobilistes qui passent ensuite répondent Toujours là ou Plus là, et les anciens signalements disparaissent. Personne ne voit qui a envoyé un signalement. |
| next | Next | Suivant |

## Onboarding, location explainer

- **Components:** Locate glyph 32 in a 64 koltar-100 disc; left-aligned heading; two paragraphs; Continue and Not now capsules.
- **Tokens:** Heading koltar-900 28/34; body koltar-500 17/22; Continue koltar-900; Not now plain.
- **Glass:** None.
- **Motion:** Continue shows the system prompt; Not now moves on by the system push.
- **Notes:** The hint quotes the system's own button label, so each platform has its own string; both French labels must be checked against the current system wording before release. If skipped, the home map opens centred on Port Louis (Port-Louis in French text) and asks again on the first Locate or Start tap.

| Name | English | Français |
|---|---|---|
| loc_title | Koltar needs your location to guide you | Koltar a besoin de votre position pour vous guider |
| loc_body | Your position shows you on the map and gives turn-by-turn directions. While you drive, your speed on each road can be shared with no name, to show traffic. You can turn that off in Settings, Privacy. | Votre position vous place sur la carte et permet le guidage pas à pas. Pendant la conduite, votre vitesse sur chaque route peut être partagée sans nom, pour montrer le trafic. Vous pouvez désactiver ce partage dans Paramètres, Confidentialité. |
| loc_hint_ios | On the next screen, choose Allow While Using App. | À l’écran suivant, choisissez « Autoriser lorsque l’app est active ». |
| loc_hint_android | On the next screen, choose While using the app. | À l’écran suivant, choisissez « Lorsque vous utilisez l’appli ». |
| continue | Continue | Continuer |
| not_now | Not now | Plus tard |

## Onboarding, system location prompt

- **Components:** System alert drawn by iOS over the explainer, with our purpose string.
- **Tokens:** System drawn; the mockup approximates it on **thick** glass with a 40% koltar-900 scrim.
- **Glass:** System.
- **Motion:** System.
- **Notes:** Put the purpose string in `InfoPlist.strings` for both languages. If precise location is turned off, the map shows a line that directions need precise location, with a button to the phone's settings.

| Name | English | Français |
|---|---|---|
| NSLocationWhenInUseUsageDescription | Koltar uses your location to show where you are and to give turn-by-turn directions. | Koltar utilise votre position pour vous situer sur la carte et vous guider pas à pas. |
| (system buttons) | Allow Once, Allow While Using App, Don’t Allow | drawn by iOS in the phone’s language, not in our strings |

## Onboarding, notifications explainer

- **Components:** Cyclone glyph 32 in a 64 koltar-100 disc; heading; paragraph; Turn on notifications and Not now capsules.
- **Tokens:** As the location explainer.
- **Glass:** None.
- **Motion:** Turn on notifications shows the system prompt (not drawn); both buttons move on by the system push.
- **Notes:** Android 13 and later needs POST_NOTIFICATIONS at this step; older Android skips the system prompt.

| Name | English | Français |
|---|---|---|
| notif_ob_title | Get MMS cyclone and rain warnings | Recevez les avis de cyclone et de pluie des MMS |
| notif_ob_body | Warnings from Mauritius Meteorological Services reach you even when Koltar is closed. Leave-by reminders for planned drives come the same way, if you turn them on. | Les avis des Mauritius Meteorological Services vous parviennent même quand Koltar est fermé. Les rappels de départ pour vos trajets prévus arrivent de la même façon, si vous les activez. |
| turn_on_notifications | Turn on notifications | Activer les notifications |
| not_now | Not now | Plus tard |

## Onboarding, Home and Work

- **Components:** Heading; one line; group with Home and Work rows (glyph, label, “Add an address”); Go to the map and Skip for now capsules.
- **Tokens:** Rows white; second line koltar-500; a set row shows the place name and a lagoon-ink checkmark.
- **Glass:** None.
- **Motion:** A row opens Search with **morph** from the row; on return the row's second line swaps with **crossfade-blur**. Leaving onboarding: the map appears and the camera settles on the driver with spring **standard**.

| Name | English | Français |
|---|---|---|
| set_home_work_title | Set Home and Work | Définissez Domicile et Travail |
| set_home_work_body | Then one tap on the map starts the drive to either. | Ensuite, une seule touche sur la carte lance le trajet vers l’un ou l’autre. |
| shortcut_home | Home | Domicile |
| shortcut_work | Work | Travail |
| add_address | Add an address | Ajouter une adresse |
| go_to_map | Go to the map | Aller à la carte |
| skip_for_now | Skip for now | Passer pour l’instant |

## Settings, Android

- **Components:** Large top app bar (Back arrow in 48 target, title 28/36); Language row; section headers Driving, On this phone, Help and information; rows with glyph, headline and supporting text showing the current value.
- **Tokens:** Page koltar-050; headline koltar-900 16/22 Inter; supporting koltar-500 14/20; headers koltar-500 13/18 semibold. Ripple koltar-900 at 10%.
- **Glass:** None on list pages; app bar solid koltar-050, white with a 1 dp koltar-100 line once scrolled.
- **Motion:** App bar collapses to 64 on scroll; shared-axis X push, 300 ms; our rubber band replaces the stretch overscroll; Reduce Motion **reduce-motion fade**.
- **Notes:** Row and group names are the iOS strings above. Supporting text is built from the current settings; every value shown is an example. When more than one report type is off, summary_alerts reads “%1$d types off” / “%1$d types désactivés”.

| Name | English | Français |
|---|---|---|
| summary_map_display | Auto theme, 3D | Thème auto, 3D |
| summary_voice | Voice on | Voix activée |
| summary_navigation | Car, unpaved roads avoided | Voiture, routes non goudronnées évitées |
| summary_alerts | %1$s off | %1$s désactivé |
| example | Broken traffic light off | Feu en panne désactivé |
| summary_speedometer | Warn from %1$d km/h over | Avertir à partir de %1$d km/h au-dessus |
| summary_notifications | MMS weather warnings on | Avis météo des MMS activés |
| summary_privacy | Anonymous speeds shared | Vitesses anonymes partagées |
| version | Version %1$s | Version %1$s |

## Onboarding, language, Android

- **Components:** Logo 64; heading and French line; two 64 radio rows on white; Continue capsule above the gesture bar.
- **Tokens:** Radio lagoon-ink when chosen, koltar-500 ring when not; label 16/22 Inter semibold; Continue koltar-900.
- **Glass:** None.
- **Motion:** Radio fill **snappy**; Continue label **crossfade-blur**; next step shared-axis X.
- **Notes:** The same radio rows, without logo and headings, are Settings, Language on Android.

| Name | English | Français |
|---|---|---|
| choose_language | Choose your language | Choisissez votre langue |
| continue | Continue | Continuer |

## Open questions

1. **Material 3 on Android.** The brief says Material 3 is not the visual base and every Android surface takes the iOS 26 look; this task asked for Material 3 lists. The Android mockups take Material 3's list structure (flat rows, supporting text, no chevrons, large top app bar) and nothing else. Design lead to confirm, or ask for grouped iOS-style lists on Android too.
2. **Yellow for main buttons.** These screens keep paint-yellow for Start, Go and Report only and use koltar-900 for Continue, Send and OK. Confirm, or allow yellow for onboarding's main button.
3. **Menu entry.** Decided (Dec 30, design lead): the Menu target sits inside the right end of the floating “Where are you going?” capsule, with no resting sheet on the home map. `screens.html` still needs that change, and the menu glyph needs adding to `../icons/`.
4. **Theme choices.** The feature inventory suggests a fourth theme, Same as phone; the brief asked for Auto, Light, Dark. Auto here follows sunset. Decide whether Auto should mean the phone's setting instead.
5. **Unpaved roads and difficult junctions.** The inventory proposes three choices for unpaved roads and an Avoid difficult junctions switch (right turns across traffic). Drawn as one switch, as asked.
6. **Notifications list.** The inventory also has floods and closures on saved routes, and report confirmed or cleared. Add them, or keep two rows for v1.
7. **Map issue types.** Four types as asked; the inventory lists six plus wrong speed limit (missing roundabout is common on new Mauritian roundabouts).
8. **Alert distance on motorways.** The 20-second floor is a proposal. The App team sets the trigger rules.
9. **Rate limit while blocked.** Settled by Backend: 429 replies carry retryAt; report_cooldown blocks one type and leaves votes working; rate_limited pauses reports and votes together.
10. **Emergency numbers.** 999, 114 and 115 come from the feature inventory and must be checked against official sources before release.
11. **Licences list.** Taken from plan.md; the shipped list must come from each build's dependency report.
12. **iOS 26 list metrics.** Group corner radius (24 here) and row height (52, above Apple's 44 to meet the 48 target rule) are our values; the system `.insetGrouped` style draws its own radius on iOS 26, so QA should compare and pick one.
13. **New type roles.** Page title (34/41 iOS, 28/36 Android) and onboarding heading (28/34) are not in tokens.md yet.
14. **Glyphs.** Thirteen glyphs are drawn inline (list above) and need adding to `../icons/` with Android drawable names.
15. **Logo.** Settled: the Island logo (logo/final/) is on the menu header, About and onboarding.

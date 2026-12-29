# Official warnings: where they come from

Checked on 29 December 2026. Code: `src/warnings/levels.js`, `src/warnings/mms.js`.

## Summary

- **Primary source:** the Mauritius Meteorological Services (MMS) CAP 1.2 feed,
  `https://cap-sources.s3.amazonaws.com/mu-mms-en/rss.xml`. It is the feed listed
  for MMS in the WMO Register of Alerting Authorities. It is an RSS 2.0 index;
  each item links to one signed CAP 1.2 document in the same folder.
- **Fallback:** the bulletin pages on `metservice.intnet.mu`, read as text.
- **Polling:** every 5 minutes is enough. MMS publishes a new CAP alert only when a
  warning is issued or changes; in December 2026 the feed held 3 items over 8 days.

## Sources checked

| URL | Reachable from the build environment | Notes |
|---|---|---|
| `https://alertingauthority.wmo.int/authorities.php?recId=185` | Only through a web reader (direct HTTPS blocked by our proxy) | MMS entry in the WMO register. Lists the CAP RSS feed above. Legal basis: Mauritius Meteorological Services Act 2019. Hazard categories Met and Geo. |
| `https://cap-sources.s3.amazonaws.com/mu-mms-en/rss.xml` | Yes | RSS 2.0, `<language>en</language>`, items with title, link, guid (the CAP identifier), pubDate. Has `<atom:link rel="hub" href="//alert-hub.appspot.com">`, so a WebSub push may be possible later. |
| `https://cap-sources.s3.amazonaws.com/mu-mms-en/<yyyy-mm-dd-hh-mm-ss>.xml` | Yes | CAP 1.2 with `sent`, `onset`, `expires`, `headline`, `event`, `areaDesc` (`Rodrigues`, `Mauritius`), polygon or circle, XML signature. |
| `https://cap-sources.s3.amazonaws.com/mu-mms-fr/rss.xml` | Yes, HTTP 404 | No French feed. Our French text comes from `levels.js`. |
| `http://metservice.intnet.mu/` and bulletin pages | Only through a web reader (direct access blocked by our proxy; plain HTTP only) | Home page links to cyclone bulletins for Mauritius and Rodrigues (English, French, Creole), torrential rain bulletin, special weather bulletin, heavy swell, storm surge and tsunami bulletins. No RSS, JSON or CAP link on the site. |
| `http://metservice.intnet.mu/tropical-cyclone/warning-system.php` | Web reader | Class definitions (below). |
| `http://metservice.intnet.mu/tropical-cyclone/precautions.php` | Web reader | Public precautions per class. |
| `http://metservice.intnet.mu/torrential-rain/torrential-rain-warning-system.php`, `.../precautions.php` | Web reader | Torrential rain criteria and precautions. |
| PreventionWeb case study "Mauritius modernizes alerts with the Common Alerting Protocol" | Web reader | CAP launched in 2023 by MMS, NDRRMC and the ICT Authority; alerts go to TV, radio, SMS, apps, sirens and billboards. No feed URL given. |
| myt Weather app (`https://www.myt.mu/mobile/mytweather-app/`) | Not checked | Linked from the MMS site. No public API found. |

The fixtures in `test/fixtures/mms-cap-*.xml` are real files from the feed (XML
signature removed to keep them small). Files named `sample-*` are hand-made in the
same layout, because no live cyclone Class II–IV, termination, torrential rain or
cancel message was available, and because the HTML pages could not be saved raw.

## What the warnings mean

### Cyclone warning classes (Mauritius and Rodrigues, one system)

Timing is set against the arrival of gusts of 120 km/h.

| Level | Issued | Public guidance from MMS | Our `drivingImpact` |
|---|---|---|---|
| Class I | 36 to 48 h before the gusts | Prepare: secure windows and doors | `none` |
| Class II | With about 12 h of daylight left before the gusts | Store water, follow bulletins | `caution` |
| Class III | With about 6 h of daylight left before the gusts | Avoid going outside; keep away from flood and storm surge areas; secure vehicles | `avoid` |
| Class IV | Gusts of 120 km/h are being recorded and will continue | Stay inside, in the safest part of the house | `stay_home` |
| Termination | After Class I or II, or after a Safety Bulletin (which lifts Class III or IV), once the National Crisis Committee agrees | Stay sheltered until the all-clear; watch for power lines, trees, debris and flooded watercourses | `caution` |

We treat a Safety Bulletin as `termination` too: the class warning has been lifted
but the roads are not yet safe.

### Rain

- **Torrential Rain Warning:** 100 mm of rain accumulated in a region, or expected
  in the next hour, with more rain to come. Precautions: postpone long road trips,
  never cross flooded roads or bridges, keep away from rivers, keep children home.
- **Heavy Rain Warning:** a lower level, issued in CAP with `event` "Heavy rain",
  `severity` Severe and instructions about reduced visibility and water on roads.
  MMS's public pages do not publish its threshold. A third-party guide says it is
  given 30 minutes to 6 hours ahead of intense rain; we did not find this on an
  MMS page.

### To check before v1.0

The `severity` and `drivingImpact` we give each level (the tables above and in
`docs/alerts.md`, values in `src/warnings/levels.js`) are our own reading of the
MMS guidance, not values MMS publishes. Before v1.0 someone who knows MMS
warnings and how drivers in Mauritius act on them must check every level, in
particular `drivingImpact` for Class I (`none`), Termination (`caution`) and
Heavy Rain (`caution`). Until then the mapping stays as it is.

### Rodrigues

Rodrigues gets its own warnings: separate cyclone bulletin pages, and CAP alerts with
`areaDesc` "Rodrigues" (both real December 2026 examples are for Rodrigues only).
Agalega and St Brandon alerts, if any, are ignored.

## How the code reads them

1. Fetch the RSS index (8 s timeout, `User-Agent: MauritiusNavBackend/0.1 ...`).
2. Take items from the last 72 h (at most 12) and fetch each CAP document. Links are
   followed only when they are HTTPS and in the same folder as the feed.
3. Classify each alert from its headline (then description, then event):
   cyclone Class 1–4, termination or Safety Bulletin, torrential rain, heavy rain.
   Other events (heavy swell, storm surge, tsunami) are not road warnings and are
   skipped for now.
4. Resolve the set: newest message per kind and area wins, `Update` and `Cancel`
   remove the messages they reference, `status` other than `Actual` is ignored,
   expired messages are dropped. A termination with no `expires` stays for 6 h.
5. If a CAP document cannot be fetched, its RSS item is used instead (no expiry; an
   item counts for 6 h for rain, 12 h for cyclones).
6. If the feed itself fails, read the bulletin pages. A page that is not an MMS page
   throws `MmsFormatError` (`MMS_UNRECOGNISED`); if no page can be read, `source` is
   `null` and the API must say "warnings unavailable", not "no warnings".

`diffWarnings` matches warnings by kind and area, so the push job sends a message
when a warning starts or changes level, and a CAP Cancel when it ends or a
termination arrives.

## Still unknown

- The HTML of a bulletin page while a warning is in force. The fallback parser looks
  for sentences such as "Cyclone Warning Class II is in force in Mauritius" and "The
  Torrential Rain Warning ... in force"; it is tested only on hand-made pages. Save a
  real page as a fixture the next time a warning is issued.
- How MMS ends a warning in CAP: a `Cancel`, an `Update`, a new "Termination" alert,
  or only by letting `expires` pass. All four are handled. On 15 December 2026 the
  Class 1 alert for Rodrigues simply expired, with no further cyclone message.
- Whether a cyclone episode gets one CAP alert per class change or one per bulletin.
- The CAP `sender` is a webmail address and the signature uses the alert-hub.org
  certificate, not an MMS one. We do not check signatures yet; the feed is only read
  over HTTPS from the bucket listed by the WMO.
- Whether Heavy Rain Warnings are also posted on a page (the special weather bulletin
  page is read as a guess).
- The feed lags behind radio and TV announcements by an unknown time.
- Network access from production Workers to both hosts is not yet verified; this
  build environment could reach only the S3 feed directly.

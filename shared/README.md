# Koltar shared module

Kotlin Multiplatform code used by both phone apps: the JVM target is used by the Android app,
and the `KoltarShared` XCFramework (iosArm64, iosSimulatorArm64) by the iOS app.

Run the tests on any machine with Java 21:

```sh
KOLTAR_SHARED_ONLY=true ./gradlew :shared:jvmTest
```

Two tests read files from the routing folder and are skipped when those are missing:
`ReferenceRequestsTest` (`routing/docs/reference-requests`, or `-Pkoltar.referenceRequests=<dir>`)
and `RouteFixtureTest`, which checks the captured gateway answer
`routing/test/fixtures/route-port-louis-mahebourg.osrm.json` (or `-Pkoltar.routeFixtures=<dir>`):
code `Ok`, a polyline6 shape inside Mauritius whose length matches the route distance, a
manoeuvre and banner and voice instruction lists on every step (filled on every step before the
arrival), step distances in metres adding up to the route, and English voice text.

The iOS klibs also compile on Linux (`:shared:compileKotlinIosArm64`); the framework itself is
linked on macOS:

```sh
KOLTAR_SHARED_ONLY=true ./gradlew :shared:assembleKoltarSharedXCFramework
```

## Public API used by the apps (v0.1.0)

Swift sees `suspend` functions as `async throws`; every one of them is marked
`@Throws(KoltarException::class, CancellationException::class)`. Swift does not see Kotlin
default arguments, so pass every argument from Swift.

```kotlin
// package mu.koltar.shared

// Endpoints come from build config: API_URL (backend root, without /v1), ROUTING_URL, SEARCH_URL.
class KoltarConfig(val apiUrl: String, val routingUrl: String, val searchUrl: String)

// One entry point per app. Each platform creates it once at start-up.
class Koltar(config: KoltarConfig, transport: HttpTransport, credentials: DriverCredentials?) {
    constructor(config: KoltarConfig)                                  // platform HTTP engine, no tokens
    constructor(config: KoltarConfig, credentials: DriverCredentials)  // for reporting and voting
    val search: SearchService
    val closures: ClosuresService
    val reports: ReportsService      // v0.3.0
    val warnings: WarningsService    // v0.4.0
}

// Firebase ID token (anonymous sign-in) and App Check token (Play Integrity / App Attest).
interface DriverCredentials {
    suspend fun idToken(): String?
    suspend fun appCheckToken(): String?
}

class SearchService {
    // Call once at start-up with the text of the bundled data/aliases.json.
    fun loadAliases(jsonText: String): Int
    // Photon search limited to Mauritius and Rodrigues (limit 8), local names first.
    suspend fun search(text: String, language: AppLanguage, near: GeoPoint?): List<Place>
    suspend fun reverse(position: GeoPoint, language: AppLanguage): Place?
}

class ClosuresService {
    // GET /v1/closures.geojson, as closed exterior rings, worst first.
    suspend fun fetch(): List<ClosureArea>
}

object RouteOptions {
    // Extra Valhalla options for Ferrostar's Valhalla adapter, as a JSON object string:
    // costing_options, directions_options (en-GB or fr-FR, kilometers), alternates = 2.
    // Closures are added by the routing gateway; ClosuresService is for drawing them on the map.
    // A failed route answer body can be read with RouteError.parse(body).
    fun valhallaOptionsJson(language: AppLanguage, costing: Costing): String
    fun costingName(costing: Costing): String   // "auto", "motorcycle" or "bus"
    val car: Costing          // Costing.AUTO     (Swift: RouteOptions.shared.car)
    val motorcycle: Costing   // Costing.MOTORCYCLE
    val bus: Costing          // Costing.BUS
}

class ReportsService {
    suspend fun inArea(bbox: BoundingBox): ReportsSnapshot                    // GET /v1/reports
    suspend fun alongRoute(route: List<GeoPoint>, bufferM: Int): ReportsSnapshot  // polyline6; DEFAULT_BUFFER_M = 60
    suspend fun submit(report: NewReport): SubmitResult                       // usually through ReportQueue
    // PATCH /v1/reports/{id}: pick the subtype and/or side within 60 s of the server receiving
    // the report. Null keeps a value; at least one must be given.
    suspend fun refine(reportId: String, subtype: ReportSubtype?, side: ReportSide?): RefineResult
    // The same for a report from submit: also checks subtype and side against its type and the
    // 60 s window on the phone clock before sending.
    suspend fun refine(report: Report, subtype: ReportSubtype?, side: ReportSide?): RefineResult
    suspend fun vote(reportId: String, vote: VoteKind, fix: GpsFix): VoteResult
    fun sender(): ReportSender                                               // for ReportQueue.flush
}

data class SubmitResult(val report: Report, val merged: Boolean) {
    val canRefine: Boolean              // false when merged into another driver's report
    fun isRefinable(nowMs: Long): Boolean
}
data class RefineResult(val report: Report, val changed: Boolean)   // changed = false: same values again

class WarningsService {
    suspend fun fetch(): WarningsSnapshot   // then WarningBanner.state(snapshot, area, language, now)
}

class KoltarException(val code: String, ..., val httpStatus: Int?, val retryAfterMs: Long?, ..., val retryAtMs: Long?) : Exception {
    val stringKey: String   // "error.<code>"; Strings.errorKey(e) falls back to "error.unknown"
    // retryAtMs is the body's retryAt on a 429 (report_cooldown and rate_limited), retryAfterMs
    // the Retry-After header. These pick retryAt when the phone clock agrees with it (between now
    // and 2 h ahead, within 2 min of now + Retry-After), else now + Retry-After.
    fun retryAtOrNull(nowMs: Long): Long?
    fun retryDelayMs(nowMs: Long): Long?
    companion object { fun retryMoment(nowMs: Long, retryAtMs: Long?, retryAfterMs: Long?): Long? }
}

data class ClosureArea(val id: String, val ring: List<GeoPoint>)
enum class Costing { AUTO, MOTORCYCLE, BUS }   // Swift: Costing.car, .motorcycle, .bus

// package mu.koltar.shared.geo
data class GeoPoint(val lat: Double, val lon: Double)
// package mu.koltar.shared.search
data class Place(val name: String, val detail: String, val position: GeoPoint)
// package mu.koltar.shared.i18n
enum class AppLanguage { EN, FR }   // AppLanguage.fromLocaleTag("fr-MU")
```

Other packages: `reports` (`ReportType`, `ReportSubtype`, `ReportSide`, `Report`, `GpsFix`,
`ReportQueue`, `RouteAlerts`), `warnings` (`WarningLevel`, `WarningArea`, `WarningBanner`),
`routing` (`RouteCheck`, which tells whether the current route runs into a closure area), `tiles`
(`MapPack`, `MapPackManifest`), `geo` (`Polyline6` encode and decode), `time` (`IsoTime`).

### Swift names for `Costing`

`auto` is a C keyword, so the Objective-C header would rename `Costing.AUTO`. The entry carries
`@ObjCName("car")`: Kotlin 2.3.20 accepts `ObjCName` on enum entries (`:shared:compileKotlinIosArm64`
builds on Linux) and its Objective-C export names the entry from it, so Swift writes `Costing.car`,
`Costing.motorcycle` and `Costing.bus`. `RouteOptions.shared.car`, `.motorcycle` and `.bus` return
the same values, and `Costing.Companion.shared.fromWireId(id:)` still works for saved settings.

## One-tap reports

A report can go out with its type alone and get its subtype (and, for police and accidents, its
side) afterwards:

```kotlin
// package mu.koltar.shared.reports
enum class ReportType {
    val lifetimeMinutes: Int                 // life with no subtype: jam 30, police 60, accident 90,
                                             // hazard 120, flood 180, closure 360, traffic light 720, camera 120
    val withoutSubtype: ReportSubtype?       // police visible, closure closed, traffic light not_working,
                                             // camera mobile; null for jam, accident, hazard, flood
    val sides: List<ReportSide>              // police: MY_SIDE, OTHER_SIDE; accident: OTHER_SIDE; closure: MY_SIDE, OTHER_SIDE, BOTH; others: none
    fun accepts(side: ReportSide?): Boolean
    fun accepts(subtype: ReportSubtype?): Boolean
    fun lifetimeMinutes(subtype: ReportSubtype?): Int
}
enum class ReportSide { MY_SIDE, OTHER_SIDE, BOTH }   // wire my_side / other_side / both (closures only)

data class Report(val id: String, val type: ReportType, val subtype: ReportSubtype?, ...,
                  val side: ReportSide?, val receivedAtMs: Long?) {
    val behavesAs: ReportSubtype?            // subtype ?: type.withoutSubtype
    val affectsRouting: Boolean              // a closure with no subtype closes the road; a flood with none only warns
    val confirmationsToShow: Int             // 3 for fixed cameras only
    val appliesToHeadingDeg: Double?         // heading, + 180 for OTHER_SIDE (RouteAlerts uses it)
    val refinableUntilMs: Long?              // receivedAtMs + 60 s
    fun isRefinable(nowMs: Long): Boolean
}
val Report.nameKey: String                   // report.<type>.<subtype>, or report.<type> with none

class ReportQueue {
    suspend fun enqueue(type: ReportType, subtype: ReportSubtype?, position: GeoPoint, headingDeg: Double?,
                        fix: GpsFix, untilMs: Long?, side: ReportSide?): EnqueueResult
    suspend fun enqueue(subtype: ReportSubtype, position: GeoPoint, headingDeg: Double?,
                        fix: GpsFix, untilMs: Long?, side: ReportSide?): EnqueueResult
}
// New refusals: ReportRefusal.InvalidSubtype, ReportRefusal.InvalidSide (error.invalid_subtype, error.invalid_side).
// SendOutcome.Accepted(result: SubmitResult?) and FlushResult.submitted (clientId -> SubmitResult)
// give the report id of a queued report, so it can be refined once it goes up.
// SendOutcome.RetryLater(afterMs, atMs): the queue waits until retryAt when the phone clock agrees.
```

`Report.receivedAtMs` is the server's `receivedAt` when the answer has one; for the driver's own
`submit` without it, it is the phone's time just before the request went out, so the app's window
closes a little before the server's. A merged report (`SubmitResult.merged`) belongs to another
driver and cannot be refined. `refine` refusals come as `KoltarException` with codes
`edit_window_closed`, `not_report_owner`, `report_not_active`, `invalid_side` and
`invalid_subtype`; all of them are `isPermanent`.

Hazard subtypes: `object`, `pothole`, `stopped_vehicle`, `animal`, `oil`, `roadworks`, `fog`,
`slippery`, `blocked_lane`. Same-type waits are 5 min for police, closures, traffic lights and
cameras, 2 min for the others.

## Map packs

`MapPackManifest.parse(text)` reads routing's `tiles/manifest.json` (null when unreadable):

```kotlin
// package mu.koltar.shared.tiles
class MapPackManifest(val packs: List<MapPack>, val skipped: Int) {
    fun pack(id: String): MapPack?
    fun fileName(id: String): String?            // "mauritius.pmtiles" for "mu", "rodrigues.pmtiles" for "rod"
    fun packForSource(sourceId: String): MapPack?  // style source "base" -> mu, "base_rod" -> rod
    companion object { MAURITIUS = "mu"; RODRIGUES = "rod"; URL_PLACEHOLDER; STYLE_SOURCES; fun parse(jsonText: String): MapPackManifest? }
}
data class MapPack(val id: String, val nameEn: String, val nameFr: String, val version: String,
                   val url: String, val sha256: String, val bytes: Long, val bbox: BoundingBox) {
    val fileName: String         // last part of url
    val isDownloadable: Boolean  // https and not "@RELEASE_URL@/..."
    val region: Region?
    fun name(language: AppLanguage): String
}
```

Packs are keyed by manifest id; the file name on disk and in `<tilesBase>/<file>` is always
`MapPack.fileName`, never a style source id. Entries with an unsafe file name, a bad checksum,
size, version or box, or a repeated id are skipped and counted in `skipped`.

Network errors are thrown as `KoltarException` with a stable `code`: the backend error code
when the server sent one, otherwise `network`, `timeout`, `bad_response`, `server` (5xx) or
`rate_limited` (429). Each code maps to the string key `error.<code>`.

Reports go through `ReportQueue` with the GPS fix taken when the button was pressed. The queue
applies the backend's rules before anything is sent (report within 500 m of the fix, fix under
2 minutes old and within 100 m accuracy, per-type wait, 20 reports an hour), so the app can
explain a refusal at once. A queued report whose fix gets older than 2 minutes is dropped,
because the server would refuse it.

## Local names

`data/aliases.json` is the list of local place names the apps bundle, in the shape of
contracts.md section 3. The entries in it now are samples (ids start with `sample-`, positions
are rough) until the Routing team supplies the checked list.

## Road numbers

OSRM answers give a road known only by its number, such as the M1, an empty `name` and the
number in `ref`; Ferrostar's step keeps only the name. `StepRoads.fromOsrm(body)` reads, for
each route, the road of every step (its name, else its number), and `StepRoads.display(name,
ref)` does the same for one step. Banners already carry the number in their text.

## Strings

`shared/strings/en.json` and `shared/strings/fr.json` hold every user-facing text as flat
`{"key": "text"}` objects with the same keys. Report names follow the backend enum
(`report.<type>` and `report.<type>.<subtype>`), errors follow the backend codes (`error.<code>`).

`./gradlew :shared:generateStrings` writes them to `android/src/main/res/values{,-fr}/strings.xml`
and `ios/Koltar/Localizable.xcstrings`; the generated files are committed, so run the task after
any change to the JSON files (a test fails when they are out of date).

- Android resource names are the keys with dots and dashes turned into underscores:
  `report.jam.heavy` is `R.string.report_jam_heavy`.
- `{app_name}` is written out as the app name. Other `{name}` placeholders become `%1$s`,
  `%2$s` on Android and `%@` on iOS, or `%1$@`, `%2$@` when a text has more than one, numbered
  in the order of the English text so the French text may use another order.

## Report sheet

`ReportSheet` follows the backend's "Report sheet mapping" table. The first tap sends the type
alone; each Undo-bar choice is refined with `ReportsService.refine`.

Undo takes the report back. A report still waiting in the offline queue is dropped with
`ReportQueue.cancel(clientId)` and never goes. One that has gone is withdrawn with
`ReportsService.withdraw(result)` (`DELETE /v1/reports/{id}`) until
`SubmitResult.withdrawUntilMs`: the driver's own report, or, after a merged answer, only this
driver's confirmation of the other report. The apps keep the Undo bar on screen for 5 s, or
until that time when it comes sooner.

```kotlin
data class SheetChoice(val type: ReportType, val subtype: ReportSubtype?, val side: ReportSide?)
object ReportSheet {
    fun keysFor(type: ReportType): List<String>   // sheet string keys in display order
    fun choiceFor(key: String): SheetChoice?       // fixed chips; null for "towards" closure chips
    // "Towards <place>" closure chips: my_side when the place is ahead of the driver.
    fun closureTowards(bearingToPlaceDeg: Double, driverHeadingDeg: Double?): SheetChoice?
}
```

# Koltar shared module

Kotlin Multiplatform code used by both phone apps: the JVM target is used by the Android app,
and the `KoltarShared` XCFramework (iosArm64, iosSimulatorArm64) by the iOS app.

Run the tests on any machine with Java 21:

```sh
KOLTAR_SHARED_ONLY=true ./gradlew :shared:jvmTest
```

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
    fun costingName(costing: Costing): String   // "auto" or "motorcycle"
}

class ReportsService {
    suspend fun inArea(bbox: BoundingBox): ReportsSnapshot                    // GET /v1/reports
    suspend fun alongRoute(route: List<GeoPoint>, bufferM: Int): ReportsSnapshot  // polyline6; DEFAULT_BUFFER_M = 60
    suspend fun submit(report: NewReport): SubmitResult                       // usually through ReportQueue
    suspend fun vote(reportId: String, vote: VoteKind, fix: GpsFix): VoteResult
    fun sender(): ReportSender                                               // for ReportQueue.flush
}

class WarningsService {
    suspend fun fetch(): WarningsSnapshot   // then WarningBanner.state(snapshot, area, language, now)
}

class KoltarException(val code: String, ..., val httpStatus: Int?, val retryAfterMs: Long?) : Exception {
    val stringKey: String   // "error.<code>"; Strings.errorKey(e) falls back to "error.unknown"
}

data class ClosureArea(val id: String, val ring: List<GeoPoint>)
enum class Costing { AUTO, MOTORCYCLE }

// package mu.koltar.shared.geo
data class GeoPoint(val lat: Double, val lon: Double)
// package mu.koltar.shared.search
data class Place(val name: String, val detail: String, val position: GeoPoint)
// package mu.koltar.shared.i18n
enum class AppLanguage { EN, FR }   // AppLanguage.fromLocaleTag("fr-MU")
```

Other packages: `reports` (`ReportType`, `ReportSubtype`, `Report`, `GpsFix`, `ReportQueue`,
`RouteAlerts`), `warnings` (`WarningLevel`, `WarningArea`, `WarningBanner`), `routing`
(`RouteCheck`, which tells whether the current route runs into a closure area), `geo`
(`Polyline6`), `time` (`IsoTime`).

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

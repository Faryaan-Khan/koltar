# Koltar shared module

Kotlin Multiplatform code used by both phone apps: the JVM target is used by the Android app,
and the `KoltarShared` XCFramework (iosArm64, iosSimulatorArm64) by the iOS app.

Run the tests on any machine with Java 21:

```sh
KOLTAR_SHARED_ONLY=true ./gradlew :shared:jvmTest
```

Build the iOS framework on macOS:

```sh
KOLTAR_SHARED_ONLY=true ./gradlew :shared:assembleKoltarSharedXCFramework
```

## Public API used by the apps (v0.1.0)

Package `mu.koltar.shared`. Swift sees `suspend` functions as `async throws`.

```kotlin
// Endpoints come from build config: API_URL, ROUTING_URL, SEARCH_URL.
class KoltarConfig(val apiUrl: String, val routingUrl: String, val searchUrl: String)

// One entry point per app. Each platform creates it once at start-up.
class Koltar(config: KoltarConfig) {
    val search: SearchService
    val closures: ClosuresService
    val reports: ReportsService      // v0.3.0
    val warnings: WarningsService    // v0.4.0
}

class SearchService {
    // Photon search limited to Mauritius and Rodrigues, merged with the bundled local names.
    suspend fun search(text: String, language: AppLanguage, near: GeoPoint?): List<Place>
    suspend fun reverse(position: GeoPoint, language: AppLanguage): Place?
}

class ClosuresService {
    // GET /v1/closures.geojson, as exterior rings of [lng, lat].
    suspend fun fetch(): List<ClosureArea>
}

object RouteOptions {
    // Extra Valhalla options for Ferrostar's Valhalla adapter, as a JSON object string:
    // costing_options, directions_options (language, kilometres), alternates = 2,
    // exclude_polygons from the closures.
    fun valhallaOptionsJson(language: AppLanguage, costing: Costing, closures: List<ClosureArea>): String
    fun costingName(costing: Costing): String   // "auto" or "motorcycle"
}

data class GeoPoint(val lat: Double, val lon: Double)
data class Place(val name: String, val detail: String, val position: GeoPoint)
enum class AppLanguage { EN, FR }   // AppLanguage.fromLocaleTag("fr-MU")
enum class Costing { AUTO, MOTORCYCLE }
data class ClosureArea(val id: String, val ring: List<GeoPoint>)
```

Network errors are thrown as `KoltarException` with a stable `code` (the backend error code,
or `network`, `timeout`, `bad_response`), which maps to the string key `error.<code>`.

## Strings

`shared/strings/en.json` and `shared/strings/fr.json` hold every user-facing text.
`./gradlew :shared:generateStrings` writes them to `android/src/main/res/values{,-fr}/strings.xml`
and `ios/Koltar/Localizable.xcstrings`. Placeholders are `{name}` in the source and become
`%1$s` on Android and `%@` on iOS.

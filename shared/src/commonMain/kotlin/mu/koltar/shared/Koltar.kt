package mu.koltar.shared

import mu.koltar.shared.api.ApiClient
import mu.koltar.shared.api.HttpTransport
import mu.koltar.shared.api.KtorTransport
import mu.koltar.shared.tiles.MapPacksService

/**
 * Server addresses, from each app's build config (API_URL, ROUTING_URL, SEARCH_URL).
 * [apiUrl] is the backend root without `/v1`; [searchUrl] is the Photon root.
 */
class KoltarConfig(val apiUrl: String, val routingUrl: String, val searchUrl: String)

/**
 * Tokens for the backend's driver calls (reporting and voting) and for traffic intake.
 * Android fills them from Firebase anonymous sign-in and Play Integrity App Check, iOS from
 * Firebase and App Attest. Return null when a token is not available; the server then answers
 * with its own error code.
 */
interface DriverCredentials {
    /** Firebase ID token, sent as `Authorization: Bearer <token>`. */
    suspend fun idToken(): String?

    /** App Check token, sent as `X-Firebase-AppCheck`. */
    suspend fun appCheckToken(): String?

    /**
     * Called once after a 401. [errorCode] is `unauthenticated` (refresh the Firebase ID token
     * or sign in again) or `app_check_failed` (get a new App Check token); the request is then
     * tried one more time.
     */
    suspend fun refresh(errorCode: String)
}

/** The one entry point of the shared module. Each platform creates it once at start-up. */
class Koltar(config: KoltarConfig, transport: HttpTransport, credentials: DriverCredentials?) {

    /** Uses the platform's HTTP engine and no driver credentials (search, closures, warnings, map reports). */
    constructor(config: KoltarConfig) : this(config, KtorTransport.createDefault(), null)

    /** Uses the platform's HTTP engine, with credentials for reporting and voting. */
    constructor(config: KoltarConfig, credentials: DriverCredentials) :
        this(config, KtorTransport.createDefault(), credentials)

    private val api = ApiClient(config.apiUrl, transport, credentials)

    val search: SearchService = SearchService(config.searchUrl, transport)
    val closures: ClosuresService = ClosuresService(api)
    val reports: ReportsService = ReportsService(api)
    val warnings: WarningsService = WarningsService(api)

    /** The tiles manifest of the current map release (tiles-current). */
    val mapPacks: MapPacksService = MapPacksService(transport)
}

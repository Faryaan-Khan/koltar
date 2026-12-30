package mu.koltar

import android.content.Context
import android.net.ConnectivityManager
import android.speech.tts.TextToSpeech
import com.stadiamaps.ferrostar.composeui.notification.DefaultForegroundNotificationBuilder
import com.stadiamaps.ferrostar.core.AndroidTtsObserver
import com.stadiamaps.ferrostar.core.AndroidTtsStatusListener
import com.stadiamaps.ferrostar.core.FerrostarCore
import com.stadiamaps.ferrostar.core.http.OkHttpClientProvider.Companion.toOkHttpClientProvider
import com.stadiamaps.ferrostar.core.service.FerrostarForegroundServiceManager
import com.stadiamaps.ferrostar.googleplayservices.FusedNavigationLocationProvider
import java.time.Duration
import java.util.Locale
import mu.koltar.config.Endpoints
import mu.koltar.data.AppSettings
import mu.koltar.data.NoDriverCredentials
import mu.koltar.data.PermissionMemory
import mu.koltar.data.PrefsSettingsStore
import mu.koltar.data.SavedPlaces
import mu.koltar.data.PrefsRecentPlacesStore
import mu.koltar.data.PrefsReportQueueStore
import mu.koltar.data.RecentPlaces
import mu.koltar.data.SharedGateway
import mu.koltar.map.MapPackRegistry
import mu.koltar.map.MapPackUpdater
import mu.koltar.report.SharedReportSink
import mu.koltar.route.KoltarRouteProvider
import mu.koltar.shared.reports.EpochClock
import mu.koltar.shared.reports.ReportQueue
import okhttp3.OkHttpClient
import uniffi.ferrostar.CourseFiltering
import uniffi.ferrostar.NavigationControllerConfig
import uniffi.ferrostar.RouteDeviationTracking
import uniffi.ferrostar.WaypointAdvanceMode
import uniffi.ferrostar.stepAdvanceDistanceEntryAndExit
import uniffi.ferrostar.stepAdvanceDistanceToEndOfStep

/** Services shared by every screen. Built lazily so start-up stays fast. */
class AppGraph(context: Context) {
    private val appContext = context.applicationContext

    val gateway = SharedGateway(
        apiUrl = BuildConfig.API_URL,
        routingUrl = BuildConfig.ROUTING_URL,
        searchUrl = BuildConfig.SEARCH_URL,
        // Firebase anonymous sign-in and App Check come later; until then driver calls carry no tokens.
        credentials = NoDriverCredentials,
    )

    val recentPlaces = RecentPlaces(PrefsRecentPlacesStore(appContext))
    val permissionMemory = PermissionMemory(appContext)
    private val settingsStore = PrefsSettingsStore(appContext)
    val appSettings = AppSettings(settingsStore)
    val savedPlaces = SavedPlaces(settingsStore)

    /** Reports go through the shared offline queue; [MainViewModel] keeps it flushing. */
    val reportSink: SharedReportSink by lazy {
        val queue = ReportQueue(PrefsReportQueueStore(appContext), EpochClock { System.currentTimeMillis() })
        SharedReportSink(gateway.reports, queue, clock = System::currentTimeMillis)
    }
    val locationProvider = FusedNavigationLocationProvider(appContext)

    /** Keeps the current tiles release's map packs on the phone; the map styles read [MapPackRegistry]. */
    val mapPacks: MapPackUpdater = MapPackUpdater(
        filesDir = appContext.filesDir,
        fetchManifest = { gateway.tilesManifest(BuildConfig.TILES_MANIFEST_URL) },
        http = OkHttpClient.Builder().callTimeout(Duration.ofMinutes(10)).build(),
        mayDownload = {
            val connectivity = appContext.getSystemService(ConnectivityManager::class.java)
            connectivity != null && !connectivity.isActiveNetworkMetered
        },
    ).also { MapPackRegistry.source = it.packs }

    private val http by lazy {
        OkHttpClient.Builder().callTimeout(Duration.ofSeconds(15)).build().toOkHttpClientProvider()
    }

    val routeProvider by lazy {
        KoltarRouteProvider(
            endpointUrl = Endpoints.valhallaRouteUrl(BuildConfig.ROUTING_URL),
            profile = gateway.carProfile,
            http = http,
            initialOptionsJson = "{}",
        )
    }

    /** Speaks Valhalla's instructions; its voice language follows the app language. */
    val voice: VoiceGuidance by lazy { VoiceGuidance(appContext) }

    val ferrostarCore: FerrostarCore by lazy {
        FerrostarCore(
            customRouteProvider = routeProvider,
            httpClient = http,
            locationProvider = locationProvider,
            navigationControllerConfig = navigationConfig(),
            foregroundServiceManager = FerrostarForegroundServiceManager(
                appContext,
                DefaultForegroundNotificationBuilder(appContext),
            ),
        ).also { it.spokenInstructionObserver = voice.observer }
    }

    private fun navigationConfig() = NavigationControllerConfig(
        WaypointAdvanceMode.WaypointWithinRange(100.0),
        stepAdvanceDistanceEntryAndExit(30u, 5u, 32u),
        stepAdvanceDistanceToEndOfStep(10u, 32u),
        RouteDeviationTracking.StaticThreshold(25u, 50.0),
        CourseFiltering.SNAP_TO_ROUTE,
    )
}

/** Text-to-speech for guidance, kept in the app language (English or French). */
class VoiceGuidance(context: Context) : AndroidTtsStatusListener {
    val observer = AndroidTtsObserver(context).also { it.statusObserver = this }

    @Volatile
    private var locale: Locale = Locale.ENGLISH

    fun start() {
        if (observer.tts == null) observer.start()
    }

    fun setLanguage(languageTag: String) {
        locale = if (languageTag.startsWith("fr")) Locale.FRENCH else Locale.ENGLISH
        observer.tts?.setLanguage(locale)
    }

    override fun onTtsInitialized(tts: TextToSpeech?, status: Int) {
        if (status == TextToSpeech.SUCCESS) tts?.setLanguage(locale)
    }

    override fun onTtsSpeakError(utteranceId: String, status: Int) = Unit

    override fun onTtsShutdownAndRelease() = Unit
}

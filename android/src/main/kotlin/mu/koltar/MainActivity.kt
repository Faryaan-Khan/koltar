package mu.koltar

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import mu.koltar.perf.FrameTimeMonitor
import mu.koltar.permission.LocationStep
import mu.koltar.permission.PermissionRules
import mu.koltar.ui.KoltarRoot
import mu.koltar.ui.theme.KoltarTheme

class MainActivity : AppCompatActivity() {
    private val graph by lazy { (application as KoltarApplication).graph }
    private val viewModel: MainViewModel by viewModels { MainViewModel.Factory(graph) }

    private var locationStep by mutableStateOf(LocationStep.DONE)

    private var reduceMotion by mutableStateOf(false)

    /** Frame times for QA, in debug builds only (adb logcat -s KoltarFrames). */
    private val frameMonitor = if (BuildConfig.DEBUG) FrameTimeMonitor() else null

    /** The driver chose "Not now" on the explanation screen during this app run. */
    private var locationDeferred by mutableStateOf(false)

    /** Runs after the notification dialog, whatever the answer: guidance works either way. */
    private var afterNotificationAnswer: (() -> Unit)? = null

    private val locationRequest =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refreshLocationStep() }

    private val notificationRequest =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            afterNotificationAnswer?.invoke()
            afterNotificationAnswer = null
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        viewModel.setLanguage(resources.configuration.locales[0].toLanguageTag())
        reduceMotion = readReduceMotion()
        refreshLocationStep()

        setContent {
            val preferences by viewModel.preferences.collectAsStateWithLifecycle()
            // isSystemInDarkTheme reads the configuration, which updates in place (uiMode is in
            // configChanges), so Automatic switches with the phone's setting without a restart.
            val dark = preferences.theme.isDark(systemDark = isSystemInDarkTheme())
            // Status and navigation bar icons follow the theme drawn, not only the phone's setting.
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT) { dark },
                )
                onDispose {}
            }
            KoltarTheme(dark = dark, reduceMotion = reduceMotion) {
                val screen by viewModel.screen.collectAsStateWithLifecycle()
                KoltarRoot(
                    viewModel = viewModel,
                    screen = screen,
                    locationStep = locationStep,
                    locationDeferred = locationDeferred,
                    onAllowLocation = ::requestLocation,
                    onDeferLocation = { locationDeferred = true },
                    onAskLocationAgain = { locationDeferred = false },
                    onOpenSettings = ::openAppSettings,
                    onStartNavigation = ::startNavigationAskingNotifications,
                    onFrameLabel = { frameMonitor?.label = it },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // The driver may have changed the permission or "Remove animations" in Settings while away.
        refreshLocationStep()
        reduceMotion = readReduceMotion()
        frameMonitor?.start(this)
    }

    override fun onPause() {
        frameMonitor?.stop()
        super.onPause()
    }

    /** "Remove animations" (animator duration scale 0): every motion becomes a short crossfade. */
    private fun readReduceMotion(): Boolean =
        Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

    private fun hasLocation(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun refreshLocationStep() {
        val granted = hasLocation()
        locationStep = PermissionRules.locationStep(
            granted = granted,
            askedBefore = graph.permissionMemory.locationAsked,
            showRationale = shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION),
        )
        viewModel.onLocationPermission(granted)
    }

    private fun requestLocation() {
        locationDeferred = false
        graph.permissionMemory.locationAsked = true
        locationRequest.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    private fun openAppSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }

    private fun startNavigationAskingNotifications() {
        val granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val ask = PermissionRules.shouldAskNotifications(
            sdkInt = Build.VERSION.SDK_INT,
            granted = granted,
            askedBefore = graph.permissionMemory.notificationsAsked,
        )
        if (ask && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            graph.permissionMemory.notificationsAsked = true
            afterNotificationAnswer = { viewModel.startNavigation() }
            notificationRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.startNavigation()
        }
    }
}

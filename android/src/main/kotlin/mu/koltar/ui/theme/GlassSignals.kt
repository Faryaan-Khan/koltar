package mu.koltar.ui.theme

import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import java.util.function.Consumer

/**
 * The phone's blur signals as Compose state, updated while the screen is shown. [blurRequested]
 * is the in-app blur setting or the build's debug flag.
 */
@Composable
fun rememberGlassSignals(solidControls: Boolean, blurRequested: Boolean): GlassSignals {
    val context = LocalContext.current
    var powerSave by remember { mutableStateOf(false) }
    var thermalSevere by remember { mutableStateOf(false) }
    var windowBlur by remember { mutableStateOf(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) }
    var contrastRaised by remember { mutableStateOf(false) }

    DisposableEffect(context) {
        val executor = ContextCompat.getMainExecutor(context)
        val power = context.getSystemService(PowerManager::class.java)
        powerSave = power.isPowerSaveMode
        thermalSevere = power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
        val powerReceiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                powerSave = power.isPowerSaveMode
            }
        }
        ContextCompat.registerReceiver(
            context,
            powerReceiver,
            IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        val thermal = PowerManager.OnThermalStatusChangedListener { status ->
            thermalSevere = status >= PowerManager.THERMAL_STATUS_SEVERE
        }
        power.addThermalStatusListener(executor, thermal)

        val windows = context.getSystemService(WindowManager::class.java)
        val blurListener = Consumer<Boolean> { enabled -> windowBlur = enabled }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            windowBlur = windows.isCrossWindowBlurEnabled
            windows.addCrossWindowBlurEnabledListener(executor, blurListener)
        }

        val uiModes = context.getSystemService(UiModeManager::class.java)
        // Kept as Any so no API 34 type is named outside the version checks.
        var contrastListener: Any? = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            contrastRaised = uiModes.contrast > 0f
            val listener = UiModeManager.ContrastChangeListener { level -> contrastRaised = level > 0f }
            uiModes.addContrastChangeListener(executor, listener)
            contrastListener = listener
        }

        onDispose {
            context.unregisterReceiver(powerReceiver)
            power.removeThermalStatusListener(thermal)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) windows.removeCrossWindowBlurEnabledListener(blurListener)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                (contrastListener as? UiModeManager.ContrastChangeListener)?.let(uiModes::removeContrastChangeListener)
            }
        }
    }

    return GlassSignals(
        sdkInt = Build.VERSION.SDK_INT,
        windowBlurEnabled = windowBlur,
        powerSave = powerSave,
        thermalSevere = thermalSevere,
        contrastRaised = contrastRaised,
        solidControls = solidControls,
        blurRequested = blurRequested,
    )
}

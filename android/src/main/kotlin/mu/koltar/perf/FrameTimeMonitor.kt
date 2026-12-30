package mu.koltar.perf

import android.app.Activity
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.FrameMetrics
import android.view.Window

/**
 * Debug builds only: measures every frame the window draws with the platform's FrameMetrics
 * (total time, and the GPU part, where the Haze blur over the map is paid) and writes a summary
 * to Logcat under the tag [TAG] every [periodMs]. The label says which screen and glass mode the
 * frames were drawn in, so QA can compare glass with Solid controls on the same phone:
 *
 *     adb logcat -s KoltarFrames
 */
class FrameTimeMonitor(private val periodMs: Long = 5_000) {
    private val total = FrameStats()
    private val gpu = FrameStats()
    private var thread: HandlerThread? = null
    private var window: Window? = null
    private var lastReport = 0L

    @Volatile
    var label: String = ""

    private val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
        if (metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L) return@OnFrameMetricsAvailableListener
        total.add(metrics.getMetric(FrameMetrics.TOTAL_DURATION) / 1_000_000.0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            gpu.add(metrics.getMetric(FrameMetrics.GPU_DURATION) / 1_000_000.0)
        }
        val now = SystemClock.uptimeMillis()
        if (now - lastReport >= periodMs) {
            lastReport = now
            Log.i(TAG, total.summary().line("$label total"))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Log.i(TAG, gpu.summary().line("$label gpu"))
            total.clear()
            gpu.clear()
        }
    }

    fun start(activity: Activity) {
        if (thread != null) return
        val t = HandlerThread("frame-metrics").also { it.start() }
        thread = t
        window = activity.window
        lastReport = SystemClock.uptimeMillis()
        activity.window.addOnFrameMetricsAvailableListener(listener, Handler(t.looper))
    }

    fun stop() {
        window?.removeOnFrameMetricsAvailableListener(listener)
        window = null
        thread?.quitSafely()
        thread = null
    }

    companion object {
        const val TAG = "KoltarFrames"
    }
}

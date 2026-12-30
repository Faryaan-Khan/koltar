package mu.koltar.data

import android.content.Context
import androidx.core.content.edit
import mu.koltar.shared.reports.ReportQueueState
import mu.koltar.shared.reports.ReportQueueStore

/** Keeps reports made with no signal, and the recent ones the hourly limit counts, on the phone. */
class PrefsReportQueueStore(context: Context) : ReportQueueStore {
    private val prefs = context.getSharedPreferences("report_queue", Context.MODE_PRIVATE)

    override fun load(): ReportQueueState = ReportQueueCodec.decode(prefs.getString(KEY, null))

    override fun save(state: ReportQueueState) = prefs.edit { putString(KEY, ReportQueueCodec.encode(state)) }

    private companion object {
        const val KEY = "state"
    }
}

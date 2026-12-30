package mu.koltar.data

import kotlinx.serialization.json.Json
import mu.koltar.shared.reports.ReportQueueState

/** The offline report queue as JSON, in the shared module's own form. */
object ReportQueueCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(state: ReportQueueState): String = json.encodeToString(ReportQueueState.serializer(), state)

    /** An empty queue for nothing stored or anything unreadable (an older or damaged copy). */
    fun decode(text: String?): ReportQueueState {
        if (text.isNullOrBlank()) return ReportQueueState()
        return runCatching { json.decodeFromString(ReportQueueState.serializer(), text) }.getOrNull() ?: ReportQueueState()
    }
}

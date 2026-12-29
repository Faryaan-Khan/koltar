package mu.koltar

import android.app.Application

class KoltarApplication : Application() {
    /** Long-lived services, created once per process. */
    val graph: AppGraph by lazy { AppGraph(this) }
}

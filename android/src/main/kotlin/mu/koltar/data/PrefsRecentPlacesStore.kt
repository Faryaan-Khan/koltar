package mu.koltar.data

import android.content.Context
import androidx.core.content.edit

/** Keeps recent places in this app's private preferences on the phone. */
class PrefsRecentPlacesStore(context: Context) : RecentPlacesStore {
    private val prefs = context.getSharedPreferences("recent_places", Context.MODE_PRIVATE)

    override fun read(): String? = prefs.getString(KEY, null)

    override fun write(value: String) = prefs.edit { putString(KEY, value) }

    private companion object {
        const val KEY = "places"
    }
}

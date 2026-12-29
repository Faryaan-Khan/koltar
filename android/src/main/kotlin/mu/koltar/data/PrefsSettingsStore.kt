package mu.koltar.data

import android.content.Context
import androidx.core.content.edit

/** Settings in this app's private preferences on the phone. */
class PrefsSettingsStore(context: Context) : SettingsStore {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    override fun getString(key: String): String? = prefs.getString(key, null)
    override fun getBoolean(key: String): Boolean? = if (prefs.contains(key)) prefs.getBoolean(key, false) else null
    override fun putString(key: String, value: String) = prefs.edit { putString(key, value) }
    override fun putBoolean(key: String, value: Boolean) = prefs.edit { putBoolean(key, value) }
}

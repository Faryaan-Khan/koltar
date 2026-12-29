package mu.koltar.data

import android.content.Context
import androidx.core.content.edit

/** Remembers which system permission dialogs this install has already shown. */
class PermissionMemory(context: Context) {
    private val prefs = context.getSharedPreferences("permissions", Context.MODE_PRIVATE)

    var locationAsked: Boolean
        get() = prefs.getBoolean("location_asked", false)
        set(value) = prefs.edit { putBoolean("location_asked", value) }

    var notificationsAsked: Boolean
        get() = prefs.getBoolean("notifications_asked", false)
        set(value) = prefs.edit { putBoolean("notifications_asked", value) }
}

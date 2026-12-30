package mu.koltar.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import mu.koltar.model.PlaceItem

/** Theme choice in Map display. Auto follows the phone until sunset times are added. */
enum class ThemeChoice {
    AUTO,
    LIGHT,
    DARK,
    ;

    /** Whether the app is drawn dark: Automatic follows the phone's light or dark setting as it changes. */
    fun isDark(systemDark: Boolean): Boolean = when (this) {
        AUTO -> systemDark
        LIGHT -> false
        DARK -> true
    }
}

/** Map view in Map display: 3D tilts the map ahead while driving, Flat keeps it seen from above. */
enum class MapViewChoice { TILTED, FLAT }

/** The three sound modes of the Sound sheet and Voice and sound settings. */
enum class VoiceMode {
    /** Every turn and every alert. */
    ON,

    /** Reports, cameras and warnings, without the turns. */
    ALERTS_ONLY,

    /** No sound until it is turned back on. */
    MUTE,
    ;

    /** Turn instructions are spoken only with the voice fully on. */
    val speaksTurns: Boolean get() = this == ON
}

/** Settings the driver changes in the app, kept on this phone. */
data class AppPreferences(
    val theme: ThemeChoice = ThemeChoice.AUTO,
    val mapView: MapViewChoice = MapViewChoice.TILTED,
    val showReports: Boolean = true,
    val solidControls: Boolean = false,
    val voice: VoiceMode = VoiceMode.ON,
    /** Blur the map behind glass controls; off until blur over the map is measured on phones. */
    val blurGlass: Boolean = false,
)

/** Where [AppSettings] reads and writes; SharedPreferences on the phone, a map in tests. */
interface SettingsStore {
    fun getString(key: String): String?
    fun getBoolean(key: String): Boolean?
    fun putString(key: String, value: String)
    fun putBoolean(key: String, value: Boolean)
}

class AppSettings(private val store: SettingsStore) {
    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<AppPreferences> = _settings.asStateFlow()

    fun update(change: (AppPreferences) -> AppPreferences) {
        val next = change(_settings.value)
        _settings.value = next
        store.putString(THEME, next.theme.name)
        store.putString(MAP_VIEW, next.mapView.name)
        store.putBoolean(SHOW_REPORTS, next.showReports)
        store.putBoolean(SOLID_CONTROLS, next.solidControls)
        store.putString(VOICE, next.voice.name)
        store.putBoolean(BLUR_GLASS, next.blurGlass)
    }

    private fun read(): AppPreferences {
        val defaults = AppPreferences()
        return AppPreferences(
            theme = enumOr(store.getString(THEME), defaults.theme),
            mapView = enumOr(store.getString(MAP_VIEW), defaults.mapView),
            showReports = store.getBoolean(SHOW_REPORTS) ?: defaults.showReports,
            solidControls = store.getBoolean(SOLID_CONTROLS) ?: defaults.solidControls,
            voice = enumOr(store.getString(VOICE), defaults.voice),
            blurGlass = store.getBoolean(BLUR_GLASS) ?: defaults.blurGlass,
        )
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, fallback: E): E =
        enumValues<E>().firstOrNull { it.name == name } ?: fallback

    private companion object {
        const val THEME = "theme"
        const val MAP_VIEW = "map_view"
        const val SHOW_REPORTS = "show_reports"
        const val SOLID_CONTROLS = "solid_controls"
        const val VOICE = "voice"
        const val BLUR_GLASS = "blur_glass"
    }
}

/** Home and Work, the two shortcuts above the search capsule. */
enum class PlaceRole { HOME, WORK }

/** Home and Work, kept on this phone only, in the recent places' JSON form. */
class SavedPlaces(private val store: SettingsStore) {
    private val _places = MutableStateFlow(
        PlaceRole.entries.associateWith { role -> RecentPlacesCodec.decode(store.getString(key(role))).firstOrNull() },
    )
    val places: StateFlow<Map<PlaceRole, PlaceItem?>> = _places.asStateFlow()

    fun set(role: PlaceRole, place: PlaceItem) {
        _places.value = _places.value + (role to place)
        store.putString(key(role), RecentPlacesCodec.encode(listOf(place)))
    }

    private fun key(role: PlaceRole) = "saved_" + role.name.lowercase()
}

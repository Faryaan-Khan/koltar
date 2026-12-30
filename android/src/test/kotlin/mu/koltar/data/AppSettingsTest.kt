package mu.koltar.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import mu.koltar.model.LatLng
import mu.koltar.model.PlaceItem

class AppSettingsTest {
    private class MapStore : SettingsStore {
        val values = mutableMapOf<String, Any>()
        override fun getString(key: String) = values[key] as? String
        override fun getBoolean(key: String) = values[key] as? Boolean
        override fun putString(key: String, value: String) { values[key] = value }
        override fun putBoolean(key: String, value: Boolean) { values[key] = value }
    }

    @Test fun startsWithTheDefaults() {
        val settings = AppSettings(MapStore()).settings.value
        assertEquals(AppPreferences(), settings)
        assertEquals(VoiceMode.ON, settings.voice)
        assertEquals(false, settings.solidControls)
        assertEquals(false, settings.blurGlass)
    }

    @Test fun keepsChangesAcrossStarts() {
        val store = MapStore()
        AppSettings(store).update {
            it.copy(theme = ThemeChoice.DARK, solidControls = true, voice = VoiceMode.ALERTS_ONLY, mapView = MapViewChoice.FLAT, blurGlass = true)
        }
        val again = AppSettings(store).settings.value
        assertEquals(ThemeChoice.DARK, again.theme)
        assertEquals(true, again.solidControls)
        assertEquals(VoiceMode.ALERTS_ONLY, again.voice)
        assertEquals(MapViewChoice.FLAT, again.mapView)
        assertEquals(true, again.blurGlass)
    }

    @Test fun anUnknownStoredValueFallsBackToTheDefault() {
        val store = MapStore().apply { values["theme"] = "SEPIA" }
        assertEquals(ThemeChoice.AUTO, AppSettings(store).settings.value.theme)
    }

    @Test fun onlyTheFullVoiceSpeaksTurns() {
        assertEquals(listOf(true, false, false), VoiceMode.entries.map { it.speaksTurns })
    }

    @Test fun homeAndWorkAreKeptOnThePhone() {
        val store = MapStore()
        val home = PlaceItem("Rose-Hill", "Plaines Wilhems", LatLng(-20.24, 57.47))
        SavedPlaces(store).set(PlaceRole.HOME, home)
        val again = SavedPlaces(store).places.value
        assertEquals(home, again[PlaceRole.HOME])
        assertNull(again[PlaceRole.WORK])
    }
}

class ThemeChoiceTest {
    @Test fun automaticFollowsThePhoneAndTheOthersDoNot() {
        assertEquals(true, ThemeChoice.AUTO.isDark(systemDark = true))
        assertEquals(false, ThemeChoice.AUTO.isDark(systemDark = false))
        assertEquals(false, ThemeChoice.LIGHT.isDark(systemDark = true))
        assertEquals(true, ThemeChoice.DARK.isDark(systemDark = false))
    }
}

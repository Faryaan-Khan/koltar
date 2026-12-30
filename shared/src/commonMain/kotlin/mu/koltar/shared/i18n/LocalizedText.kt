package mu.koltar.shared.i18n

import kotlinx.serialization.Serializable

/** Text the server sends in both languages, `{"en": "...", "fr": "..."}`. */
@Serializable
data class LocalizedText(val en: String = "", val fr: String = "") {
    /** The text in [language], or the other language when that one is blank. */
    fun get(language: AppLanguage): String {
        val (first, second) = when (language) {
            AppLanguage.EN -> en to fr
            AppLanguage.FR -> fr to en
        }
        return first.trim().ifEmpty { second.trim() }
    }
}

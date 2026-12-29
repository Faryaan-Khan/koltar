package mu.koltar.shared.i18n

/** The app speaks English and French only. */
enum class AppLanguage(val tag: String) {
    EN("en"),
    FR("fr");

    companion object {
        /** French for any French locale (fr, fr-MU, fr-FR...), English for everything else. */
        fun fromLocaleTag(tag: String?): AppLanguage =
            if (tag != null && tag.lowercase().substringBefore('-').substringBefore('_') == "fr") FR else EN
    }
}

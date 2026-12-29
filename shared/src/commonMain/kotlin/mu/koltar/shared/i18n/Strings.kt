package mu.koltar.shared.i18n

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import mu.koltar.shared.api.WarningKind
import mu.koltar.shared.reports.ReportType

/**
 * The app's text in English and French, read from `strings/strings.json`.
 *
 * The file is shaped `{"key": {"en": "...", "fr": "..."}}`. Placeholders are written `{name}`
 * and filled by name in [format]. Each platform reads the resource itself and passes the text
 * to [parse], so this class stays free of file APIs.
 *
 * The app's name lives only under [APP_NAME_KEY]; other strings refer to it as `{app_name}`,
 * which [format] fills in when the caller does not.
 */
class Strings private constructor(private val table: Map<String, Map<AppLanguage, String>>) {

    /** Every key in file order, for code generators and checks. */
    val keys: List<String> = table.keys.toList()

    operator fun contains(key: String): Boolean = key in table

    /** The unformatted text, or null when the key is unknown. */
    fun raw(key: String, lang: AppLanguage): String? = table[key]?.get(lang)

    /**
     * The text for [key] in [lang] with its placeholders filled from [args].
     *
     * An unknown key comes back as the key itself and a placeholder with no argument is left
     * as written, so a gap shows up on screen during testing instead of crashing the app.
     */
    fun format(key: String, lang: AppLanguage, args: Map<String, Any?> = emptyMap()): String {
        val text = raw(key, lang) ?: return key
        if ('{' !in text) return text
        return PLACEHOLDER.replace(text) { m ->
            val name = m.groupValues[1]
            when {
                args.containsKey(name) -> args[name].toString()
                name == APP_NAME_KEY -> raw(APP_NAME_KEY, lang) ?: m.value
                else -> m.value
            }
        }
    }

    fun format(key: String, lang: AppLanguage, vararg args: Pair<String, Any?>): String =
        format(key, lang, args.toMap())

    companion object {
        const val APP_NAME_KEY = "app_name"

        private val PLACEHOLDER = Regex("""\{([a-z][a-z0-9_]*)\}""")

        /** Reads the catalogue. Fails on any key that lacks text for one of the languages. */
        fun parse(jsonText: String): Strings {
            val root = Json.parseToJsonElement(jsonText) as? JsonObject
                ?: throw IllegalArgumentException("strings file must be a JSON object")
            val table = LinkedHashMap<String, Map<AppLanguage, String>>()
            for ((key, value) in root) {
                val entry = value as? JsonObject
                    ?: throw IllegalArgumentException("$key: expected an object with en and fr")
                table[key] = AppLanguage.entries.associateWith { lang ->
                    val text = entry[lang.tag] as? JsonPrimitive
                    if (text == null || !text.isString) {
                        throw IllegalArgumentException("$key: missing ${lang.tag} text")
                    }
                    text.content
                }
            }
            return Strings(table)
        }

        /** Placeholder names in [text], in order of appearance. */
        fun placeholdersIn(text: String): List<String> =
            PLACEHOLDER.findAll(text).map { it.groupValues[1] }.toList()

        /** `report.type.broken_light` becomes `REPORT_TYPE_BROKEN_LIGHT`, for generated constants. */
        fun constantName(key: String): String =
            key.uppercase().map { if (it in 'A'..'Z' || it in '0'..'9') it else '_' }.joinToString("")
    }
}

/** Name shown in the report menu and on markers. */
val ReportType.labelKey: String get() = "report.type.$wireId"

/** One line under the name in the report menu. */
val ReportType.descriptionKey: String get() = "report.desc.$wireId"

/** Banner shown while driving, takes `{distance}`. */
val ReportType.alertKey: String get() = "alert.ahead.$wireId"

/** Spoken alert, takes `{distance}` written out for speech. */
val ReportType.voiceKey: String get() = "voice.ahead.$wireId"

/** Banner label for a warning; [cycloneClass] picks the class for cyclone warnings. */
fun WarningKind.labelKey(cycloneClass: Int?): String = when (this) {
    WarningKind.CYCLONE -> "warning.cyclone.${(cycloneClass ?: 1).coerceIn(1, 4)}"
    WarningKind.HEAVY_RAIN -> "warning.heavy_rain"
    WarningKind.TORRENTIAL_RAIN -> "warning.torrential_rain"
}

/** Spoken warning; the cyclone one takes `{class}`. */
val WarningKind.voiceKey: String get() = when (this) {
    WarningKind.CYCLONE -> "voice.warning.cyclone"
    WarningKind.HEAVY_RAIN -> "voice.warning.heavy_rain"
    WarningKind.TORRENTIAL_RAIN -> "voice.warning.torrential_rain"
}

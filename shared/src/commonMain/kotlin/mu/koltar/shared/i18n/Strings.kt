package mu.koltar.shared.i18n

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import mu.koltar.shared.KoltarException
import mu.koltar.shared.reports.Report
import mu.koltar.shared.reports.ReportRefusal
import mu.koltar.shared.reports.ReportSubtype
import mu.koltar.shared.reports.ReportType
import mu.koltar.shared.warnings.WarningLevel

/**
 * The app's text in English and French, read from `strings/en.json` and `strings/fr.json`.
 *
 * Each file is a flat object `{"key": "text"}` and both must hold the same keys. Placeholders
 * are written `{name}` and filled by name in [format]. Each platform reads the files itself (or
 * uses the resources generated from them) and passes the text to [parse], so this class stays
 * free of file APIs.
 *
 * The app's name lives only under [APP_NAME_KEY]; other strings refer to it as `{app_name}`,
 * which [format] fills in when the caller does not.
 */
class Strings private constructor(private val table: Map<String, Map<AppLanguage, String>>) {

    /** Every key in the order of the English file, for code generators and checks. */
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

    /** The message for a failed call: `error.<code>`, or `error.unknown` for a code this catalogue lacks. */
    fun errorKey(e: KoltarException): String = e.stringKey.takeIf { it in this } ?: ERROR_UNKNOWN_KEY

    companion object {
        const val APP_NAME_KEY = "app_name"
        const val ERROR_UNKNOWN_KEY = "error.unknown"

        private val PLACEHOLDER = Regex("""\{([a-z][a-z0-9_]*)\}""")

        /** Reads both catalogues. Fails on a key that one language has and the other lacks. */
        fun parse(enJson: String, frJson: String): Strings {
            val en = readFlat(enJson, "en")
            val fr = readFlat(frJson, "fr")
            val missingFr = en.keys - fr.keys
            val missingEn = fr.keys - en.keys
            require(missingFr.isEmpty()) { "missing fr text for: ${missingFr.joinToString()}" }
            require(missingEn.isEmpty()) { "missing en text for: ${missingEn.joinToString()}" }
            val table = LinkedHashMap<String, Map<AppLanguage, String>>()
            for ((key, text) in en) table[key] = mapOf(AppLanguage.EN to text, AppLanguage.FR to fr.getValue(key))
            return Strings(table)
        }

        private fun readFlat(jsonText: String, lang: String): Map<String, String> {
            val root = Json.parseToJsonElement(jsonText) as? JsonObject
                ?: throw IllegalArgumentException("$lang strings file must be a JSON object")
            val out = LinkedHashMap<String, String>()
            for ((key, value) in root) {
                val text = value as? JsonPrimitive
                if (text == null || !text.isString) throw IllegalArgumentException("$key: $lang text must be a string")
                out[key] = text.content
            }
            return out
        }

        /** Placeholder names in [text], in order of appearance. */
        fun placeholdersIn(text: String): List<String> =
            PLACEHOLDER.findAll(text).map { it.groupValues[1] }.toList()

        /** `report.type.traffic_light` becomes `REPORT_TYPE_TRAFFIC_LIGHT`, for generated constants. */
        fun constantName(key: String): String =
            key.uppercase().map { if (it in 'A'..'Z' || it in '0'..'9') it else '_' }.joinToString("")

        /** Android resource name: dots and dashes become underscores (`report.jam.heavy` is `report_jam_heavy`). */
        fun resourceName(key: String): String = key.replace('.', '_').replace('-', '_')
    }
}

/** Name of a report type, for markers, lists and the server's enum (`report.jam`). */
val ReportType.nameKey: String get() = "report.$wireId"

/** Name of a type and subtype pair (`report.jam.heavy`), the same name the icons use. */
val ReportSubtype.nameKey: String get() = "report.${type.wireId}.$wireId"

/** Name of a report as shown: `report.<type>.<subtype>`, or `report.<type>` when it has no subtype. */
val Report.nameKey: String get() = subtype?.nameKey ?: type.nameKey

/** Label of the type's button in the report menu. */
val ReportType.labelKey: String get() = "report.type.$wireId"

/** One line under the name in the report menu. */
val ReportType.descriptionKey: String get() = "report.desc.$wireId"

/** Banner shown while driving, takes `{distance}`. */
val ReportType.alertKey: String get() = "alert.ahead.$wireId"

/** Spoken alert, takes `{distance}` written out for speech. */
val ReportType.voiceKey: String get() = "voice.ahead.$wireId"

/** Banner label for a warning level. */
val WarningLevel.labelKey: String get() = when (this) {
    WarningLevel.CYCLONE_CLASS_1, WarningLevel.CYCLONE_CLASS_2,
    WarningLevel.CYCLONE_CLASS_3, WarningLevel.CYCLONE_CLASS_4 -> "warning.cyclone.$cycloneClass"
    WarningLevel.CYCLONE_TERMINATION -> "warning.cyclone.termination"
    WarningLevel.RAIN_HEAVY -> "warning.heavy_rain"
    WarningLevel.RAIN_TORRENTIAL -> "warning.torrential_rain"
}

/** Spoken warning; the cyclone class one takes `{class}`. */
val WarningLevel.voiceKey: String get() = when (this) {
    WarningLevel.CYCLONE_CLASS_1, WarningLevel.CYCLONE_CLASS_2,
    WarningLevel.CYCLONE_CLASS_3, WarningLevel.CYCLONE_CLASS_4 -> "voice.warning.cyclone"
    WarningLevel.CYCLONE_TERMINATION -> "voice.warning.cyclone_termination"
    WarningLevel.RAIN_HEAVY -> "voice.warning.heavy_rain"
    WarningLevel.RAIN_TORRENTIAL -> "voice.warning.torrential_rain"
}

/** Shown when the backend sends `source: null`: MMS could not be read. */
const val WARNINGS_UNAVAILABLE_KEY = "warnings.unavailable"

/**
 * Message for a report the queue refused. The wait messages take `{minutes}`; the others use
 * the same text as the backend error of the same rule.
 */
val ReportRefusal.stringKey: String get() = when (this) {
    is ReportRefusal.TooMany, is ReportRefusal.TooSoon -> "report.rate_limited"
    ReportRefusal.OutsideCoverage -> "error.out_of_area"
    ReportRefusal.StaleFix -> "error.stale_fix"
    is ReportRefusal.PoorAccuracy -> "error.poor_accuracy"
    is ReportRefusal.TooFarFromFix -> "error.too_far_from_fix"
    ReportRefusal.InvalidSubtype -> "error.invalid_subtype"
    ReportRefusal.InvalidSide -> "error.invalid_side"
}

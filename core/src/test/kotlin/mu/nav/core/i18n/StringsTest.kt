package mu.nav.core.i18n

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import mu.nav.core.api.WarningKind
import mu.nav.core.reports.ReportType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class StringsTest {
    private val file = File("src/main/resources/strings/strings.json")
    private val text = file.readText()
    private val strings = Strings.parse(text)
    private val placeholderName = "mu-nav"

    private fun allTexts(): List<Triple<String, AppLanguage, String>> =
        strings.keys.flatMap { k -> AppLanguage.entries.map { l -> Triple(k, l, strings.raw(k, l)!!) } }

    @Test fun everyKeyHasExactlyEnglishAndFrench() {
        val root = Json.parseToJsonElement(text).jsonObject
        val problems = root.mapNotNull { (key, value) ->
            val entry = value as? JsonObject ?: return@mapNotNull "$key is not an object"
            val langs = entry.keys
            if (langs != setOf("en", "fr")) return@mapNotNull "$key has languages $langs"
            if (entry.values.any { it !is JsonPrimitive || !it.isString }) "$key has a non-text value" else null
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
        assertEquals(root.size, strings.keys.size)
    }

    @Test fun noTextIsBlank() {
        val blank = allTexts().filter { it.third.isBlank() }.map { "${it.first} (${it.second.tag})" }
        assertTrue("blank: $blank", blank.isEmpty())
    }

    @Test fun placeholdersMatchBetweenLanguages() {
        val mismatched = strings.keys.filter { k ->
            Strings.placeholdersIn(strings.raw(k, AppLanguage.EN)!!).toSet() !=
                Strings.placeholdersIn(strings.raw(k, AppLanguage.FR)!!).toSet()
        }
        assertTrue("placeholders differ: $mismatched", mismatched.isEmpty())
    }

    @Test fun bracesAreOnlyUsedForPlaceholders() {
        val stray = allTexts().filter { (_, _, t) ->
            t.replace(Regex("""\{[a-z][a-z0-9_]*\}"""), "").any { it == '{' || it == '}' }
        }.map { it.first }
        assertTrue("stray braces: $stray", stray.isEmpty())
    }

    @Test fun appNameIsTheOnlyPlaceTheBrandAppears() {
        val withName = allTexts().filter { placeholderName in it.third }.map { it.first }.toSet()
        assertEquals(setOf(Strings.APP_NAME_KEY), withName)
        assertEquals(2, Regex(Regex.escape(placeholderName)).findAll(text).count())
        val sources = File("src/main/kotlin").walkTopDown().filter { it.isFile && it.extension == "kt" }
        val hardCoded = sources.filter { placeholderName in it.readText() }.map { it.path }.toList()
        assertTrue("app name hard-coded in $hardCoded", hardCoded.isEmpty())
    }

    @Test fun everyReportTypeHasAllItsTexts() {
        for (type in ReportType.entries) {
            for (key in listOf(type.labelKey, type.descriptionKey, type.alertKey, type.voiceKey)) {
                assertTrue("missing $key", key in strings)
            }
            for (key in listOf(type.alertKey, type.voiceKey)) {
                for (lang in AppLanguage.entries) {
                    assertEquals(listOf("distance"), Strings.placeholdersIn(strings.raw(key, lang)!!))
                }
            }
        }
    }

    @Test fun everyWarningHasALabelAndAVoiceLine() {
        for (kind in WarningKind.entries) {
            assertTrue(kind.voiceKey in strings)
            for (cls in 1..4) assertTrue(kind.labelKey(cls) in strings)
        }
        assertEquals("warning.cyclone.4", WarningKind.CYCLONE.labelKey(7))
        assertEquals("Avis de cyclone de classe 3", strings.format(WarningKind.CYCLONE.labelKey(3), AppLanguage.FR))
    }

    @Test fun formatFillsNamedArgumentsAndTheAppName() {
        val en = strings.format(ReportType.POLICE.alertKey, AppLanguage.EN, "distance" to "500\u00a0m")
        assertEquals("Police reported 500\u00a0m ahead", en)
        val fr = strings.format(ReportType.FLOOD.voiceKey, AppLanguage.FR, mapOf("distance" to "2 kilomètres"))
        assertEquals("Route inondée dans 2 kilomètres.", fr)
        val about = strings.format("about.description", AppLanguage.EN)
        assertTrue(about.startsWith(strings.raw(Strings.APP_NAME_KEY, AppLanguage.EN)!!))
        assertFalse('{' in about)
    }

    @Test fun gapsStayVisibleInsteadOfFailing() {
        assertEquals("no.such.key", strings.format("no.such.key", AppLanguage.FR))
        assertEquals("Arrive at {time}", strings.format("route.arrival", AppLanguage.EN))
    }

    @Test fun parseRejectsAKeyWithoutFrench() {
        try {
            Strings.parse("""{"a": {"en": "Hello there"}}""")
            fail("expected a parse failure")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("fr"))
        }
    }

    @Test fun constantNamesAreUniqueAndUsable() {
        assertEquals("REPORT_TYPE_BROKEN_LIGHT", Strings.constantName("report.type.broken_light"))
        val names = strings.keys.map(Strings::constantName)
        assertEquals(names.size, names.toSet().size)
        assertTrue(names.all { Regex("[A-Z][A-Z0-9_]*").matches(it) })
    }

    @Test fun frenchTypographyUsesNonBreakingSpaces() {
        val bad = strings.keys.filter { k ->
            val fr = strings.raw(k, AppLanguage.FR)!!
            Regex("""[^\u00a0][:;!?»]""").containsMatchIn(fr.replace(Regex("km/h|https?:"), "")) ||
                Regex("""«[^\u00a0]""").containsMatchIn(fr) ||
                "'" in fr
        }
        assertTrue("French typography: $bad", bad.isEmpty())
    }

    @Test fun textFollowsTheHouseStyle() {
        val banned = Regex("""\b(quiet|real|really)\b""", RegexOption.IGNORE_CASE)
        val problems = mutableListOf<String>()
        for ((key, lang, t) in allTexts()) {
            val where = "$key (${lang.tag})"
            if (banned.containsMatchIn(t)) problems += "$where uses a banned word"
            if ('!' in t) problems += "$where has an exclamation mark"
            if (t.any { it.code in 0x2600..0x27BF } || t.codePoints().anyMatch { it >= 0x1F000 }) {
                problems += "$where has an emoji"
            }
            if ("'" in t) problems += "$where uses a straight apostrophe"
            Regex("""[^.?!]+[.?!]""").findAll(t).forEach { s ->
                val words = s.value.trim().split(Regex("""\s+""")).filter { w -> w.any(Char::isLetterOrDigit) }
                if (words.size == 2) problems += "$where has a two-word sentence: ${s.value.trim()}"
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }
}

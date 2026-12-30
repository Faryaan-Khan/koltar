package mu.koltar.shared.i18n

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import mu.koltar.shared.KoltarException
import mu.koltar.shared.reports.ReportRefusal
import mu.koltar.shared.reports.ReportSubtype
import mu.koltar.shared.reports.ReportType
import mu.koltar.shared.warnings.WarningLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class StringsTest {
    private val enText = File("strings/en.json").readText()
    private val frText = File("strings/fr.json").readText()
    private val strings = Strings.parse(enText, frText)
    private val brand = "Koltar"
    private val oldName = "mu-nav"

    private fun allTexts(): List<Triple<String, AppLanguage, String>> =
        strings.keys.flatMap { k -> AppLanguage.entries.map { l -> Triple(k, l, strings.raw(k, l)!!) } }

    @Test fun bothFilesAreFlatAndHoldTheSameKeysInTheSameOrder() {
        val en = Json.parseToJsonElement(enText).jsonObject
        val fr = Json.parseToJsonElement(frText).jsonObject
        assertEquals(en.keys.toList(), fr.keys.toList())
        for ((k, v) in en + fr) assertTrue("$k is not text", v is JsonPrimitive && v.isString)
        assertEquals(en.size, strings.keys.size)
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

    @Test fun theBrandOnlyAppearsInAppName() {
        assertEquals(brand, strings.raw(Strings.APP_NAME_KEY, AppLanguage.EN))
        assertEquals(brand, strings.raw(Strings.APP_NAME_KEY, AppLanguage.FR))
        val withName = allTexts().filter { brand in it.third || oldName in it.third }.map { it.first }.toSet()
        assertEquals(setOf(Strings.APP_NAME_KEY), withName)
        // No source file spells the name as a word inside a string literal (class names do not count).
        val literal = Regex(""""[^"\n]*(\b${Regex.escape(brand)}\b|${Regex.escape(oldName)})[^"\n]*"""")
        val sources = File("src/commonMain/kotlin").walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue(sources.isNotEmpty())
        val hardCoded = sources.filter { literal.containsMatchIn(it.readText()) }.map { it.path }
        assertTrue("app name hard-coded in $hardCoded", hardCoded.isEmpty())
    }

    @Test fun everyReportTypeAndSubtypeHasItsTexts() {
        for (type in ReportType.entries) {
            for (key in listOf(type.nameKey, type.labelKey, type.descriptionKey, type.alertKey, type.voiceKey)) {
                assertTrue("missing $key", key in strings)
            }
            for (key in listOf(type.alertKey, type.voiceKey)) {
                for (lang in AppLanguage.entries) {
                    assertEquals(listOf("distance"), Strings.placeholdersIn(strings.raw(key, lang)!!))
                }
            }
        }
        for (subtype in ReportSubtype.entries) assertTrue("missing ${subtype.nameKey}", subtype.nameKey in strings)
        assertEquals("report.hazard.stopped_vehicle", ReportSubtype.HAZARD_STOPPED_VEHICLE.nameKey)
        assertEquals("Radar fixe", strings.format(ReportSubtype.CAMERA_FIXED.nameKey, AppLanguage.FR))
    }

    @Test fun everyWarningLevelHasALabelAndAVoiceLine() {
        for (level in WarningLevel.entries) {
            assertTrue(level.labelKey in strings)
            assertTrue(level.voiceKey in strings)
        }
        assertEquals("Avis de cyclone de classe 3", strings.format(WarningLevel.CYCLONE_CLASS_3.labelKey, AppLanguage.FR))
        assertEquals(
            "Cyclone warning class 2 is in force. Drive with care.",
            strings.format(WarningLevel.CYCLONE_CLASS_2.voiceKey, AppLanguage.EN, "class" to WarningLevel.CYCLONE_CLASS_2.cycloneClass),
        )
        assertTrue(WARNINGS_UNAVAILABLE_KEY in strings)
    }

    @Test fun everyErrorCodeHasAMessage() {
        val backendCodes = listOf(
            "invalid_type", "invalid_subtype", "invalid_location", "invalid_heading", "invalid_fix",
            "invalid_client_id", "invalid_until", "out_of_area", "stale_fix", "poor_accuracy",
            "too_far_from_fix", "report_not_active", "too_many_cells", "invalid_cell",
            "cell_outside_service_area", "cells_not_array", "invalid_trip", "too_many_points", "invalid_points",
        )
        for (code in KoltarException.APP_CODES + backendCodes) {
            assertTrue("missing error.$code", "error.$code" in strings)
        }
        assertEquals("error.stale_fix", strings.errorKey(KoltarException("stale_fix")))
        assertEquals("error.unknown", strings.errorKey(KoltarException("some_new_code")))
    }

    @Test fun everyQueueRefusalHasAMessage() {
        val refusals = listOf(
            ReportRefusal.TooMany(20, 3_600_000, 60_000), ReportRefusal.TooSoon(ReportType.JAM, 60_000),
            ReportRefusal.OutsideCoverage, ReportRefusal.StaleFix, ReportRefusal.PoorAccuracy(200.0),
            ReportRefusal.TooFarFromFix(800.0),
        )
        for (r in refusals) assertTrue("missing ${r.stringKey}", r.stringKey in strings)
    }

    @Test fun routePreviewTextsExist() {
        assertEquals("Faster by 4\u00a0min", strings.format("route.faster_by", AppLanguage.EN, "minutes" to 4))
        assertTrue("route.alternates" in strings)
    }

    @Test fun formatFillsNamedArgumentsAndTheAppName() {
        val en = strings.format(ReportType.POLICE.alertKey, AppLanguage.EN, "distance" to "500\u00a0m")
        assertEquals("Police reported 500\u00a0m ahead", en)
        val fr = strings.format(ReportType.FLOOD.voiceKey, AppLanguage.FR, mapOf("distance" to "2 kilomètres"))
        assertEquals("Route inondée dans 2 kilomètres.", fr)
        val about = strings.format("about.description", AppLanguage.EN)
        assertTrue(about.startsWith("$brand is"))
        assertFalse('{' in about)
    }

    @Test fun gapsStayVisibleInsteadOfFailing() {
        assertEquals("no.such.key", strings.format("no.such.key", AppLanguage.FR))
        assertEquals("Arrive at {time}", strings.format("route.arrival", AppLanguage.EN))
    }

    @Test fun parseRejectsAKeyMissingFromOneLanguage() {
        try {
            Strings.parse("""{"a": "Hello there", "b": "Good morning"}""", """{"a": "Bonjour à tous"}""")
            fail("expected a parse failure")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("fr") && e.message!!.contains("b"))
        }
    }

    @Test fun resourceAndConstantNamesAreUniqueAndUsable() {
        assertEquals("report_hazard_stopped_vehicle", Strings.resourceName("report.hazard.stopped_vehicle"))
        assertEquals("REPORT_TYPE_TRAFFIC_LIGHT", Strings.constantName("report.type.traffic_light"))
        val resources = strings.keys.map(Strings::resourceName)
        assertEquals(resources.size, resources.toSet().size)
        assertTrue(resources.all { Regex("[a-z][a-z0-9_]*").matches(it) })
        // Android refuses Java keywords as resource names (aapt: "reserved Java keyword").
        val javaKeywords = setOf(
            "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const",
            "continue", "default", "do", "double", "else", "enum", "extends", "false", "final", "finally",
            "float", "for", "goto", "if", "implements", "import", "instanceof", "int", "interface", "long",
            "native", "new", "null", "package", "private", "protected", "public", "return", "short",
            "static", "strictfp", "super", "switch", "synchronized", "this", "throw", "throws",
            "transient", "true", "try", "void", "volatile", "while",
        )
        assertEquals(emptyList<String>(), resources.filter { it in javaKeywords })
        val constants = strings.keys.map(Strings::constantName)
        assertEquals(constants.size, constants.toSet().size)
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
        val banned = Regex("""\b(quiet|quietly|real|really)\b""", RegexOption.IGNORE_CASE)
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

    @Test fun generatedResourcesAreUpToDate() {
        // Run ./gradlew :shared:generateStrings after editing the JSON files.
        val android = File("../android/src/main/res/values/strings.xml").readText()
        val androidFr = File("../android/src/main/res/values-fr/strings.xml").readText()
        val ios = Json.parseToJsonElement(File("../ios/Koltar/Localizable.xcstrings").readText()).jsonObject
        assertEquals(strings.keys.size, Regex("<string name=").findAll(android).count())
        assertTrue("""<string name="route_faster_by">Faster by %1${'$'}s${"\u00a0"}min</string>""" in android)
        assertTrue("""<string name="nav_roundabout_named">Au rond-point de %1${'$'}s, prenez la %2${'$'}s sortie</string>""" in androidFr)
        assertTrue("""<string name="app_name">Koltar</string>""" in android)
        val catalog = ios["strings"]!!.jsonObject
        assertEquals(strings.keys.toSet(), catalog.keys)
        val roundabout = catalog["nav.roundabout_named"]!!.jsonObject["localizations"]!!.jsonObject["fr"]!!
            .jsonObject["stringUnit"]!!.jsonObject["value"]!!.toString()
        assertEquals("\"Au rond-point de %1\$@, prenez la %2\$@ sortie\"", roundabout)
        for (key in strings.keys) {
            val en = catalog[key]!!.jsonObject["localizations"]!!.jsonObject["en"]!!.jsonObject["stringUnit"]!!
                .jsonObject["value"]!!.toString()
            if (Strings.placeholdersIn(strings.raw(key, AppLanguage.EN)!!).isEmpty()) {
                assertEquals(key, Json.encodeToString(JsonPrimitive.serializer(), JsonPrimitive(strings.raw(key, AppLanguage.EN)!!)), en)
            }
        }
    }
}

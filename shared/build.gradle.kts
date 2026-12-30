import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(21)

    // The Android app consumes the JVM target; iOS gets an XCFramework built on macOS.
    jvm()

    val xcf = XCFramework("KoltarShared")
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "KoltarShared"
            isStatic = true
            xcf.add(this)
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.ktor.client.core)
        }
        jvmMain.dependencies {
            implementation(libs.ktor.client.okhttp)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
        jvmTest.dependencies {
            implementation(libs.junit)
            implementation(libs.ktor.client.mock)
        }
    }
}

/**
 * Writes the platform string resources from the shared catalogue:
 * Android `values/strings.xml` and `values-fr/strings.xml`, and the iOS String Catalog.
 *
 * - Android resource names are the keys with dots and dashes turned into underscores.
 * - `{app_name}` is replaced by the app name; other `{name}` placeholders become `%1$s`,
 *   `%2$s` on Android and `%@` (or `%1$@`, `%2$@` when there are several) on iOS, numbered in
 *   the order they appear in the English text, so a French text may use them in another order.
 */
abstract class GenerateStrings : DefaultTask() {
    @get:InputFile abstract val english: RegularFileProperty
    @get:InputFile abstract val french: RegularFileProperty
    @get:OutputFile abstract val androidEnglish: RegularFileProperty
    @get:OutputFile abstract val androidFrench: RegularFileProperty
    @get:OutputFile abstract val iosCatalog: RegularFileProperty

    private val placeholder = Regex("""\{([a-z][a-z0-9_]*)\}""")

    @TaskAction
    fun generate() {
        val en = readFlat(english.get().asFile)
        val fr = readFlat(french.get().asFile)
        require(en.keys == fr.keys) {
            "en.json and fr.json differ: ${(en.keys - fr.keys) + (fr.keys - en.keys)}"
        }
        val appName = mapOf("en" to en.getValue("app_name"), "fr" to fr.getValue("app_name"))

        val names = mutableMapOf<String, String>()
        for (key in en.keys) {
            require(Regex("[a-z][a-z0-9_.-]*").matches(key)) { "unusable key: $key" }
            val name = key.replace('.', '_').replace('-', '_')
            names.put(name, key)?.let { error("keys $it and $key both become resource $name") }
        }

        // Argument numbers come from the English text.
        val order = en.mapValues { (_, text) ->
            placeholder.findAll(text).map { it.groupValues[1] }.filter { it != "app_name" }.distinct().toList()
        }
        for ((key, text) in fr) {
            val frNames = placeholder.findAll(text).map { it.groupValues[1] }.filter { it != "app_name" }.toSet()
            require(frNames == order.getValue(key).toSet()) { "$key: placeholders differ between en and fr" }
        }

        writeAndroid(androidEnglish.get().asFile, en, order, appName.getValue("en"))
        writeAndroid(androidFrench.get().asFile, fr, order, appName.getValue("fr"))
        writeIos(iosCatalog.get().asFile, en, fr, order, appName)
    }

    @Suppress("UNCHECKED_CAST")
    private fun readFlat(file: File): Map<String, String> {
        val parsed = groovy.json.JsonSlurper().parse(file) as Map<String, Any?>
        val out = LinkedHashMap<String, String>()
        for ((k, v) in parsed) out[k] = v as? String ?: error("${file.name}: $k is not text")
        return out
    }

    /** Splits [text] into literal parts and placeholders, escaping the literal parts with [escape]. */
    private fun render(
        text: String,
        args: List<String>,
        appName: String,
        escape: (String) -> String,
        arg: (index: Int, count: Int) -> String,
    ): String {
        val withName = text.replace("{app_name}", appName)
        val sb = StringBuilder()
        var last = 0
        for (m in placeholder.findAll(withName)) {
            sb.append(escape(withName.substring(last, m.range.first)))
            val index = args.indexOf(m.groupValues[1])
            sb.append(if (index >= 0) arg(index + 1, args.size) else escape(m.value))
            last = m.range.last + 1
        }
        sb.append(escape(withName.substring(last)))
        return sb.toString()
    }

    private fun writeAndroid(file: File, texts: Map<String, String>, order: Map<String, List<String>>, appName: String) {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        sb.append("<!-- Generated by ./gradlew :shared:generateStrings from shared/strings. Do not edit. -->\n")
        sb.append("<resources>\n")
        for ((key, text) in texts) {
            val args = order.getValue(key)
            val formatted = args.isNotEmpty()
            val value = render(text, args, appName, { androidEscape(it, formatted) }) { i, _ -> "%$i\$s" }
            val name = key.replace('.', '_').replace('-', '_')
            val attr = if (!formatted && '%' in text) " formatted=\"false\"" else ""
            sb.append("    <string name=\"").append(name).append('"').append(attr).append('>')
                .append(value).append("</string>\n")
        }
        sb.append("</resources>\n")
        file.parentFile.mkdirs()
        file.writeText(sb.toString())
    }

    private fun androidEscape(s: String, formatted: Boolean): String {
        val sb = StringBuilder()
        for ((i, c) in s.withIndex()) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '\'' -> sb.append("\\'")
                '"' -> sb.append("\\\"")
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '\n' -> sb.append("\\n")
                '%' -> sb.append(if (formatted) "%%" else "%")
                '@', '?' -> sb.append(if (i == 0) "\\$c" else "$c")
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun writeIos(
        file: File,
        en: Map<String, String>,
        fr: Map<String, String>,
        order: Map<String, List<String>>,
        appName: Map<String, String>,
    ) {
        fun value(text: String, key: String, lang: String): String {
            val args = order.getValue(key)
            return render(text, args, appName.getValue(lang), { if (args.isNotEmpty()) it.replace("%", "%%") else it }) { i, count ->
                if (count == 1) "%@" else "%$i\$@"
            }
        }
        val sb = StringBuilder()
        sb.append("{\n  \"sourceLanguage\" : \"en\",\n  \"strings\" : {\n")
        val keys = en.keys.sorted()
        keys.forEachIndexed { i, key ->
            sb.append("    ").append(jsonString(key)).append(" : {\n")
            sb.append("      \"comment\" : ").append(jsonString("Generated from shared/strings. Do not edit here.")).append(",\n")
            sb.append("      \"extractionState\" : \"manual\",\n")
            sb.append("      \"localizations\" : {\n")
            listOf("en" to en.getValue(key), "fr" to fr.getValue(key)).forEachIndexed { j, (lang, text) ->
                sb.append("        \"").append(lang).append("\" : {\n")
                sb.append("          \"stringUnit\" : {\n")
                sb.append("            \"state\" : \"translated\",\n")
                sb.append("            \"value\" : ").append(jsonString(value(text, key, lang))).append('\n')
                sb.append("          }\n")
                sb.append("        }").append(if (j == 0) ",\n" else "\n")
            }
            sb.append("      }\n")
            sb.append("    }").append(if (i < keys.size - 1) ",\n" else "\n")
        }
        sb.append("  },\n  \"version\" : \"1.0\"\n}\n")
        file.parentFile.mkdirs()
        file.writeText(sb.toString())
    }

    private fun jsonString(s: String): String {
        val sb = StringBuilder("\"")
        for (c in s) {
            when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\n' -> sb.append("\\n")
                c == '\t' -> sb.append("\\t")
                c.code < 0x20 -> sb.append("\\u").append(c.code.toString(16).padStart(4, '0'))
                else -> sb.append(c)
            }
        }
        return sb.append('"').toString()
    }
}

tasks.register<GenerateStrings>("generateStrings") {
    group = "koltar"
    description = "Writes Android strings.xml and the iOS String Catalog from shared/strings/{en,fr}.json."
    val root = rootProject.layout.projectDirectory
    english.set(layout.projectDirectory.file("strings/en.json"))
    french.set(layout.projectDirectory.file("strings/fr.json"))
    androidEnglish.set(root.file("android/src/main/res/values/strings.xml"))
    androidFrench.set(root.file("android/src/main/res/values-fr/strings.xml"))
    iosCatalog.set(root.file("ios/Koltar/Localizable.xcstrings"))
}

tasks.withType<Test>().configureEach {
    val reference = providers.gradleProperty("koltar.referenceRequests")
        .orElse(layout.projectDirectory.dir("../routing/docs/reference-requests").asFile.path)
    systemProperty("koltar.referenceRequests", reference.get())
    val routeFixtures = providers.gradleProperty("koltar.routeFixtures")
        .orElse(layout.projectDirectory.dir("../routing/test/fixtures").asFile.path)
    systemProperty("koltar.routeFixtures", routeFixtures.get())

    // The tests read these files directly, so changes to them must rerun the tests rather than
    // reuse a cached result.
    inputs.dir(layout.projectDirectory.dir("strings")).withPropertyName("strings")
    val generated = listOf(
        "../android/src/main/res/values/strings.xml",
        "../android/src/main/res/values-fr/strings.xml",
        "../ios/Koltar/Localizable.xcstrings",
    ).map { layout.projectDirectory.file(it).asFile }.filter { it.exists() }
    inputs.files(generated).withPropertyName("generatedStrings")
    listOf(reference.get(), routeFixtures.get()).map(::file).filter { it.isDirectory }.forEachIndexed { i, dir ->
        inputs.dir(dir).withPropertyName("routingFiles$i")
    }
}

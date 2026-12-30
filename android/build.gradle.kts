import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipFile
import javax.inject.Inject
import javax.xml.parsers.DocumentBuilderFactory
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.w3c.dom.Element

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Service endpoints come from Gradle properties (gradle.properties, ~/.gradle/gradle.properties
// or -P on the command line). The defaults use the reserved .invalid domain so a build without
// configuration starts, shows the map frame and reports every network call as unavailable.
fun endpoint(name: String, fallback: String): String =
    providers.gradleProperty(name).orElse(fallback).get().replace("\"", "")

android {
    namespace = "mu.koltar"
    compileSdk = 37

    defaultConfig {
        applicationId = "mu.koltar"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"

        buildConfigField("String", "API_URL", "\"${endpoint("koltar.apiUrl", "https://api.koltar.invalid")}\"")
        buildConfigField("String", "ROUTING_URL", "\"${endpoint("koltar.routingUrl", "https://routing.koltar.invalid")}\"")
        buildConfigField("String", "SEARCH_URL", "\"${endpoint("koltar.searchUrl", "https://search.koltar.invalid")}\"")
        // Folder on the tile server that holds mauritius.pmtiles and rodrigues.pmtiles (the file
        // names the tiles manifest gives for the packs mu and rod). Glyphs come from the
        // routing gateway (ROUTING_URL/fonts).
        buildConfigField("String", "TILES_URL", "\"${endpoint("koltar.tilesUrl", "https://tiles.koltar.invalid")}\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            // Debug flag for the glass blur over the map (-Pkoltar.glassBlur=true). Off by default:
            // glass is drawn without blur until Haze over MapLibre has been measured on phones.
            buildConfigField("boolean", "GLASS_BLUR", providers.gradleProperty("koltar.glassBlur").orElse("false").get().toBoolean().toString())
        }
        release {
            isMinifyEnabled = false
            buildConfigField("boolean", "GLASS_BLUR", "false")
        }
    }

    compileOptions {
        // Ferrostar's libraries use java.time APIs that need desugaring below API 26.
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        // English and French only; Android keeps no other translations from libraries.
        localeFilters += listOf("en", "fr")
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

/**
 * Copies the Routing team's map styles (day.json, night.json and the sprite) from
 * routing/tiles/style-draft into a generated assets folder, under map/, so the app always ships the
 * styles in the repository and no copy is kept in android/.
 */
abstract class CopyMapStyles : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val styleDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val files: FileSystemOperations

    @TaskAction
    fun copy() {
        files.sync {
            from(styleDir.get().asFile) {
                include("day.json", "night.json", "sprite/*.json", "sprite/*.png")
                into("map")
            }
            into(outputDir.get().asFile)
        }
    }
}

/**
 * Downloads one file and checks it against a pinned SHA-256, so a changed or tampered release
 * fails the build instead of reaching the app.
 */
abstract class DownloadVerifiedFile : DefaultTask() {
    @get:Input
    abstract val url: Property<String>

    @get:Input
    abstract val sha256: Property<String>

    @get:OutputFile
    abstract val file: RegularFileProperty

    @TaskAction
    fun download() {
        val target = file.get().asFile
        target.parentFile.mkdirs()
        val partial = File(target.parentFile, target.name + ".part")
        URI(url.get()).toURL().openStream().use { input ->
            partial.outputStream().use { input.copyTo(it) }
        }
        val digest = MessageDigest.getInstance("SHA-256")
        partial.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (actual != sha256.get()) {
            partial.delete()
            throw GradleException("${url.get()} has SHA-256 $actual, expected ${sha256.get()}")
        }
        Files.move(
            partial.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING,
        )
    }
}

/**
 * Takes Inter's static weights out of the official release archive into a generated res folder
 * (res/font/inter_*.ttf), with its licence as res/raw/inter_licence.txt. The build stops if the
 * archive's licence is not the SIL Open Font License 1.1, so no font binary is kept in the
 * repository and only an OFL release can be bundled.
 */
abstract class ExtractInterFont : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val archive: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun extract() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        File(out, "font").mkdirs()
        File(out, "raw").mkdirs()
        ZipFile(archive.get().asFile).use { zip ->
            fun entry(name: String) = zip.getEntry(name) ?: throw GradleException("$name is missing from the Inter archive")
            val licence = zip.getInputStream(entry("LICENSE.txt")).bufferedReader().use { it.readText() }
            if (!licence.contains("SIL OPEN FONT LICENSE Version 1.1")) {
                throw GradleException("The Inter archive is not under the SIL Open Font License 1.1; not bundling it")
            }
            File(out, "raw/inter_licence.txt").writeText(licence)
            val weights = mapOf(
                "extras/ttf/Inter-Regular.ttf" to "inter_regular.ttf",
                "extras/ttf/Inter-Medium.ttf" to "inter_medium.ttf",
                "extras/ttf/Inter-SemiBold.ttf" to "inter_semibold.ttf",
                "extras/ttf/Inter-Bold.ttf" to "inter_bold.ttf",
            )
            for ((source, name) in weights) {
                zip.getInputStream(entry(source)).use { input ->
                    File(out, "font/$name").outputStream().use { input.copyTo(it) }
                }
            }
        }
    }
}

/**
 * Converts the design team's icons (design/icons/[name].svg) into vector drawables in a generated
 * res folder: res/drawable/ic_[name].xml, and ic_nav_[name].xml for the manoeuvre glyphs, as
 * design/icons/README.md names them. Handles what the icon set uses: svg, g (fill, stroke and
 * translate or scale transforms), path and circle. Without design/icons the folder stays empty
 * and KoltarIcons draws its placeholders.
 */
abstract class ConvertDesignIcons : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val svgFiles: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    private data class Paint(
        val fill: String? = "#FF000000",
        val stroke: String? = null,
        val strokeWidth: String = "1",
        val cap: String = "butt",
        val join: String = "miter",
        val strokeOpacity: String? = null,
        val fillOpacity: String? = null,
    )

    @TaskAction
    fun convert() {
        val out = File(outputDir.get().asFile, "drawable")
        outputDir.get().asFile.deleteRecursively()
        out.mkdirs()
        for (svg in svgFiles.files.filter { it.extension == "svg" }.sortedBy { it.name }) {
            File(out, drawableName(svg.nameWithoutExtension) + ".xml").writeText(vector(svg))
        }
    }

    private fun drawableName(file: String): String {
        val name = file.replace('-', '_')
        return if (file in MANOEUVRES || file.startsWith("roundabout-exit-")) "ic_nav_$name" else "ic_$name"
    }

    private fun vector(svg: File): String {
        val factory = DocumentBuilderFactory.newInstance()
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        factory.isExpandEntityReferences = false
        val root = factory.newDocumentBuilder().parse(svg).documentElement
        val box = root.getAttribute("viewBox").trim().split(Regex("[ ,]+")).map { it.toFloat() }
        require(box.size == 4 && box[0] == 0f && box[1] == 0f) { "${svg.name}: viewBox must start at 0 0" }
        val width = root.getAttribute("width").ifBlank { box[2].toString() }.removeSuffix("px")
        val height = root.getAttribute("height").ifBlank { box[3].toString() }.removeSuffix("px")
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        sb.append("<!-- Generated from design/icons/${svg.name}. Do not edit. -->\n")
        sb.append("<vector xmlns:android=\"http://schemas.android.com/apk/res/android\"\n")
        sb.append("    android:width=\"${width}dp\"\n    android:height=\"${height}dp\"\n")
        sb.append("    android:viewportWidth=\"${box[2]}\"\n    android:viewportHeight=\"${box[3]}\">\n")
        children(root, paint(root, Paint()), sb, "    ", svg.name)
        sb.append("</vector>\n")
        return sb.toString()
    }

    private fun children(parent: Element, inherited: Paint, sb: StringBuilder, indent: String, file: String) {
        val nodes = parent.childNodes
        for (i in 0 until nodes.length) {
            val node = nodes.item(i) as? Element ?: continue
            val p = paint(node, inherited)
            when (node.tagName) {
                "g" -> group(node, p, sb, indent, file)
                "path" -> path(node.getAttribute("d"), p, sb, indent)
                "circle" -> {
                    val cx = node.getAttribute("cx").toBigDecimal()
                    val cy = node.getAttribute("cy").toBigDecimal()
                    val r = node.getAttribute("r").toBigDecimal()
                    val d = (r + r).toPlainString()
                    val rs = r.toPlainString()
                    path("M${(cx - r).toPlainString()},${cy.toPlainString()}a$rs,$rs 0 1,0 $d,0a$rs,$rs 0 1,0 -$d,0Z", p, sb, indent)
                }
                "metadata", "title", "desc" -> Unit
                else -> throw GradleException("$file: <${node.tagName}> is not supported by the icon converter")
            }
        }
    }

    private fun group(node: Element, p: Paint, sb: StringBuilder, indent: String, file: String) {
        val ops = Regex("""(translate|scale)\(([^)]*)\)""").findAll(node.getAttribute("transform")).toList()
        var inner = indent
        for (op in ops) {
            val v = op.groupValues[2].trim().split(Regex("[ ,]+")).map { it.toFloat() }
            sb.append(inner).append("<group")
            if (op.groupValues[1] == "translate") {
                sb.append(" android:translateX=\"${v[0]}\" android:translateY=\"${v.getOrElse(1) { 0f }}\"")
            } else {
                sb.append(" android:scaleX=\"${v[0]}\" android:scaleY=\"${v.getOrElse(1) { v[0] }}\"")
            }
            sb.append(">\n")
            inner += "    "
        }
        children(node, p, sb, inner, file)
        for (op in ops.indices.reversed()) {
            inner = inner.removeSuffix("    ")
            sb.append(inner).append("</group>\n")
        }
    }

    private fun path(d: String, p: Paint, sb: StringBuilder, indent: String) {
        if (p.fill == null && p.stroke == null) return
        sb.append(indent).append("<path android:pathData=\"").append(d.trim()).append('"')
        p.fill?.let { sb.append(" android:fillColor=\"$it\"") }
        p.fillOpacity?.let { sb.append(" android:fillAlpha=\"$it\"") }
        if (p.stroke != null) {
            sb.append(" android:strokeColor=\"${p.stroke}\" android:strokeWidth=\"${p.strokeWidth}\"")
            sb.append(" android:strokeLineCap=\"${p.cap}\" android:strokeLineJoin=\"${p.join}\"")
            p.strokeOpacity?.let { sb.append(" android:strokeAlpha=\"$it\"") }
        }
        sb.append("/>\n")
    }

    private fun paint(node: Element, inherited: Paint): Paint {
        fun attr(name: String) = node.getAttribute(name).takeIf { it.isNotBlank() }
        var p = inherited
        attr("fill")?.let { p = p.copy(fill = colour(it)) }
        attr("stroke")?.let { p = p.copy(stroke = colour(it)) }
        attr("stroke-width")?.let { p = p.copy(strokeWidth = it) }
        attr("stroke-linecap")?.let { p = p.copy(cap = it) }
        attr("stroke-linejoin")?.let { p = p.copy(join = it) }
        attr("stroke-opacity")?.let { p = p.copy(strokeOpacity = it) }
        attr("fill-opacity")?.let { p = p.copy(fillOpacity = it) }
        return p
    }

    /** currentColor becomes black, which a Compose Icon replaces with its tint. */
    private fun colour(value: String): String? = when {
        value == "none" -> null
        value == "currentColor" -> "#FF000000"
        Regex("#[0-9a-fA-F]{6}").matches(value) -> "#FF" + value.substring(1).uppercase()
        Regex("#[0-9a-fA-F]{3}").matches(value) -> "#FF" + value.substring(1).map { "$it$it" }.joinToString("").uppercase()
        else -> throw GradleException("colour $value is not supported by the icon converter")
    }

    private companion object {
        val MANOEUVRES = setOf(
            "turn-left", "turn-right", "slight-left", "slight-right", "sharp-left", "sharp-right",
            "straight", "uturn", "keep-left", "keep-right", "merge", "arrive",
        )
    }
}

/**
 * Copies the routing gateway answers captured by the Routing team (routing/test/fixtures/*.osrm.json)
 * into a generated androidTest assets folder, so the route parsing tests read the real answers
 * and no copy is kept in android/.
 */
abstract class CopyRouteFixtures : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val fixtures: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val files: FileSystemOperations

    @TaskAction
    fun copy() {
        files.sync {
            from(fixtures)
            into(outputDir.get().asFile)
        }
    }
}

/**
 * The instrumented-test components of [variant]: deviceTests on newer plugins, androidTest on
 * older ones. Looked up by name so the build reads the same on both.
 */
fun instrumentedTests(variant: com.android.build.api.variant.Variant): List<com.android.build.api.variant.Component> {
    fun call(name: String): Any? = runCatching {
        val method = variant.javaClass.getMethod(name)
        method.isAccessible = true
        method.invoke(variant)
    }.getOrNull()
    return when (val tests = call("getDeviceTests") ?: call("getAndroidTest")) {
        is Map<*, *> -> tests.values.filterIsInstance<com.android.build.api.variant.Component>()
        is Collection<*> -> tests.filterIsInstance<com.android.build.api.variant.Component>()
        is com.android.build.api.variant.Component -> listOf(tests)
        else -> emptyList()
    }
}

val routeFixtures = layout.projectDirectory.dir("../routing/test/fixtures")

// Inter 4.1, the official release on GitHub (SIL Open Font License 1.1).
val downloadInter = tasks.register<DownloadVerifiedFile>("downloadInterFont") {
    url.set("https://github.com/rsms/inter/releases/download/v4.1/Inter-4.1.zip")
    sha256.set("9883fdd4a49d4fb66bd8177ba6625ef9a64aa45899767dde3d36aa425756b11e")
    file.set(layout.buildDirectory.file("downloads/Inter-4.1.zip"))
}

androidComponents {
    onVariants { variant ->
        val name = variant.name.replaceFirstChar { it.uppercase() }
        val copyStyles = tasks.register<CopyMapStyles>("copy${name}MapStyles") {
            styleDir.set(layout.projectDirectory.dir("../routing/tiles/style-draft"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(copyStyles, CopyMapStyles::outputDir)

        val inter = tasks.register<ExtractInterFont>("extract${name}InterFont") {
            archive.set(downloadInter.flatMap { it.file })
        }
        variant.sources.res?.addGeneratedSourceDirectory(inter, ExtractInterFont::outputDir)

        val icons = tasks.register<ConvertDesignIcons>("convert${name}DesignIcons") {
            svgFiles.from(fileTree(layout.projectDirectory.dir("../design/icons")) { include("*.svg") })
        }
        variant.sources.res?.addGeneratedSourceDirectory(icons, ConvertDesignIcons::outputDir)

        if (routeFixtures.asFile.isDirectory) {
            val copyFixtures = tasks.register<CopyRouteFixtures>("copy${name}RouteFixtures") {
                fixtures.from(fileTree(routeFixtures) { include("*.osrm.json") })
            }
            instrumentedTests(variant).forEach { test ->
                test.sources.assets?.addGeneratedSourceDirectory(copyFixtures, CopyRouteFixtures::outputDir)
            }
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

dependencies {
    // Added eagerly (not as a lazy catalog provider): AGP checks this configuration for
    // dependencies when it sets up the desugaring task, which the test fixture wiring above can
    // trigger before lazy dependencies are added.
    coreLibraryDesugaring(libs.desugar.jdk.libs.get())
    implementation(project(":shared"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    // Placeholder glyphs until design/icons is in the repository (see ui/icons/KoltarIcons.kt).
    implementation(libs.compose.material.icons)
    // Glass: blurs the map behind controls on Android 12 and later.
    implementation(libs.haze)
    implementation(libs.haze.blur)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.ferrostar.core)
    implementation(libs.ferrostar.ui.compose)
    implementation(libs.ferrostar.ui.maplibre)
    implementation(libs.ferrostar.play.services)
    implementation(libs.maplibre.compose)
    implementation(libs.play.services.location)

    implementation(platform(libs.okhttp.bom))
    implementation(libs.okhttp)

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    // Supplies kotlin.test.Test and friends on JUnit 4 for the JVM unit tests.
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
}

import javax.inject.Inject
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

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
        // Folder on the tile server that holds mu.pmtiles and rod.pmtiles. Glyphs come from the
        // routing gateway (ROUTING_URL/fonts).
        buildConfigField("String", "TILES_URL", "\"${endpoint("koltar.tilesUrl", "https://tiles.koltar.invalid")}\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
        // Ferrostar's Android libraries use java.time APIs that need desugaring on older Android.
        isCoreLibraryDesugaringEnabled = true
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

androidComponents {
    onVariants { variant ->
        val copyStyles = tasks.register<CopyMapStyles>("copy${variant.name.replaceFirstChar { it.uppercase() }}MapStyles") {
            styleDir.set(layout.projectDirectory.dir("../routing/tiles/style-draft"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(copyStyles, CopyMapStyles::outputDir)
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)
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

// KOLTAR_SHARED_ONLY=true builds and tests only the shared Kotlin modules, for machines
// without the Android SDK or access to Google's Maven repository.
val coreOnly = System.getenv("KOLTAR_SHARED_ONLY") == "true"

pluginManagement {
    repositories {
        if (System.getenv("KOLTAR_SHARED_ONLY") != "true") google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        if (!coreOnly) google()
        mavenCentral()
    }
}

rootProject.name = "koltar"

include(":shared")
if (!coreOnly) include(":android")

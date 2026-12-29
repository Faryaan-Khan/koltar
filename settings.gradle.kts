// MUNAV_CORE_ONLY=true builds and tests only the shared Kotlin modules, for machines
// without the Android SDK or access to Google's Maven repository.
val coreOnly = System.getenv("MUNAV_CORE_ONLY") == "true"

pluginManagement {
    repositories {
        if (System.getenv("MUNAV_CORE_ONLY") != "true") google()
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

rootProject.name = "mu-nav"

include(":core")
// :app is added once the phone app stack is settled.

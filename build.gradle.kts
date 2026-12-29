// Plugins are applied in each module rather than declared here. The Android Gradle plugin's
// built-in Kotlin support has to load the Kotlin Gradle plugin in the same class loader as
// itself, which breaks if the root project has already loaded Kotlin, and the shared module
// must still build on machines that have no Android SDK.

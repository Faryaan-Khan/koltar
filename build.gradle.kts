// Each module applies its own plugins. Loading the Kotlin Gradle plugin here would put it in
// the root class loader, where the Android Gradle plugin's built-in Kotlin support cannot use it.

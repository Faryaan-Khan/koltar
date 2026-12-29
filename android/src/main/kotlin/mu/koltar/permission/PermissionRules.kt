package mu.koltar.permission

/** The next thing the location permission flow should show. */
enum class LocationStep {
    /** Permission is granted; nothing to show. */
    DONE,

    /** Show the explanation screen; its Allow button opens the system dialog. */
    EXPLAIN,

    /** The system will not ask again; the explanation screen offers the app's settings instead. */
    OPEN_SETTINGS,
}

/** Decisions for the location and notification permission flows, kept free of Android types. */
object PermissionRules {
    /**
     * @param granted fine or coarse location is granted.
     * @param askedBefore the system dialog has been shown at least once on this install.
     * @param showRationale Android's `shouldShowRequestPermissionRationale` for fine location.
     */
    fun locationStep(granted: Boolean, askedBefore: Boolean, showRationale: Boolean): LocationStep = when {
        granted -> LocationStep.DONE
        !askedBefore -> LocationStep.EXPLAIN
        showRationale -> LocationStep.EXPLAIN
        else -> LocationStep.OPEN_SETTINGS
    }

    /**
     * Notifications are asked for when navigation starts, on Android 13 and later only, and only
     * once per install: the guidance notification keeps the trip visible with the screen off.
     */
    fun shouldAskNotifications(sdkInt: Int, granted: Boolean, askedBefore: Boolean): Boolean =
        sdkInt >= TIRAMISU && !granted && !askedBefore

    private const val TIRAMISU = 33
}

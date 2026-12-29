package mu.koltar.shared.warnings

import mu.koltar.shared.i18n.AppLanguage

/** The one MMS warning shown in the banner, with its texts already in the app language. */
data class BannerWarning(
    val id: String,
    val level: WarningLevel,
    val area: WarningArea,
    /** The server's headline; the app may show its own `warning.*` text from [WarningLevel.labelKey] instead. */
    val title: String,
    val advice: String?,
    val issuedAtMs: Long?,
    val expiresAtMs: Long?,
    val drivingImpact: DrivingImpact?,
)

/** What the banner shows. */
sealed interface BannerState {
    /** The server could not read MMS: say that warnings are unavailable (`warnings.unavailable`). */
    data object Unavailable : BannerState

    /** Nothing in force for the driver's area. */
    data object Clear : BannerState

    data class Show(val warning: BannerWarning) : BannerState
}

/**
 * Picks which warning the banner shows when several are in force: cyclone class 4, 3, 2, 1, then
 * torrential rain, then heavy rain, then a cyclone termination notice ([WarningLevel.rank]).
 * Expired warnings and warnings for the other island are dropped. Between equal levels the most
 * recently issued wins.
 */
object WarningBanner {

    /** A warning with no expiry stays in force until the server stops listing it. */
    fun isInForce(w: Warning, nowMs: Long): Boolean = w.expiresAtMs == null || nowMs < w.expiresAtMs

    /** @param driverArea the island the driver is on, or null to consider both. */
    fun state(snapshot: WarningsSnapshot, driverArea: WarningArea?, language: AppLanguage, nowMs: Long): BannerState {
        if (!snapshot.available) return BannerState.Unavailable
        val w = pick(snapshot.warnings, driverArea, language, nowMs) ?: return BannerState.Clear
        return BannerState.Show(w)
    }

    fun pick(warnings: List<Warning>, driverArea: WarningArea?, language: AppLanguage, nowMs: Long): BannerWarning? {
        val best = warnings
            .filter { isInForce(it, nowMs) && (driverArea == null || it.area == driverArea) }
            .maxWithOrNull(compareBy<Warning>({ it.level.rank }, { it.issuedAtMs ?: Long.MIN_VALUE }, { it.id }))
            ?: return null
        return BannerWarning(
            id = best.id,
            level = best.level,
            area = best.area,
            title = best.headline.get(language),
            advice = best.advice?.get(language)?.ifEmpty { null },
            issuedAtMs = best.issuedAtMs,
            expiresAtMs = best.expiresAtMs,
            drivingImpact = best.drivingImpact,
        )
    }
}

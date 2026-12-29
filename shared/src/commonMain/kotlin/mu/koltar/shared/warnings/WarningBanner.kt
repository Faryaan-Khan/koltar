package mu.koltar.shared.warnings

import mu.koltar.shared.api.WarningDto
import mu.koltar.shared.api.WarningKind
import mu.koltar.shared.api.WarningsPage
import mu.koltar.shared.i18n.AppLanguage

/** The one MMS warning shown in the banner, with its title already in the app language. */
data class BannerWarning(
    val id: String,
    val kind: WarningKind,
    val cycloneClass: Int?,
    val title: String,
    val issuedAtMs: Long,
    val expiresAtMs: Long?,
    /** Higher is more serious; see [WarningBanner.severity]. */
    val severity: Int,
)

/**
 * Picks which Mauritius Meteorological Services warning the banner shows when several are in
 * force: cyclone class 4, 3, 2, 1, then torrential rain, then heavy rain. Expired warnings are
 * dropped. Between equal warnings the most recently issued wins.
 */
object WarningBanner {

    /**
     * Cyclone classes rank 3 (class 1) to 6 (class 4), torrential rain 2, heavy rain 1.
     * A cyclone warning without a usable class is ranked as class 1, so it still shows above rain.
     */
    fun severity(w: WarningDto): Int = when (w.kind) {
        WarningKind.CYCLONE -> 2 + (w.cycloneClass ?: 1).coerceIn(1, 4)
        WarningKind.TORRENTIAL_RAIN -> 2
        WarningKind.HEAVY_RAIN -> 1
    }

    /** A warning with no expiry stays in force until the server stops listing it. */
    fun isInForce(w: WarningDto, nowMs: Long): Boolean = w.expiresAt == null || nowMs < w.expiresAt

    fun pick(page: WarningsPage, language: AppLanguage, nowMs: Long): BannerWarning? =
        pick(page.warnings, language, nowMs)

    fun pick(warnings: List<WarningDto>, language: AppLanguage, nowMs: Long): BannerWarning? {
        val best = warnings
            .filter { isInForce(it, nowMs) }
            .maxWithOrNull(compareBy<WarningDto>({ severity(it) }, { it.issuedAt }, { it.id }))
            ?: return null
        return BannerWarning(
            id = best.id,
            kind = best.kind,
            cycloneClass = if (best.kind == WarningKind.CYCLONE) best.cycloneClass else null,
            title = title(best, language),
            issuedAtMs = best.issuedAt,
            expiresAtMs = best.expiresAt,
            severity = severity(best),
        )
    }

    /** Title in [language], falling back to the other language if that one is blank. */
    fun title(w: WarningDto, language: AppLanguage): String {
        val (first, second) = when (language) {
            AppLanguage.EN -> w.titleEn to w.titleFr
            AppLanguage.FR -> w.titleFr to w.titleEn
        }
        return first.trim().ifEmpty { second.trim() }
    }
}

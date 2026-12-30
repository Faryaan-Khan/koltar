package mu.koltar.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Colour roles the screens use, resolved for the light or dark theme from [DesignColors]. Text
 * pairs follow design/system/tokens.md: neutral ink on glass, accent colours on solid surfaces
 * only.
 */
@Immutable
data class KoltarColors(
    val isDark: Boolean,
    /** Page behind lists and onboarding: koltar-050, koltar-900 in dark. */
    val page: Color,
    /** List rows, and the solid twin of every glass surface: white, koltar-700 in dark. */
    val row: Color,
    /** Main text and glyphs on pages, rows and glass. */
    val ink: Color,
    /** Secondary text: koltar-500, koltar-200 in dark. */
    val ink2: Color,
    val divider: Color,
    /** Outlines and disabled glyphs; graphics only, never text. */
    val outline: Color,
    /** Fill for discs, fields and secondary buttons inside glass: koltar-900 at 7%, white at 12% in dark. */
    val tintedFill: Color,
    /** Paint-yellow, for Go, Start and Report only. */
    val primary: Color,
    val onPrimary: Color,
    /** Strong buttons (Continue, selected chips and segments). */
    val strong: Color,
    val onStrong: Color,
    /** Checkmarks, switches that are on, links and the selected radio. */
    val selection: Color,
    /** Destructive and over-limit text on solid surfaces. */
    val destructive: Color,
    /** Fill of End and of destructive capsules; white text on it. */
    val destructiveFill: Color,
    val focus: Color,
    /** The driving panel, solid in both themes. */
    val panel: Color,
    /** The Then row under the driving panel. */
    val thenRow: Color,
    val onPanel: Color,
    val onPanel2: Color,
    val laneInUse: Color,
    val routeStrip: Color,
    val routeCasing: Color,
    val routeCentre: Color,
    val routeSlow: Color,
    val routeStop: Color,
    val alternateRoute: Color,
    val alternateEdge: Color,
    val mapLand: Color,
    val scrim: Color,
    val attributionPlate: Color,
    val attributionText: Color,
)

val LightKoltarColors = KoltarColors(
    isDark = false,
    page = DesignColors.Koltar050,
    row = DesignColors.White,
    ink = DesignColors.Koltar900,
    ink2 = DesignColors.Koltar500,
    divider = DesignColors.Koltar100,
    outline = DesignColors.Koltar300,
    tintedFill = DesignColors.Koltar900.copy(alpha = 0.07f),
    primary = DesignColors.PaintYellow,
    onPrimary = DesignColors.PaintYellowInk,
    strong = DesignColors.Koltar900,
    onStrong = DesignColors.White,
    selection = DesignColors.LagoonInk,
    destructive = DesignColors.FlamboyantInk,
    destructiveFill = DesignColors.FlamboyantInk,
    focus = DesignColors.Koltar900,
    panel = DesignColors.Koltar900,
    thenRow = DesignColors.Koltar700,
    onPanel = DesignColors.White,
    onPanel2 = DesignColors.Koltar200,
    laneInUse = DesignColors.Koltar600,
    routeStrip = DesignColors.Koltar900,
    routeCasing = DesignColors.Koltar900,
    routeCentre = DesignColors.PaintYellow,
    routeSlow = DesignColors.TrafficSlow,
    routeStop = DesignColors.TrafficStop,
    alternateRoute = DesignColors.Koltar300,
    alternateEdge = DesignColors.White,
    mapLand = DesignColors.MapLand.light,
    scrim = DesignColors.Koltar900.copy(alpha = 0.30f),
    attributionPlate = DesignColors.White.copy(alpha = 0.85f),
    attributionText = DesignColors.Koltar500,
)

val DarkKoltarColors = KoltarColors(
    isDark = true,
    page = DesignColors.Koltar900,
    row = DesignColors.Koltar700,
    ink = DesignColors.White,
    ink2 = DesignColors.Koltar200,
    divider = DesignColors.Koltar600,
    outline = DesignColors.Koltar300,
    tintedFill = DesignColors.White.copy(alpha = 0.12f),
    primary = DesignColors.PaintYellow,
    onPrimary = DesignColors.PaintYellowInk,
    strong = DesignColors.White,
    onStrong = DesignColors.Koltar900,
    selection = DesignColors.Lagoon300,
    destructive = DesignColors.Flamboyant300,
    destructiveFill = DesignColors.FlamboyantInk,
    focus = DesignColors.PaintYellow,
    panel = DesignColors.Koltar900,
    thenRow = DesignColors.Koltar700,
    onPanel = DesignColors.White,
    onPanel2 = DesignColors.Koltar200,
    laneInUse = DesignColors.Koltar600,
    routeStrip = DesignColors.Koltar600,
    routeCasing = DesignColors.Koltar200,
    routeCentre = DesignColors.PaintYellow,
    routeSlow = DesignColors.TrafficSlow,
    routeStop = DesignColors.TrafficStopDark,
    alternateRoute = DesignColors.Koltar300,
    alternateEdge = DesignColors.MapLand.dark,
    mapLand = DesignColors.MapLand.dark,
    scrim = Color.Black.copy(alpha = 0.40f),
    attributionPlate = DesignColors.MapLand.dark.copy(alpha = 0.85f),
    attributionText = DesignColors.Koltar200,
)

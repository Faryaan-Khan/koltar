package mu.koltar.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/** Colour tokens from the design brief. */
object KoltarTokens {
    val Koltar900 = Color(0xFF1B1E22)
    val Koltar700 = Color(0xFF2C3137)
    val Koltar500 = Color(0xFF4B535C)
    val Koltar300 = Color(0xFF8C959E)
    val Koltar100 = Color(0xFFE6E9EC)
    val Koltar050 = Color(0xFFF4F6F7)
    val White = Color(0xFFFFFFFF)
    val PaintYellow = Color(0xFFF4B400)
    val PaintYellowInk = Color(0xFF1B1E22)
    val Lagoon = Color(0xFF0E8A8C)
    val LagoonInk = Color(0xFF0B7476)
    val Lagoon300 = Color(0xFF5BC0C2)
    val Flamboyant = Color(0xFFD8432A)
    val FlamboyantInk = Color(0xFFC4381F)
    val TrafficSlow = Color(0xFFF07A1A)
    val TrafficStop = Color(0xFFD8432A)
    val RouteStripDark = Color(0xFF3A4149)
    val RouteCasingDark = Color(0xFFC9D0D7)
    val SecondaryTextDark = Color(0xFFC9D0D7)
    val DiscDark = Color(0xFF3A4149)
}

/** Roles the screens use, resolved for light or dark appearance. */
@Immutable
data class KoltarColors(
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val field: Color,
    val disc: Color,
    val onSurface: Color,
    val onSurfaceSecondary: Color,
    val divider: Color,
    val primaryAction: Color,
    val onPrimaryAction: Color,
    val outline: Color,
    val link: Color,
    val danger: Color,
    val routeStrip: Color,
    val routeCasing: Color,
    val routeCentreLine: Color,
    val alternateRoute: Color,
    val alternateCasing: Color,
    /** Tint of glass controls and sheets floating over the map. */
    val glassTint: Color,
    /** Hairline that catches light along the top edge of glass. */
    val glassEdge: Color,
    val scrim: Color,
    val attributionBackground: Color,
    val attributionText: Color,
    /** Focus ring: koltar-900 on light surfaces (paint-yellow is too faint there), yellow on dark. */
    val focus: Color,
)

val LightKoltarColors = KoltarColors(
    isDark = false,
    background = KoltarTokens.Koltar050,
    surface = KoltarTokens.White,
    field = KoltarTokens.Koltar050,
    disc = KoltarTokens.Koltar050,
    onSurface = KoltarTokens.Koltar900,
    onSurfaceSecondary = KoltarTokens.Koltar500,
    divider = KoltarTokens.Koltar100,
    primaryAction = KoltarTokens.PaintYellow,
    onPrimaryAction = KoltarTokens.PaintYellowInk,
    outline = KoltarTokens.Koltar100,
    link = KoltarTokens.LagoonInk,
    danger = KoltarTokens.FlamboyantInk,
    routeStrip = KoltarTokens.Koltar900,
    routeCasing = KoltarTokens.Koltar900,
    routeCentreLine = KoltarTokens.PaintYellow,
    alternateRoute = KoltarTokens.Koltar300,
    alternateCasing = KoltarTokens.White,
    glassTint = KoltarTokens.White,
    glassEdge = KoltarTokens.White,
    scrim = KoltarTokens.Koltar900.copy(alpha = 0.5f),
    attributionBackground = KoltarTokens.White.copy(alpha = 0.85f),
    attributionText = KoltarTokens.Koltar500,
    focus = KoltarTokens.Koltar900,
)

val DarkKoltarColors = KoltarColors(
    isDark = true,
    background = Color(0xFF14171A),
    surface = KoltarTokens.Koltar700,
    field = KoltarTokens.Koltar900,
    disc = KoltarTokens.DiscDark,
    onSurface = KoltarTokens.White,
    onSurfaceSecondary = KoltarTokens.SecondaryTextDark,
    divider = KoltarTokens.Koltar500,
    primaryAction = KoltarTokens.PaintYellow,
    onPrimaryAction = KoltarTokens.PaintYellowInk,
    outline = KoltarTokens.Koltar500,
    link = KoltarTokens.Lagoon300,
    danger = KoltarTokens.FlamboyantInk,
    routeStrip = KoltarTokens.RouteStripDark,
    routeCasing = KoltarTokens.RouteCasingDark,
    routeCentreLine = KoltarTokens.PaintYellow,
    alternateRoute = KoltarTokens.Koltar300,
    alternateCasing = Color(0xFF14171A),
    glassTint = KoltarTokens.Koltar700,
    glassEdge = KoltarTokens.Koltar300,
    scrim = Color(0xFF000000).copy(alpha = 0.5f),
    attributionBackground = Color(0xFF14171A).copy(alpha = 0.85f),
    attributionText = KoltarTokens.SecondaryTextDark,
    focus = KoltarTokens.PaintYellow,
)

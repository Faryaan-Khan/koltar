package mu.koltar.map

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import mu.koltar.Fix
import mu.koltar.model.ClosureZone
import mu.koltar.model.LatLng
import mu.koltar.model.RouteChoice
import mu.koltar.route.RoutePreviewState
import mu.koltar.shared.i18n.AppLanguage
import mu.koltar.ui.icons.KoltarIcon
import mu.koltar.ui.icons.KoltarIcons
import mu.koltar.ui.theme.DesignColors
import mu.koltar.ui.theme.DesignMotion
import mu.koltar.ui.theme.Koltar
import mu.koltar.ui.theme.KoltarColors
import mu.koltar.ui.theme.LocalReduceMotion
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.camera.CameraState
import org.maplibre.compose.expressions.ast.Expression
import org.maplibre.compose.expressions.dsl.asBoolean
import org.maplibre.compose.expressions.dsl.asNumber
import org.maplibre.compose.expressions.dsl.const
import org.maplibre.compose.expressions.dsl.feature
import org.maplibre.compose.expressions.dsl.image
import org.maplibre.compose.expressions.dsl.not
import org.maplibre.compose.expressions.value.BooleanValue
import org.maplibre.compose.expressions.value.IconPitchAlignment
import org.maplibre.compose.expressions.value.IconRotationAlignment
import org.maplibre.compose.expressions.value.LineCap
import org.maplibre.compose.expressions.value.LineJoin
import org.maplibre.compose.expressions.value.SymbolAnchor
import org.maplibre.compose.layers.Anchor
import org.maplibre.compose.layers.CircleLayer
import org.maplibre.compose.layers.FillLayer
import org.maplibre.compose.layers.LineLayer
import org.maplibre.compose.layers.SymbolLayer
import org.maplibre.compose.map.MapOptions
import org.maplibre.compose.map.MaplibreMap
import org.maplibre.compose.map.OrnamentOptions
import org.maplibre.compose.map.RenderOptions
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.GeoJsonOptions
import org.maplibre.compose.sources.Source
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.compose.style.BaseStyle
import org.maplibre.compose.util.ClickResult
import org.maplibre.compose.util.FeaturesClickHandler
import org.maplibre.compose.util.MaplibreComposable
import org.maplibre.spatialk.geojson.Position

/** Port Louis, where the camera starts before the first location fix. */
val PortLouis = Position(longitude = 57.5012, latitude = -20.1609)

fun initialCamera() = CameraPosition(target = PortLouis, zoom = 13.0)

/** Layer ids of the route strip and its alternates, for the busy-map check under glass. */
val RouteLayerIds = setOf("koltar-route-strip", "koltar-route-centre", "koltar-alt", "koltar-nav-strip")

/**
 * Map options for every Koltar map: MapLibre's own ornaments off (the screens draw the
 * attribution), and the map in a TextureView when glass blurs it, because Haze can only blur
 * what Compose draws and a SurfaceView is drawn outside Compose.
 */
fun koltarMapOptions(textureView: Boolean): MapOptions = MapOptions(
    renderOptions = RenderOptions(
        renderMode = if (textureView) RenderOptions.RenderMode.TextureView else RenderOptions.RenderMode.SurfaceView,
    ),
    ornamentOptions = OrnamentOptions.AllDisabled,
)

/**
 * The map for the home, search and route preview screens: Koltar's style over the PMTiles
 * archive, reported closures, the location puck, and the preview's routes as tarmac strips.
 * The chosen route draws itself along the road when a new set arrives.
 */
@Composable
fun KoltarMap(
    cameraState: CameraState,
    fix: Fix?,
    closures: List<ClosureZone>,
    preview: RoutePreviewState,
    languageTag: String,
    textureView: Boolean,
    onSelectRoute: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Koltar.colors
    val styleJson = rememberMapStyleJson(colors.isDark, languageTag)
    val baseStyle = remember(styleJson) { BaseStyle.Json(styleJson) }
    val routeAnchor = rememberRouteAnchor(styleJson)
    MaplibreMap(
        modifier = modifier,
        baseStyle = baseStyle,
        cameraState = cameraState,
        options = koltarMapOptions(textureView),
    ) {
        // Closures and routes go over the roads and under the style's labels.
        Anchor.At(routeAnchor) {
            ClosureAreas(closures)
            if (preview is RoutePreviewState.Ready) {
                PreviewRoutes(preview, colors, onSelectRoute)
            }
        }
        if (preview is RoutePreviewState.Ready) Destination(preview.destination.position)
        if (fix != null) LocationPuck(fix)
    }
}

/** Where the route layers go in this style, as [MapStyle.routePlacement] reads it. */
@Composable
fun rememberRouteAnchor(styleJson: String): Anchor = remember(styleJson) {
    when (val placement = MapStyle.routePlacement(styleJson)) {
        is RoutePlacement.Below -> Anchor.Below(placement.layerId)
        is RoutePlacement.Above -> Anchor.Above(placement.layerId)
        RoutePlacement.Top -> Anchor.Top
    }
}

/**
 * Reported closures and floods in the danger colour: a low-opacity fill with a solid outline,
 * under the routes. Nothing is drawn when the list is empty, including when it could not load.
 */
@Composable
@MaplibreComposable
fun ClosureAreas(closures: List<ClosureZone>) {
    if (closures.isEmpty()) return
    val source = rememberGeoJsonSource(GeoJsonData.JsonString(RouteGeoJson.closures(closures)))
    FillLayer(
        id = "koltar-closures-fill",
        source = source,
        color = const(DesignColors.Flamboyant),
        opacity = const(0.18f),
    )
    LineLayer(
        id = "koltar-closures-outline",
        source = source,
        color = const(DesignColors.Flamboyant),
        width = const(2.dp),
        join = const(LineJoin.Round),
    )
}

/**
 * The night style in dark mode and the day style otherwise, filled in for this phone and
 * labelled in the app language, as JSON for `BaseStyle.Json`. A new language loads the style
 * again; the camera stays put.
 */
@Composable
fun rememberMapStyleJson(dark: Boolean, languageTag: String): String {
    val context = LocalContext.current
    val language = AppLanguage.fromLocaleTag(languageTag)
    // The packs change once the tiles manifest has been read and again when a pack arrives.
    val packs by MapPackRegistry.source.collectAsState()
    return remember(dark, language, packs) { MapStyles.load(context, dark, language.tag, packs) }
}

@Composable
@MaplibreComposable
private fun PreviewRoutes(state: RoutePreviewState.Ready, colors: KoltarColors, onSelectRoute: (Int) -> Unit) {
    val reduceMotion = LocalReduceMotion.current
    // A new set of routes draws the chosen one along the road; picking another route swaps at once.
    val reveal = remember(state.routes) { Animatable(if (reduceMotion) 1f else 0f) }
    val alternates = remember(state.routes) { Animatable(if (reduceMotion) 1f else 0f) }
    LaunchedEffect(state.routes) {
        if (reduceMotion) return@LaunchedEffect
        reveal.animateTo(1f, tween(DesignMotion.RouteRevealMs, easing = DesignMotion.EaseOut))
    }
    LaunchedEffect(state.routes) {
        if (reduceMotion) return@LaunchedEffect
        delay(DesignMotion.RouteRevealMs + 120L)
        alternates.animateTo(1f, tween(150))
    }
    val step = RouteReveal.stepped(reveal.value)
    val drawn: List<RouteChoice> = remember(state.routes, state.selected, step) {
        state.routes.map { route ->
            if (route.index == state.selected && step < 1f) route.copy(geometry = RouteReveal.slice(route.geometry, step)) else route
        }
    }
    val routes = rememberGeoJsonSource(GeoJsonData.JsonString(RouteGeoJson.routes(drawn, state.selected)))
    val selected = feature[RouteGeoJson.PROP_SELECTED].asBoolean()
    val pick: FeaturesClickHandler = { features ->
        val index = features.firstNotNullOfOrNull { it.properties?.get(RouteGeoJson.PROP_INDEX)?.jsonPrimitive?.intOrNull }
        if (index != null) {
            onSelectRoute(index)
            ClickResult.Consume
        } else {
            ClickResult.Pass
        }
    }

    // Alternatives: koltar-300, 7 wide, with an edge; tap one to choose it.
    LineLayer(
        id = "koltar-alt-edge",
        source = routes,
        filter = !selected,
        color = const(colors.alternateEdge),
        opacity = const(alternates.value),
        width = const(10.dp),
        cap = const(LineCap.Round),
        join = const(LineJoin.Round),
        onClick = pick,
    )
    LineLayer(
        id = "koltar-alt",
        source = routes,
        filter = !selected,
        color = const(colors.alternateRoute),
        opacity = const(alternates.value),
        width = const(7.dp),
        cap = const(LineCap.Round),
        join = const(LineJoin.Round),
        onClick = pick,
    )
    TarmacStrip(source = routes, idPrefix = "koltar-route", filterSelected = true, colors = colors, stripWidth = 8.dp, dash = 7f)
}

/** The destination pin, over the labels: a koltar-900 disc with a white ring and a paint-yellow centre. */
@Composable
@MaplibreComposable
private fun Destination(position: LatLng) {
    val destination = rememberGeoJsonSource(GeoJsonData.JsonString(RouteGeoJson.point(position)))
    CircleLayer(
        id = "koltar-destination",
        source = destination,
        color = const(DesignColors.Koltar900),
        radius = const(9.dp),
        strokeColor = const(Color.White),
        strokeWidth = const(2.dp),
    )
    CircleLayer(
        id = "koltar-destination-centre",
        source = destination,
        color = const(DesignColors.PaintYellow),
        radius = const(3.5.dp),
    )
}

/** Width of the dark theme's koltar-200 casing on each side of the route strip. */
val DarkRouteCasingWidth = 2.dp

/**
 * The route as a strip of tarmac with a dashed paint-yellow centre line, 2.5 wide. [dash] is
 * each dash and gap in dp: 7 on 7 in the preview, 9 on 9 while driving. In the dark theme the
 * koltar-600 strip has a 2 dp koltar-200 (#C9D0D7) casing under it, so it parts from dark roads.
 */
@Composable
@MaplibreComposable
fun TarmacStrip(
    source: Source,
    idPrefix: String,
    filterSelected: Boolean,
    colors: KoltarColors,
    stripWidth: Dp,
    dash: Float,
) {
    val centreWidth = 2.5f
    val filter: Expression<BooleanValue> =
        if (filterSelected) feature[RouteGeoJson.PROP_SELECTED].asBoolean() else const(true)
    if (colors.isDark) {
        LineLayer(
            id = "$idPrefix-casing",
            source = source,
            filter = filter,
            color = const(colors.routeCasing),
            width = const(stripWidth + DarkRouteCasingWidth * 2),
            cap = const(LineCap.Round),
            join = const(LineJoin.Round),
        )
    }
    LineLayer(
        id = "$idPrefix-strip",
        source = source,
        filter = filter,
        color = const(colors.routeStrip),
        width = const(stripWidth),
        cap = const(LineCap.Round),
        join = const(LineJoin.Round),
    )
    LineLayer(
        id = "$idPrefix-centre",
        source = source,
        filter = filter,
        color = const(colors.routeCentre),
        width = const(centreWidth.dp),
        // Dash lengths are in multiples of the line width.
        dasharray = const(listOf(dash / centreWidth, dash / centreWidth)),
        cap = const(LineCap.Butt),
        join = const(LineJoin.Round),
    )
}

@Composable
@MaplibreComposable
private fun LocationPuck(fix: Fix) {
    val source = rememberGeoJsonSource(
        GeoJsonData.JsonString(RouteGeoJson.puck(fix.position, fix.bearing ?: 0f)),
        options = GeoJsonOptions(synchronousUpdate = true),
    )
    SymbolLayer(
        id = "koltar-puck",
        source = source,
        iconImage = image(
            value = KoltarIcons.painter(KoltarIcon.LocationPuck),
            size = DpSize(44.dp, 44.dp),
            drawAsSdf = false,
        ),
        iconAnchor = const(SymbolAnchor.Center),
        iconRotate = feature[RouteGeoJson.PROP_BEARING].asNumber(const(0f)),
        iconRotationAlignment = const(IconRotationAlignment.Map),
        iconPitchAlignment = const(IconPitchAlignment.Map),
        iconAllowOverlap = const(true),
        iconIgnorePlacement = const(true),
    )
}

/** Padding that keeps a fitted route clear of the floating controls and the sheet. */
fun routePadding(sheetHeightDp: Float, topDp: Float = 120f) =
    PaddingValues(start = 48.dp, top = topDp.dp, end = 80.dp, bottom = (sheetHeightDp + 24f).dp)

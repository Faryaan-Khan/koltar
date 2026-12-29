package mu.koltar.map

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import mu.koltar.Fix
import mu.koltar.R
import mu.koltar.model.ClosureZone
import mu.koltar.route.RoutePreviewState
import mu.koltar.shared.i18n.AppLanguage
import mu.koltar.ui.theme.Koltar
import mu.koltar.ui.theme.KoltarColors
import mu.koltar.ui.theme.KoltarTokens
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
import org.maplibre.compose.layers.CircleLayer
import org.maplibre.compose.layers.FillLayer
import org.maplibre.compose.layers.LineLayer
import org.maplibre.compose.layers.SymbolLayer
import org.maplibre.compose.map.MapOptions
import org.maplibre.compose.map.MaplibreMap
import org.maplibre.compose.map.OrnamentOptions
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

/**
 * The map for the home, search and route preview screens: Koltar's style over the PMTiles
 * archive, reported closures, the location puck, and the routes of the preview drawn as tarmac
 * strips over the closures.
 * Attribution is drawn by the screen in Compose, so MapLibre's own ornaments are turned off.
 */
@Composable
fun KoltarMap(
    cameraState: CameraState,
    fix: Fix?,
    closures: List<ClosureZone>,
    preview: RoutePreviewState,
    languageTag: String,
    onSelectRoute: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Koltar.colors
    MaplibreMap(
        modifier = modifier,
        baseStyle = rememberMapStyle(colors.isDark, languageTag),
        cameraState = cameraState,
        options = MapOptions(ornamentOptions = OrnamentOptions.AllDisabled),
    ) {
        ClosureAreas(closures)
        if (preview is RoutePreviewState.Ready) {
            PreviewRoutes(preview, colors, onSelectRoute)
        }
        if (fix != null) LocationPuck(fix)
    }
}

/**
 * Reported closures and floods in the brief's danger colour: a low-opacity fill with a solid
 * outline. Declared before the routes so they are drawn underneath them. Nothing is drawn when
 * the list is empty, which includes a closure list that could not be loaded.
 */
@Composable
@MaplibreComposable
fun ClosureAreas(closures: List<ClosureZone>) {
    if (closures.isEmpty()) return
    val source = rememberGeoJsonSource(GeoJsonData.JsonString(RouteGeoJson.closures(closures)))
    FillLayer(
        id = "koltar-closures-fill",
        source = source,
        color = const(KoltarTokens.Flamboyant),
        opacity = const(0.18f),
    )
    LineLayer(
        id = "koltar-closures-outline",
        source = source,
        color = const(KoltarTokens.Flamboyant),
        width = const(2.dp),
        join = const(LineJoin.Round),
    )
}

/**
 * Routing's night style in dark mode and day style otherwise, filled in for this phone and
 * labelled in the app language. A new language loads the style again; the camera stays put.
 */
@Composable
fun rememberMapStyle(dark: Boolean, languageTag: String): BaseStyle {
    val context = LocalContext.current
    val language = AppLanguage.fromLocaleTag(languageTag)
    return remember(dark, language) { BaseStyle.Json(MapStyles.load(context, dark, language.tag)) }
}

@Composable
@MaplibreComposable
private fun PreviewRoutes(state: RoutePreviewState.Ready, colors: KoltarColors, onSelectRoute: (Int) -> Unit) {
    val routes = rememberGeoJsonSource(GeoJsonData.JsonString(RouteGeoJson.routes(state.routes, state.selected)))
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

    // Alternates: koltar-300 with a 2 dp edge; tap one to choose it.
    LineLayer(
        id = "koltar-alt-edge",
        source = routes,
        filter = !selected,
        color = const(colors.alternateCasing),
        width = const(12.dp),
        cap = const(LineCap.Round),
        join = const(LineJoin.Round),
        onClick = pick,
    )
    LineLayer(
        id = "koltar-alt",
        source = routes,
        filter = !selected,
        color = const(colors.alternateRoute),
        width = const(8.dp),
        cap = const(LineCap.Round),
        join = const(LineJoin.Round),
        onClick = pick,
    )
    TarmacStrip(source = routes, idPrefix = "koltar-route", filterSelected = true, colors = colors, stripWidth = 8.dp, dash = 7f)

    val destination = rememberGeoJsonSource(GeoJsonData.JsonString(RouteGeoJson.point(state.destination.position)))
    CircleLayer(
        id = "koltar-destination",
        source = destination,
        color = const(colors.routeStrip),
        radius = const(9.dp),
        strokeColor = const(Color.White),
        strokeWidth = const(2.dp),
    )
    CircleLayer(
        id = "koltar-destination-centre",
        source = destination,
        color = const(colors.routeCentreLine),
        radius = const(3.5.dp),
    )
}

/**
 * The selected route as a strip of tarmac with a dashed yellow centre line. [dash] is the length
 * of each dash and gap in dp (7 in the overview, 9 while driving).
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
            width = const(stripWidth + 4.dp),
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
        color = const(colors.routeCentreLine),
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
            value = painterResource(R.drawable.ic_location_puck),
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
fun routePadding(sheetHeightDp: Float, topDp: Float = 96f) =
    PaddingValues(start = 48.dp, top = topDp.dp, end = 80.dp, bottom = (sheetHeightDp + 24f).dp)

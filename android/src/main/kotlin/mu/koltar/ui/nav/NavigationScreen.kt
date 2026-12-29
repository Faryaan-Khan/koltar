package mu.koltar.ui.nav

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.stadiamaps.ferrostar.composeui.theme.InstructionRowTheme
import com.stadiamaps.ferrostar.composeui.theme.NavigationUITheme
import com.stadiamaps.ferrostar.composeui.theme.RoadNameViewTheme
import com.stadiamaps.ferrostar.composeui.theme.TripProgressViewStyle
import com.stadiamaps.ferrostar.composeui.theme.TripProgressViewTheme
import com.stadiamaps.ferrostar.core.DefaultNavigationViewModel
import com.stadiamaps.ferrostar.core.FerrostarCore
import com.stadiamaps.ferrostar.core.annotation.valhalla.valhallaExtendedOSRMAnnotationPublisher
import com.stadiamaps.ferrostar.maplibreui.NavigationMapPuckStyle
import com.stadiamaps.ferrostar.maplibreui.routeline.RouteOverlayBuilder
import com.stadiamaps.ferrostar.maplibreui.views.DynamicallyOrientingNavigationView
import mu.koltar.BuildConfig
import mu.koltar.map.ClosureAreas
import mu.koltar.map.MapPalette
import mu.koltar.map.MapStyle
import mu.koltar.map.RouteGeoJson
import mu.koltar.map.TarmacStrip
import mu.koltar.model.ClosureZone
import mu.koltar.model.LatLng
import mu.koltar.model.RouteChoice
import mu.koltar.ui.theme.Koltar
import mu.koltar.ui.theme.KoltarColors
import mu.koltar.ui.theme.KoltarTokens
import mu.koltar.ui.theme.KoltarType
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.compose.style.BaseStyle

/**
 * Turn-by-turn guidance with Ferrostar's navigation views, in Koltar's colours and route strip,
 * with reported closures drawn under the route.
 */
@Composable
fun NavigationScreen(core: FerrostarCore, closures: List<ClosureZone>, languageTag: String, onEnd: () -> Unit) {
    val colors = Koltar.colors
    val type = Koltar.type
    val navigationViewModel = viewModel {
        DefaultNavigationViewModel(core, valhallaExtendedOSRMAnnotationPublisher())
    }
    val style = remember(colors.isDark, languageTag) {
        MapStyle.build(
            tilesUrl = BuildConfig.TILES_URL,
            palette = if (colors.isDark) MapPalette.Dark else MapPalette.Light,
            nameField = if (languageTag.startsWith("fr")) "name:fr" else "name:en",
            glyphsUrl = BuildConfig.GLYPHS_URL,
        )
    }
    val theme = remember(colors, type) { KoltarNavigationTheme(colors, type) }
    val routeOverlay = remember(colors, closures) {
        RouteOverlayBuilder(navigationPath = { uiState ->
            ClosureAreas(closures)
            val geometry = uiState.routeGeometry
            if (geometry != null && geometry.size >= 2) {
                val json = RouteGeoJson.routes(
                    listOf(RouteChoice(0, geometry.map { LatLng(it.lat, it.lng) }, 0.0, 0.0, null)),
                    selected = 0,
                )
                val source = rememberGeoJsonSource(GeoJsonData.JsonString(json))
                TarmacStrip(source, "koltar-nav", filterSelected = false, colors = colors, stripWidth = 16.dp, dash = 9f)
            }
        })
    }

    DynamicallyOrientingNavigationView(
        modifier = Modifier.fillMaxSize(),
        baseStyle = BaseStyle.Json(style),
        viewModel = navigationViewModel,
        locationPuckStyle = NavigationMapPuckStyle(
            dotFillColorCurrentLocation = KoltarTokens.Koltar900,
            dotFillColorOldLocation = KoltarTokens.Koltar500,
            dotStrokeColor = Color.White,
            accuracyStrokeColor = Color.Transparent,
            accuracyFillColor = Color.Transparent,
            bearingColor = KoltarTokens.PaintYellow,
        ),
        theme = theme,
        routeOverlayBuilder = routeOverlay,
        onTapExit = onEnd,
    )
}

/** Ferrostar's instruction panel, road name and trip bar in the brief's colours and type. */
private class KoltarNavigationTheme(private val colors: KoltarColors, private val type: KoltarType) : NavigationUITheme {
    override val instructionRowTheme: InstructionRowTheme
        @Composable get() = object : InstructionRowTheme {
            override val distanceTextStyle: TextStyle
                @Composable get() = type.manoeuvreDistance.copy(color = Color.White)
            override val instructionTextStyle: TextStyle
                @Composable get() = type.streetName.copy(color = Color.White)
            override val iconTintColor: Color
                @Composable get() = Color.White
            override val backgroundColor: Color
                @Composable get() = KoltarTokens.Koltar900
        }

    override val roadNameViewTheme: RoadNameViewTheme
        @Composable get() = object : RoadNameViewTheme {
            override val textStyle: TextStyle
                @Composable get() = type.bodyStrong.copy(color = Color.White)
            override val backgroundColor: Color
                @Composable get() = KoltarTokens.Koltar900
            override val borderColor: Color
                @Composable get() = KoltarTokens.Koltar700
        }

    override val tripProgressViewTheme: TripProgressViewTheme
        @Composable get() = object : TripProgressViewTheme {
            override val style: TripProgressViewStyle
                @Composable get() = TripProgressViewStyle.INFORMATIONAL
            override val measurementTextStyle: TextStyle
                @Composable get() = type.bodyStrong.copy(color = colors.onSurface)
            override val secondaryTextStyle: TextStyle
                @Composable get() = type.label.copy(color = colors.onSurfaceSecondary)
            override val exitIconColor: Color
                @Composable get() = Color.White
            override val exitButtonBackgroundColor: Color
                @Composable get() = KoltarTokens.FlamboyantInk
            override val backgroundColor: Color
                @Composable get() = colors.surface
        }

    /** Controls used while driving are 64 dp. */
    override val buttonSize: DpSize
        @Composable get() = DpSize(64.dp, 64.dp)
}

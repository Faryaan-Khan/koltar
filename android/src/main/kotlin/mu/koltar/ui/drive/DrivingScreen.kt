package mu.koltar.ui.drive

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.stadiamaps.ferrostar.core.DefaultNavigationViewModel
import com.stadiamaps.ferrostar.core.FerrostarCore
import com.stadiamaps.ferrostar.core.NavigationUiState
import com.stadiamaps.ferrostar.core.annotation.valhalla.valhallaExtendedOSRMAnnotationPublisher
import com.stadiamaps.ferrostar.core.boundingBox
import com.stadiamaps.ferrostar.core.measurement.MeasurementSpeedUnit
import com.stadiamaps.ferrostar.maplibreui.NavigationMapPuckStyle
import com.stadiamaps.ferrostar.maplibreui.NavigationMapView
import com.stadiamaps.ferrostar.maplibreui.routeline.RouteOverlayBuilder
import com.stadiamaps.ferrostar.maplibreui.runtime.navigationCameraOptions
import com.stadiamaps.ferrostar.maplibreui.runtime.rememberNavigationMapState
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import java.time.Instant
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import mu.koltar.R
import mu.koltar.data.AppPreferences
import mu.koltar.data.MapViewChoice
import mu.koltar.data.VoiceMode
import mu.koltar.map.ClosureAreas
import mu.koltar.map.RouteGeoJson
import mu.koltar.map.TarmacStrip
import mu.koltar.map.koltarMapOptions
import mu.koltar.map.rememberMapStyleJson
import mu.koltar.map.rememberRouteAnchor
import mu.koltar.model.ClosureZone
import mu.koltar.model.LatLng
import mu.koltar.model.RouteChoice
import mu.koltar.report.ReportBar
import mu.koltar.report.ReportChoice
import mu.koltar.report.RoadForm
import mu.koltar.report.RoadNames
import mu.koltar.report.SheetReport
import mu.koltar.ui.Page
import mu.koltar.ui.arrivalClock
import mu.koltar.ui.components.Attribution
import mu.koltar.ui.components.ButtonKind
import mu.koltar.ui.components.CapsuleButton
import mu.koltar.ui.components.CrossfadeGlyph
import mu.koltar.ui.components.MapButton
import mu.koltar.ui.components.ReportButton
import mu.koltar.ui.components.Scrim
import mu.koltar.ui.components.SheetHandle
import mu.koltar.ui.components.SolidPanel
import mu.koltar.ui.components.confirmHaptic
import mu.koltar.ui.components.morph
import mu.koltar.ui.components.pressScale
import mu.koltar.ui.components.sheetDrag
import mu.koltar.ui.components.sheetMask
import mu.koltar.ui.distanceText
import mu.koltar.ui.durationText
import mu.koltar.ui.icons.KoltarGlyph
import mu.koltar.ui.icons.KoltarIcon
import mu.koltar.ui.menu.concentricBottomRadius
import mu.koltar.ui.report.NeedsFixNotice
import mu.koltar.ui.report.ReportSentBar
import mu.koltar.ui.report.ReportSheet
import mu.koltar.ui.theme.DesignColors
import mu.koltar.ui.theme.DesignMotion
import mu.koltar.ui.theme.DesignShape
import mu.koltar.ui.theme.GlassLevel
import mu.koltar.ui.theme.GlassSurface
import mu.koltar.ui.theme.Koltar
import mu.koltar.ui.theme.LocalDrivingMotion
import mu.koltar.ui.theme.LocalReduceMotion
import mu.koltar.ui.theme.motionSpring
import org.maplibre.compose.layers.Anchor
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.compose.style.BaseStyle
import uniffi.ferrostar.LaneInfo
import uniffi.ferrostar.TripState

/** What has grown out of a driving control: nothing, Drive details, the Sound sheet or the report sheet. */
private enum class DriveLayer { NONE, DETAILS, SOUND, REPORT }

/**
 * Turn-by-turn guidance (glass-driving-spec.md): Ferrostar's navigation map with Koltar's tarmac
 * strip, a floating solid instruction panel with the Then row, Voice and Report on the right
 * edge, the speed cluster bottom left and the trip capsule. While the car moves only the next
 * instruction holds focus: Layers and Locate fold away, the trip capsule shows the arrival time,
 * and End lives in Drive details. Once stopped for 5 s everything returns and End is one tap.
 */
@Composable
fun DrivingScreen(
    core: FerrostarCore,
    closures: List<ClosureZone>,
    languageTag: String,
    hazeState: HazeState,
    textureView: Boolean,
    preferences: AppPreferences,
    destinationName: String?,
    reportBar: ReportBar?,
    onReport: (SheetReport, String?) -> Boolean,
    onUndoReport: () -> Unit,
    onRefineReport: (ReportChoice) -> Unit,
    onRetryReport: () -> Unit,
    onVoiceMode: (VoiceMode) -> Unit,
    onOpenPage: (Page) -> Unit,
    onEnd: () -> Unit,
) {
    val colors = Koltar.colors
    val view = LocalView.current
    val navigationViewModel = viewModel { DefaultNavigationViewModel(core, valhallaExtendedOSRMAnnotationPublisher()) }
    val ui by navigationViewModel.navigationUiState.collectAsState()
    val cameraOptions = navigationCameraOptions().let { if (preferences.mapView == MapViewChoice.FLAT) it.copy(navigationTilt = 0.0) else it }
    val mapState = rememberNavigationMapState(navigationCameraOptions = cameraOptions)
    val styleJson = rememberMapStyleJson(colors.isDark, languageTag)
    val style = remember(styleJson) { BaseStyle.Json(styleJson) }
    val routeAnchor = rememberRouteAnchor(styleJson)

    val speedKmh = ui.location?.speed?.value?.let { it * 3.6 }
    val limitKmh = ui.currentAnnotation?.speedLimit?.value(MeasurementSpeedUnit.KilometersPerHour)?.roundToInt()
    val tracker = remember { DriveMotionTracker() }
    var motion by remember { mutableStateOf(DriveMotion(moving = false, stoppedLong = false)) }
    val latestSpeed by rememberUpdatedState(speedKmh)
    LaunchedEffect(tracker) {
        while (true) {
            motion = tracker.update(latestSpeed, SystemClock.uptimeMillis())
            delay(500)
        }
    }

    var layer by rememberSaveable { mutableStateOf(DriveLayer.NONE) }
    var overview by rememberSaveable { mutableStateOf(false) }
    var reportPulse by remember { mutableIntStateOf(0) }
    var needsFix by remember { mutableIntStateOf(0) }
    BackHandler(enabled = layer != DriveLayer.NONE) { layer = DriveLayer.NONE }
    BackHandler(enabled = layer == DriveLayer.NONE && overview) { overview = false }

    LaunchedEffect(ui.tripState) { if (ui.tripState is TripState.Complete) onEnd() }
    LaunchedEffect(layer, motion.moving) {
        if (layer == DriveLayer.DETAILS && motion.moving) {
            delay(DriveRules.DETAILS_AUTO_CLOSE_MS)
            layer = DriveLayer.NONE
        }
    }
    LaunchedEffect(overview) {
        val geometry = ui.routeGeometry
        if (overview && geometry != null) {
            geometry.boundingBox()?.let { mapState.showRouteOverview(it, PaddingValues(start = 48.dp, top = 180.dp, end = 96.dp, bottom = 160.dp)) }
            delay(DriveRules.OVERVIEW_RETURN_MS)
            overview = false
        } else if (!overview) {
            mapState.recenter(isNavigating = true)
        }
    }

    val routeOverlay = remember(colors, closures, routeAnchor) {
        RouteOverlayBuilder(navigationPath = { state ->
            // Over the roads and under the style's labels, as in the route preview.
            Anchor.At(routeAnchor) {
                ClosureAreas(closures)
                val geometry = state.routeGeometry
                if (geometry != null && geometry.size >= 2) {
                    val json = RouteGeoJson.routes(listOf(RouteChoice(0, geometry.map { LatLng(it.lat, it.lng) }, 0.0, 0.0, null)), selected = 0)
                    val source = rememberGeoJsonSource(GeoJsonData.JsonString(json))
                    TarmacStrip(source, "koltar-nav", filterSelected = false, colors = colors, stripWidth = 16.dp, dash = 9f)
                }
            }
        })
    }

    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().hazeSource(hazeState)) {
            NavigationMapView(
                baseStyle = style,
                navigationMapState = mapState,
                uiState = ui,
                mapOptions = koltarMapOptions(textureView),
                routeOverlayBuilder = routeOverlay,
                navigationCameraOptions = cameraOptions,
                locationPuckStyle = NavigationMapPuckStyle(
                    dotFillColorCurrentLocation = DesignColors.Koltar900,
                    dotFillColorOldLocation = DesignColors.Koltar500,
                    dotStrokeColor = Color.White,
                    accuracyStrokeColor = Color.Transparent,
                    accuracyFillColor = Color.Transparent,
                    bearingColor = DesignColors.PaintYellow,
                ),
            )
        }

        CompositionLocalProvider(LocalDrivingMotion provides motion.moving) {
            InstructionPanel(
                ui = ui,
                compact = overview,
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(DesignShape.EdgeInset),
            )

            SharedTransitionLayout(Modifier.fillMaxSize()) {
                val reduceMotion = LocalReduceMotion.current
                AnimatedContent(
                    targetState = layer,
                    transitionSpec = {
                        val ms = if (reduceMotion) DesignMotion.ReduceMotionFadeMs else DesignMotion.FocusShiftMs
                        fadeIn(tween(ms)) togetherWith fadeOut(tween(ms))
                    },
                    modifier = Modifier.fillMaxSize(),
                    label = "driveLayer",
                ) { current ->
                    val visibility: AnimatedVisibilityScope = this
                    Box(Modifier.fillMaxSize()) {
                        BottomChrome(
                            visibility = visibility,
                            layer = current,
                            ui = ui,
                            motion = motion,
                            speedKmh = speedKmh?.roundToInt(),
                            limitKmh = limitKmh,
                            voice = preferences.voice,
                            overview = overview,
                            reportShowing = reportBar != null,
                            reportPulse = reportPulse,
                            onVoice = { layer = DriveLayer.SOUND },
                            onReport = { layer = DriveLayer.REPORT },
                            onTrip = { layer = DriveLayer.DETAILS },
                            onRecentre = { overview = false },
                            onLayers = { onOpenPage(Page.MAP_DISPLAY) },
                            onEnd = onEnd,
                        )
                        when (current) {
                            DriveLayer.NONE -> Unit
                            DriveLayer.DETAILS -> DriveDetailsSheet(
                                visibility = visibility,
                                ui = ui,
                                destinationName = destinationName,
                                voice = preferences.voice,
                                onOverview = {
                                    layer = DriveLayer.NONE
                                    overview = true
                                },
                                onSound = { layer = DriveLayer.SOUND },
                                onEnd = onEnd,
                                onClose = { layer = DriveLayer.NONE },
                            )
                            DriveLayer.SOUND -> SoundSheet(
                                visibility = visibility,
                                voice = preferences.voice,
                                onChoose = { mode ->
                                    onVoiceMode(mode)
                                    layer = DriveLayer.NONE
                                },
                                onClose = { layer = DriveLayer.NONE },
                            )
                            DriveLayer.REPORT -> ReportSheet(
                                visibility = visibility,
                                onClose = { layer = DriveLayer.NONE },
                                onReport = { kind ->
                                    layer = DriveLayer.NONE
                                    if (onReport(kind, ui.currentStepRoadName)) {
                                        reportPulse++
                                        view.confirmHaptic()
                                    } else {
                                        needsFix++
                                    }
                                },
                            )
                        }
                    }
                }
            }

            NeedsFixNotice(needsFix, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 8.dp))
            ReportSentBar(
                bar = reportBar,
                onUndo = onUndoReport,
                onRefine = onRefineReport,
                onRetry = onRetryReport,
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 8.dp),
            )
        }
    }
}

/**
 * The floating solid instruction panel: koltar-900 in both themes, 8 from the sides under the
 * status bar, 28 corners. The manoeuvre glyph swaps with the blurred crossfade; the Then row
 * slides down from under the panel when the next manoeuvre is within 500 m. In route overview
 * the panel is compact, with a 28 distance.
 */
@Composable
private fun InstructionPanel(ui: NavigationUiState, compact: Boolean, modifier: Modifier = Modifier) {
    val colors = Koltar.colors
    val type = Koltar.type
    val instruction = ui.visualInstruction ?: return
    val distance = ui.progress?.distanceToNextManeuver
    val primary = instruction.primaryContent
    val exitDegrees = primary.roundaboutExitDegrees?.toInt()
    val glyph = DriveRules.glyph(primary.maneuverType, primary.maneuverModifier, exitDegrees)
    val ring = DriveRules.roundaboutDrawing(primary.maneuverType, exitDegrees, ui.remainingSteps?.firstOrNull()?.drivingSide)
    val then = ui.remainingSteps?.getOrNull(1)?.visualInstructions?.firstOrNull()?.primaryContent?.text
    val lanes = DriveRules.lanesToShow(instruction.subContent?.laneInfo, primary.laneInfo)
    val glyphSize = if (compact) 32.dp else 48.dp
    Column(modifier.fillMaxWidth().animateContentSize(motionSpring(DesignMotion.Driving))) {
        SolidPanel(colors.panel, Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = if (compact) 10.dp else 14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // A roundabout is drawn from its real exit angle; other manoeuvres use their icons.
                    Crossfade(targetState = ring, label = "roundabout") { drawing ->
                        if (drawing != null) {
                            RoundaboutGlyph(drawing, tint = colors.onPanel, size = glyphSize)
                        } else {
                            CrossfadeGlyph(glyph, contentDescription = null, tint = colors.onPanel, size = glyphSize)
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                        if (distance != null) {
                            Text(
                                distanceText(distance),
                                style = if (compact) type.etaFigure else type.manoeuvreDistance,
                                color = colors.onPanel,
                            )
                        }
                        Text(primary.text, style = if (compact) type.headline else type.instruction, color = colors.onPanel)
                    }
                }
                if (!compact && lanes.isNotEmpty()) {
                    LaneRow(lanes, Modifier.padding(top = 10.dp))
                }
            }
        }
        AnimatedVisibility(
            visible = !compact && DriveRules.thenRowVisible(distance, then != null),
            enter = expandVertically(motionSpring(DesignMotion.Driving)) + fadeIn(tween(DesignMotion.FocusShiftMs)),
            exit = shrinkVertically(motionSpring(DesignMotion.Driving)) + fadeOut(tween(DesignMotion.FocusShiftMs)),
        ) {
            SolidPanel(colors.thenRow, Modifier.padding(top = 6.dp, start = 12.dp, end = 12.dp), corner = 20.dp) {
                Text(
                    stringResource(R.string.then_instruction, DriveRules.thenText(then.orEmpty())),
                    style = type.headline,
                    color = colors.onPanel,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }
    }
}

/** Lane tiles: the lanes to use on koltar-600 with a paint-yellow ring, the others dimmed. */
@Composable
private fun LaneRow(lanes: List<LaneInfo>, modifier: Modifier = Modifier) {
    val colors = Koltar.colors
    val onlyLeft = lanes.firstOrNull()?.active == true && lanes.drop(1).none { it.active }
    val label = if (onlyLeft) stringResource(R.string.ui_cd_lanes) else null
    Row(
        modifier.then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        lanes.forEach { lane ->
            val direction = lane.activeDirection ?: lane.directions.firstOrNull().orEmpty()
            val tile = RoundedCornerShape(12.dp)
            Box(
                Modifier
                    .size(width = 40.dp, height = 44.dp)
                    .clip(tile)
                    .background(if (lane.active) colors.laneInUse else Color.Transparent)
                    .then(if (lane.active) Modifier.border(2.dp, DesignColors.PaintYellow, tile) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                KoltarGlyph(
                    DriveRules.laneGlyph(direction),
                    contentDescription = null,
                    tint = if (lane.active) colors.onPanel else DesignColors.Koltar300,
                    size = 24.dp,
                )
            }
        }
    }
}

/**
 * Speed cluster, trip capsule and the right-edge column, in a row along the bottom. The
 * controls for while the car moves are 64 dp; the trip capsule steps aside for the report bar.
 */
@Composable
private fun SharedTransitionScope.BottomChrome(
    visibility: AnimatedVisibilityScope,
    layer: DriveLayer,
    ui: NavigationUiState,
    motion: DriveMotion,
    speedKmh: Int?,
    limitKmh: Int?,
    voice: VoiceMode,
    overview: Boolean,
    reportShowing: Boolean,
    reportPulse: Int,
    onVoice: () -> Unit,
    onReport: () -> Unit,
    onTrip: () -> Unit,
    onRecentre: () -> Unit,
    onLayers: () -> Unit,
    onEnd: () -> Unit,
) {
    Box(Modifier.fillMaxSize().navigationBarsPadding().padding(bottom = DesignShape.EdgeInset)) {
        Column(
            Modifier.align(Alignment.BottomEnd).padding(end = DesignShape.EdgeInset),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AnimatedVisibility(visible = motion.stoppedLong && !overview, enter = fadeIn(tween(DesignMotion.FocusShiftMs)), exit = fadeOut(tween(DesignMotion.FocusShiftMs))) {
                MapButton(KoltarIcon.Layers, stringResource(R.string.ui_cd_map_layers), onClick = onLayers)
            }
            if (layer != DriveLayer.SOUND) {
                VoiceButton(voice, onVoice, Modifier.then(morph("sound", visibility, CircleShape)), raised = motion.moving)
            } else {
                Spacer(Modifier.size(DesignShape.TargetDriving))
            }
            if (layer != DriveLayer.REPORT) {
                ReportButton(
                    contentDescription = stringResource(R.string.report_button),
                    onClick = onReport,
                    pulse = reportPulse,
                    modifier = morph("report", visibility, CircleShape),
                )
            } else {
                Spacer(Modifier.size(DesignShape.ReportButton))
            }
        }
        Row(
            Modifier.align(Alignment.BottomStart).padding(start = DesignShape.EdgeInset, end = 96.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Attribution(stringResource(R.string.map_attribution))
                SpeedCluster(speedKmh = speedKmh, limitKmh = limitKmh)
            }
            if (!reportShowing && layer != DriveLayer.DETAILS) {
                if (overview) {
                    OverviewBar(ui, onRecentre)
                } else {
                    TripCapsule(
                        ui = ui,
                        full = motion.stoppedLong,
                        onOpen = onTrip,
                        onEnd = onEnd,
                        modifier = morph("trip", visibility, RoundedCornerShape(percent = 50)),
                    )
                }
            }
        }
    }
}

@Composable
private fun VoiceButton(voice: VoiceMode, onClick: () -> Unit, modifier: Modifier = Modifier, raised: Boolean) {
    val label = stringResource(voiceLabel(voice))
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    GlassSurface(
        level = GlassLevel.Regular,
        shape = CircleShape,
        raised = raised,
        pressed = pressed,
        modifier = modifier
            .size(DesignShape.TargetDriving)
            .pressScale(interaction)
            .clickable(interaction, ripple(), role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
    ) {
        CrossfadeGlyph(
            if (voice == VoiceMode.ON) KoltarIcon.VolumeOn else KoltarIcon.VolumeOff,
            contentDescription = null,
            tint = Koltar.colors.ink,
            modifier = Modifier.align(Alignment.Center),
            size = 28.dp,
        )
    }
}

private fun voiceLabel(mode: VoiceMode) = when (mode) {
    VoiceMode.ON -> R.string.ui_snd_on
    VoiceMode.ALERTS_ONLY -> R.string.ui_snd_alerts
    VoiceMode.MUTE -> R.string.ui_snd_mute
}

/**
 * The speed limit sign (white, flamboyant ring) and the current speed disc: regular glass,
 * or solid koltar-900 with a flamboyant ring and a flamboyant-300 figure when over the limit.
 */
@Composable
private fun SpeedCluster(speedKmh: Int?, limitKmh: Int?) {
    val colors = Koltar.colors
    val type = Koltar.type
    val speeding = DriveRules.speeding(speedKmh, limitKmh)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (limitKmh != null) {
            val label = stringResource(R.string.ui_cd_speed_limit, limitKmh.toString())
            Box(
                Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .border(5.dp, DesignColors.Flamboyant, CircleShape)
                    .semantics { contentDescription = label },
                contentAlignment = Alignment.Center,
            ) {
                Text(limitKmh.toString(), style = type.speedFigure, color = DesignColors.Koltar900)
            }
        }
        if (speedKmh != null) {
            val label = if (speeding) {
                stringResource(R.string.ui_cd_current_speed, speedKmh.toString()) + ", " + stringResource(R.string.cd_speeding)
            } else {
                stringResource(R.string.ui_cd_current_speed, speedKmh.toString())
            }
            val content: @Composable () -> Unit = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(speedKmh.toString(), style = type.speedFigure, color = if (speeding) DesignColors.Flamboyant300 else colors.ink)
                    Text(stringResource(R.string.speed_unit), style = type.caption, color = if (speeding) DesignColors.Koltar200 else colors.ink)
                }
            }
            val disc = Modifier.size(DesignShape.TargetDriving).semantics(mergeDescendants = true) { contentDescription = label }
            AnimatedContent(targetState = speeding, transitionSpec = {
                fadeIn(tween(DesignMotion.FocusShiftMs)) togetherWith fadeOut(tween(DesignMotion.FocusShiftMs))
            }, label = "speeding") { over ->
                if (over) {
                    Box(
                        disc.clip(CircleShape).background(DesignColors.Koltar900).border(4.dp, DesignColors.Flamboyant, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) { content() }
                } else {
                    GlassSurface(level = GlassLevel.Regular, shape = CircleShape, raised = LocalDrivingMotion.current, modifier = disc) {
                        Box(Modifier.matchParentSize(), contentAlignment = Alignment.Center) { content() }
                    }
                }
            }
        }
    }
}

/**
 * The trip capsule: thick glass with the arrival time only while the car moves; tapping it
 * opens Drive details. Stopped for 5 s it widens into the full trip bar with the time left and
 * End as a 64 flamboyant-ink capsule, so ending takes one tap. End never asks to confirm.
 */
@Composable
private fun TripCapsule(ui: NavigationUiState, full: Boolean, onOpen: () -> Unit, onEnd: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Koltar.colors
    val type = Koltar.type
    val progress = ui.progress ?: return
    val now = remember(progress.durationRemaining.roundToInt() / 30) { Instant.now() }
    val arrival = arrivalClock(progress.durationRemaining, now)
    val label = stringResource(R.string.cd_drive_details, arrival)
    GlassSurface(
        level = GlassLevel.Thick,
        shape = RoundedCornerShape(percent = 50),
        modifier = modifier.heightIn(min = DesignShape.TargetDriving).animateContentSize(motionSpring(DesignMotion.Driving)),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier
                    .heightIn(min = DesignShape.TargetDriving)
                    .clickable(role = Role.Button, onClick = onOpen)
                    .semantics(mergeDescendants = true) { contentDescription = label }
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column {
                    Text(arrival, style = type.etaFigure, color = colors.ink)
                    Text(stringResource(R.string.arrival_label), style = type.label, color = colors.ink)
                }
                if (full) {
                    Text(
                        stringResource(R.string.time_left, durationText(progress.durationRemaining), distanceText(progress.distanceRemaining)),
                        style = type.secondary,
                        color = colors.ink,
                        modifier = Modifier.widthIn(max = 120.dp),
                    )
                }
            }
            if (full) {
                CapsuleButton(
                    text = stringResource(R.string.end),
                    onClick = onEnd,
                    kind = ButtonKind.Destructive,
                    minHeight = DesignShape.TargetDriving,
                    textStyle = type.drivingButton,
                    modifier = Modifier.padding(4.dp),
                )
            }
        }
    }
}

/** Route overview's bottom bar: arrival, time left and Re-centre. */
@Composable
private fun OverviewBar(ui: NavigationUiState, onRecentre: () -> Unit) {
    val colors = Koltar.colors
    val type = Koltar.type
    val progress = ui.progress ?: return
    val now = remember(progress.durationRemaining.roundToInt() / 30) { Instant.now() }
    GlassSurface(level = GlassLevel.Thick, shape = RoundedCornerShape(DesignShape.RadiusSnackbar)) {
        Row(Modifier.padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.padding(end = 12.dp)) {
                Text(arrivalClock(progress.durationRemaining, now), style = type.etaFigure, color = colors.ink)
                Text(
                    stringResource(R.string.time_left, durationText(progress.durationRemaining), distanceText(progress.distanceRemaining)),
                    style = type.secondary,
                    color = colors.ink,
                )
            }
            CapsuleButton(stringResource(R.string.ov_recentre), onClick = onRecentre, kind = ButtonKind.Strong, minHeight = DesignShape.TargetDriving)
        }
    }
}

/**
 * Drive details, grown out of the trip capsule: thick glass with the arrival, the time and
 * distance left, the destination, Route overview and Sound, and End. While the car moves it
 * closes by itself after 6 s.
 */
@Composable
private fun SharedTransitionScope.DriveDetailsSheet(
    visibility: AnimatedVisibilityScope,
    ui: NavigationUiState,
    destinationName: String?,
    voice: VoiceMode,
    onOverview: () -> Unit,
    onSound: () -> Unit,
    onEnd: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = Koltar.colors
    val type = Koltar.type
    val progress = ui.progress
    val now = remember { Instant.now() }
    val bottom = concentricBottomRadius()
    val shape = RoundedCornerShape(DesignShape.RadiusSheetTop, DesignShape.RadiusSheetTop, bottom, bottom)
    Box(Modifier.fillMaxSize()) {
        Scrim(Color.Transparent, onDismiss = onClose)
        GlassSurface(
            level = GlassLevel.Thick,
            shape = shape,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(DesignShape.EdgeInset)
                .then(morph("trip", visibility, shape))
                .fillMaxWidth()
                .sheetDrag(onDismiss = onClose),
        ) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                SheetHandle(Modifier.align(Alignment.CenterHorizontally))
                Column(with(visibility) { Modifier.sheetMask() }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (progress != null) {
                        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(arrivalClock(progress.durationRemaining, now), style = type.etaFigure, color = colors.ink, modifier = Modifier.semantics { heading() })
                            Text(stringResource(R.string.arrival_label), style = type.secondary, color = colors.ink, modifier = Modifier.padding(bottom = 4.dp))
                        }
                        Text(
                            stringResource(R.string.time_left, durationText(progress.durationRemaining), distanceText(progress.distanceRemaining)),
                            style = type.body,
                            color = colors.ink,
                        )
                    }
                    if (!destinationName.isNullOrBlank()) Text(destinationName, style = type.headline, color = colors.ink)
                    viaLine(ui.currentStepRoadName)?.let { Text(it, style = type.secondary, color = colors.ink2) }
                    Spacer(Modifier.height(8.dp))
                    DetailsRow(KoltarIcon.Overview, stringResource(R.string.dd_overview), value = null, onClick = onOverview)
                    DetailsRow(KoltarIcon.VolumeOn, stringResource(R.string.dd_sound), value = stringResource(voiceLabel(voice)), onClick = onSound)
                    Spacer(Modifier.height(8.dp))
                    CapsuleButton(
                        text = stringResource(R.string.end),
                        onClick = onEnd,
                        kind = ButtonKind.Destructive,
                        minHeight = DesignShape.TargetDriving,
                        textStyle = type.drivingButton,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun viaLine(road: String?): String? = when (RoadNames.form(road)) {
    RoadForm.NUMBERED -> stringResource(R.string.dd_via, road!!)
    RoadForm.NAMED -> stringResource(R.string.dd_via_named, road!!)
    RoadForm.NONE -> null
}

@Composable
private fun DetailsRow(icon: KoltarIcon, title: String, value: String?, onClick: () -> Unit) {
    val colors = Koltar.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = DesignShape.TargetDriving)
            .clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KoltarGlyph(icon, contentDescription = null, tint = colors.ink)
        Spacer(Modifier.width(16.dp))
        Text(title, style = Koltar.type.body, color = colors.ink, modifier = Modifier.weight(1f))
        if (value != null) Text(value, style = Koltar.type.secondary, color = colors.ink2)
    }
}

/** The Sound sheet, grown out of the Voice button: Voice on, Alerts only and Mute, with a check on the chosen one. */
@Composable
private fun SharedTransitionScope.SoundSheet(
    visibility: AnimatedVisibilityScope,
    voice: VoiceMode,
    onChoose: (VoiceMode) -> Unit,
    onClose: () -> Unit,
) {
    val colors = Koltar.colors
    val type = Koltar.type
    val bottom = concentricBottomRadius()
    val shape = RoundedCornerShape(DesignShape.RadiusSheetTop, DesignShape.RadiusSheetTop, bottom, bottom)
    val rows = listOf(
        Triple(VoiceMode.ON, R.string.ui_snd_on, R.string.snd_on_sub),
        Triple(VoiceMode.ALERTS_ONLY, R.string.ui_snd_alerts, R.string.ui_snd_alerts_sub),
        Triple(VoiceMode.MUTE, R.string.ui_snd_mute, R.string.snd_mute_sub),
    )
    Box(Modifier.fillMaxSize()) {
        Scrim(Color.Transparent, onDismiss = onClose)
        GlassSurface(
            level = GlassLevel.Thick,
            shape = shape,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(DesignShape.EdgeInset)
                .then(morph("sound", visibility, shape))
                .fillMaxWidth()
                .sheetDrag(onDismiss = onClose),
        ) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                SheetHandle(Modifier.align(Alignment.CenterHorizontally))
                Text(stringResource(R.string.snd_title), style = type.sheetTitle, color = colors.ink, modifier = Modifier.semantics { heading() })
                Column(with(visibility) { Modifier.sheetMask() }.padding(top = 8.dp).selectableGroup()) {
                    rows.forEach { (mode, title, sub) ->
                        val chosen = mode == voice
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = DesignShape.TargetDriving)
                                .clip(RoundedCornerShape(16.dp))
                                .selectable(selected = chosen, role = Role.RadioButton) { onChoose(mode) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(title), style = type.headline, color = colors.ink)
                                Text(stringResource(sub), style = type.secondary, color = colors.ink2)
                            }
                            Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                                CrossfadeGlyph(if (chosen) KoltarIcon.Check else KoltarIcon.Plus, contentDescription = null, tint = if (chosen) colors.ink else Color.Transparent)
                            }
                        }
                    }
                    Text(stringResource(R.string.snd_lang), style = type.secondary, color = colors.ink2, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
    }
}

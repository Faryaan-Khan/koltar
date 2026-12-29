package mu.koltar.ui.report

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import mu.koltar.R
import mu.koltar.report.ReportBar
import mu.koltar.report.ReportController
import mu.koltar.report.RoadForm
import mu.koltar.report.RoadNames
import mu.koltar.report.SheetReport
import mu.koltar.ui.components.ButtonKind
import mu.koltar.ui.components.CapsuleButton
import mu.koltar.ui.components.ReportBadge
import mu.koltar.ui.components.Scrim
import mu.koltar.ui.components.TintedCircleButton
import mu.koltar.ui.components.confirmHaptic
import mu.koltar.ui.components.morph
import mu.koltar.ui.components.pressScale
import mu.koltar.ui.components.sheetDrag
import mu.koltar.ui.components.sheetMask
import mu.koltar.ui.icons.KoltarBadge
import mu.koltar.ui.icons.KoltarIcon
import mu.koltar.ui.menu.concentricBottomRadius
import mu.koltar.ui.theme.DesignColors
import mu.koltar.ui.theme.DesignMotion
import mu.koltar.ui.theme.DesignShape
import mu.koltar.ui.theme.GlassLevel
import mu.koltar.ui.theme.GlassSurface
import mu.koltar.ui.theme.Koltar
import mu.koltar.ui.theme.motionSpring

val SheetReport.badge: KoltarBadge
    get() = when (this) {
        SheetReport.JAM -> KoltarBadge.Jam
        SheetReport.POLICE -> KoltarBadge.Police
        SheetReport.ACCIDENT -> KoltarBadge.Accident
        SheetReport.HAZARD -> KoltarBadge.Hazard
        SheetReport.FLOOD -> KoltarBadge.Flood
        SheetReport.CLOSED -> KoltarBadge.Closed
        SheetReport.SIGNAL -> KoltarBadge.Signal
    }

private val SheetReport.label: Int
    get() = when (this) {
        SheetReport.JAM -> R.string.report_jam
        SheetReport.POLICE -> R.string.report_police
        SheetReport.ACCIDENT -> R.string.report_accident
        SheetReport.HAZARD -> R.string.report_type_hazard
        SheetReport.FLOOD -> R.string.report_flood
        SheetReport.CLOSED -> R.string.ui_report_closed
        SheetReport.SIGNAL -> R.string.ui_report_signal
    }

private val SheetReport.question: Int?
    get() = when (this) {
        SheetReport.JAM -> R.string.ui_q_jam
        SheetReport.POLICE -> R.string.ui_q_police
        SheetReport.ACCIDENT -> R.string.ui_q_accident
        SheetReport.HAZARD -> R.string.ui_q_hazard
        SheetReport.FLOOD -> R.string.ui_q_flood
        SheetReport.CLOSED -> R.string.ui_cl_q
        SheetReport.SIGNAL -> null
    }

private fun subtypeLabel(kind: SheetReport, subtype: String): Int = when (kind to subtype) {
    SheetReport.JAM to "moderate" -> R.string.ui_sub_jam_moderate
    SheetReport.JAM to "heavy" -> R.string.ui_sub_jam_heavy
    SheetReport.JAM to "standstill" -> R.string.ui_sub_jam_standstill
    SheetReport.POLICE to "my_side" -> R.string.ui_sub_police_mine
    SheetReport.POLICE to "other_side" -> R.string.ui_sub_police_other
    SheetReport.ACCIDENT to "minor" -> R.string.ui_sub_acc_minor
    SheetReport.ACCIDENT to "major" -> R.string.ui_sub_acc_major
    SheetReport.ACCIDENT to "other_side" -> R.string.ui_sub_acc_other
    SheetReport.HAZARD to "object" -> R.string.ui_sub_haz_object
    SheetReport.HAZARD to "pothole" -> R.string.report_hazard_pothole
    SheetReport.HAZARD to "stopped_vehicle" -> R.string.ui_sub_haz_vehicle
    SheetReport.HAZARD to "animal" -> R.string.ui_sub_haz_animal
    SheetReport.FLOOD to "passable" -> R.string.ui_sub_flood_water
    SheetReport.FLOOD to "impassable" -> R.string.ui_sub_flood_impassable
    else -> R.string.ui_cl_both
}

/** "Traffic jam reported on M1." in the right form for the road, or "here" with no road name. */
@Composable
private fun sentLine(kind: SheetReport, road: String?): String {
    if (kind == SheetReport.SIGNAL) return stringResource(R.string.ui_sent_signal)
    val form = RoadNames.form(road)
    val id = when (kind) {
        SheetReport.JAM -> listOf(R.string.ui_sent_jam, R.string.ui_sent_jam_named, R.string.ui_sent_jam_here)
        SheetReport.POLICE -> listOf(R.string.ui_sent_police, R.string.ui_sent_police_named, R.string.ui_sent_police_here)
        SheetReport.ACCIDENT -> listOf(R.string.ui_sent_accident, R.string.ui_sent_accident_named, R.string.ui_sent_accident_here)
        SheetReport.HAZARD -> listOf(R.string.ui_sent_hazard, R.string.ui_sent_hazard_named, R.string.ui_sent_hazard_here)
        SheetReport.FLOOD -> listOf(R.string.ui_sent_flood, R.string.ui_sent_flood_named, R.string.ui_sent_flood_here)
        SheetReport.CLOSED -> listOf(R.string.ui_cl_sent, R.string.ui_cl_sent_named, R.string.ui_cl_sent_here)
        SheetReport.SIGNAL -> error("handled above")
    }
    return when (form) {
        RoadForm.NUMBERED -> stringResource(id[0], road!!)
        RoadForm.NAMED -> stringResource(id[1], road!!)
        RoadForm.NONE -> stringResource(id[2])
    }
}

/**
 * The report sheet, grown out of the Report button: dim layer, thick glass, "What do you see?",
 * the safety line, and the seven badges in a grid of three. A badge sends the report at once;
 * the subtype is chosen afterwards on the Undo bar. Long French names hyphenate and wrap.
 */
@Composable
fun SharedTransitionScope.ReportSheet(
    visibility: AnimatedVisibilityScope,
    onClose: () -> Unit,
    onReport: (SheetReport) -> Unit,
) {
    val colors = Koltar.colors
    val type = Koltar.type
    val bottom = concentricBottomRadius()
    val shape = RoundedCornerShape(DesignShape.RadiusSheetTop, DesignShape.RadiusSheetTop, bottom, bottom)
    Box(Modifier.fillMaxSize()) {
        Scrim(DesignColors.Koltar900.copy(alpha = 0.24f), onDismiss = onClose)
        GlassSurface(
            level = GlassLevel.Thick,
            shape = shape,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(DesignShape.EdgeInset)
                .then(morph("report", visibility, shape))
                .fillMaxWidth()
                .sheetDrag(onDismiss = onClose),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.ui_report_title), style = type.sheetTitle, color = colors.ink, modifier = Modifier.semantics { heading() })
                        Text(stringResource(R.string.ui_report_safety), style = type.secondary, color = colors.ink)
                    }
                    TintedCircleButton(KoltarIcon.Close, stringResource(R.string.common_close), onClick = onClose)
                }
                Column(with(visibility) { Modifier.sheetMask() }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SheetReport.entries.chunked(3).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { kind -> BadgeTile(kind, onClick = { onReport(kind) }, modifier = Modifier.weight(1f)) }
                            repeat(3 - row.size) { Box(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

/** A 108 tall tile: the badge and its name, the whole tile one target. */
@Composable
private fun BadgeTile(kind: SheetReport, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Koltar.colors
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier
            .heightIn(min = 108.dp)
            .pressScale(interaction)
            .clip(RoundedCornerShape(DesignShape.RadiusBadgeTilePressed))
            .clickable(interaction, ripple(), role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ReportBadge(kind.badge, size = 48.dp)
        Text(stringResource(kind.label), style = Koltar.type.headline, color = colors.ink, textAlign = TextAlign.Center)
    }
}

/**
 * The Undo bar after a report: thick glass, the badge and the sent line, Undo, the question and
 * the subtype capsules, and a dashed timer that shortens from right to left over 5 s. A failure
 * turns it into a retry line.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReportSentBar(
    bar: ReportBar?,
    onUndo: () -> Unit,
    onRefine: (String) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = bar != null,
        enter = fadeIn(tween(DesignMotion.FocusShiftMs)) + slideInVertically(motionSpring(DesignMotion.Standard)) { it / 2 },
        exit = fadeOut(tween(DesignMotion.FocusShiftMs)) + slideOutVertically(motionSpring(DesignMotion.Driving)) { it / 2 },
        modifier = modifier,
    ) {
        val current = bar ?: return@AnimatedVisibility
        val colors = Koltar.colors
        val type = Koltar.type
        val view = LocalView.current
        GlassSurface(
            level = GlassLevel.Thick,
            shape = RoundedCornerShape(DesignShape.RadiusSnackbar),
            modifier = Modifier.padding(horizontal = DesignShape.EdgeInset).fillMaxWidth(),
        ) {
            Column(
                Modifier.padding(16.dp).semantics(mergeDescendants = false) { liveRegion = LiveRegionMode.Polite },
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ReportBadge(current.kind.badge, size = 32.dp)
                    when (current) {
                        is ReportBar.Sent -> {
                            Text(sentLine(current.kind, current.road), style = type.headline, color = colors.ink, modifier = Modifier.weight(1f))
                            CapsuleButton(stringResource(R.string.common_undo), onClick = onUndo, kind = ButtonKind.Strong, minHeight = DesignShape.TargetMin)
                        }
                        is ReportBar.Failed -> {
                            Text(stringResource(R.string.ui_report_not_sent), style = type.headline, color = colors.ink, modifier = Modifier.weight(1f))
                            CapsuleButton(stringResource(R.string.common_retry), onClick = onRetry, kind = ButtonKind.Strong, minHeight = DesignShape.TargetMin)
                        }
                    }
                }
                if (current is ReportBar.Sent) {
                    current.kind.question?.let { question ->
                        Text(stringResource(question), style = type.body, color = colors.ink)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            current.kind.subtypes.forEach { subtype ->
                                var pulse by remember(subtype) { mutableIntStateOf(0) }
                                val chosen = current.subtype == subtype
                                CapsuleButton(
                                    text = stringResource(subtypeLabel(current.kind, subtype)),
                                    onClick = {
                                        onRefine(subtype)
                                        pulse++
                                        view.confirmHaptic()
                                    },
                                    kind = if (chosen) ButtonKind.Strong else ButtonKind.Tinted,
                                    minHeight = DesignShape.TargetMin,
                                    pulse = pulse,
                                )
                            }
                        }
                        if (current.kind == SheetReport.CLOSED) {
                            Text(stringResource(R.string.ui_cl_note), style = type.secondary, color = colors.ink2)
                        }
                    }
                    UndoTimer(startedAtMs = current.startedAtMs)
                }
            }
        }
    }
}

/** The dashed timer under the Undo bar, shortening from right to left over the undo time. */
@Composable
private fun UndoTimer(startedAtMs: Long) {
    val colors = Koltar.colors
    val left = remember(startedAtMs) { Animatable(1f) }
    LaunchedEffect(startedAtMs) {
        left.animateTo(0f, tween(ReportController.UNDO_MS.toInt(), easing = LinearEasing))
    }
    val ink = if (colors.isDark) DesignColors.PaintYellow else DesignColors.Koltar900
    Canvas(Modifier.fillMaxWidth().height(4.dp)) {
        val y = size.height / 2
        val dash = 6.dp.toPx()
        drawLine(
            color = ink,
            start = Offset(0f, y),
            end = Offset(size.width * left.value, y),
            strokeWidth = size.height,
            cap = StrokeCap.Butt,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash)),
        )
    }
}

/** One line, for 4 s, when a report could not go because the phone has no position yet. */
@Composable
fun NeedsFixNotice(trigger: Int, modifier: Modifier = Modifier) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(trigger) {
        if (trigger == 0) return@LaunchedEffect
        visible = true
        delay(NOTICE_MS)
        visible = false
    }
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(DesignMotion.FocusShiftMs)) + slideInVertically(motionSpring(DesignMotion.Standard)) { it / 2 },
        exit = fadeOut(tween(DesignMotion.FocusShiftMs)),
        modifier = modifier,
    ) {
        GlassSurface(
            level = GlassLevel.Thick,
            shape = RoundedCornerShape(DesignShape.RadiusSnackbar),
            modifier = Modifier.padding(horizontal = DesignShape.EdgeInset).fillMaxWidth(),
        ) {
            Text(
                stringResource(R.string.ui_nogps_report_needs_fix),
                style = Koltar.type.body,
                color = Koltar.colors.ink,
                modifier = Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

private const val NOTICE_MS = 4_000L

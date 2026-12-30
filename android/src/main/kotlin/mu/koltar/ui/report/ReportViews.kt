package mu.koltar.ui.report

import android.text.format.DateFormat
import androidx.annotation.StringRes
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.util.Date
import kotlinx.coroutines.delay
import mu.koltar.R
import mu.koltar.report.ReportBar
import mu.koltar.report.ReportChoice
import mu.koltar.report.ReportError
import mu.koltar.report.RoadForm
import mu.koltar.report.RoadNames
import mu.koltar.report.SheetReport
import mu.koltar.shared.reports.ReportSide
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
        SheetReport.SIGNAL -> R.string.report_signal
    }

private val SheetReport.question: Int?
    get() = when (this) {
        SheetReport.JAM -> R.string.q_jam
        SheetReport.POLICE -> R.string.q_police
        SheetReport.ACCIDENT -> R.string.q_accident
        SheetReport.HAZARD -> R.string.q_hazard
        SheetReport.FLOOD -> R.string.q_flood
        SheetReport.CLOSED -> R.string.ui_cl_q
        SheetReport.SIGNAL -> null
    }

/**
 * The capsule text for a sheet key from the shared report sheet (`sub_jam_heavy` is
 * `R.string.sub_jam_heavy`), or null for a key this version has no text for.
 */
@StringRes
private fun choiceLabel(key: String): Int? = when (key) {
    "sub_jam_moderate" -> R.string.sub_jam_moderate
    "sub_jam_heavy" -> R.string.sub_jam_heavy
    "sub_jam_standstill" -> R.string.sub_jam_standstill
    "sub_police_mine" -> R.string.sub_police_mine
    "sub_police_other" -> R.string.sub_police_other
    "sub_acc_minor" -> R.string.sub_acc_minor
    "sub_acc_major" -> R.string.sub_acc_major
    "sub_acc_other" -> R.string.sub_acc_other
    "sub_flood_water" -> R.string.sub_flood_water
    "sub_flood_impassable" -> R.string.sub_flood_impassable
    "sub_haz_object" -> R.string.sub_haz_object
    "sub_haz_pothole" -> R.string.sub_haz_pothole
    "sub_haz_vehicle" -> R.string.sub_haz_vehicle
    "sub_haz_animal" -> R.string.sub_haz_animal
    "sub_haz_fog" -> R.string.sub_haz_fog
    "sub_haz_slippery" -> R.string.sub_haz_slippery
    "sub_haz_lane" -> R.string.sub_haz_lane
    "cl_both" -> R.string.cl_both
    ReportChoice.TOWARDS_KEY -> R.string.cl_towards
    else -> null
}

@Composable
private fun choiceText(choice: ReportChoice): String? {
    val label = choiceLabel(choice.key) ?: return null
    return if (choice.key == ReportChoice.TOWARDS_KEY) {
        choice.place?.let { stringResource(label, it) }
    } else {
        stringResource(label)
    }
}

/**
 * The text for a report or refine refusal: `error.<code>` for the codes a report can get, with
 * the time for a same-type wait, and the general line for any other code.
 */
@StringRes
private fun reportErrorText(code: String): Int = when (code) {
    "edit_window_closed" -> R.string.error_edit_window_closed
    "not_report_owner" -> R.string.error_not_report_owner
    "report_not_active" -> R.string.error_report_not_active
    "invalid_side" -> R.string.error_invalid_side
    "invalid_subtype" -> R.string.error_invalid_subtype
    "rate_limited" -> R.string.error_rate_limited
    "report_cooldown" -> R.string.error_report_cooldown
    "out_of_area" -> R.string.error_out_of_area
    "stale_fix" -> R.string.error_stale_fix
    "poor_accuracy" -> R.string.error_poor_accuracy
    "too_far_from_fix" -> R.string.error_too_far_from_fix
    "invalid_fix" -> R.string.error_invalid_fix
    "invalid_type" -> R.string.error_invalid_type
    "report_too_old" -> R.string.error_report_too_old
    "network" -> R.string.error_network
    "timeout" -> R.string.error_timeout
    "server" -> R.string.error_server
    "unauthenticated" -> R.string.error_unauthenticated
    "app_check_failed" -> R.string.error_app_check_failed
    else -> R.string.error_unknown
}

@Composable
private fun errorLine(error: ReportError): String {
    val id = reportErrorText(error.code)
    if (id != R.string.error_report_cooldown) return stringResource(id)
    val at = error.retryAtMs ?: return stringResource(R.string.ui_report_not_sent)
    val clock = DateFormat.getTimeFormat(LocalContext.current).format(Date(at))
    return stringResource(id, clock)
}

/** "Traffic jam reported on M1." in the right form for the road, or "here" with no road name. */
@Composable
private fun sentLine(kind: SheetReport, road: String?, side: ReportSide?): String {
    if (kind == SheetReport.SIGNAL) return stringResource(R.string.sent_signal)
    if (kind == SheetReport.CLOSED && side == ReportSide.BOTH) return stringResource(R.string.cl_both_sent)
    val form = RoadNames.form(road)
    val id = when (kind) {
        SheetReport.JAM -> listOf(R.string.sent_jam, R.string.sent_jam_named, R.string.sent_jam_here)
        SheetReport.POLICE -> listOf(R.string.sent_police, R.string.sent_police_named, R.string.sent_police_here)
        SheetReport.ACCIDENT -> listOf(R.string.sent_accident, R.string.sent_accident_named, R.string.sent_accident_here)
        SheetReport.HAZARD -> listOf(R.string.sent_hazard, R.string.sent_hazard_named, R.string.sent_hazard_here)
        SheetReport.FLOOD -> listOf(R.string.sent_flood, R.string.sent_flood_named, R.string.sent_flood_here)
        SheetReport.CLOSED -> listOf(R.string.cl_sent, R.string.cl_sent_named, R.string.cl_sent_here)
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
                        Text(stringResource(R.string.report_title), style = type.sheetTitle, color = colors.ink, modifier = Modifier.semantics { heading() })
                        Text(stringResource(R.string.report_safety), style = type.secondary, color = colors.ink)
                    }
                    TintedCircleButton(KoltarIcon.Close, stringResource(R.string.common_close), onClick = onClose)
                }
                Column(with(visibility) { sheetMask() }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
 * the capsules for its subtypes and sides, wrapping onto more rows when French needs the room,
 * and a dashed timer that shortens from right to left until the edit window ends. The report
 * has already gone with no subtype; a capsule refines it. A failure turns it into a retry line.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReportSentBar(
    bar: ReportBar?,
    onUndo: () -> Unit,
    onRefine: (ReportChoice) -> Unit,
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
                            Text(sentLine(current.kind, current.road, current.side), style = type.headline, color = colors.ink, modifier = Modifier.weight(1f))
                            CapsuleButton(stringResource(R.string.common_undo), onClick = onUndo, kind = ButtonKind.Strong, minHeight = DesignShape.TargetMin)
                        }
                        is ReportBar.Failed -> {
                            val line = current.error?.let { errorLine(it) } ?: stringResource(R.string.ui_report_not_sent)
                            Text(line, style = type.headline, color = colors.ink, modifier = Modifier.weight(1f))
                            CapsuleButton(stringResource(R.string.common_retry), onClick = onRetry, kind = ButtonKind.Strong, minHeight = DesignShape.TargetMin)
                        }
                    }
                }
                if (current is ReportBar.Sent) {
                    if (current.queued) {
                        Text(stringResource(R.string.report_queued), style = type.secondary, color = colors.ink)
                    }
                    val labelled = current.choices.mapNotNull { choice -> choiceText(choice)?.let { choice to it } }
                    val question = current.kind.question
                    if (question != null && labelled.isNotEmpty()) {
                        Text(stringResource(question), style = type.body, color = colors.ink)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            labelled.forEach { (choice, label) ->
                                var pulse by remember(choice) { mutableIntStateOf(0) }
                                CapsuleButton(
                                    text = label,
                                    onClick = {
                                        onRefine(choice)
                                        pulse++
                                        view.confirmHaptic()
                                    },
                                    kind = if (current.isChosen(choice)) ButtonKind.Strong else ButtonKind.Tinted,
                                    minHeight = DesignShape.TargetMin,
                                    pulse = pulse,
                                )
                            }
                        }
                        if (current.kind == SheetReport.CLOSED) {
                            Text(stringResource(R.string.ui_cl_note), style = type.secondary, color = colors.ink2)
                        }
                    }
                    current.error?.let { error ->
                        Text(errorLine(error), style = type.secondary, color = colors.ink)
                    }
                    UndoTimer(startedAtMs = current.startedAtMs, endsAtMs = current.endsAtMs)
                }
            }
        }
    }
}

/**
 * The dashed timer under the Undo bar, shortening from right to left until [endsAtMs], the
 * server's edit deadline. When the deadline moves, it carries on from the share of time left.
 */
@Composable
private fun UndoTimer(startedAtMs: Long, endsAtMs: Long) {
    val colors = Koltar.colors
    val left = remember(startedAtMs) { Animatable(1f) }
    LaunchedEffect(startedAtMs, endsAtMs) {
        val now = System.currentTimeMillis()
        val total = (endsAtMs - startedAtMs).coerceAtLeast(1)
        val remaining = (endsAtMs - now).coerceIn(0, total)
        left.snapTo(remaining.toFloat() / total)
        left.animateTo(0f, tween(remaining.toInt(), easing = LinearEasing))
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
                stringResource(R.string.nogps_report_needs_fix),
                style = Koltar.type.body,
                color = Koltar.colors.ink,
                modifier = Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

private const val NOTICE_MS = 4_000L

package mu.koltar.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import mu.koltar.BuildConfig
import mu.koltar.R
import mu.koltar.data.AppPreferences
import mu.koltar.data.MapViewChoice
import mu.koltar.data.PlaceRole
import mu.koltar.data.ThemeChoice
import mu.koltar.model.PlaceItem
import mu.koltar.ui.Page
import mu.koltar.ui.currentLocale
import mu.koltar.ui.icons.KoltarGlyph
import mu.koltar.ui.icons.KoltarIcon
import mu.koltar.ui.menu.LogoMark
import mu.koltar.ui.theme.DesignMotion
import mu.koltar.ui.theme.Koltar
import mu.koltar.ui.theme.LocalReduceMotion
import mu.koltar.ui.theme.motionSpring
import mu.koltar.ui.theme.motionTween

/**
 * One settings page. Android list pages are flat rows on the page (no cards, no chevrons) under
 * a large top app bar that turns white with a hairline once content scrolls under it. Lists and
 * rows are content, never glass.
 */
@Composable
fun SettingsPage(
    page: Page,
    preferences: AppPreferences,
    savedPlaces: Map<PlaceRole, PlaceItem?>,
    onChange: ((AppPreferences) -> AppPreferences) -> Unit,
    onOpen: (Page) -> Unit,
    onPickPlace: (PlaceRole) -> Unit,
    onBack: () -> Unit,
) {
    val title = when (page) {
        Page.SAVED_PLACES -> R.string.ui_saved_places_title
        Page.SETTINGS -> R.string.settings_title
        Page.MAP_DISPLAY -> R.string.settings_map_display
        Page.LANGUAGE -> R.string.settings_language
        Page.HELP -> R.string.ui_menu_help
        Page.ABOUT -> R.string.ui_settings_about
    }
    val context = LocalContext.current
    PageFrame(title = stringResource(title), onBack = onBack) {
        when (page) {
            Page.SAVED_PLACES -> savedPlaceRows(savedPlaces, onPickPlace)
            Page.SETTINGS -> settingsRows(preferences, onOpen)
            Page.MAP_DISPLAY -> mapDisplayRows(preferences, onChange)
            Page.LANGUAGE -> languageRows()
            Page.HELP -> helpRows(onCall = { number -> dial(context, number) })
            Page.ABOUT -> aboutRows()
        }
    }
}

/** Home and Work, each set or changed by choosing a place in search. */
private fun LazyListScope.savedPlaceRows(places: Map<PlaceRole, PlaceItem?>, onPick: (PlaceRole) -> Unit) {
    PlaceRole.entries.forEach { role ->
        item {
            val place = places[role]
            val icon = if (role == PlaceRole.HOME) KoltarIcon.Home else KoltarIcon.Work
            val title = if (role == PlaceRole.HOME) R.string.search_home else R.string.search_work
            val unset = if (role == PlaceRole.HOME) R.string.search_set_home else R.string.search_set_work
            NavRow(
                icon = icon,
                title = title,
                supporting = { Text(place?.name ?: stringResource(unset), style = Koltar.type.secondary, color = Koltar.colors.ink2) },
                onClick = { onPick(role) },
            )
        }
    }
}

/** A help topic: its title and the text under it. */
private data class HelpTopic(val title: Int, val body: Int)

private val HelpTopics = listOf(
    HelpTopic(R.string.ui_help_getting_started, R.string.ui_help_getting_started_body),
    HelpTopic(R.string.ui_help_routes_traffic, R.string.ui_ob1_body),
    HelpTopic(R.string.ui_help_reports, R.string.ui_ob2_body),
    HelpTopic(R.string.ui_help_no_signal, R.string.offline_body),
)

/** Emergency numbers in Mauritius: SAMU 114, fire and rescue 115. */
private val EmergencyNumbers = listOf(R.string.ui_call_samu to "114", R.string.ui_call_fire to "115")

private fun LazyListScope.helpRows(onCall: (String) -> Unit) {
    item { SectionHeader(R.string.ui_help_using) }
    HelpTopics.forEach { topic ->
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(topic.title),
                    style = Koltar.type.headline,
                    color = Koltar.colors.ink,
                    modifier = Modifier.semantics { heading() },
                )
                Text(stringResource(topic.body), style = Koltar.type.body, color = Koltar.colors.ink2)
            }
        }
    }
    item { SectionHeader(R.string.ui_help_emergency) }
    EmergencyNumbers.forEach { (name, number) ->
        item {
            NavRow(
                icon = KoltarIcon.Phone,
                title = name,
                supporting = { Text(stringResource(R.string.ui_call_number, number), style = Koltar.type.secondary, color = Koltar.colors.ink2) },
                onClick = { onCall(number) },
            )
        }
    }
    item { Footer(stringResource(R.string.ui_help_emergency_footer)) }
}

/** Opens the phone app with [number] filled in; the driver presses call there. */
private fun dial(context: Context, number: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")))
    } catch (e: ActivityNotFoundException) {
        // A phone with no dialler (some tablets): nothing to open.
    }
}

@Composable
private fun PageFrame(title: String, onBack: () -> Unit, content: LazyListScope.() -> Unit) {
    val colors = Koltar.colors
    val list = rememberLazyListState()
    val scrolled by remember { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0 } }
    val bar by animateColorAsState(if (scrolled) colors.row else colors.page, motionTween(DesignMotion.FocusShiftMs), label = "appBar")
    Column(Modifier.fillMaxSize().background(colors.page)) {
        Column(Modifier.fillMaxWidth().background(bar).statusBarsPadding()) {
            Box(
                Modifier
                    .padding(start = 4.dp, top = 4.dp)
                    .size(48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .clickable(role = Role.Button, onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                KoltarGlyph(KoltarIcon.Back, stringResource(R.string.common_back), colors.ink)
            }
            Text(
                title,
                style = Koltar.type.pageTitle,
                color = colors.ink,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp).semantics { heading() },
            )
            Box(Modifier.fillMaxWidth().height(1.dp).background(if (scrolled) colors.divider else colors.page))
        }
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxWidth().weight(1f).navigationBarsPadding(),
            content = content,
        )
    }
}

private fun LazyListScope.settingsRows(preferences: AppPreferences, onOpen: (Page) -> Unit) {
    item {
        NavRow(
            icon = KoltarIcon.Language,
            title = R.string.settings_language,
            supporting = { Text(languageName(currentLocale().language), style = Koltar.type.secondary, color = Koltar.colors.ink2) },
            onClick = { onOpen(Page.LANGUAGE) },
        )
    }
    item { SectionHeader(R.string.group_driving) }
    item {
        NavRow(
            icon = KoltarIcon.MapView,
            title = R.string.settings_map_display,
            supporting = { Text(mapDisplaySummary(preferences), style = Koltar.type.secondary, color = Koltar.colors.ink2) },
            onClick = { onOpen(Page.MAP_DISPLAY) },
        )
    }
    item { SectionHeader(R.string.group_help_info) }
    item { NavRow(icon = KoltarIcon.Info, title = R.string.ui_settings_about, onClick = { onOpen(Page.ABOUT) }) }
    item { Footer(stringResource(R.string.map_attribution)) }
}

@Composable
private fun mapDisplaySummary(p: AppPreferences): String {
    val theme = stringResource(themeLabel(p.theme))
    val view = stringResource(if (p.mapView == MapViewChoice.TILTED) R.string.ui_map_view_3d else R.string.ui_map_view_flat)
    return stringResource(R.string.list_and, theme, view)
}

private fun themeLabel(t: ThemeChoice) = when (t) {
    ThemeChoice.AUTO -> R.string.theme_auto
    ThemeChoice.LIGHT -> R.string.settings_appearance_light
    ThemeChoice.DARK -> R.string.settings_appearance_dark
}

@Composable
private fun languageName(code: String): String =
    stringResource(if (code == "fr") R.string.settings_language_fr else R.string.settings_language_en)

private fun LazyListScope.mapDisplayRows(p: AppPreferences, onChange: ((AppPreferences) -> AppPreferences) -> Unit) {
    item { SectionHeader(R.string.theme) }
    item {
        Segmented(
            options = ThemeChoice.entries.map { themeLabel(it) },
            selected = ThemeChoice.entries.indexOf(p.theme),
            onSelect = { i -> onChange { it.copy(theme = ThemeChoice.entries[i]) } },
        )
    }
    item { Footer(stringResource(R.string.theme_footer)) }
    item { SectionHeader(R.string.ui_map_view) }
    item {
        Segmented(
            options = listOf(R.string.ui_map_view_3d, R.string.ui_map_view_flat),
            selected = if (p.mapView == MapViewChoice.TILTED) 0 else 1,
            onSelect = { i -> onChange { it.copy(mapView = if (i == 0) MapViewChoice.TILTED else MapViewChoice.FLAT) } },
        )
    }
    item { Footer(stringResource(R.string.ui_map_view_footer)) }
    item { SwitchRow(R.string.ui_show_reports_on_map, p.showReports) { on -> onChange { it.copy(showReports = on) } } }
    item { Footer(stringResource(R.string.ui_show_reports_footer)) }
    item { SwitchRow(R.string.solid_controls, p.solidControls) { on -> onChange { it.copy(solidControls = on) } } }
    item { Footer(stringResource(R.string.solid_controls_footer)) }
}

private fun LazyListScope.languageRows() {
    item {
        val current = currentLocale().language
        Column(Modifier.selectableGroup()) {
            for ((tag, label) in listOf("en" to R.string.settings_language_en, "fr" to R.string.settings_language_fr)) {
                val chosen = current == tag
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .selectable(selected = chosen, role = Role.RadioButton) {
                            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
                        }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = chosen,
                        onClick = null,
                        colors = RadioButtonDefaults.colors(selectedColor = Koltar.colors.selection, unselectedColor = Koltar.colors.ink2),
                    )
                    Spacer(Modifier.width(16.dp))
                    Text(stringResource(label), style = Koltar.type.headline, color = Koltar.colors.ink)
                }
            }
        }
    }
    item { Footer(stringResource(R.string.language_footer)) }
}

/** Open-source parts in this app and on Koltar's servers. Product and licence names stay as their authors write them. */
private val AppLicences = listOf(
    "Ferrostar" to "BSD-3-Clause",
    "MapLibre Native" to "BSD-2-Clause",
    "Protomaps basemaps" to "BSD-3-Clause",
    "Haze" to "Apache-2.0",
    "Inter" to "SIL Open Font License 1.1",
)
private val ServerLicences = listOf("Valhalla" to "MIT", "Photon" to "Apache-2.0")

private fun LazyListScope.aboutRows() {
    item {
        Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            LogoMark(88.dp)
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.app_name), style = Koltar.type.sheetTitle, color = Koltar.colors.ink)
            Text(stringResource(R.string.ui_version, BuildConfig.VERSION_NAME), style = Koltar.type.secondary, color = Koltar.colors.ink2)
        }
    }
    item { SectionHeader(R.string.about_map_data) }
    item { ValueRow(stringResource(R.string.map_attribution), stringResource(R.string.osm_licence)) }
    item { SectionHeader(R.string.about_licences) }
    AppLicences.forEach { (name, licence) -> item { ValueRow(name, licence) } }
    item { SectionHeader(R.string.on_our_servers) }
    ServerLicences.forEach { (name, licence) -> item { ValueRow(name, licence) } }
    item { Footer(stringResource(R.string.about_footer)) }
}

@Composable
private fun SectionHeader(text: Int) {
    Text(
        stringResource(text),
        style = Koltar.type.label,
        color = Koltar.colors.ink2,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp).semantics { heading() },
    )
}

@Composable
private fun Footer(text: String) {
    Text(
        text,
        style = Koltar.type.label.copy(fontWeight = Koltar.type.body.fontWeight),
        color = Koltar.colors.ink2,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun NavRow(icon: KoltarIcon, title: Int, onClick: () -> Unit, supporting: (@Composable () -> Unit)? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = if (supporting != null) 72.dp else 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KoltarGlyph(icon, contentDescription = null, tint = Koltar.colors.ink)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(title), style = Koltar.type.headline.copy(fontWeight = Koltar.type.body.fontWeight), color = Koltar.colors.ink)
            supporting?.invoke()
        }
    }
}

@Composable
private fun ValueRow(title: String, value: String) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(title, style = Koltar.type.body, color = Koltar.colors.ink, modifier = Modifier.weight(1f))
        Text(value, style = Koltar.type.secondary, color = Koltar.colors.ink2, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
    }
}

/** A row with a 52 by 32 switch: lagoon-ink track when on, koltar-100 track with a koltar-300 ring when off. */
@Composable
private fun SwitchRow(title: Int, checked: Boolean, onToggle: (Boolean) -> Unit) {
    val colors = Koltar.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onToggle)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(title), style = Koltar.type.body, color = colors.ink, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(16.dp))
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedTrackColor = colors.selection,
                checkedThumbColor = if (colors.isDark) colors.page else colors.row,
                checkedBorderColor = colors.selection,
                uncheckedTrackColor = colors.divider,
                uncheckedBorderColor = colors.outline,
                uncheckedThumbColor = colors.ink2,
            ),
        )
    }
}

/**
 * A 48 dp segmented capsule: koltar-100 track and a koltar-900 selected segment (koltar-700 and
 * white in dark) that slides on spring snappy. Labels swap colour with the selection.
 */
@Composable
private fun Segmented(options: List<Int>, selected: Int, onSelect: (Int) -> Unit) {
    val colors = Koltar.colors
    val track = if (colors.isDark) colors.row else colors.divider
    val reduceMotion = LocalReduceMotion.current
    val position by animateFloatAsState(selected.toFloat(), motionSpring(DesignMotion.Snappy), label = "segment")
    Box(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(percent = 50))
            .background(track)
            .drawBehind {
                val inset = 3.dp.toPx()
                val segment = size.width / options.size
                val at = if (reduceMotion) selected.toFloat() else position
                drawRoundRect(
                    color = colors.strong,
                    topLeft = Offset(segment * at + inset, inset),
                    size = Size(segment - inset * 2, size.height - inset * 2),
                    cornerRadius = CornerRadius((size.height - inset * 2) / 2),
                )
            }
            .selectableGroup(),
    ) {
        Row(Modifier.fillMaxWidth()) {
            options.forEachIndexed { index, label ->
                val chosen = index == selected
                Box(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .selectable(selected = chosen, role = Role.RadioButton) { onSelect(index) }
                        .padding(horizontal = 8.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    AnimatedContent(targetState = chosen, label = "segmentLabel") { on ->
                        Text(
                            stringResource(label),
                            style = Koltar.type.label,
                            color = if (on) colors.onStrong else colors.ink,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

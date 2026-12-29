package mu.koltar.ui.search

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import mu.koltar.MainViewModel
import mu.koltar.R
import mu.koltar.data.PlaceRole
import mu.koltar.model.GeoMath
import mu.koltar.model.LatLng
import mu.koltar.model.PlaceItem
import mu.koltar.search.SearchState
import mu.koltar.ui.components.ButtonKind
import mu.koltar.ui.components.CapsuleButton
import mu.koltar.ui.components.morph
import mu.koltar.ui.components.sheetMask
import mu.koltar.ui.distanceText
import mu.koltar.ui.highlightMatch
import mu.koltar.ui.icons.KoltarGlyph
import mu.koltar.ui.icons.KoltarIcon
import mu.koltar.ui.theme.DesignShape
import mu.koltar.ui.theme.GlassLevel
import mu.koltar.ui.theme.GlassSurface
import mu.koltar.ui.theme.Koltar

/** The five categories, in the spec's order, and no more than six ever. */
private val Categories = listOf(
    KoltarIcon.Petrol to R.string.ui_cat_petrol,
    KoltarIcon.Parking to R.string.ui_cat_parking,
    KoltarIcon.Hospital to R.string.ui_cat_hospital,
    KoltarIcon.Pharmacy to R.string.ui_cat_pharmacy,
    KoltarIcon.Supermarket to R.string.ui_cat_supermarket,
)

/**
 * The full search sheet, grown out of the "Where are you going?" capsule: thick glass from 8 dp
 * under the status bar to the screen edges, the field focused in place with the back glyph at
 * its left end (Android has no Cancel text button), categories, Home and Work, and recents.
 * Previous results stay in place while new ones load.
 */
@Composable
fun SharedTransitionScope.SearchSheet(
    viewModel: MainViewModel,
    visibility: AnimatedVisibilityScope,
    near: LatLng?,
    modifier: Modifier = Modifier,
) {
    val colors = Koltar.colors
    val type = Koltar.type
    val query by viewModel.search.query.collectAsStateWithLifecycle()
    val state by viewModel.search.state.collectAsStateWithLifecycle()
    val saved by viewModel.savedPlaces.collectAsStateWithLifecycle()
    val picking by viewModel.picking.collectAsStateWithLifecycle()
    val keyboard = LocalSoftwareKeyboardController.current
    val list = rememberLazyListState()
    LaunchedEffect(list.isScrollInProgress) { if (list.isScrollInProgress) keyboard?.hide() }
    val shape = RoundedCornerShape(topStart = DesignShape.RadiusSheetTop, topEnd = DesignShape.RadiusSheetTop)

    GlassSurface(
        level = GlassLevel.Thick,
        shape = shape,
        modifier = modifier
            .statusBarsPadding()
            .padding(top = DesignShape.EdgeInset)
            .then(morph("search", visibility, shape))
            .fillMaxSize(),
    ) {
        Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
            SearchField(
                query = query,
                onQueryChange = viewModel.search::onQueryChange,
                onBack = viewModel::closeSearch,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp),
            )
            LazyColumn(
                state = list,
                modifier = Modifier.weight(1f).then(with(visibility) { sheetMask() }),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp),
            ) {
                when (val s = state) {
                    is SearchState.Recents -> {
                        item { CategoryRow(onPick = { label -> viewModel.search.onQueryChange(label) }) }
                        if (picking == null) {
                            for (role in PlaceRole.entries) {
                                val place = saved[role]
                                if (place != null) {
                                    item(key = "role-$role") {
                                        PlaceRow(
                                            place = place.copy(name = roleName(role)),
                                            detail = place.name,
                                            query = "",
                                            near = near,
                                            icon = if (role == PlaceRole.HOME) KoltarIcon.Home else KoltarIcon.Work,
                                            onClick = { viewModel.choose(place) },
                                        )
                                    }
                                }
                            }
                        }
                        if (s.places.isNotEmpty()) {
                            item {
                                Text(
                                    stringResource(R.string.ui_recent_heading),
                                    style = type.headline,
                                    color = colors.ink,
                                    modifier = Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() },
                                )
                            }
                            items(s.places, key = { "recent-${it.name}-${it.position}" }) { place ->
                                PlaceRow(
                                    place = place,
                                    query = "",
                                    near = near,
                                    icon = KoltarIcon.Recent,
                                    onClick = { viewModel.choose(place) },
                                    onRemove = { viewModel.removeRecent(place) },
                                )
                            }
                        }
                    }
                    is SearchState.Searching -> items(s.previous) { place ->
                        PlaceRow(place, query = s.query, near = near, icon = KoltarIcon.PlacePin, onClick = { viewModel.choose(place) })
                    }
                    is SearchState.Results -> items(s.places) { place ->
                        PlaceRow(place, query = s.query, near = near, icon = KoltarIcon.PlacePin, onClick = { viewModel.choose(place) })
                    }
                    is SearchState.NoResults -> item { Message(stringResource(R.string.ui_search_no_results, s.query)) }
                    is SearchState.Unavailable -> item {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Message(stringResource(R.string.search_unavailable))
                            CapsuleButton(stringResource(R.string.common_retry), onClick = viewModel.search::retry, kind = ButtonKind.Tinted)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun roleName(role: PlaceRole): String =
    stringResource(if (role == PlaceRole.HOME) R.string.search_home else R.string.search_work)

/** The search field: 56 tall, tinted fill, back glyph at its left end, Clear at its right, 2 dp focus ring. */
@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Koltar.colors
    val type = Koltar.type
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(percent = 50)
    LaunchedEffect(Unit) { focus.requestFocus() }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(shape)
            .background(colors.tintedFill)
            .then(if (focused) Modifier.border(2.dp, colors.focus, shape) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(DesignShape.TargetMin).clickable(role = Role.Button, onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            KoltarGlyph(KoltarIcon.Back, stringResource(R.string.common_back), colors.ink)
        }
        Box(Modifier.weight(1f).padding(vertical = 14.dp)) {
            if (query.isEmpty()) {
                Text(stringResource(R.string.ui_search_placeholder), style = type.body, color = colors.ink2)
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = type.body.copy(color = colors.ink),
                cursorBrush = SolidColor(colors.ink),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focus)
                    .onFocusChanged { focused = it.isFocused },
            )
        }
        if (query.isNotEmpty()) {
            Box(
                Modifier.size(DesignShape.TargetMin).clickable(role = Role.Button) { onQueryChange("") },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(20.dp).clip(CircleShape).background(colors.ink2), contentAlignment = Alignment.Center) {
                    KoltarGlyph(KoltarIcon.Close, stringResource(R.string.common_clear), colors.row, size = 14.dp)
                }
            }
        }
    }
}

/**
 * Category discs (52) with labels under them. Each column is at least 76 wide and grows to its
 * label plus 8 (French "Supermarché" is wider than 76), so the row scrolls, and rubber-bands,
 * when the labels need more than the width. Labels wrap to two lines.
 */
@Composable
private fun CategoryRow(onPick: (String) -> Unit) {
    val colors = Koltar.colors
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
    ) {
        Categories.forEach { (icon, label) ->
            val text = stringResource(label)
            Column(
                Modifier
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints.copy(minWidth = 0))
                        val width = maxOf(76.dp.roundToPx(), placeable.width + 8.dp.roundToPx())
                        layout(width, placeable.height) { placeable.place((width - placeable.width) / 2, 0) }
                    }
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(role = Role.Button) { onPick(text) }
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.size(52.dp).clip(CircleShape).background(colors.tintedFill), contentAlignment = Alignment.Center) {
                    KoltarGlyph(icon, contentDescription = null, tint = colors.ink)
                }
                Text(text, style = Koltar.type.label, color = colors.ink, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun Message(text: String) {
    Text(
        text,
        style = Koltar.type.body,
        color = Koltar.colors.ink2,
        modifier = Modifier.padding(vertical = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/**
 * A 64 dp place row: type glyph in a 40 disc, the name with the typed part in semibold, type and
 * area, and the distance. A recent place is removed with touch and hold.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PlaceRow(
    place: PlaceItem,
    query: String,
    near: LatLng?,
    icon: KoltarIcon,
    onClick: () -> Unit,
    onRemove: (() -> Unit)? = null,
    detail: String = place.detail,
) {
    val colors = Koltar.colors
    val type = Koltar.type
    val removeLabel = stringResource(R.string.ui_recent_remove)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(
                role = Role.Button,
                onClick = onClick,
                onLongClick = onRemove,
                onLongClickLabel = if (onRemove != null) removeLabel else null,
            )
            .semantics {
                if (onRemove != null) customActions = listOf(CustomAccessibilityAction(removeLabel) { onRemove(); true })
            }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(colors.tintedFill), contentAlignment = Alignment.Center) {
            KoltarGlyph(icon, contentDescription = null, tint = colors.ink, size = 20.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(highlightMatch(place.name, query), style = type.body, color = colors.ink)
            if (detail.isNotBlank()) {
                Text(detail, style = type.secondary, color = colors.ink2)
            }
        }
        if (near != null) {
            Spacer(Modifier.width(12.dp))
            Text(distanceText(GeoMath.metresBetween(near, place.position)), style = type.secondary.copy(fontWeight = type.headline.fontWeight), color = colors.ink2)
        }
    }
}

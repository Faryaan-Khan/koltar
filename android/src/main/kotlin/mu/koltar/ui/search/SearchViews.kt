package mu.koltar.ui.search

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import mu.koltar.R
import mu.koltar.model.GeoMath
import mu.koltar.model.LatLng
import mu.koltar.model.PlaceItem
import mu.koltar.search.SearchState
import mu.koltar.ui.components.CrossfadeIcon
import mu.koltar.ui.components.SecondaryButton
import mu.koltar.ui.distanceText
import mu.koltar.ui.highlightMatch
import mu.koltar.ui.theme.Koltar

/**
 * The "Where to?" field. On the home sheet it is a button that opens search; in search it is
 * the focused text field. It is the same element in both, so the tap visibly grows into the
 * search sheet.
 */
@Composable
fun SearchFieldRow(
    active: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onActivate: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Koltar.colors
    val type = Koltar.type
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)

    LaunchedEffect(active) {
        if (active) focus.requestFocus() else keyboard?.hide()
    }

    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(shape)
            .background(if (active && focused) colors.surface else colors.field)
            .then(if (active && focused) Modifier.border(2.dp, colors.focus, shape) else Modifier)
            .then(if (!active) Modifier.clickable(role = Role.Button, onClick = onActivate) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(48.dp)
                .then(if (active) Modifier.clickable(role = Role.Button, onClick = onBack) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            CrossfadeIcon(
                icon = if (active) R.drawable.ic_back else R.drawable.ic_search,
                contentDescription = if (active) stringResource(R.string.common_back) else null,
                tint = colors.onSurface,
            )
        }
        Box(Modifier.weight(1f).padding(vertical = 12.dp)) {
            if (active) {
                if (query.isEmpty()) {
                    Text(stringResource(R.string.map_search_hint), style = type.body, color = colors.onSurfaceSecondary)
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = type.body.copy(color = colors.onSurface),
                    cursorBrush = SolidColor(colors.onSurface),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focus)
                        .onFocusChanged { focused = it.isFocused },
                )
            } else {
                Text(stringResource(R.string.map_search_hint), style = type.body, color = colors.onSurfaceSecondary)
            }
        }
        if (active && query.isNotEmpty()) {
            Box(
                Modifier
                    .size(48.dp)
                    .clickable(role = Role.Button) { onQueryChange("") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_close),
                    contentDescription = stringResource(R.string.search_clear),
                    tint = colors.onSurface,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

/** The list under the field while searching. */
@Composable
fun SearchResults(
    state: SearchState,
    near: LatLng?,
    onChoose: (PlaceItem) -> Unit,
    onRemoveRecent: (PlaceItem) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Koltar.colors
    val type = Koltar.type
    LazyColumn(modifier, contentPadding = PaddingValues(top = 12.dp, bottom = 16.dp)) {
        when (state) {
            is SearchState.Recents -> {
                if (state.places.isEmpty()) {
                    item { Message(stringResource(R.string.search_no_recent)) }
                } else {
                    item {
                        Text(
                            stringResource(R.string.search_recent),
                            style = type.bodyStrong,
                            color = colors.onSurface,
                            modifier = Modifier.padding(vertical = 8.dp).semantics { heading() },
                        )
                    }
                    items(state.places) { place ->
                        PlaceRow(place, query = "", near = near, icon = R.drawable.ic_recent, onClick = { onChoose(place) }, onRemove = { onRemoveRecent(place) })
                    }
                }
            }
            is SearchState.Searching -> {
                item { Message(stringResource(R.string.search_searching)) }
                items(state.previous) { place ->
                    PlaceRow(place, query = state.query, near = near, icon = R.drawable.ic_search, onClick = { onChoose(place) })
                }
            }
            is SearchState.Results -> {
                items(state.places) { place ->
                    PlaceRow(place, query = state.query, near = near, icon = R.drawable.ic_search, onClick = { onChoose(place) })
                }
            }
            is SearchState.NoResults -> item { Message(stringResource(R.string.search_no_results, state.query)) }
            is SearchState.Unavailable -> item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Message(stringResource(R.string.search_unavailable))
                    SecondaryButton(stringResource(R.string.common_retry), onClick = onRetry)
                }
            }
        }
    }
}

@Composable
private fun Message(text: String) {
    Text(text, style = Koltar.type.body, color = Koltar.colors.onSurfaceSecondary, modifier = Modifier.padding(vertical = 12.dp))
}

/** A 64 dp place row: glyph in a disc, name with the typed part in bold, area, distance. */
@Composable
fun PlaceRow(
    place: PlaceItem,
    query: String,
    near: LatLng?,
    @DrawableRes icon: Int,
    onClick: () -> Unit,
    onRemove: (() -> Unit)? = null,
) {
    val colors = Koltar.colors
    val type = Koltar.type
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(colors.disc), contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), contentDescription = null, tint = colors.onSurface, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(highlightMatch(place.name, query), style = type.bodyStrong, color = colors.onSurface)
            if (place.detail.isNotBlank()) {
                Text(place.detail, style = type.label.copy(fontWeight = FontWeight.Normal), color = colors.onSurfaceSecondary)
            }
        }
        if (near != null) {
            Spacer(Modifier.width(8.dp))
            Text(distanceText(GeoMath.metresBetween(near, place.position)), style = type.label, color = colors.onSurfaceSecondary)
        }
        if (onRemove != null) {
            Box(Modifier.size(48.dp).clickable(role = Role.Button, onClick = onRemove), contentAlignment = Alignment.Center) {
                Icon(
                    painterResource(R.drawable.ic_close),
                    contentDescription = stringResource(R.string.search_remove_recent),
                    tint = colors.onSurfaceSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

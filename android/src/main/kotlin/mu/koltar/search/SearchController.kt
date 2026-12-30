package mu.koltar.search

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import mu.koltar.model.LatLng
import mu.koltar.model.PlaceItem

/** What the search sheet shows under the field. */
sealed interface SearchState {
    /** Empty field: recent places, newest first. */
    data class Recents(val places: List<PlaceItem>) : SearchState

    /** Typing or waiting for the answer; the last results stay on screen until new ones arrive. */
    data class Searching(val query: String, val previous: List<PlaceItem>) : SearchState

    data class Results(val query: String, val places: List<PlaceItem>) : SearchState

    data class NoResults(val query: String) : SearchState

    /** The search service did not answer. */
    data class Unavailable(val query: String) : SearchState
}

/**
 * As-you-type place search. Each keystroke updates the state at once (so the sheet reacts well
 * within 400 ms), and the network call waits until typing pauses for [debounceMs].
 */
class SearchController(
    private val scope: CoroutineScope,
    private val search: suspend (query: String, near: LatLng?) -> List<PlaceItem>,
    private val recents: StateFlow<List<PlaceItem>>,
    private val near: () -> LatLng?,
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    private val minLength: Int = 2,
) {
    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _state = MutableStateFlow<SearchState>(SearchState.Recents(recents.value))
    val state: StateFlow<SearchState> = _state.asStateFlow()

    private var pending: Job? = null

    init {
        scope.launch {
            recents.collect { places ->
                if (_query.value.isBlank()) _state.value = SearchState.Recents(places)
            }
        }
    }

    fun onQueryChange(text: String) {
        _query.value = text
        pending?.cancel()
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            _state.value = SearchState.Recents(recents.value)
            return
        }
        if (trimmed.length < minLength) {
            // One letter is too little to send; narrow the recent places instead.
            _state.value = SearchState.Recents(recents.value.filter { it.name.contains(trimmed, ignoreCase = true) })
            return
        }
        _state.value = SearchState.Searching(trimmed, visibleResults())
        pending = scope.launch {
            delay(debounceMs)
            run(trimmed)
        }
    }

    /** Runs the current query again straight away, for the Try again button. */
    fun retry() {
        val trimmed = _query.value.trim()
        if (trimmed.length < minLength) return
        pending?.cancel()
        _state.value = SearchState.Searching(trimmed, visibleResults())
        pending = scope.launch { run(trimmed) }
    }

    fun clear() = onQueryChange("")

    private suspend fun run(query: String) {
        val places = try {
            search(query, near())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.value = SearchState.Unavailable(query)
            return
        }
        _state.value = if (places.isEmpty()) SearchState.NoResults(query) else SearchState.Results(query, places)
    }

    private fun visibleResults(): List<PlaceItem> = when (val s = _state.value) {
        is SearchState.Results -> s.places
        is SearchState.Searching -> s.previous
        else -> emptyList()
    }

    companion object {
        /** From the screen spec: search runs 250 ms after the last keystroke. */
        const val DEFAULT_DEBOUNCE_MS = 250L
    }
}

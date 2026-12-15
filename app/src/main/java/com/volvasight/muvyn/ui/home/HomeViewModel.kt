package com.volvasight.muvyn.ui.home

import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.volvasight.muvyn.data.RecentSearches
import com.volvasight.muvyn.data.TimeMix
import com.volvasight.muvyn.data.timeMixes
import com.volvasight.muvyn.data.db.ListenRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import com.volvasight.muvyn.data.db.HistoryDao
import com.volvasight.muvyn.data.db.SongDao
import com.volvasight.muvyn.data.db.SongEntity
import com.volvasight.muvyn.data.source.MusicSource
import com.volvasight.muvyn.data.source.PageLink
import com.volvasight.muvyn.data.source.SearchType
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.player.SongPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn

sealed interface SearchState {
    data object Idle : SearchState
    data object Loading : SearchState
    /** [songs] for Songs and Music videos, [pages] for the other types. [hasMore]: another page can be loaded. */
    data class Results(
        val songs: List<Song>, val pages: List<PageLink> = emptyList(), val type: SearchType = SearchType.SONGS,
        val query: String = "", val hasMore: Boolean = false, val loadingMore: Boolean = false,
    ) : SearchState
    data class Error(val query: String, val type: SearchType = SearchType.SONGS) : SearchState
}

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class HomeViewModel(
    private val source: MusicSource,
    private val history: HistoryDao,
    private val songs: SongDao,
    private val player: SongPlayer,
    val recentSearches: RecentSearches = RecentSearches(emptyList()),
    mostPlayed: Flow<List<SongEntity>> = flowOf(emptyList()),
    localSongs: Flow<List<Song>> = flowOf(emptyList()),
    /** Fetches the links of songs likely to be tapped next. */
    private val warm: (List<Song>) -> Unit = {},
    listens: Flow<List<ListenRow>> = flowOf(emptyList()),
    private val forYouShelf: com.volvasight.muvyn.data.ForYouShelf? = null,
) : ViewModel() {
    /** The For you row: null until read, empty hides it. */
    val forYou: StateFlow<List<Song>?> = forYouShelf?.shown ?: MutableStateFlow(emptyList())
    fun homeVisible(visible: Boolean) { forYouShelf?.homeVisible(visible) }
    fun forYouTouched() { forYouShelf?.rowTouched() }
    /** The parts of the day with enough history for a mix; Home picks which to show by the hour. */
    val timeMixes: StateFlow<List<TimeMix>> = listens.map { timeMixes(it) }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    /** Null until the play counts have been read, so an empty list says something. */
    val mostPlayed: StateFlow<List<SongEntity>?> = mostPlayed.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val query = MutableStateFlow("")
    private val retryTick = MutableStateFlow(0)
    /** Songs on every fresh start; kept while the app is open. */
    val type = MutableStateFlow(SearchType.SONGS)
    /** Each mood tile's playlists, so opening it again is instant while the app runs. */
    val moodLists = mutableMapOf<String, List<PageLink>>()
    val currentQuery: String get() = query.value
    /** What the search box shows. Lives here, not in the screen, so the Playlists tab can search for a song. */
    val queryText: StateFlow<String> = query
    /** Up to three music files on the phone that match the search, shown above the YouTube results. */
    val localResults: StateFlow<List<Song>> = combine(query, localSongs) { q, l -> com.volvasight.muvyn.data.localMatches(l, q) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Extra pages loaded for the current search, on top of the first page [baseSearch] holds. */
    private data class More(val query: String, val type: SearchType, val page: Int, val songs: List<Song>, val pages: List<PageLink>, val hasMore: Boolean, val loading: Boolean)
    private val more = MutableStateFlow<More?>(null)

    // the search key / retry on the same words asks again instead of reusing kept results
    private var lastSearch: Triple<String, SearchType, Int>? = null
    private val baseSearch: StateFlow<SearchState> = combine(query.debounce(400), type, retryTick) { q, t, tick -> Triple(q.trim(), t, tick) }
        .flatMapLatest { (q, t, tick) ->
            flow {
                // nothing searchable (empty, spaces, only symbols): no request and no error
                if (q.none { it.isLetterOrDigit() }) { emit(SearchState.Idle); return@flow }
                val fresh = lastSearch?.let { it.first == q && it.second == t && it.third != tick } == true
                lastSearch = Triple(q, t, tick)
                if (fresh) more.value = null
                emit(SearchState.Loading)
                try {
                    val found = source.searchPage(q, t, 0, fresh)
                    emit(SearchState.Results(found.songs, found.pages, t, q, found.hasMore))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    emit(SearchState.Error(q, t))
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, SearchState.Idle)

    val search: StateFlow<SearchState> = combine(baseSearch, more) { base, extra ->
        if (base is SearchState.Results && extra != null && extra.query == base.query && extra.type == base.type) {
            base.copy(
                songs = (base.songs + extra.songs).distinctBy { it.id },
                pages = (base.pages + extra.pages).distinctBy { it.url },
                hasMore = extra.hasMore, loadingMore = extra.loading,
            )
        } else base
    }.stateIn(viewModelScope, SharingStarted.Eagerly, SearchState.Idle)

    /** The next page of the current search, when the results are scrolled to the end. */
    fun loadMore() {
        val current = search.value as? SearchState.Results ?: return
        if (!current.hasMore || current.loadingMore) return
        val page = (more.value?.takeIf { it.query == current.query && it.type == current.type }?.page ?: 0) + 1
        more.value = More(current.query, current.type, page, current.songs, current.pages, hasMore = true, loading = true)
        viewModelScope.launch {
            try {
                val found = source.searchPage(current.query, current.type, page)
                // the words or tab may have moved on while loading; stale pages are dropped
                if (more.value?.let { it.query == current.query && it.type == current.type && it.page == page } == true) {
                    more.value = More(current.query, current.type, page, found.songs, found.pages, found.hasMore, loading = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // keep what is shown and let scrolling (or the button) try the same page again
                more.value = More(current.query, current.type, page - 1, current.songs, current.pages, hasMore = true, loading = false)
            }
        }
    }

    init {
        // the top songs once the results have settled (not on every pause while typing)
        viewModelScope.launch {
            search.collectLatest { s -> if (s is SearchState.Results && s.songs.isNotEmpty()) { delay(WARM_AFTER_MS); warm(s.songs.take(WARM_COUNT)) } }
        }
    }

    /** Null until the history has been read. */
    val recentOrNull: StateFlow<List<SongEntity>?> = history.observeRecent()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** False until the saved songs have been read, so an empty [saved] says nothing yet. */
    val savedRead = MutableStateFlow(false)
    val saved: StateFlow<List<SongEntity>> = songs.observeSaved().onEach { savedRead.value = true }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val savedIds: StateFlow<Set<String>> = saved.map { list -> list.map { it.id }.toSet() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    fun onQueryChanged(text: String) { query.value = text }
    fun retry() { retryTick.value++ }

    fun play(list: List<Song>, index: Int, from: String) = player.playList(list, index, from)

    /** Playing a result is what makes a search worth keeping, so half-typed words never land in the history. */
    fun playFromSearch(list: List<Song>, index: Int) {
        recentSearches.add(query.value)
        play(list, index, "Search “${query.value.trim()}”")
    }

    /** The keyboard's search key: keeps the words and searches again. */
    fun submit() { recentSearches.add(query.value); retry() }
}

/** How many of the top search results get their links fetched ahead, and how long the results must stay first. */
private const val WARM_COUNT = 3
private const val WARM_AFTER_MS = 500L

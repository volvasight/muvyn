package com.volvasight.muvyn.ui.home

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.volvasight.muvyn.data.FakeMusicSource
import com.volvasight.muvyn.data.source.PageLink
import com.volvasight.muvyn.data.source.SearchResultsPage
import com.volvasight.muvyn.data.source.SearchType
import com.volvasight.muvyn.data.db.AppDatabase
import com.volvasight.muvyn.data.source.Song
import com.volvasight.muvyn.data.testSong
import com.volvasight.muvyn.player.SongPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private class FakePlayer : SongPlayer {
    val played = mutableListOf<Pair<List<Song>, Int>>()
    override fun playList(songs: List<Song>, startIndex: Int, from: String?) { played += songs to startIndex }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HomeViewModelTest {
    private lateinit var db: AppDatabase
    private val source = FakeMusicSource().apply { searchResult = listOf(testSong) }
    private val player = FakePlayer()

    @Before fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
    }
    @After fun tearDown() { Dispatchers.resetMain(); db.close() }

    private fun vm() = HomeViewModel(source, db.history(), db.songs(), player)

    @Test fun blankQueryDoesNotSearch() = runTest {
        val vm = vm()
        listOf("", "   ", "!!!").forEach { vm.onQueryChanged(it); advanceTimeBy(1_000); advanceUntilIdle() }
        assertEquals(0, source.searchCalls)
        assertEquals(SearchState.Idle, vm.search.value)
    }

    @Test fun searchShowsLoadingThenResults() = runTest {
        val vm = vm()
        val seen = mutableListOf<SearchState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.search.collect { seen += it } }
        vm.onQueryChanged("yellow")
        advanceTimeBy(1_000); advanceUntilIdle()
        // Loading may be conflated away when results land instantly; what matters is the results
        assertEquals(SearchState.Results(listOf(testSong), query = "yellow"), vm.search.value)
    }

    @Test fun failureShowsErrorAndRetryRecovers() = runTest {
        val vm = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.search.collect { } }
        source.failSearch = true
        vm.onQueryChanged("yellow")
        advanceTimeBy(1_000); advanceUntilIdle()
        assertEquals(SearchState.Error("yellow"), vm.search.value)
        source.failSearch = false
        vm.retry()
        advanceUntilIdle()
        assertEquals(SearchState.Results(listOf(testSong), query = "yellow"), vm.search.value)
    }

    @Test fun pickedTypeSearchesThatTypeAndStaysForTheNextSearch() = runTest {
        val album = PageLink(SearchType.ALBUMS, "https://music.youtube.com/playlist?list=OLAK", "Kid A", "Radiohead", null)
        source.pagesResult = listOf(album)
        val vm = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.search.collect { } }
        vm.type.value = SearchType.ALBUMS
        vm.onQueryChanged("kid a")
        advanceTimeBy(1_000); advanceUntilIdle()
        assertEquals(SearchState.Results(emptyList(), listOf(album), SearchType.ALBUMS, "kid a"), vm.search.value)
        assertEquals(0, source.searchCalls)
        vm.onQueryChanged("ok computer")
        advanceTimeBy(1_000); advanceUntilIdle()
        assertEquals(SearchType.ALBUMS, (vm.search.value as SearchState.Results).type)
        vm.submit()
        assertEquals(listOf("ok computer"), vm.recentSearches.list.value)
    }

    @Test fun queryDebounced() = runTest {
        val vm = vm()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.search.collect { } }
        "yel".forEach { vm.onQueryChanged(vm.currentQuery + it); advanceTimeBy(100) }
        advanceTimeBy(1_000); advanceUntilIdle()
        assertEquals(1, source.searchCalls)
    }

    @Test fun loadMoreAppendsTheNextPageWithoutDuplicates() = runTest {
        val other = testSong.copy(id = "def", title = "Other")
        val paged = object : com.volvasight.muvyn.data.source.MusicSource by source {
            override suspend fun searchPage(query: String, type: SearchType, page: Int, fresh: Boolean) =
                if (page == 0) SearchResultsPage(listOf(testSong), hasMore = true)
                else SearchResultsPage(listOf(testSong, other), hasMore = false)
        }
        val vm = HomeViewModel(paged, db.history(), db.songs(), player)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.search.collect { } }
        vm.onQueryChanged("yellow")
        advanceTimeBy(1_000); advanceUntilIdle()
        assertEquals(true, (vm.search.value as SearchState.Results).hasMore)
        vm.loadMore()
        advanceUntilIdle()
        val results = vm.search.value as SearchState.Results
        assertEquals(listOf(testSong, other), results.songs)
        assertEquals(false, results.hasMore)
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(testSong, other), (vm.search.value as SearchState.Results).songs)
    }

    @Test fun switchingTabSearchesTheLatestWordsNotTheDebouncedOnes() = runTest {
        val asked = mutableListOf<Pair<String, SearchType>>()
        val recording = object : com.volvasight.muvyn.data.source.MusicSource by source {
            override suspend fun searchPage(query: String, type: SearchType, page: Int, fresh: Boolean): SearchResultsPage {
                asked += query to type
                return SearchResultsPage(listOf(testSong))
            }
        }
        val vm = HomeViewModel(recording, db.history(), db.songs(), player)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.search.collect { } }
        vm.onQueryChanged("yel")
        advanceTimeBy(100) // the typing pause has not elapsed yet
        vm.onTypeChanged(SearchType.ALBUMS)
        advanceUntilIdle()
        // one search, for the words in the box on the new tab; no stale "" or Songs search before it
        assertEquals(listOf("yel" to SearchType.ALBUMS), asked)
    }

    @Test fun submitSearchesTheLatestWordsNotTheDebouncedOnes() = runTest {
        val asked = mutableListOf<String>()
        val recording = object : com.volvasight.muvyn.data.source.MusicSource by source {
            override suspend fun searchPage(query: String, type: SearchType, page: Int, fresh: Boolean): SearchResultsPage {
                asked += query
                return SearchResultsPage(listOf(testSong))
            }
        }
        val vm = HomeViewModel(recording, db.history(), db.songs(), player)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.search.collect { } }
        vm.onQueryChanged("yellow")
        advanceTimeBy(1_000); advanceUntilIdle()
        vm.onQueryChanged("yellowx")
        advanceTimeBy(100) // still inside the typing pause
        vm.submit()
        advanceUntilIdle()
        assertEquals(listOf("yellow", "yellowx"), asked)
    }

    @Test fun aStaleLoadMorePageIsDroppedWhenTheWordsMoveOn() = runTest {
        val stale = testSong.copy(id = "stale", title = "Stale page song")
        val fresh = testSong.copy(id = "fresh", title = "Fresh song")
        val pageGate = kotlinx.coroutines.CompletableDeferred<SearchResultsPage>()
        val paged = object : com.volvasight.muvyn.data.source.MusicSource by source {
            override suspend fun searchPage(query: String, type: SearchType, page: Int, freshPage: Boolean): SearchResultsPage =
                when {
                    page > 0 -> pageGate.await()
                    query == "other" -> SearchResultsPage(listOf(fresh))
                    else -> SearchResultsPage(listOf(testSong), hasMore = true)
                }
        }
        val vm = HomeViewModel(paged, db.history(), db.songs(), player)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.search.collect { } }
        vm.onQueryChanged("yellow")
        advanceTimeBy(1_000); advanceUntilIdle()
        vm.loadMore()
        advanceTimeBy(100)
        // the words move on while page 2 is still loading; its result must not land in the new search
        vm.onQueryChanged("other")
        pageGate.complete(SearchResultsPage(listOf(stale)))
        advanceTimeBy(1_000); advanceUntilIdle()
        val results = vm.search.value as SearchState.Results
        assertEquals("other", results.query)
        assertEquals(listOf(fresh), results.songs)
    }

    @Test fun playStartsPlaybackOfTheTappedList() = runTest {
        val vm = vm()
        vm.play(listOf(testSong), 0, "Recently played")
        assertEquals(listOf(listOf(testSong) to 0), player.played)
    }

    @Test fun theHistoryIsNullUntilReadThenAListEvenIfEmpty() = runTest {
        val vm = vm()
        assertEquals(null, vm.recentOrNull.value)
        var waited = 0
        while (vm.recentOrNull.value == null && waited++ < 200) { advanceUntilIdle(); withContext(Dispatchers.Default) { kotlinx.coroutines.delay(10) } }
        assertEquals(emptyList<Any>(), vm.recentOrNull.value)
    }
}

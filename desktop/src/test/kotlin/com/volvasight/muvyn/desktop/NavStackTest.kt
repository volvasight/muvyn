package com.volvasight.muvyn.desktop

import com.volvasight.muvyn.data.source.PageLink
import com.volvasight.muvyn.data.source.SearchType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavStackTest {
    private val album = PageLink(SearchType.ALBUMS, "a1", "Kala", "Kala Biru", null)

    /** The same album, reached from Home or from Search: Back goes where you were. */
    @Test fun backFollowsRealHistory() {
        val fromHome = NavStack(Route.Home)
        fromHome.go(Route.Found(album))
        assertEquals(Route.Home, fromHome.previous)
        assertTrue(fromHome.back())
        assertEquals(Route.Home, fromHome.current)

        val fromSearch = NavStack(Route.Home)
        fromSearch.go(Route.Search)
        fromSearch.go(Route.Found(album))
        assertEquals(Route.Search, fromSearch.previous)
        fromSearch.back()
        assertEquals(Route.Search, fromSearch.current)

        // deeper and deeper: each Back takes one step
        val deep = NavStack(Route.Home)
        deep.go(Route.Rotation); deep.go(Route.MuvynWrapped)
        deep.back()
        assertEquals(Route.Rotation, deep.current)
        assertFalse(deep.forward)
    }

    /** A tab starts over from its root, so clicking around never piles up history. */
    @Test fun tabResetsStack() {
        val nav = NavStack(Route.Home)
        repeat(50) { nav.go(Route.Rotation); nav.go(Route.MuvynWrapped); nav.tab(Route.Home) }
        assertEquals(Route.Home, nav.current)
        assertNull(nav.previous)
        assertFalse(nav.back())
        nav.tab(Route.Settings)
        assertEquals(Route.Settings, nav.current)
        assertNull("a tab is a root: nothing to go back to", nav.previous)
        nav.tab(Route.Settings)
        assertFalse(nav.back())
    }

    @Test fun backAtRootDoesNothing() {
        val nav = NavStack(Route.Search)
        assertFalse(nav.back())
        assertEquals(Route.Search, nav.current)
        // opened straight on a page under a tab: Back goes to that tab
        val sub = NavStack(Route.MusicBot)
        assertEquals(Route.Settings, sub.previous)
        assertTrue(sub.back())
        assertEquals(Route.Settings, sub.current)
        assertFalse(sub.back())
    }

    /** Each visit keeps its own place in the page; Back finds it, a new visit starts at the top. */
    @Test fun scrollIsKeptPerPage() {
        val dropped = mutableListOf<Any>()
        val nav = NavStack(Route.Home) { dropped += it }
        val home = nav.key
        nav.go(Route.Rotation)
        val rotation = nav.key
        assertNotEquals(home, rotation)
        nav.back()
        assertEquals(home, nav.key)
        assertEquals(listOf(rotation), dropped)
        nav.go(Route.Rotation)
        assertNotEquals(rotation, nav.key)
        nav.tab(Route.Search)
        assertTrue(dropped.containsAll(listOf(home)))
    }

    /** A link to a tab's page (Home's "See all" to Library) is a step like any other: Back returns; Library's own lists don't add steps. */
    @Test fun linkToRootKeepsHistory() {
        val nav = NavStack(Route.Home)
        nav.go(Route.Library())
        assertEquals(Page.Library, nav.page)
        assertEquals(Route.Home, nav.previous)
        nav.replace(Route.Library(LibraryView.Playlists))
        assertEquals(Route.Home, nav.previous)
        assertTrue(nav.back())
        assertEquals(Route.Home, nav.current)
        assertEquals(Page.Home, nav.page)
    }

    /** Back from the keyboard: Alt+Left, but on a Mac Option+Left moves the cursor a word, so there it is Cmd+[. */
    @Test fun backKeyLeavesTextAlone() {
        assertTrue(isBackKey(androidx.compose.ui.input.key.Key.DirectionLeft, alt = true, meta = false, mac = false))
        assertFalse(isBackKey(androidx.compose.ui.input.key.Key.DirectionLeft, alt = true, meta = false, mac = true))
        assertTrue(isBackKey(androidx.compose.ui.input.key.Key.LeftBracket, alt = false, meta = true, mac = true))
        assertFalse(isBackKey(androidx.compose.ui.input.key.Key.DirectionLeft, alt = false, meta = false, mac = false))
    }

    @Test fun subPagesLightTheirTab() {
        assertEquals(Page.Home, Route.Rotation.page)
        assertEquals(Page.Library, Route.Playlist(1).page)
        assertEquals(Page.Settings, Route.MusicBot.page)
        val nav = NavStack(Route.Search)
        nav.go(Route.Found(album))
        assertEquals(Page.Search, nav.page)
        val home = NavStack(Route.Home)
        home.go(Route.Found(album))
        assertEquals(Page.Home, home.page)
    }
}

package com.volvasight.muvyn.desktop

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** How the window got to the page it shows: a page opened from the last one, Back, or a tab in the top bar. */
enum class Move { Deeper, Back, Tab }

/**
 * Where Back goes: the pages walked through since the last tab, newest last. A tab starts over from its root, so the
 * history never piles up. Each visit has its own [key], under which the window keeps that visit's place in the page;
 * [dropped] hears the keys of visits that are gone for good.
 */
class NavStack(start: Route, private val dropped: (Any) -> Unit = {}) {
    private class Visit(val route: Route, val key: Long)
    private var serial = 0L
    private val stack = mutableStateListOf(Visit(start, serial++))

    var move by mutableStateOf(Move.Tab); private set
    /** The last move went deeper: the new page comes in from the right. */
    val forward: Boolean get() = move == Move.Deeper

    val current: Route get() = stack.last().route
    val key: Any get() = stack.last().key
    /** Where Back goes: the page before, or this page's tab when it was opened on its own. */
    val previous: Route? get() = stack.getOrNull(stack.size - 2)?.route ?: rootOf(current.page).takeIf { it != current }
    /** The tab that lights up: a tab's own page lights itself, a page under one lights the tab this walk started from. */
    val page: Page get() = if (isRoot(current)) current.page else stack.first().route.page

    /** A step deeper, links to a tab's own page included (Home's "See all" to Library): Back returns from it. */
    fun go(to: Route) {
        if (to == current) return
        stack += Visit(to, serial++)
        move = Move.Deeper
    }

    fun tab(root: Route) {
        if (stack.size == 1 && current == root) return
        stack.forEach { dropped(it.key) }
        stack.clear()
        stack += Visit(root, serial++)
        move = Move.Tab
    }

    /** Another view of the same page (Library's three lists): no extra step for Back. */
    fun replace(to: Route) {
        if (to == current) return
        dropped(stack.last().key)
        stack[stack.lastIndex] = Visit(to, serial++)
        move = Move.Tab
    }

    /** False at a tab's root, where there is nowhere to go back to. */
    fun back(): Boolean {
        if (stack.size > 1) dropped(stack.removeAt(stack.lastIndex).key)
        else {
            val root = previous ?: return false
            dropped(stack.single().key)
            stack[0] = Visit(root, serial++)
        }
        move = Move.Back
        return true
    }

    companion object {
        fun rootOf(page: Page): Route = when (page) {
            Page.Home -> Route.Home
            Page.Search -> Route.Search
            Page.Library -> Route.Library()
            Page.NowPlaying -> Route.NowPlaying
            Page.Settings -> Route.Settings
        }

        fun isRoot(r: Route) = r == rootOf(r.page) || r is Route.Library
    }
}

/** Back from the keyboard: Alt+Left, or Cmd+[ on a Mac, where Option+Left moves the cursor a word in a text field. */
fun isBackKey(key: androidx.compose.ui.input.key.Key, alt: Boolean, meta: Boolean, mac: Boolean) =
    if (mac) meta && key == androidx.compose.ui.input.key.Key.LeftBracket else alt && key == androidx.compose.ui.input.key.Key.DirectionLeft

/** The last thing each page loaded, for this run of the app: opened again (Back), it draws at once and finds its place. */
private val loaded = object : LinkedHashMap<Any, Any?>(16, .75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Any, Any?>?) = size > 40
}

/** What [load] gives for [key], kept: a page opened again shows it at once instead of loading it over. [retry] loads again after a failure. */
@Suppress("UNCHECKED_CAST")
@androidx.compose.runtime.Composable
fun <T> rememberLoaded(key: Any, retry: Int = 0, load: suspend () -> T): Result<T>? =
    androidx.compose.runtime.produceState(synchronized(loaded) { loaded[key] } as Result<T>?, key, retry) {
        // look up the new key, not value: after a key change value still holds the old key's result
        val kept = synchronized(loaded) { loaded[key] } as Result<T>?
        if (kept?.isSuccess == true) { value = kept; return@produceState }
        value = null
        value = runCatching { load() }.also { r -> if (r.isSuccess) synchronized(loaded) { loaded[key] = r } }
    }.value

/** [collectAsState], starting from the last value seen under [key], so a page opened again has its list from the first frame. */
@Suppress("UNCHECKED_CAST")
@androidx.compose.runtime.Composable
fun <T> kotlinx.coroutines.flow.Flow<T>.collectKept(key: Any, initial: T): T {
    val v = collectAsState(synchronized(loaded) { if (loaded.containsKey(key)) loaded[key] as T else initial }).value
    synchronized(loaded) { loaded[key] = v }
    return v
}

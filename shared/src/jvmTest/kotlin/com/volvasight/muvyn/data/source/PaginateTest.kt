package com.volvasight.muvyn.data.source

import org.junit.Assert.assertEquals
import org.junit.Test

/** Playlist pagination: to the end, partial on failure, bounded against a runaway continuation. */
class PaginateTest {
    private fun walk(pages: Map<String, Pair<List<Int>, String?>>, maxPages: Int = 50, maxItems: Int = 10_000) =
        paginate(listOf(0), "p1", { it != null }, maxPages, maxItems) { token -> pages.getValue(token) }

    @Test fun followsPagesToTheEnd() {
        val pages = mapOf(
            "p1" to (listOf(1, 2) to "p2"),
            "p2" to (listOf(3) to "p3"),
            "p3" to (listOf(4, 5) to null),
        )
        assertEquals(listOf(0, 1, 2, 3, 4, 5), walk(pages))
    }

    @Test fun aFailedPageIsRetriedOnceThenWhatLoadedIsKept() {
        var attempts = 0
        val out = paginate(listOf(0), "p1", { it != null }, 50, 10_000) { token ->
            when (token) {
                "p1" -> listOf(1) to "p2"
                else -> { attempts++; error("page broke") }
            }
        }
        assertEquals(listOf(0, 1), out)
        assertEquals(2, attempts)
    }

    @Test fun aPageThatFailsOnceThenAnswersIsUsed() {
        var attempts = 0
        val out = paginate(listOf(0), "p1", { it != null }, 50, 10_000) { token ->
            if (token == "p1" && attempts++ == 0) error("briefly busy")
            listOf(1) to null
        }
        assertEquals(listOf(0, 1), out)
    }

    @Test fun capsAndLoopsAreBounded() {
        // a continuation that always offers another page stops at the page cap
        var n = 0
        val byPages = paginate(listOf(0), "p", { it != null }, maxPages = 5, maxItems = 10_000) {
            listOf(++n) to "p$n"
        }
        assertEquals(6, byPages.size)
        // and at the item cap
        val byItems = paginate(listOf(0), "p", { it != null }, maxPages = 50, maxItems = 3) {
            listOf(1, 2, 3, 4) to "more"
        }
        assertEquals(listOf(0, 1, 2), byItems)
        // the same token object again ends the walk instead of looping
        val token = Any()
        val looped = paginate(listOf(0), token, { it != null }, 50, 10_000) { listOf(1) to token }
        assertEquals(listOf(0, 1), looped)
    }
}

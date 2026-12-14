package com.volvasight.muvyn

import com.volvasight.muvyn.data.parseReleases
import com.volvasight.muvyn.data.plainNotes
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChangeLogTest {
    @Test fun releasesKeepOrderAndSkipDrafts() {
        // every release here carries a phone file; a desktop-only release is left out (see the apk check in Updates.kt)
        val json = """[
            {"tag_name":"v0.16.0","body":"New page","published_at":"2026-11-14T09:00:00Z","draft":false,"assets":[{"name":"muvyn.apk"}]},
            {"tag_name":"v0.15.9","body":"x","draft":true,"assets":[{"name":"muvyn.apk"}]},
            {"tag_name":"0.15.2","body":"Fix","published_at":"2026-11-13T09:00:00Z","assets":[{"name":"muvyn.apk"}]}]"""
        val list = parseReleases(json)
        assertEquals(listOf("0.16.0", "0.15.2"), list.map { it.version })
        assertEquals("New page", list[0].notes)
        assertEquals("2026-11-14T09:00:00Z", list[0].date)
    }

    @Test fun plainNotesDropMarkdownSymbols() {
        val md = "## What's new\n\n- **Storage** page\n* Fixed `Opus` export\n\n\n\nSee [the site](https://x.y/z)."
        assertEquals("What's new\n\n• Storage page\n• Fixed Opus export\n\nSee the site.", plainNotes(md))
    }

    @Test fun emptyNotesStayEmpty() = assertEquals("", plainNotes("  \n "))
}

package com.volvasight.muvyn.desktop.bot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BotRulesTest {
    private val file = File(Files.createTempDirectory("muvyn-rules").toFile(), "discord-bot-rules.json")
    private val rules = ServerRules(
        djRoles = listOf(Named("r1", "DJ")),
        djPeople = listOf(Named("u2", "Budi")),
        onlyChannels = listOf(Named("c1", "music"), Named("v1", "Jamming")),
    )
    private val owners = setOf("owner")

    @Test fun storeRoundTrip() {
        BotRulesStore(file).set("a", rules)
        assertEquals(rules, BotRulesStore(file).get("a"))
        BotRulesStore(file).set("a", ServerRules())
        assertEquals(ServerRules(), BotRulesStore(file).get("a"))
    }

    @Test fun changesBump() {
        val s = BotRulesStore(file)
        val before = s.changes.value
        s.set("a", rules)
        assertEquals(before + 1, s.changes.value)
    }

    @Test fun rulesArePerServer() {
        val s = BotRulesStore(file)
        s.set("a", rules)
        assertEquals(ServerRules(), s.get("b"))
        assertEquals(ServerRules(), BotRulesStore(file).get("b"))
    }

    @Test fun brokenFileReadsAsDefaults() {
        file.writeText("{not json")
        assertEquals(ServerRules(), BotRulesStore(file).get("a"))
    }

    @Test fun ownerIsAlwaysDj() = assertTrue(ServerRules().isDj("owner", emptySet(), owners))
    @Test fun roleDj() = assertTrue(rules.isDj("u9", setOf("r1"), owners))
    @Test fun personDj() = assertTrue(rules.isDj("u2", emptySet(), owners))
    @Test fun nobodyElse() {
        assertFalse(rules.isDj("u9", setOf("r7"), owners))
        assertFalse(ServerRules().isDj("u9", emptySet(), owners))
        assertFalse(rules.isDj("", emptySet(), owners))
    }

    @Test fun goneEntriesDontBlock() {
        // r-gone was deleted on the server; the others' checks don't change
        val withGone = rules.copy(djRoles = rules.djRoles + Named("r-gone", "Old DJ"))
        assertTrue(withGone.isDj("u9", setOf("r1"), owners))
        assertTrue(withGone.isDj("u2", emptySet(), owners))
        assertFalse(withGone.isDj("u9", setOf("r7"), owners))
    }

    @Test fun anyChannelAnswersAnywhere() = assertTrue(ServerRules().answersIn("x", setOf("x")))

    @Test fun emptyOnlyTheseAnswersAnywhere() {
        assertTrue(rules.answersIn("x", setOf("x", "y")))
        assertTrue(ServerRules(onlyChannels = emptyList()).answersIn("x", setOf("x")))
    }

    @Test fun onlyTheseRefusesOthers() {
        assertFalse(rules.answersIn("x", setOf("x", "c1")))
        assertTrue(rules.answersIn("c1", setOf("x", "c1")))
    }
}

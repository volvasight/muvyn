package com.volvasight.muvyn.ui.muvynwrapped

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.robolectric.Shadows.shadowOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.centerLeft
import androidx.compose.ui.test.centerRight
import androidx.compose.ui.test.percentOffset
import androidx.compose.ui.test.swipeLeft
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import com.volvasight.muvyn.data.db.ListenRow
import com.volvasight.muvyn.data.db.SongEntity
import com.volvasight.muvyn.data.muvynwrapped.CardId
import com.volvasight.muvyn.ui.theme.MusicTheme
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp")
class MuvynWrappedScreenTest {
    @get:Rule val rule = createComposeRule()
    private val today = LocalDate.of(2026, 11, 10)
    private fun ms(y: Int, m: Int, d: Int) = LocalDateTime.of(y, m, d, 12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun row(at: Long, id: String) = ListenRow(at, id, 200, false, SongEntity(id, "Song $id", "Artist $id", 200, null, null, null, null))

    @Before fun forgetProviderFolders() = forgetFileProviderFolders()

    private var show by mutableStateOf(true)
    private var index = 0
    private fun shell(vararg cards: CardId) {
        index = 0
        rule.setContent {
            MusicTheme {
                var i by remember { mutableIntStateOf(0) }
                StoryShell(cards.toList(), i, { i = it; index = it }) { Text(it.name) }
            }
        }
    }

    private fun screen(rows: List<ListenRow>) {
        val vm = MuvynWrappedViewModel(flowOf(rows), flowOf(emptyList()), { today })
        rule.setContent { MusicTheme { MuvynWrappedScreen(vm, {}, 0.dp) } }
    }

    @Test fun barHasOneSegmentPerShownCard() {
        shell(CardId.INTRO, CardId.TOP_SONG, CardId.SUN)
        rule.onAllNodesWithTag("segment").assertCountEquals(3)
    }

    @Test fun tapRightGoesToTheNextCardAndLeftBack() {
        shell(CardId.INTRO, CardId.TOP_SONG, CardId.SUN)
        rule.onNodeWithText("INTRO").assertIsDisplayed()
        rule.onNodeWithTag("tap").performTouchInput { click(centerRight) }
        rule.onNodeWithText("TOP_SONG").assertIsDisplayed()
        rule.onNodeWithTag("tap").performTouchInput { click(centerRight) }
        rule.onNodeWithTag("tap").performTouchInput { click(centerRight) }
        assertEquals(2, index)
        rule.onNodeWithTag("tap").performTouchInput { click(centerLeft) }
        rule.onNodeWithText("TOP_SONG").assertIsDisplayed()
    }

    @Test fun tapLeftOnTheFirstCardStays() {
        shell(CardId.INTRO, CardId.TOP_SONG)
        rule.onNodeWithTag("tap").performTouchInput { click(centerLeft) }
        rule.onNodeWithText("INTRO").assertIsDisplayed()
    }

    @Test fun noCardsShowsNotEnoughListeningYet() {
        screen((1..3).map { row(ms(2026, 5, it), "a$it") })
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Not enough listening yet").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("7 more plays to go").assertIsDisplayed()
    }

    @Test fun theTypeCardNameFollowsSettings() = runBlocking {
        val name = MutableStateFlow("")
        val vm = MuvynWrappedViewModel(flowOf((1..12).map { row(ms(2026, 5, it), "a$it") }), flowOf(emptyList()), { today }, name)
        val seen = mutableListOf<String?>()
        val job = launch(Dispatchers.Default) { vm.state.collect { seen.add(it?.name) } }
        withTimeout(5_000) { while (seen.lastOrNull() != "") delay(20) }
        name.value = "Ali"
        withTimeout(5_000) { while (seen.lastOrNull() != "Ali") delay(20) }
        job.cancel()
    }

    @Test fun nothingIsDecidedBeforeTheDataArrives() {
        // replay = 1: the emit below must not be lost (or block) if the view model has not
        // subscribed yet under load; before the emit there is still no data at all
        val rows = MutableSharedFlow<List<ListenRow>>(replay = 1)
        val vm = MuvynWrappedViewModel(rows, flowOf(emptyList()), { today })
        rule.setContent { MusicTheme { MuvynWrappedScreen(vm, {}, 0.dp) } }
        rule.waitForIdle()
        rule.onNodeWithText("Not enough listening yet").assertDoesNotExist()
        rule.runOnIdle { runBlocking { rows.emit(emptyList()) } }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Not enough listening yet").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun pickingAnotherPeriodChangesTheCards() {
        screen((1..12).map { row(ms(2025, 5, it), "a$it") } + (1..3).map { row(ms(2026, 5, it), "b$it") })
        // the newest period with a story is the default, so 2026 (3 plays) is passed over for 2025
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("segment").fetchSemanticsNodes().size == 5 }
        pick("2026")
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Not enough listening yet").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("7 more plays to go").assertIsDisplayed()
        // a pick always wins, back to 2025 and its story
        pick("2025")
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("segment").fetchSemanticsNodes().size == 5 }
    }

    @Test fun inJanuaryTheStoryOpensOnLastYear() {
        val vm = MuvynWrappedViewModel(flowOf((1..12).map { row(ms(2026, 5, it), "a$it") } + row(ms(2027, 1, 1), "n")), flowOf(emptyList()), { LocalDate.of(2027, 1, 2) })
        rule.setContent { MusicTheme { MuvynWrappedScreen(vm, {}, 0.dp) } }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("segment").fetchSemanticsNodes().size == 5 }
        rule.onNodeWithText("Not enough listening yet").assertDoesNotExist()
    }

    @Test fun oneMorePlayIsSingular() {
        screen((1..9).map { row(ms(2026, 5, it), "a$it") })
        rule.waitUntil(5_000) { rule.onAllNodesWithText("1 more play to go").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun anEndedPeriodDoesNotPromiseMorePlays() {
        screen((1..3).map { row(ms(2025, 5, it), "a$it") })
        pick("2025")
        rule.waitForIdle()
        rule.onNodeWithText("Not enough listening yet").assertIsDisplayed()
        rule.onAllNodesWithText("more play", substring = true).assertCountEquals(0)
    }

    private fun tapActions() = rule.onNodeWithTag("tap").fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions).orEmpty()
    private fun perform(label: String) = rule.runOnUiThread { assertTrue(tapActions().first { it.label == label }.action()) }

    @Test fun talkBackCanMoveBetweenCards() {
        shell(CardId.INTRO, CardId.TOP_SONG, CardId.SUN)
        assertEquals(listOf("Next card"), tapActions().map { it.label })
        rule.onNodeWithTag("tap").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Card 1 of 3"))
        perform("Next card")
        rule.waitForIdle()
        rule.onNodeWithText("TOP_SONG").assertIsDisplayed()
        assertEquals(listOf("Next card", "Previous card"), tapActions().map { it.label })
        rule.onNodeWithTag("tap").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Card 2 of 3"))
        perform("Previous card")
        rule.waitForIdle()
        rule.onNodeWithText("INTRO").assertIsDisplayed()
        assertEquals(listOf("Next card"), tapActions().map { it.label })
    }

    // 20 different songs over two months: intro, top song, hours, sun, age and type; no day, no months
    private val sixCards get() = (1..20).map { row(ms(2025, 5 + it / 11, it % 28 + 1), "a$it") }
    private val typeCard = "Share your card"

    /** Opens the period menu by its button and picks [label] in it. */
    private fun pick(label: String) {
        rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription("Choose period").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("Choose period").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(label).performClick()
    }

    /** Next page by a tap on the right, on the headline under the top row: never on a part with taps of its own. */
    private fun next() = rule.onNodeWithTag("tap").performTouchInput { click(percentOffset(.95f, .18f)) }

    private fun shareScreen(capture: suspend (Activity, CardId, MuvynWrappedState) -> Bitmap) {
        val vm = MuvynWrappedViewModel(flowOf(sixCards), flowOf(emptyList()), { today })
        rule.setContent { MusicTheme { MuvynWrappedScreen(vm, {}, 0.dp, capture = capture) } }
        pick("2025")
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("segment").fetchSemanticsNodes().size == 6 }
        repeat(5) { next(); rule.mainClock.advanceTimeBy(1_000) }
        rule.mainClock.advanceTimeBy(6_000)
    }

    private fun sent() = shadowOf(ApplicationProvider.getApplicationContext<Application>()).nextStartedActivity

    @Test fun shareOnTheTypePageSharesTheCard() {
        val ids = mutableListOf<CardId>()
        shareScreen { _, id, _ -> ids += id; Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888) }
        rule.onNodeWithText(typeCard).performClick()
        rule.waitUntil(5_000) { ids.size == 1 }
        assertEquals(listOf(CardId.TYPE), ids)
        rule.waitUntil(5_000) { sent() != null }
    }

    @Test fun shareShowsWorkingStateAndIgnoresSecondTap() {
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        shareScreen { _, _, _ -> calls++; gate.await(); Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888) }
        rule.onNodeWithText(typeCard).performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Making your card picture…").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(typeCard).assertHeightIsAtLeast(48.dp)
        rule.mainClock.advanceTimeBy(2_000)
        rule.onNodeWithText(typeCard).performClick()
        assertEquals(1, calls)
        gate.complete(Unit)
        rule.waitUntil(5_000) { sent() != null }
    }

    @Test fun aFailedCaptureShowsAPlainMessageAndSharesNothing() {
        shareScreen { _, _, _ -> error("stalled") }
        rule.onNodeWithText(typeCard).performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText(FAILED).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(typeCard).assertIsEnabled()
        assertNull(sent())
    }

    @Test fun aTimedOutCaptureShowsTheMessageAndSharesNothing() {
        shareScreen { _, _, _ -> withTimeout(1) { awaitCancellation() } }
        rule.onNodeWithText(typeCard).performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText(FAILED).fetchSemanticsNodes().isNotEmpty() }
        assertNull(sent())
    }

    @Test fun leavingTheScreenCancelsTheShare() {
        val gate = CompletableDeferred<Unit>()
        var cancelled = false
        var started = false
        show = true
        val vm = MuvynWrappedViewModel(flowOf(sixCards), flowOf(emptyList()), { today })
        rule.setContent { MusicTheme { if (show) MuvynWrappedScreen(vm, {}, 0.dp, capture = { _, _, _ -> try { started = true; gate.await(); Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888) } catch (e: CancellationException) { cancelled = true; throw e } }) } }
        pick("2025")
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("segment").fetchSemanticsNodes().size == 6 }
        repeat(5) { next(); rule.mainClock.advanceTimeBy(1_000) }
        rule.mainClock.advanceTimeBy(6_000)
        rule.onNodeWithText(typeCard).performClick()
        rule.waitUntil(5_000) { started }
        rule.runOnIdle { show = false }
        rule.mainClock.advanceTimeBy(500)
        rule.waitForIdle()
        assertTrue(cancelled)
        assertNull(sent())
    }

    @Test fun aTapOnAPartWithItsOwnTapsStaysOnThePage() {
        var taps = 0
        rule.setContent {
            MusicTheme {
                var i by remember { mutableIntStateOf(0) }
                StoryShell(listOf(CardId.INTRO, CardId.TOP_SONG), i, { i = it; index = it }) {
                    Box(Modifier.fillMaxSize()) {
                        Text(it.name)
                        Box(Modifier.align(Alignment.CenterEnd).size(120.dp).ix().clickable { taps++ }.testTag("own"))
                    }
                }
            }
        }
        rule.onNodeWithTag("own").performClick()
        assertEquals(1, taps)
        assertEquals(0, index)
        // a swipe that starts on it is its own too
        rule.onNodeWithTag("own").performTouchInput { swipeLeft() }
        assertEquals(0, index)
        rule.onNodeWithText("INTRO").assertIsDisplayed()
    }

    @Test fun aSwipeLeftGoesOn() {
        shell(CardId.INTRO, CardId.TOP_SONG)
        rule.onNodeWithTag("tap").performTouchInput { swipeLeft() }
        rule.onNodeWithText("TOP_SONG").assertIsDisplayed()
    }

    @Test fun theShareRowWaitsOnThePageThatAsks() {
        var asking by mutableStateOf(true)
        rule.setContent {
            MusicTheme {
                var i by remember { mutableIntStateOf(1) }
                StoryShell(listOf(CardId.INTRO, CardId.TOP_SONG, CardId.DAY), i, { i = it }, onShare = {}) {
                    Ink(it, Color.White, waiting = it == CardId.TOP_SONG && asking)
                    Text(it.name)
                }
            }
        }
        rule.onNodeWithText("Share").assertDoesNotExist()
        asking = false
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithText("Share").assertIsDisplayed()
    }
}

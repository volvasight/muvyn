package com.volvasight.muvyn.ui.muvynwrapped

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.volvasight.muvyn.data.ThemeMode
import com.volvasight.muvyn.data.TopSong
import com.volvasight.muvyn.data.hourName
import com.volvasight.muvyn.data.db.SongEntity
import com.volvasight.muvyn.data.muvynwrapped.ArtistShare
import com.volvasight.muvyn.data.muvynwrapped.MonthTop
import com.volvasight.muvyn.data.muvynwrapped.ObsessionDay
import com.volvasight.muvyn.data.muvynwrapped.WrappedPeriod
import com.volvasight.muvyn.data.muvynwrapped.ageStats
import com.volvasight.muvyn.data.muvynwrapped.stats
import com.volvasight.muvyn.ui.theme.MusicTheme
import com.volvasight.muvyn.ui.theme.contrast
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.foundation.layout.width
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.YearMonth

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h780dp")
class CardsTest {
    @get:Rule val rule = createComposeRule()
    private fun show(mode: ThemeMode = ThemeMode.DARK, card: @Composable () -> Unit) = rule.setContent { MusicTheme(mode) { card() } }
    private fun song(id: String, title: String = "Song $id") = SongEntity(id, title, "Artist $id - Topic", 180, null, null, null, null)
    private val top = TopSong(song("s", "So Easy (To Fall In Love)"), 49 * 180L, 49)
    private val runnersUp = listOf(TopSong(song("b"), 3000, 20), TopSong(song("c"), 2000, 12), TopSong(song("d"), 1000, 9), TopSong(song("e"), 500, 3))
    private val months = listOf(
        MonthTop(YearMonth.of(2026, 9), song("c"), 6), MonthTop(YearMonth.of(2026, 10), song("b"), 8), MonthTop(YearMonth.of(2026, 11), top.song, 30),
    )

    @Test fun introSaysTheYearAndGreetsByName() {
        show { IntroCard(stats(plays = 40), "Ali", still = true) }
        rule.onNodeWithText("2026,\nplayed\nback.").assertIsDisplayed()
        rule.onNodeWithText("Hi Ali. Let's unpack your year.").assertIsDisplayed()
        rule.onNodeWithText("Hold the sun to start").assertIsDisplayed()
    }

    @Test fun greetingAndLeadsFollowThePeriod() {
        val year = WrappedPeriod(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31), "2026")
        val last = WrappedPeriod(LocalDate.of(2025, 11, 1), LocalDate.of(2026, 10, 31), "Last 12 months")
        val all = WrappedPeriod(LocalDate.of(2024, 1, 1), LocalDate.of(2026, 10, 31), "All time")
        assertEquals("Let's unpack your year.", greeting("", year))
        assertEquals("Hi Ali. Let's unpack your year.", greeting("Ali", last))
        assertEquals(listOf("2026,", "Your last 12\u00A0months,", "Everything,"), listOf(year, last, all).map(::introLead))
        assertEquals(listOf("You gave 2026 ", "Twelve months, ", "All told, "), listOf(year, last, all).map(::hoursLead))
    }

    @Test fun picksAreTheTopSongAndTheNextThree() {
        val s = stats(plays = 400, topSong = top, played = listOf(top) + runnersUp)
        val p = picks(s)
        assertEquals(setOf("s", "b", "c", "d"), p.map { it.song.id }.toSet())
        assertEquals(p, picks(s))
        assertEquals(listOf("s"), picks(stats(plays = 40, topSong = top)).map { it.song.id })
    }

    @Test fun aWrongPickNamesTheMonthItRan() {
        val s = stats(plays = 400, topSong = top, played = listOf(top) + runnersUp, months = months)
        assertEquals("That one ran October. Close, but no.", wrongLine(s, runnersUp[0], 0))
        assertEquals("September called. It wants its song back.", wrongLine(s, runnersUp[1], 1))
        assertEquals("Good guess. Not this one.", wrongLine(s, runnersUp[2], 2))
    }

    @Test fun paceReadsRight() {
        assertEquals("More than one a day.", pace(49, 29))
        assertEquals("One a day.", pace(30, 30))
        assertEquals("About one every 3 days.", pace(10, 30))
    }

    @Test fun topSongAsksFirstAndTheRightPickRevealsIt() {
        val s = stats(plays = 400, topSong = top, played = listOf(top) + runnersUp, months = months)
        show { TopSongCard(s) }
        rule.onNodeWithText("One song ran your year.").assertIsDisplayed()
        rule.onNodeWithText("Song b").performClick()
        rule.onNodeWithText("That one ran October. Close, but no.").assertIsDisplayed()
        rule.onNodeWithText("So Easy (To Fall In Love)").performClick()
        rule.onNodeWithText("You couldn't leave this one alone.").assertIsDisplayed()
        // the count is said once, in the line under the title
        rule.onNodeWithText("49").assertDoesNotExist()
        rule.onNodeWithText("49 plays in", substring = true).assertIsDisplayed()
    }

    @Test fun theTopSongPictureIsTheAnswer() {
        val s = stats(plays = 400, topSong = top, played = listOf(top) + runnersUp)
        rule.setContent { MusicTheme(ThemeMode.DARK) { Box(Modifier.size(360.dp, 560.dp)) { TopSongCard(s, still = true) } } }
        rule.onNodeWithText("You couldn't leave this one alone.").assertIsDisplayed()
        rule.onNodeWithTag("top_cover").assertHeightIsAtLeast(180.dp)
        rule.onNodeWithText("49 plays", substring = true).assertIsDisplayed()
    }

    private val day = ObsessionDay(top.song, LocalDate.of(2026, 11, 16), 16, List(16) { 15f + it / 2f })

    @Test fun daySaysWhenItStartedAndEnded() {
        show { DayCard(stats(plays = 400, obsession = day), still = true) }
        rule.onNodeWithText("16 November was your So Easy day.").assertIsDisplayed()
        rule.onNodeWithText("You played it 16 times that day.").assertIsDisplayed()
        rule.onNodeWithText("First just after 3 p.m., last around 10:30 p.m.").assertIsDisplayed()
    }

    @Test fun theDayOpensOnItsEndEvenWithMotion() {
        show { DayCard(stats(plays = 400, obsession = day)) }
        rule.onNodeWithText("16", substring = false).assertIsDisplayed()
        assertEquals("You played it once that day.", dayTimes(1))
        assertEquals("So Easy", plainTitle("So Easy (To Fall In Love)"))
        assertEquals("Paper", plainTitle("Paper - Live"))
        assertEquals("(Untitled)", plainTitle("(Untitled)"))
    }

    @Test fun hoursSayTheTotalAndOfferTheCovers() {
        val s = stats(plays = 900, seconds = 48 * 3600L, topSong = top, played = listOf(top) + runnersUp, daySeconds = List(365) { 3600L })
        show { HoursCard(s, still = true) }
        rule.onNodeWithText("You gave 2026 48 hours.").assertIsDisplayed()
        rule.onNodeWithText(stackHint(5)).assertIsDisplayed()
    }

    @Test fun bigCountsHaveThousandsSeparators() {
        show { HoursCard(stats(plays = 4000, seconds = 1240 * 3600L, daySeconds = List(365) { 3600L }), still = true) }
        rule.onNodeWithText("1,240 hours.", substring = true).assertIsDisplayed()
    }

    @Test fun theHoursPageFloatsTheNineMostPlayed() {
        assertEquals("Your nine most played. Tap one.", stackHint(9))
        assertEquals("Your most played. Tap it.", stackHint(1))
        val many = listOf(top) + List(20) { TopSong(song("x$it"), 100L - it, 1) }
        show { HoursCard(stats(plays = 900, seconds = 48 * 3600L, topSong = top, played = many, daySeconds = List(365) { 3600L }), still = true) }
        rule.onAllNodesWithTag("hours_cover").assertCountEquals(9)
        rule.onNodeWithText("Your nine most played. Tap one.").assertIsDisplayed()
    }

    @Test fun tappingACoverNamesItsSong() {
        val s = stats(plays = 400, seconds = 40 * 3600L, topSong = top, played = listOf(top) + runnersUp)
        show { HoursCard(s, still = true) }
        rule.onNodeWithContentDescription(top.song.title).performClick()
        rule.onNodeWithContentDescription(top.song.title).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Picked"))
        rule.onNodeWithText("49 plays, your song of the year", substring = true).assertIsDisplayed()
    }

    private val afternoon = List(24) { if (it == 15) 5 * 3600L else 600L }

    @Test fun theSkyRestsAtTheBusiestHour() {
        show { SunCard(stats(plays = 40, seconds = 9000, hours = afternoon, nightShare = .13f), still = true) }
        rule.onNodeWithText("You're an afternoon person.").assertIsDisplayed()
        rule.onNodeWithText("3 p.m. is your hour. About 5 hours of music landed right there.").assertIsDisplayed()
        rule.onNodeWithText("13% of your plays started between midnight and 5 a.m. We see you.").assertIsDisplayed()
        rule.onNodeWithText("your hour").assertIsDisplayed()
    }

    @Test fun skyLinesAndColours() {
        val s = stats(plays = 40, hours = afternoon)
        assertEquals("9 a.m., the morning: 10 minutes of music this year.", skyLine(s, 9, 15))
        assertEquals("a" to "morning", personWord(8))
        assertEquals("an" to "evening", personWord(19))
        assertEquals("about an hour", aboutTime(70))
        assertEquals(Color(0xFF1D1813), skyInk(12f))
        assertEquals(Color(0xFFF2F3F5), skyInk(23f))
        assertNotEquals(skyAt(3f), skyAt(13f))
        assertEquals(skyAt(0f), skyAt(24f))
    }

    @Test fun monthsOpenTheChangeMonth() {
        val s = stats(plays = 400, months = months).copy(changeMonth = YearMonth.of(2026, 10))
        show { MonthsCard(s, still = true) }
        rule.onNodeWithText("Your year, one month at a time.").assertIsDisplayed()
        rule.onNodeWithText("your taste flipped here").assertIsDisplayed()
        rule.onNodeWithText("October").assertIsDisplayed()
        rule.onNodeWithText("November").assertIsDisplayed()
    }

    @Test fun twelveMonthsFit() {
        val m = List(12) { MonthTop(YearMonth.of(2026, it + 1), song("m$it"), 5) }
        rule.setContent { MusicTheme(ThemeMode.DARK) { Box(Modifier.size(360.dp, 560.dp)) { MonthsCard(stats(plays = 400, months = m), still = true) } } }
        listOf("January", "June", "December").forEach { assertTrue(it, rule.onNodeWithText(it).getBoundsInRoot().bottom <= 560.dp) }
    }

    @Test fun moreThanTwelveMonthsKeepTheChangeMonth() {
        val m = List(20) { MonthTop(YearMonth.of(2025, 1).plusMonths(it.toLong()), top.song, 5) }
        assertEquals(m.takeLast(12), shownMonths(m, null))
        assertEquals(m.subList(3, 15), shownMonths(m, m[3].month))
        assertEquals(m.take(3), shownMonths(m.take(3), m[1].month))
    }

    private fun aged() = ageStats(2014, 1990, 40, 40).copy(years = List(30) { 2020 + it % 6 } + List(10) { 1990 + it })

    @Test fun ageIsACertificate() {
        show { AgeCard(stats(plays = 400, age = aged()), 40, 0, "Ali", still = true) }
        rule.onNodeWithText("Your music sounds like 2014.").assertIsDisplayed()
        rule.onNodeWithText("CERTIFICATE OF LISTENING AGE").assertIsDisplayed()
        rule.onNodeWithText("Ali").assertIsDisplayed()
        rule.onNodeWithText("26").assertIsDisplayed()
        rule.onNodeWithText("1990").assertIsDisplayed()
        rule.onNodeWithText("2020s").assertIsDisplayed()
        rule.onNodeWithText("Song years from MusicBrainz").assertIsDisplayed()
    }

    @Test fun ageWaitsForSongYears() {
        show { AgeCard(stats(plays = 400, age = ageStats(songsWithYear = 4, songsTotal = 30, unchecked = 26)), 4, 26, still = true) }
        rule.onNodeWithText("How old is your music?").assertIsDisplayed()
        rule.onNodeWithText("Checking song years: 4 of 30").assertIsDisplayed()
        rule.onNodeWithTag("years_progress").assertIsDisplayed()
    }

    @Test fun decadesAreNamedShort() {
        assertEquals("90s", decadeName(1990))
        assertEquals("2020s", decadeName(2020))
        assertEquals(2020, topDecade(listOf(2021, 2022, 1999)))
    }

    @Test fun theTypeCardShowsTheTitleAndTheName() {
        val s = stats(plays = 400, seconds = 48 * 3600L, hours = afternoon, topSong = top, topArtist = ArtistShare("Olivia Dean", .2f), longestStreak = 11)
        show { TypeCard(s, "Ali", still = true) }
        // the picture is the card alone, without the line above it
        assertEquals("Ali, this is you.", typeLead("Ali"))
        rule.onNodeWithText("Ali, this is you.").assertDoesNotExist()
        rule.onNodeWithText("The Afternoon Regular").assertIsDisplayed()
        rule.onNodeWithText("1 of 1").assertIsDisplayed()
        assertEquals(
            listOf("Top artist" to "Olivia Dean", "Listened" to "48 hours", "Busiest hour" to "3 p.m.", "Songs played" to "400", "Longest run" to "11 days"),
            cardFacts(s),
        )
    }

    @Test fun aCardSavedTurnedOverIsPicturedFromTheBack() {
        show { TypeCard(stats(plays = 400, hours = afternoon, topSong = top), "", still = true, back = true) }
        rule.onNodeWithText("Same time next year?").assertIsDisplayed()
    }

    @Test fun theSkyIsPicturedAtTheHourItShowed() {
        show { SunCard(stats(plays = 40, seconds = 9000, hours = afternoon, nightShare = .13f), still = true, hour = 2f) }
        rule.onNodeWithTag("sky").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, hourName(2)))
    }

    @Test fun theCardTurnsOverToTheYear() {
        show { TypeCard(stats(plays = 400, hours = afternoon, topSong = top), "") }
        rule.onNodeWithText("This is you.").assertIsDisplayed()
        // it turns over once by itself
        rule.mainClock.advanceTimeBy(6_000)
        rule.onNodeWithText("Same time next year?").assertIsDisplayed()
        // a tap on the card itself turns it back
        rule.onNodeWithContentDescription("Turn your card over").performClick()
        rule.mainClock.advanceTimeBy(1_500)
        rule.onNodeWithText("1 of 1").assertIsDisplayed()
    }

    @Test fun aHeadlineShrinksRatherThanBreakAWord() {
        rule.setContent { MusicTheme(ThemeMode.DARK) { Box(Modifier.width(200.dp)) { Headline("Everything,", style = h(74f)) } } }
        val lines = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText("Everything,").performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(lines) }
        assertEquals(1, lines.single().lineCount)
    }

    @Test fun theStoryFollowsTheLightTheme() {
        var bg = Color.Unspecified; var ink = Color.Unspecified; var soft = Color.Unspecified; var accent = Color.Unspecified
        rule.setContent {
            MusicTheme(ThemeMode.LIGHT) {
                StoryTheme { MaterialTheme.colorScheme.let { bg = it.background; ink = it.onBackground; soft = it.onSurfaceVariant; accent = it.primary } }
            }
        }
        rule.waitForIdle()
        assertTrue(bg.red > .9f)
        assertTrue(contrast(ink, bg) >= 4.5f)
        assertTrue(contrast(soft, bg) >= 4.5f)
        assertTrue(contrast(accent, bg) >= 4.5f)
        // the cream page keeps its own ink in both themes
        assertTrue(contrast(CreamInk, Cream) >= 7f)
        assertTrue(contrast(Color(0xFF6D6256).compositeOver(Cream), Cream) >= 4.5f)
    }
}

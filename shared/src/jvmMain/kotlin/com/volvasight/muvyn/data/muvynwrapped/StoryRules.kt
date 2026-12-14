package com.volvasight.muvyn.data.muvynwrapped

import com.volvasight.muvyn.data.hourKind
import com.volvasight.muvyn.data.hourName
import java.time.LocalDate
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

enum class ListenerType(val title: String) {
    NIGHT_REPLAYER("The 3 a.m. Replayer"),
    TIME_TRAVELLER("The Time Traveller"),
    STREAK_KEEPER("The Streak Keeper"),
    EXPLORER("The Explorer"),
    LOYALIST("The Loyalist"),
    MARATHONER("The Marathoner"),
    EARLY_BIRD("The Early Bird"),
    REGULAR("The Regular"),
}

private fun peakHour(s: MuvynWrappedStats) = s.hours.indices.maxByOrNull { s.hours[it] } ?: 0
private fun pct(x: Float) = (x * 100).roundToInt()
private fun longestDayHours(s: MuvynWrappedStats) = (s.daySeconds.maxOrNull() ?: 0L) / 3600.0

fun listenerType(s: MuvynWrappedStats): ListenerType = when {
    s.nightShare >= 1f / 3 && s.replayedSongs >= 5 -> ListenerType.NIGHT_REPLAYER
    s.age.typicalYear?.let { s.period.to.year - it >= 25 } == true -> ListenerType.TIME_TRAVELLER
    s.longestStreak >= 30 -> ListenerType.STREAK_KEEPER
    // the log has a start of its own, so "new" only means something with history before the period
    s.firstListenEver?.let { it <= s.period.from.minusDays(30) } == true && s.newSongs * 2 > s.songs -> ListenerType.EXPLORER
    (s.topArtist?.share ?: 0f) >= 1f / 3 -> ListenerType.LOYALIST
    longestDayHours(s) > 8 -> ListenerType.MARATHONER
    s.earlyShare > 0.5f -> ListenerType.EARLY_BIRD
    else -> ListenerType.REGULAR
}

fun typeTitle(s: MuvynWrappedStats): String {
    val t = listenerType(s)
    return if (t == ListenerType.REGULAR) "The ${hourKind(peakHour(s))} Regular" else t.title
}

/** "1,240": a count, with thousands separators. Years are not counts and stay "1998". */
private fun num(n: Int) = "%,d".format(Locale.US, n)

private fun count(n: Int, word: String) = "${num(n)} ${if (n == 1) word else word + "s"}"

/** "You replayed N of them" that still reads right for 0 and 1. */
private fun replayedOfThem(n: Int) = if (n == 0) "You never replayed any of them." else "You replayed ${num(n)} of them."

fun typeFacts(s: MuvynWrappedStats, type: ListenerType): List<String> {
    val busiest = "Your busiest hour was ${hourName(peakHour(s))}".let { if (it.endsWith(".")) it else "$it." }
    val dayHours = "%.1f".format(Locale.US, longestDayHours(s))
    val playedInAll = "You played ${count(s.plays, "song")} in total."
    return when (type) {
        ListenerType.NIGHT_REPLAYER -> listOf(
            "${pct(s.nightShare)}% of your plays started between midnight and 5 a.m.",
            if (s.replayedSongs == 0) "You never replayed a song." else "You replayed ${count(s.replayedSongs, "song")}.",
            busiest,
        )
        ListenerType.TIME_TRAVELLER -> listOf(
            "A typical song of yours came out in ${s.age.typicalYear ?: "an unknown year"}.",
            "Release years are known for ${num(s.age.songsWithYear)} of ${count(s.age.songsTotal, "song")}.",
            s.age.oldestYear?.let { "Your oldest song is from $it." } ?: "Your listening age is ${s.age.age ?: 0}.",
        )
        ListenerType.STREAK_KEEPER -> listOf(
            "You listened ${count(s.longestStreak, "day")} in a row.",
            playedInAll,
            "Your longest day was $dayHours hours of music.",
        )
        ListenerType.EXPLORER -> listOf(
            "${num(s.newSongs)} of ${count(s.songs, "song")} ${if (s.newSongs == 1) "was" else "were"} new to you.",
            "That is ${if (s.songs == 0) 0 else pct(s.newSongs.toFloat() / s.songs)}% fresh music.",
            when (s.replayedSongs) {
                0 -> "None of your songs got a replay."
                else -> "Only ${count(s.replayedSongs, "song")} got a replay."
            },
        )
        ListenerType.LOYALIST -> listOf(
            "${s.topArtist?.name ?: "One artist"} took ${pct(s.topArtist?.share ?: 0f)}% of your listening.",
            "You played ${count(s.songs, "different song")} in total.",
            replayedOfThem(s.replayedSongs),
        )
        ListenerType.MARATHONER -> listOf(
            "Your longest day was $dayHours hours of music.",
            "In all you listened for ${count((s.seconds / 3600).toInt(), "hour")}.",
            playedInAll,
        )
        ListenerType.EARLY_BIRD -> listOf(
            "${pct(s.earlyShare)}% of your plays started before 9 a.m.",
            busiest,
            playedInAll,
        )
        ListenerType.REGULAR -> listOf(
            busiest,
            "You played ${count(s.plays, "song")}.",
            "That was ${count(s.songs, "different song")}, and " + when (s.replayedSongs) {
                0 -> "none came back."
                else -> "${num(s.replayedSongs)} came back."
            },
        )
    }
}

enum class CardId { INTRO, TOP_SONG, HOURS, AGE, DAY, MONTHS, SUN, TYPE }

/** The order the story tells its pages in; [CardId]'s own order stays put for anything keyed on it. */
val storyOrder = listOf(CardId.INTRO, CardId.TOP_SONG, CardId.DAY, CardId.HOURS, CardId.SUN, CardId.MONTHS, CardId.AGE, CardId.TYPE)

fun shownCards(s: MuvynWrappedStats): List<CardId> {
    val a = s.age
    val ageShown = a.songsWithYear >= 20 || (a.unchecked > 0 && a.songsWithYear + a.unchecked >= 20)
    val shown = storyOrder.filter {
        when (it) {
            CardId.INTRO, CardId.SUN, CardId.TYPE -> s.plays >= 1
            CardId.TOP_SONG -> s.plays >= 10 && s.topSong != null
            CardId.HOURS -> s.plays >= 10
            CardId.AGE -> ageShown
            CardId.DAY -> (s.obsession?.plays ?: 0) >= 8
            CardId.MONTHS -> s.months.size >= 3
        }
    }
    return if (shown.size < 4) emptyList() else shown
}

fun morePlaysNeeded(s: MuvynWrappedStats): Int = max(1, 10 - s.plays)

/**
 * The "your Muvyn Wrapped is ready" card: once a year, on the first open on or after 1 December, and only when that year's story
 * has something to show. [shownYear] is the last year it was shown for.
 */
fun recapCardDue(today: LocalDate, shownYear: Int, hasStory: Boolean): Boolean =
    today.monthValue == 12 && shownYear < today.year && hasStory

/** After the card, a small year button on Home leads to the story until the end of January: the year it shows, or null. */
fun recapButtonYear(today: LocalDate, shownYear: Int): Int? = when {
    shownYear == today.year && today.monthValue == 12 -> shownYear
    shownYear == today.year - 1 && today.monthValue == 1 -> shownYear
    else -> null
}

/** "just after 7 a.m.", "around 3:30 p.m.", "just before midnight": hour [h] of a day, said loosely. */
fun timePhrase(h: Float): String {
    val m = (h * 60).roundToInt() % 1440
    val hh = m / 60
    val mm = m % 60
    fun name(x: Int) = when { x % 24 == 0 -> "midnight"; x == 12 -> "noon"; x < 12 -> "$x a.m."; else -> "${x - 12} p.m." }
    return when {
        mm < 10 -> "just after ${name(hh)}"
        mm < 20 -> "a little after ${name(hh)}"
        mm < 40 -> if (hh == 0 || hh == 12) "around half past ${name(hh)}" else "around ${if (hh % 12 == 0) 12 else hh % 12}:30 ${if (hh < 12) "a.m." else "p.m."}"
        mm < 50 -> "a little before ${name(hh + 1)}"
        else -> "just before ${name(hh + 1)}"
    }
}

/** "First around 3:30 p.m., last just before midnight." from the start hours of one day's plays. */
fun daySpan(starts: List<Float>): String {
    if (starts.isEmpty()) return ""
    val first = timePhrase(starts.min())
    val last = timePhrase(starts.max())
    // a phrase ending in "a.m." or "p.m." already has its full stop
    fun end(t: String) = if (t.endsWith('.')) t else "$t."
    return if (starts.size == 1 || first == last) end("${if (starts.size == 1) "Just once" else "All of them"}, $first")
    else end("First $first, last $last")
}

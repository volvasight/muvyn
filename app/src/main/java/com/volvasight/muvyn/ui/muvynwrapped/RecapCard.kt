package com.volvasight.muvyn.ui.muvynwrapped

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import com.volvasight.muvyn.data.db.ListenRow
import com.volvasight.muvyn.data.db.SongYearEntity
import com.volvasight.muvyn.data.muvynwrapped.calendarYear
import com.volvasight.muvyn.data.muvynwrapped.shownCards
import com.volvasight.muvyn.data.muvynwrapped.muvynWrappedStats
import com.volvasight.muvyn.ui.components.rememberStill
import com.volvasight.muvyn.ui.theme.isDark
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

/** Whether [year]'s story has a page to show, read once from the log. */
suspend fun storyReady(listens: Flow<List<ListenRow>>, years: Flow<List<SongYearEntity>>, year: Int, today: LocalDate): Boolean = withContext(Dispatchers.Default) {
    val rows = listens.first()
    val withYear = years.first()
    val yearMap = withYear.mapNotNull { r -> r.year?.let { r.songId to it } }.toMap()
    shownCards(muvynWrappedStats(rows, yearMap, calendarYear(year, today), ZoneId.systemDefault(), withYear.map { it.songId }.toSet())).isNotEmpty()
}

/**
 * "Your Muvyn Wrapped is ready": a card in the middle of Home, which is softly blurred behind it (tinted only, on phones that
 * can't blur). Dig in, or a tap on the card, grows the card into the story's first page and then opens the story; Later, a tap
 * outside or Back puts it away.
 */
@Composable
fun RecapCard(name: String, year: Int, haze: HazeState, onOpen: () -> Unit, onLater: () -> Unit) {
    val dark = isDark()
    val still = rememberStill()
    val veil = if (dark) Color(0x61050506) else Color(0x6BF4F5F7)
    val sheet = if (dark) Color(0xFF141518) else Color.White
    // the story's first page: the colour the card grows into
    val story = if (dark) Color(0xFF0B0B0C) else Color(0xFFF4F5F7)
    val ink = MaterialTheme.colorScheme.onSurface
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    val accent = MaterialTheme.colorScheme.primary
    val show = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(show) { show.animateTo(1f, tween(350)) }
    val grow = remember { Animatable(0f) }
    var card by remember { mutableStateOf<Rect?>(null) }
    var growing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun dig() {
        if (growing) return
        if (still) { onOpen(); return }
        growing = true
        scope.launch { grow.animateTo(1f, tween(520, easing = Ease)); onOpen() }
    }
    BackHandler(enabled = !growing) { onLater() }
    BoxWithConstraints(Modifier.fillMaxSize().semantics { paneTitle = "Your Muvyn Wrapped is ready" }) {
        // Home behind, blurred a little and veiled; a tap here is Later
        Box(
            Modifier.fillMaxSize().graphicsLayer { alpha = show.value }
                .hazeEffect(haze) { style = HazeStyle(backgroundColor = story, tint = HazeTint(veil), blurRadius = 6.dp) }
                .clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Later") { if (!growing) onLater() },
        )
        Column(
            Modifier.align(Alignment.Center).padding(horizontal = 20.dp).fillMaxWidth()
                .graphicsLayer { alpha = show.value * (1f - grow.value); val k = .94f + .06f * show.value; scaleX = k; scaleY = k }
                .onGloballyPositioned { card = it.boundsInParent() }
                .clip(RoundedCornerShape(26.dp)).background(sheet)
                .clickable(onClickLabel = "Open your Muvyn Wrapped") { dig() }
                .padding(start = 22.dp, end = 22.dp, top = 22.dp, bottom = 18.dp),
        ) {
            if (name.isNotEmpty()) Text("Hi $name.", color = soft, style = plain(16, 22))
            Text(
                buildAnnotatedString { append("You've been cooking all "); withStyle(SpanStyle(color = accent)) { append("$year.") } },
                Modifier.padding(top = 6.dp), ink, style = plain(30, 33, FontWeight.ExtraBold).copy(letterSpacing = (-1.05).sp),
            )
            Text("Your Muvyn Wrapped is ready.", Modifier.padding(top = 8.dp), ink, style = plain(17, 23))
            Row(Modifier.fillMaxWidth().padding(top = 22.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Button({ dig() }, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 24.dp)) {
                    Text("Dig in", style = plain(16, 22, FontWeight.ExtraBold))
                }
                TextButton({ if (!growing) onLater() }, Modifier.heightIn(min = 48.dp)) { Text("Later", color = soft, style = plain(15, 20, FontWeight.Bold)) }
            }
        }
        // the card's box grows to fill the screen in the story's colour, then the story opens under it
        val from = card
        if (growing && from != null) {
            val d = LocalDensity.current
            val p = grow.value
            val x = with(d) { lerp(from.left.toDp(), 0.dp, p) }
            val y = with(d) { lerp(from.top.toDp(), 0.dp, p) }
            val w = with(d) { lerp(from.width.toDp(), maxWidth, p) }
            val h = with(d) { lerp(from.height.toDp(), maxHeight, p) }
            Box(Modifier.offset(x, y).size(w, h).clip(RoundedCornerShape(lerp(26.dp, 0.dp, p))).background(lerpColor(sheet, story, p)))
        }
    }
}

private fun lerpColor(a: Color, b: Color, t: Float) = androidx.compose.ui.graphics.lerp(a, b, t)

/** The small year button beside Settings on Home, after the card: back into the story until the end of January. */
@Composable
fun RecapYearButton(year: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.size(48.dp).clip(CircleShape).clickable(onClick = onClick).semantics { contentDescription = "Your $year, played back" },
        Alignment.Center,
    ) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surface), Alignment.Center) {
            Text("$year", color = MaterialTheme.colorScheme.primary, style = plain(13, 16, FontWeight.ExtraBold))
        }
    }
}


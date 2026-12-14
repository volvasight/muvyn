package com.volvasight.muvyn.ui.muvynwrapped

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.volvasight.muvyn.data.hourName
import com.volvasight.muvyn.data.muvynwrapped.CardId
import com.volvasight.muvyn.data.muvynwrapped.MuvynWrappedStats
import com.volvasight.muvyn.data.muvynwrapped.typeTitle
import com.volvasight.muvyn.ui.components.CoverArt
import com.volvasight.muvyn.ui.listening.count
import com.volvasight.muvyn.ui.listening.rememberNoMotion
import com.volvasight.muvyn.ui.theme.Albert
import kotlinx.coroutines.delay
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

// 8 TYPE: a collectible card in the top song's colours that floats, catches the light and turns over to the summary

private val Paper = Color(0xFFFBF6EE)
private val PaperInk = Color(0xFF1D1813)
private val PaperSoft = Color(0xFF6D6256)
private val Signed = Color(0xFF6D3A3A)
internal val FoilColours = listOf(Color(0xFFFFD9B8), Color(0xFFB9E3FF), Color(0xFFFFE6F0), Color(0xFFD9FFE9), Color(0xFFFFD9B8))

/** The card front's four colours, light to dark, from the top song's cover colour; the mockup's when there is none yet. */
internal fun cardColours(tint: Color?): List<Color> =
    tint?.let { listOf(lerp(it, Color.White, .62f), lerp(it, Color.White, .35f), it, lerp(it, Color.Black, .55f)) }
        ?: listOf(Color(0xFFE2A988), Color(0xFFB8665F), Color(0xFF6E3446), Color(0xFF24121C))

/** The facts on the card's back, each only when it is known. */
internal fun cardFacts(s: MuvynWrappedStats): List<Pair<String, String>> = listOfNotNull(
    s.topArtist?.let { "Top artist" to it.name },
    "Listened" to amount(s.seconds),
    s.age.age?.let { "Listening age" to "$it" },
    "Busiest hour" to hourName(s.hours.indices.maxByOrNull { s.hours[it] } ?: 0),
    "Songs played" to count(s.plays),
    "Longest run" to "${count(s.longestStreak)} ${if (s.longestStreak == 1) "day" else "days"}",
)

/** "Ali, this is you." */
internal fun typeLead(name: String) = if (name.isEmpty()) "This is you." else "$name, this is you."

@Composable
/** [back]: start on the back, as the picture of a card that was turned over when saved. */
internal fun TypeCard(s: MuvynWrappedStats, name: String = "", still: Boolean = false, back: Boolean = false) {
    val calm = still || rememberNoMotion()
    key(s.period, calm) { Type(s, name, calm, still, back) }
}

@Composable
private fun Type(s: MuvynWrappedStats, name: String, calm: Boolean, still: Boolean, back: Boolean) {
    val l = look()
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    val ink = MaterialTheme.colorScheme.onBackground
    Ink(CardId.TYPE, ink)
    val colours = cardColours(rememberTint(s.topSong?.song))
    var flipped by remember { mutableStateOf(back) }
    // the side it shows or is turning to, for its picture
    val scene = LocalChrome.current.scene
    SideEffect { scene[CardId.TYPE] = if (flipped) 1f else 0f }
    var turnedByHand by remember { mutableStateOf(false) }
    var tilt by remember { mutableStateOf(Offset.Zero) }
    var held by remember { mutableStateOf(false) }
    var foilAt by remember { mutableStateOf(Offset.Zero) }
    var touches by remember { mutableIntStateOf(0) }
    val turn by animateFloatAsState(if (flipped) 180f else 0f, if (calm) snap() else tween(900, easing = Ease), label = "turn")
    val tx by animateFloatAsState(tilt.x, if (calm) snap() else tween(if (held) 150 else 900, easing = Ease), label = "tiltX")
    val ty by animateFloatAsState(tilt.y, if (calm) snap() else tween(if (held) 150 else 900, easing = Ease), label = "tiltY")
    // turns to the side not facing you now, so a tap during the turn by itself still shows a turn
    fun flip() { turnedByHand = true; flipped = turn < 90f }
    if (!calm) {
        // turns over once by itself, so the summary on the back is never missed
        LaunchedEffect(Unit) { delay(4200); if (!turnedByHand) flipped = true }
        // with nothing touching it the foil drifts slowly, so the card always looks alive
        LaunchedEffect(Unit) {
            var seen = touches
            var since = -10_000L
            while (true) withInfiniteAnimationFrameMillis { t ->
                if (touches != seen) { seen = touches; since = t }
                if (t - since > 1500 && !flipped) foilAt = Offset(sin(t / 2200f) * .35f, cos(t / 2900f) * .3f)
            }
        }
        PhoneTilt { x, y -> touches++; held = true; tilt = Offset(x, y); foilAt = tilt }
    }
    val bob = if (calm) null else rememberInfiniteTransition("float")
    val float = bob?.animateFloat(0f, 1f, infiniteRepeatable(tween(3000, easing = { (1 - cos(Math.PI * it).toFloat()) / 2 }), RepeatMode.Reverse), "bob")
    val breathe = bob?.animateFloat(0f, 1f, infiniteRepeatable(tween(3500, easing = { (1 - cos(Math.PI * it).toFloat()) / 2 }), RepeatMode.Reverse), "breathe")
    Column(
        Modifier.fillMaxSize().then(l.glow(0xFF2C1820, 0xFF070608, 0xFFF3DCD4, 0xFFF4F5F7, .5f, .4f, stop = .8f)).then(pagePadding()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // the picture is the card alone
        if (!still) Text(typeLead(name), Modifier.padding(bottom = 14.dp), color = soft, textAlign = TextAlign.Center, style = Cap)
        Box(Modifier.weight(1f).widthIn(max = 345.dp).fillMaxWidth().heightIn(max = 540.dp), Alignment.Center) {
            // the aura: the card's colours glowing behind it, breathing slowly
            Canvas(Modifier.fillMaxSize()) {
                val b = breathe?.value ?: 0f
                val c = Offset(size.width / 2, size.height * .54f)
                val r = size.width * .7f * (1 - .06f * b)
                scale(1f, size.height / size.width * .8f, c) {
                    drawCircle(Brush.radialGradient(listOf(colours[1].copy(alpha = .55f - .2f * b), colours[2].copy(alpha = .25f - .1f * b), Color.Transparent), c, r), r, c)
                }
            }
            Box(
                // the mockup's tall card, 320 by 500; on a short screen it narrows to keep that shape
                Modifier.aspectRatio(.64f, matchHeightConstraintsFirst = true).graphicsLayer {
                    translationY = -8.dp.toPx() * (float?.value ?: 0f)
                    rotationY = turn + tx * 22
                    rotationX = -ty * 16
                    cameraDistance = 14 * density
                }.ix().testTag("type_card")
                    .semantics { role = Role.Button; contentDescription = "Turn your card over"; stateDescription = if (flipped) "Showing the back" else "Showing the front: ${typeTitle(s)}"; onClick { flip(); true } }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            var moved = false
                            held = true
                            while (true) {
                                val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                if (!c.pressed) break
                                touches++
                                tilt = Offset(c.position.x / size.width - .5f, c.position.y / size.height - .5f)
                                foilAt = tilt
                                if ((c.position - down.position).getDistance() >= 10.dp.toPx()) moved = true
                                c.consume()
                            }
                            held = false
                            tilt = Offset.Zero
                            if (!moved) flip()
                        }
                    },
            ) {
                val angle = ((turn + tx * 22) % 360 + 360) % 360
                if (angle in 90f..270f) Back(s, Modifier.graphicsLayer { rotationY = 180f })
                else Front(s, name, colours, foilAt, Offset(tx, ty))
            }
        }
    }
}

/** The phone's tilt, as -.5 to .5 across and down (upright at 45 degrees is the middle), while the page is shown. */
@Composable
internal fun PhoneTilt(onTilt: (Float, Float) -> Unit) {
    val context = LocalContext.current
    DisposableEffect(context) {
        val sensors = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val gravity = sensors?.getDefaultSensor(Sensor.TYPE_GRAVITY)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val (x, y, z) = e.values
                val gamma = Math.toDegrees(atan2(-x, z).toDouble()).toFloat()
                val beta = Math.toDegrees(atan2(y, z).toDouble()).toFloat()
                onTilt((gamma / 60).coerceIn(-.5f, .5f), ((beta - 45) / 60).coerceIn(-.5f, .5f))
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) = Unit
        }
        if (gravity != null) sensors?.registerListener(listener, gravity, SensorManager.SENSOR_DELAY_UI)
        onDispose { sensors?.unregisterListener(listener) }
    }
}

@Composable
private fun Front(s: MuvynWrappedStats, name: String, colours: List<Color>, foil: Offset, tilt: Offset) {
    val shape = RoundedCornerShape(20.dp)
    val white = Color.White
    Box(
        Modifier.fillMaxSize().clip(shape).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawBehind {
                // 160 degrees, as CSS draws it: the line runs from the top a little left to the bottom a little right
                val d = Offset(.342f, .94f)
                val len = size.width * d.x + size.height * d.y
                drawRect(Brush.linearGradient(0f to colours[0], .34f to colours[1], .66f to colours[2], 1f to colours[3], start = center - d * (len / 2), end = center + d * (len / 2)))
                // a soft dark band at the top keeps the small white labels readable on a light cover
                drawRect(Brush.verticalGradient(0f to Color(0x66000000), .2f to Color.Transparent))
            }
            .drawWithContent {
                drawRect(Brush.verticalGradient(.4f to Color(0x00140A10), 1f to Color(0x9E140A10)))
                // foil: a repeating rainbow that slides with the finger or tilt, laid over what is under it
                val dir = Offset(.906f, .423f)
                val period = size.maxDimension * .84f
                val shift = Offset(foil.x * size.width * 1.2f, foil.y * size.height * 1.2f)
                drawRect(Brush.linearGradient(FoilColours, start = shift, end = shift + dir * period, tileMode = TileMode.Repeated), alpha = .5f, blendMode = BlendMode.Overlay)
                val g = Offset(size.width * (.5f + foil.x * .9f), size.height * (.3f + foil.y * .9f))
                val r = size.width * .7f
                scale(1f, size.height * .5f / r, g) { drawCircle(Brush.radialGradient(0f to Color.White.copy(alpha = .35f), .6f to Color.Transparent, center = g, radius = r), r, g, blendMode = BlendMode.Softlight) }
                val inset = 10.dp.toPx()
                drawRoundRect(Color(0x73FFF0E1), Offset(inset, inset), Size(size.width - 2 * inset, size.height - 2 * inset), CornerRadius(13.dp.toPx()), style = Stroke(1.dp.toPx()))
                drawContent()
            },
    ) {
        val lift = Modifier.graphicsLayer { translationX = tilt.x * 24.dp.toPx(); translationY = tilt.y * 24.dp.toPx() }
        Print(s, colours, foil, Modifier.align(Alignment.TopCenter).padding(top = 58.dp).fillMaxWidth(.55f).graphicsLayer { translationX = tilt.x * 12.dp.toPx(); translationY = tilt.y * 12.dp.toPx() })
        val label = TextStyle(fontFamily = Albert, fontWeight = FontWeight.Bold, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 1.9.sp, color = white)
        Row(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(26.dp).then(lift).graphicsLayer { alpha = .9f }, Arrangement.SpaceBetween) {
            Text("MUVYN WRAPPED", style = label)
            Text(s.period.label.uppercase(), style = label)
        }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(26.dp).then(lift)) {
            BasicText(
                typeTitle(s), style = TextStyle(fontFamily = BodoniBig, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Bold, fontSize = 46.sp, lineHeight = 45.sp, color = white),
                maxLines = 3, autoSize = TextAutoSize.StepBased(minFontSize = 24.sp, maxFontSize = 46.sp),
            )
            Row(Modifier.padding(top = 12.dp).fillMaxWidth().graphicsLayer { alpha = .85f }, Arrangement.SpaceBetween) {
                Text(name, Modifier.weight(1f, fill = false), white, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(fontFamily = Albert, fontSize = 14.sp))
                Text("1 of 1", color = white, style = TextStyle(fontFamily = Albert, fontSize = 14.sp))
            }
        }
    }
}

/** The top song's cover set in like a small framed print: a thin light mat, a soft shadow, and the foil and gloss passing over it. */
@Composable
private fun Print(s: MuvynWrappedStats, colours: List<Color>, foil: Offset, modifier: Modifier) {
    val mat = RoundedCornerShape(4.dp)
    Box(modifier.aspectRatio(1f).shadow(14.dp, mat).background(Color(0xFFF4EFE7), mat).padding(7.dp)) {
        val art = Modifier.fillMaxSize().drawWithContent {
            drawContent()
            val dir = Offset(.906f, .423f)
            val shift = Offset(foil.x * size.width * 2f, foil.y * size.height * 2f)
            drawRect(Brush.linearGradient(FoilColours, start = shift, end = shift + dir * size.maxDimension * 1.4f, tileMode = TileMode.Repeated), alpha = .3f, blendMode = BlendMode.Overlay)
            val g = Offset(size.width * (.5f + foil.x * 1.4f), size.height * (.3f + foil.y * 1.4f))
            drawCircle(Brush.radialGradient(0f to Color.White.copy(alpha = .28f), .6f to Color.Transparent, center = g, radius = size.width * .8f), size.width * .8f, g, blendMode = BlendMode.Softlight)
        }
        val song = s.topSong?.song
        if (song != null) CoverArt(song.id, song.thumbnailUrl, song.thumbPath, art, RoundedCornerShape(2.dp))
        else Box(art.background(Brush.linearGradient(colours.take(3))))
    }
}

@Composable
private fun Back(s: MuvynWrappedStats, modifier: Modifier) {
    val year = s.period.label.length == 4 && s.period.label.all { it.isDigit() }
    val label = TextStyle(fontFamily = Albert, fontWeight = FontWeight.Bold, fontSize = 13.sp, lineHeight = 17.sp, color = PaperSoft)
    val value = TextStyle(fontFamily = Albert, fontWeight = FontWeight.ExtraBold, fontSize = 19.sp, lineHeight = 22.sp, letterSpacing = (-.19).sp, color = PaperInk)
    Column(
        modifier.fillMaxSize().clip(RoundedCornerShape(20.dp)).background(Paper)
            .drawBehind {
                val inset = 10.dp.toPx()
                drawRoundRect(PaperInk.copy(alpha = .14f), Offset(inset, inset), Size(size.width - 2 * inset, size.height - 2 * inset), CornerRadius(13.dp.toPx()), style = Stroke(1.dp.toPx()))
            }
            .padding(start = 22.dp, end = 22.dp, top = 22.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // the facts shrink to fit a short card rather than push the signature off it
        Column(Modifier.weight(1f, fill = false).fitHeight()) {
        Text(
            if (year) "Your year" else "Your ${storySpan(s.period)}", Modifier.fillMaxWidth().padding(top = 8.dp), PaperInk, textAlign = TextAlign.Center,
            style = TextStyle(fontFamily = BodoniBig, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 32.sp),
        )
        Text(typeTitle(s).uppercase(), Modifier.fillMaxWidth().padding(top = 8.dp), textAlign = TextAlign.Center, style = label.copy(letterSpacing = 1.8.sp))
        s.topSong?.let { t ->
            Row(Modifier.padding(top = 20.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                CoverArt(t.song.id, t.song.thumbnailUrl, t.song.thumbPath, Modifier.size(56.dp), RoundedCornerShape(8.dp), large = false)
                Column {
                    Text(if (year) "Song of the year" else "Top song", style = label)
                    Text(t.song.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = value.copy(fontSize = 17.sp, lineHeight = 20.sp))
                }
            }
        }
        Column(Modifier.padding(top = 22.dp), Arrangement.spacedBy(20.dp)) {
            cardFacts(s).chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { (k, v) ->
                        Column(Modifier.weight(1f)) {
                            Text(k, style = label)
                            Text(v, Modifier.padding(top = 2.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = value)
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        }
        Text("Same time next year?", Modifier.fillMaxWidth(), Signed, textAlign = TextAlign.Center, style = TextStyle(fontFamily = Marker, fontSize = 18.sp, lineHeight = 24.sp))
    }
}

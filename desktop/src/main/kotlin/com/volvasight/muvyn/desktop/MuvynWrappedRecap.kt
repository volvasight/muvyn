package com.volvasight.muvyn.desktop

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/**
 * "Your Muvyn Wrapped is ready": a card in the middle of the window over a blurred, veiled Home. Dig in (or Enter, or a click on
 * the card) grows the card into the story's colour and then opens the story; Later (or Esc, or a click beside it) puts it away.
 */
@Composable
fun RecapCard(name: String, year: Int, story: Color, onOpen: () -> Unit, onLater: () -> Unit) {
    val still = LocalReduceMotion.current
    val dark = Palette.dark
    val sheet = if (dark) Color(0xFF141518) else Color.White
    val show = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(show) { show.animateTo(1f, tween(350, easing = StoryEase)) }
    val grow = remember { Animatable(0f) }
    var card by remember { mutableStateOf<Rect?>(null) }
    var growing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun dig() {
        if (growing) return
        if (still) { onOpen(); return }
        growing = true
        scope.launch { grow.animateTo(1f, tween(520, easing = StoryEase)); onOpen() }
    }
    fun later() { if (!growing) onLater() }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BoxWithConstraints(
        Modifier.fillMaxSize().semantics { paneTitle = "Your Muvyn Wrapped is ready" }.focusRequester(focus).focusable()
            .onKeyEvent {
                if (it.type != KeyEventType.KeyDown) false
                else when (it.key) { Key.Enter, Key.NumPadEnter -> { dig(); true }; Key.Escape -> { later(); true }; else -> false }
            },
    ) {
        // the veil over Home; a click here is Later
        Box(
            Modifier.fillMaxSize().graphicsLayer { alpha = show.value }.background(Color(if (dark) 0x61050506 else 0x6BF4F5F7))
                .press(tint = false, ring = false) { later() },
        )
        Column(
            Modifier.align(Alignment.Center).widthIn(max = 440.dp).fillMaxWidth().padding(horizontal = 20.dp)
                .graphicsLayer { alpha = show.value * (1f - grow.value); val k = .94f + .06f * show.value; scaleX = k; scaleY = k }
                .onGloballyPositioned { card = it.boundsInParent() }
                .shadow(40.dp, RoundedCornerShape(26.dp)).clip(RoundedCornerShape(26.dp)).background(sheet)
                .press(tint = false, ring = false, onClick = { dig() })
                .padding(start = 26.dp, end = 26.dp, top = 26.dp, bottom = 20.dp),
        ) {
            if (name.isNotEmpty()) Text("Hi $name.", color = Palette.ink2, style = TextStyle(fontFamily = Albert, fontSize = 17.sp))
            Text(
                buildAnnotatedString { append("You've been cooking all "); withStyle(SpanStyle(color = Palette.accent)) { append("$year.") } },
                Modifier.padding(top = 6.dp), Palette.ink,
                style = TextStyle(fontFamily = Albert, fontWeight = FontWeight.ExtraBold, fontSize = 34.sp, lineHeight = 37.sp, letterSpacing = (-.035).em),
            )
            Text("Your Muvyn Wrapped is ready to serve.", Modifier.padding(top = 10.dp), Palette.ink, style = TextStyle(fontFamily = Albert, fontSize = 18.sp, lineHeight = 25.sp))
            Row(Modifier.fillMaxWidth().padding(top = 24.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Box(
                    Modifier.height(48.dp).clip(RoundedCornerShape(24.dp)).background(Palette.accent)
                        .press(role = Role.Button, shape = RoundedCornerShape(24.dp), onClick = { dig() }).padding(horizontal = 26.dp),
                    Alignment.Center,
                ) { Text("Dig in", color = Palette.onAccent, style = TextStyle(fontFamily = Albert, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)) }
                Box(
                    Modifier.height(48.dp).clip(RoundedCornerShape(12.dp)).press(role = Role.Button, shape = RoundedCornerShape(12.dp), onClick = { later() }).padding(horizontal = 14.dp),
                    Alignment.Center,
                ) { Text("Later", color = Palette.ink2, style = TextStyle(fontFamily = Albert, fontWeight = FontWeight.Bold, fontSize = 15.sp)) }
            }
        }
        Row(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 112.dp).graphicsLayer { alpha = .85f * show.value * (1f - grow.value) },
            Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
        ) {
            val style = TextStyle(fontFamily = Albert, fontSize = 12.sp, color = Palette.ink2)
            KeyCap("Enter"); Text("dig in", style = style); Spacer(Modifier.width(10.dp)); KeyCap("Esc"); Text("later", style = style)
        }
        // the card's box grows to fill the window in the story's colour, then the story opens under it
        val from = card
        if (growing && from != null) {
            val d = LocalDensity.current
            val p = grow.value
            val x = with(d) { lerp(from.left.toDp(), 0.dp, p) }
            val y = with(d) { lerp(from.top.toDp(), 0.dp, p) }
            val w = with(d) { lerp(from.width.toDp(), maxWidth, p) }
            val h = with(d) { lerp(from.height.toDp(), maxHeight, p) }
            Box(Modifier.offset(x, y).size(w, h).clip(RoundedCornerShape(lerp(26.dp, 0.dp, p))).background(lerp(sheet, story, p)))
        }
    }
}

@Composable
private fun KeyCap(label: String) = Box(
    Modifier.heightIn(min = 20.dp).widthIn(min = 22.dp).border(1.dp, Palette.ink2, RoundedCornerShape(5.dp)).padding(horizontal = 5.dp),
    Alignment.Center,
) { Text(label, style = TextStyle(fontFamily = Albert, fontWeight = FontWeight.Bold, fontSize = 11.sp, color = Palette.ink2)) }

/** The year in the accent, beside Settings in the top bar, after the card: back into the story until the end of January. */
@Composable
fun RecapYearButton(year: Int, onClick: () -> Unit) {
    val still = LocalReduceMotion.current
    // it arrives with a small pop and one ring, so the eye finds where the card went
    val arrive = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(arrive) { arrive.animateTo(1f, tween(1600)) }
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val accent = Palette.accent
    Tip("Your $year, played back") {
        Box(
            Modifier.graphicsLayer {
                val pop = StoryEase.transform((arrive.value * 1600f / 600f).coerceIn(0f, 1f))
                val k = .6f + .4f * pop; scaleX = k; scaleY = k; alpha = pop
            }.drawBehind {
                val ring = ((arrive.value * 1600f - 400f) / 1200f).coerceIn(0f, 1f)
                if (ring > 0f && ring < 1f) {
                    val grow = .9f + .35f * ring
                    val s = Size(size.width * grow + 8.dp.toPx(), size.height * grow + 8.dp.toPx())
                    drawRoundRect(accent.copy(alpha = .8f * (1f - ring)), Offset((size.width - s.width) / 2, (size.height - s.height) / 2), s, CornerRadius(15.dp.toPx()), style = Stroke(2.dp.toPx()))
                }
            }.height(40.dp).focusRing(RoundedCornerShape(12.dp)).control()
                .background(if (hovered) accent.copy(alpha = .16f) else Color.Transparent)
                .press(src, role = Role.Button, tint = false, ring = false, onClick = onClick)
                .semantics { contentDescription = "Your $year, played back" }.padding(horizontal = 12.dp),
            Alignment.Center,
        ) { Text("$year", color = accent, style = TextStyle(fontFamily = Albert, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, letterSpacing = .01.em)) }
    }
}

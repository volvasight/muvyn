package com.volvasight.muvyn.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.first

/** Where the app keeps that the Space tip was shown: it shows once, ever. */
const val SPACE_TIP_KEY = "desktop_space_tip_shown"

/** Whether keys or the mouse were used last: the focus ring shows only for focus moved by keys, never after a click. */
object InputMode {
    var keyboard by mutableStateOf(false)
    /** The button that has focus now, and what it does: Space presses it instead of playing, the list returns focus to it. */
    var focused: Pair<FocusRequester, () -> Unit>? = null
}

/** Watches every key and click inside it, for [InputMode]. The window's root wears it. */
fun Modifier.trackInput(): Modifier = onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown) InputMode.keyboard = true; false }
    .pointerInput(Unit) {
        awaitPointerEventScope { while (true) { if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) InputMode.keyboard = false } }
    }

/** Is this a Mac, for the key names: ⌘ for Ctrl, ⇧ for Shift. Tests set it. */
val LocalMac = staticCompositionLocalOf { Platform.isMac }

/** "C K" as key caps: C is Ctrl, ⌘ on a Mac. */
fun keyCaps(keys: String, mac: Boolean): List<String> = keys.split(' ').map { when (it) { "C" -> if (mac) "⌘" else "Ctrl"; "Shift" -> if (mac) "⇧" else "Shift"; else -> it } }

/** One line of the list: what it does, its keys, and the Mac's keys where they differ. */
class Shortcut(val label: String, val keys: String, val mac: String? = null)

val SHORTCUTS = listOf(
    "Playing" to listOf(
        Shortcut("Play or pause", "Space"), Shortcut("Next song", "C →"), Shortcut("Previous song", "C ←"),
        Shortcut("Forward 10 seconds", "Shift →"), Shortcut("Back 10 seconds", "Shift ←"),
        Shortcut("Volume up", "C ↑"), Shortcut("Volume down", "C ↓"), Shortcut("Mute", "M"),
        Shortcut("Shuffle", "S"), Shortcut("Repeat", "R"), Shortcut("Save", "L"),
    ),
    "Moving around" to listOf(
        Shortcut("Jump to anything", "C K"), Shortcut("Home, Search, Library, Now playing", "C 1–4"), Shortcut("Settings", "C ,"),
        Shortcut("Back", "Alt ←", "⌘ ["), Shortcut("Close what is open", "Esc"),
    ),
    "Window" to listOf(Shortcut("Full screen", "F11", "⌃ ⌘ F"), Shortcut("This list", "?")),
)

/** A key drawn as a small raised cap. */
@Composable
fun KeyCap(text: String, small: Boolean = false) {
    val h = if (small) 20.dp else 24.dp
    Box(
        Modifier.heightIn(min = h).widthIn(min = h).clip(RoundedCornerShape(6.dp)).background(if (Palette.dark) Palette.high else Palette.bg)
            .border(1.dp, Palette.ink.copy(alpha = if (Palette.dark) 0.09f else 0.1f), RoundedCornerShape(6.dp))
            .drawBehind { drawLine(Color.Black.copy(alpha = if (Palette.dark) 0.35f else 0.14f), Offset(4.dp.toPx(), size.height - 0.5.dp.toPx()), Offset(size.width - 4.dp.toPx(), size.height - 0.5.dp.toPx()), 1.dp.toPx()) }
            .padding(horizontal = if (small) 5.dp else 7.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, fontSize = if (small) 11.sp else 12.sp, lineHeight = 12.sp, fontWeight = FontWeight.SemiBold, color = Palette.ink, maxLines = 1) }
}

@Composable
fun KeyCaps(keys: String, small: Boolean = false) {
    val mac = LocalMac.current
    Row(horizontalArrangement = Arrangement.spacedBy(if (small) 3.dp else 4.dp), verticalAlignment = Alignment.CenterVertically) { keyCaps(keys, mac).forEach { if (it == "/") Text("/", fontSize = 12.sp, color = Palette.ink2) else KeyCap(it, small) } }
}

/** The list of shortcuts over the dimmed window. Its close button holds focus; a click beside it closes it. */
@Composable
fun ShortcutList(close: FocusRequester = remember { FocusRequester() }, onClose: () -> Unit) {
    val mac = LocalMac.current
    Box(
        Modifier.fillMaxSize().background(if (Palette.dark) Color(0xFF060709).copy(alpha = .58f) else Color(0xFF15181C).copy(alpha = .4f))
            .pointerInput(Unit) { detectTapGestures { onClose() } },
        contentAlignment = Alignment.Center,
    ) {
        val card = RoundedCornerShape(18.dp)
        Column(
            Modifier.widthIn(max = 780.dp).fillMaxWidth(.92f).clip(card).background(Palette.surface).border(1.dp, Palette.ink.copy(alpha = .09f), card)
                // a click on the card stays on the card
                .pointerInput(Unit) { detectTapGestures { } },
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 32.dp, end = 26.dp, top = 26.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Keyboard shortcuts", fontFamily = Heading, fontSize = 26.sp, letterSpacing = (-.5).sp, color = Palette.ink, modifier = Modifier.weight(1f))
                Box(Modifier.size(36.dp).focusRequester(close).focusRing(RoundedCornerShape(10.dp)).control(10.dp).press(ring = false, onClick = onClose), contentAlignment = Alignment.Center) {
                    Icon(Icons.Close, "Close the list", Modifier.size(18.dp), tint = Palette.ink.copy(alpha = .82f))
                }
            }
            val hair = Palette.ink.copy(alpha = .08f)
            @Composable fun group(name: String, rows: List<Shortcut>, m: Modifier = Modifier) = Column(m) {
                Kicker(name, Modifier.padding(bottom = 6.dp))
                rows.forEachIndexed { i, r ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 34.dp).drawBehind { if (i > 0) drawLine(hair, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Text(r.label, fontSize = 14.5.sp, lineHeight = 18.sp, color = Palette.ink, maxLines = 2, modifier = Modifier.weight(1f).padding(vertical = 6.dp))
                        KeyCaps(if (mac) r.mac ?: r.keys else r.keys)
                    }
                }
            }
            Row(Modifier.padding(start = 32.dp, end = 32.dp, top = 18.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(40.dp)) {
                group(SHORTCUTS[0].first, SHORTCUTS[0].second, Modifier.weight(1f))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(22.dp)) {
                    group(SHORTCUTS[1].first, SHORTCUTS[1].second)
                    group(SHORTCUTS[2].first, SHORTCUTS[2].second)
                }
            }
            Text(
                "Single keys and Shift keys work when you are not typing in a box. You can also open this list from Settings › About.",
                fontSize = 13.sp, lineHeight = 19.sp, color = Palette.ink2,
                modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 14.dp).fillMaxWidth().drawBehind { drawLine(hair, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) }.padding(top = 14.dp, bottom = 24.dp),
            )
        }
    }
}

/** "Tip: Space plays and pauses · ? for all shortcuts", over the player bar, with a close button. */
@Composable
fun SpaceTip(onClose: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.height(44.dp).clip(CircleShape).background(Palette.surface).border(1.dp, Palette.ink.copy(alpha = .09f), CircleShape).padding(start = 18.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Tip:", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Palette.ink)
        KeyCap("Space", small = true)
        Text("plays and pauses ·", fontSize = 14.sp, color = Palette.ink2)
        KeyCap("?", small = true)
        Text("for all shortcuts", fontSize = 14.sp, color = Palette.ink2)
        Box(Modifier.size(32.dp).focusRing(CircleShape).clip(CircleShape).press(ring = false, onClick = onClose), contentAlignment = Alignment.Center) {
            Icon(Icons.Close, "Close tip", Modifier.size(18.dp), tint = Palette.ink2)
        }
    }
}

/** The Space tip where it stands, gone again after 7 s or when closed. */
@Composable
fun SpaceTipHost(visible: Boolean, modifier: Modifier = Modifier, onHide: () -> Unit) {
    LaunchedEffect(visible) { if (visible) { kotlinx.coroutines.delay(7_000); onHide() } }
    Rise(visible, modifier) { SpaceTip(onHide) }
}

/** Appears with a short rise, or only fades under Reduce motion. */
@Composable
fun Rise(visible: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val reduce = LocalReduceMotion.current
    AnimatedVisibility(
        visible, modifier,
        enter = fadeIn(Motion.enter(reduce)) + (if (reduce) androidx.compose.animation.EnterTransition.None else slideInVertically(Motion.enter(reduce)) { it / 6 }),
        exit = fadeOut(Motion.exit(reduce)),
    ) { content() }
}

/**
 * The focus ring around what follows it: 2 dp of accent with a 2 dp gap in the window's colour, following [shape]. It shows only
 * when focus came by keys. Put it before the clip, and pass `ring = false` to the [press] after it.
 */
fun Modifier.focusRing(shape: Shape): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    val accent = Palette.accent
    val gap = Palette.bg
    onFocusChanged { focused = it.hasFocus }.drawWithContent {
        drawContent()
        if (focused && InputMode.keyboard) ringAround(shape, accent, gap)
    }
}

/** The ring just outside the edge. */
internal fun DrawScope.ringAround(shape: Shape, accent: Color, gap: Color) {
    val d = 2.dp.toPx()
    for ((out, color) in listOf(d / 2 to gap, d * 1.5f to accent)) {
        val outline = shape.createOutline(Size(size.width + out * 2, size.height + out * 2), layoutDirection, this)
        translate(-out, -out) { drawOutline(outline, color, style = Stroke(d)) }
    }
}

/** The ring just inside the edge, for rows in a clipped list. */
internal fun DrawScope.ringInside(shape: Shape, accent: Color) {
    val d = 2.dp.toPx()
    val outline = shape.createOutline(Size(size.width - d, size.height - d), layoutDirection, this)
    translate(d / 2, d / 2) { drawOutline(outline, accent, style = Stroke(d)) }
}

/** Above the focused thing, centred: where a tooltip goes when focus, not the pointer, asks for it. */
internal object AboveAnchor : androidx.compose.ui.window.PopupPositionProvider {
    override fun calculatePosition(anchorBounds: androidx.compose.ui.unit.IntRect, windowSize: androidx.compose.ui.unit.IntSize, layoutDirection: androidx.compose.ui.unit.LayoutDirection, popupContentSize: androidx.compose.ui.unit.IntSize) =
        androidx.compose.ui.unit.IntOffset(
            (anchorBounds.left + anchorBounds.width / 2 - popupContentSize.width / 2).coerceIn(0, maxOf(0, windowSize.width - popupContentSize.width)),
            (anchorBounds.top - popupContentSize.height - 8).coerceAtLeast(0),
        )
}

/** The player's volume: the bar's slider, Ctrl ↑ and ↓, and M share it. */
class Volume(private val set: (Int) -> Unit) {
    var level by mutableStateOf(100f)
        private set
    var muted by mutableStateOf(false)
        private set
    fun change(to: Float) { level = to.coerceIn(0f, 100f); muted = false; set(level.toInt()) }
    fun step(by: Float) = change(level + by)
    fun toggleMute() { muted = !muted; set(if (muted) 0 else level.toInt()) }
}

/** The Save button's action: save the song on this computer, or remove it when it is saved. */
suspend fun toggleSaved(lib: Library, song: com.volvasight.muvyn.data.source.Song) {
    val saved = lib.db.songs().observeSaved().first().any { it.id == song.id }
    if (saved) lib.downloads.remove(song.id) else lib.downloads.save(song)
}

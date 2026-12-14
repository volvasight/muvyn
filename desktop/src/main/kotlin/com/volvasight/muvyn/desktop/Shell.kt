package com.volvasight.muvyn.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The places in the top bar, in order; Settings is the gear at the end. */
val TopPlaces = listOf(Page.Home, Page.Search, Page.Library, Page.NowPlaying)

/**
 * The bar across the top of the whole window: the logo, the four places, the jump field (Ctrl+K) and the gear. Narrower
 * than 1060 dp the jump field becomes a round button; narrower than 900 the tabs keep only their icons, except the one shown.
 */
@Composable
fun TopBar(
    page: Page?, onTab: (Page) -> Unit, onSettings: () -> Unit,
    /** The side panel's button: shown, and whether this page can have it. */
    panelOn: Boolean, panelAllowed: Boolean, onPanel: () -> Unit,
    update: DesktopRelease? = null, onUpdate: () -> Unit = {}, modifier: Modifier = Modifier, updateLabel: String = "Update",
    /** The year whose Muvyn Wrapped is ready, as a small button by the gear; null for none. */
    recapYear: Int? = null, onRecap: () -> Unit = {},
    /** Left of the update pill: the Saving button while songs save. */
    saving: @Composable () -> Unit = {},
    jumpBar: @Composable (collapsed: Boolean) -> Unit,
) = androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
    val collapsed = maxWidth < 1060.dp
    val icons = maxWidth < 900.dp
    Row(Modifier.fillMaxWidth().height(64.dp).padding(start = if (icons) 16.dp else 28.dp, end = if (icons) 16.dp else 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (icons) 8.dp else 12.dp)) {
        Text(buildLogo(), fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 21.sp, maxLines = 1, softWrap = false, modifier = Modifier.padding(end = if (icons) 6.dp else 14.dp))
        Tabs(page, icons, onTab)
        Spacer(Modifier.weight(1f))
        // one set of rounded squares on the panel's top: the panel's button, the jump field, an update, the gear
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        PanelButton(panelOn, panelAllowed, onPanel)
        jumpBar(collapsed)
        saving()
        // a newer version out: a small accent pill by the gear, which downloads and installs it (or opens its page where it can't)
        if (update != null) Tip("MUVYN ${update.version} is out.") {
            Row(
                Modifier.height(40.dp).clip(RoundedCornerShape(12.dp)).background(Palette.accent).press(shape = RoundedCornerShape(12.dp), onClick = onUpdate).padding(horizontal = if (collapsed) 12.dp else 14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Download, "Update", Modifier.size(16.dp), tint = Color.White)
                if (!collapsed) Text(updateLabel, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
        recapYear?.let { RecapYearButton(it, onRecap) }
        val settingsOn = page == Page.Settings
        Tip("Settings", "C ,") {
            Box(Modifier.size(40.dp).focusRing(RoundedCornerShape(12.dp)).control().press(ring = false, onClick = onSettings), contentAlignment = Alignment.Center) {
                Icon(Icons.Settings, "Settings", Modifier.size(20.dp), tint = if (settingsOn) Palette.accent else Palette.ink.copy(alpha = 0.82f))
            }
        }
        }
    }
}

/** The top bar's controls: a soft rounded square with a hairline edge. */
fun Modifier.control(radius: androidx.compose.ui.unit.Dp = 12.dp): Modifier = composed {
    val shape = RoundedCornerShape(radius)
    clip(shape).background(Palette.ink.copy(alpha = 0.07f)).border(1.dp, Palette.ink.copy(alpha = 0.09f), shape)
}

/** Shows or hides the side panel; the same button as in the player bar. Off on pages without a panel. */
@Composable
fun PanelButton(on: Boolean, allowed: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val tip = panelTip(on, allowed)
    Tip(tip) {
        Box(modifier.size(40.dp).focusRing(RoundedCornerShape(12.dp)).control().press(enabled = allowed, ring = false, onClick = onClick), contentAlignment = Alignment.Center) {
            Icon(if (on && allowed) Icons.PanelOn else Icons.Panel, tip, Modifier.size(20.dp), tint = if (!allowed) Palette.ink2.copy(alpha = 0.35f) else if (on) Palette.accent else Palette.ink.copy(alpha = 0.82f))
        }
    }
}

/** What the panel button says it does. */
fun panelTip(on: Boolean, allowed: Boolean) = if (!allowed) "No side panel on this page" else if (on) "Hide lyrics and up next" else "Show lyrics and up next"

/** A round button in the top bar standing in for the jump field when the window is narrow. */
@Composable
fun JumpButton(onClick: () -> Unit) = Tip("Jump to anything", "C K") {
    Box(Modifier.size(40.dp).focusRing(RoundedCornerShape(12.dp)).control().press(ring = false, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(Icons.Search, "Jump to anything", Modifier.size(20.dp), tint = Palette.ink.copy(alpha = 0.82f))
    }
}

/** The four tabs, with the soft accent mark sliding to the one shown. */
@Composable
private fun Tabs(page: Page?, icons: Boolean, onTab: (Page) -> Unit) {
    // where each tab sits in the row, in pixels: the mark moves between these
    val spots = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateMapOf<Page, Pair<Float, Float>>() }
    val target = page?.let { spots[it] }
    val reduce = LocalReduceMotion.current
    val left = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(0f) }
    val width = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(0f) }
    var placed by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(target) {
        val (x, w) = target ?: return@LaunchedEffect
        if (!placed) { left.snapTo(x); width.snapTo(w); placed = true; return@LaunchedEffect }
        kotlinx.coroutines.coroutineScope {
            launch { left.animateTo(x, Motion.mark(reduce)) }
            launch { width.animateTo(w, Motion.mark(reduce)) }
        }
    }
    val shown by animateFloatAsState(if (target != null && placed) 1f else 0f, Motion.small())
    val density = androidx.compose.ui.platform.LocalDensity.current
    Box {
        Box(
            Modifier.graphicsLayer { translationX = left.value; alpha = shown }.width(with(density) { width.value.toDp() }).height(40.dp)
                .clip(CircleShape).background(Palette.accent.copy(alpha = 0.16f)),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TopPlaces.forEach { p ->
                TabPill(p, p == page, icons && p != page, Modifier.onPlaced { spots[p] = it.positionInParent().x to it.size.width.toFloat() }) { onTab(p) }
            }
        }
    }
}

/** A place in the top bar: its icon and name, in the accent colour when it is the page shown; only the icon when [iconOnly]. */
@Composable
private fun TabPill(page: Page, on: Boolean, iconOnly: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hot by src.collectIsHoveredAsState()
    val ink by animateColorAsState(if (on) Palette.accent else if (hot) Palette.ink else Palette.ink.copy(alpha = 0.7f), tween(180))
    val pill: @Composable () -> Unit = {
        Row(
            modifier.testTag("tab:${page.name}").height(40.dp).focusRing(CircleShape).clip(CircleShape).press(src, tint = false, ring = false, onClick = onClick).padding(horizontal = if (iconOnly) 11.dp else 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(page.icon, if (iconOnly) page.label else null, Modifier.size(18.dp), tint = ink)
            if (!iconOnly) Text(page.label.uppercase(), fontSize = 13.sp, letterSpacing = 1.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.SemiBold, color = ink, maxLines = 1, softWrap = false)
        }
    }
    if (iconOnly) Tip(page.label) { pill() } else pill()
}

@Composable
private fun buildLogo() = androidx.compose.ui.text.buildAnnotatedString {
    append("MUVYN")
    pushStyle(androidx.compose.ui.text.SpanStyle(color = Palette.accent)); append("."); pop()
}

/** A text tab with a line under it: the line and the colour fade in when the pointer is over it, no box. */
@Composable
fun HoverTab(text: String, on: Boolean, size: androidx.compose.ui.unit.TextUnit, spacing: androidx.compose.ui.unit.TextUnit, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val hot by src.collectIsHoveredAsState()
    val ink by animateColorAsState(if (on || hot) Palette.ink else Palette.ink.copy(alpha = 0.62f), tween(180))
    val line by animateColorAsState(if (on) Palette.accent else if (hot) Palette.ink.copy(alpha = 0.35f) else Color.Transparent, tween(180))
    Column(Modifier.width(IntrinsicSize.Max).press(src, tint = false, onClick = onClick).padding(vertical = 6.dp)) {
        Text(text, fontSize = size, letterSpacing = spacing, color = ink, maxLines = 1)
        Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(1.5.dp).background(line))
    }
}

/** Small uppercase line above a headline. */
@Composable
fun Kicker(text: String, modifier: Modifier = Modifier) = Text(text.uppercase(), fontSize = 12.sp, letterSpacing = 2.sp, color = KickerInk, modifier = modifier)

/** The kicker's colour: strong enough for 4.5:1 on the window and on Home's picture behind its dark (or light) edge. */
val KickerInk get() = Palette.ink.copy(alpha = 0.75f)

/** The top of Library: its title and how many there are, with [actions] (Play all, Shuffle) on the right, and the three lists under it. */
@Composable
fun LibraryHeader(view: LibraryView, count: String?, go: (Route) -> Unit, actions: @Composable RowScope.() -> Unit = {}) = Column {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(Modifier.weight(1f)) {
            Text(androidx.compose.ui.text.buildAnnotatedString { append("Library"); pushStyle(androidx.compose.ui.text.SpanStyle(color = Palette.accent)); append("."); pop() },
                fontFamily = Heading, fontSize = 44.sp, lineHeight = 48.sp, letterSpacing = (-1).sp, color = Palette.ink)
            if (count != null) Text(count, color = Palette.ink2, fontSize = 15.sp, modifier = Modifier.padding(top = 6.dp))
        }
        Row(Modifier.padding(bottom = 2.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), content = actions)
    }
    Row(
        Modifier.padding(top = 22.dp).fillMaxWidth().drawBehind { drawLine(Palette.line, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx()) },
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) { LibraryView.entries.forEach { v -> HoverTab(v.label, v == view, 13.sp, 1.sp) { go(Route.Library(v)) } } }
}

/** Where a page's Back link goes, and the name it shows. */
class BackTo(val name: String, val go: () -> Unit)
val LocalBack = androidx.compose.runtime.compositionLocalOf<BackTo?> { null }

/** "‹ Home": back to the page this one was opened from, named. Nothing on a tab's own page. */
@Composable
fun BackLink(modifier: Modifier = Modifier) {
    val back = LocalBack.current ?: return
    Text("‹ ${back.name}", color = Palette.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
        modifier = modifier.clip(RoundedCornerShape(8.dp)).press(shape = RoundedCornerShape(8.dp), onClick = back.go).padding(vertical = 6.dp, horizontal = 4.dp))
}

/** How much room the bottom player bar takes: lists end this far above the window's bottom so their last row can be scrolled clear of it. */
val LocalBottomInset = androidx.compose.runtime.compositionLocalOf { 0.dp }

/**
 * The song's sound as plain text. A lossless one ("Lossless", "Hi-Res Lossless") gets the bars mark and a glint of the accent colour
 * that slides across it, like Apple Music's label; a lossy one has a headphones mark and stays still.
 */
@Composable
fun QualityPill(text: String, key: Any?, modifier: Modifier = Modifier) {
    val lossless = text.contains("Lossless")
    val ink = Palette.ink.copy(alpha = 0.9f)
    // a quiet grey that a brighter band sweeps over: white on the dark theme, black on the light one
    val base = Palette.ink.copy(alpha = 0.6f)
    val glint = Palette.ink
    // once when a song starts ([key]), then the label rests with the glint gone past
    // drawn again for the same song (Now playing again, the panel shown again) it stays at rest; under reduce motion it never runs
    val shine = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(1f) }
    val reduce = LocalReduceMotion.current
    androidx.compose.runtime.LaunchedEffect(key, lossless, reduce) {
        if (!lossless || reduce || key == shone) return@LaunchedEffect
        shone = key
        shine.snapTo(0f); shine.animateTo(1f, tween(3200, easing = LinearEasing))
    }
    // the glint is a gradient painted over the words and the mark only where they have pixels (SrcIn); read while drawing, so it never recomposes
    val shiny = if (!lossless) Modifier else Modifier.graphicsLayer(compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen).drawWithContent {
        drawContent()
        val band = size.width * 0.7f
        val x = -band + (size.width + 2 * band) * shine.value
        drawRect(Brush.linearGradient(listOf(base, glint, base), start = Offset(x, 0f), end = Offset(x + band, 0f)), blendMode = BlendMode.SrcIn)
    }
    Row(modifier.then(shiny), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Icon(if (lossless) Icons.Lossless else Icons.Headphones, null, if (lossless) Modifier.size(width = 32.dp, height = 20.dp) else Modifier.size(18.dp), tint = ink)
        Text(text, fontSize = 17.sp, fontWeight = FontWeight.Medium, fontStyle = if (lossless) androidx.compose.ui.text.font.FontStyle.Italic else androidx.compose.ui.text.font.FontStyle.Normal, color = ink, maxLines = 1)
    }
}

/** The song whose label last glinted: the glint runs once per song, however often the label is drawn. */
private var shone: Any? = null

/**
 * Shows [text] above the pointer after a short hover, and above the button while keys gave it focus: the helper for
 * icon-only buttons. [keys] ("C →") adds the shortcut after the name.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun Tip(text: String, keys: String? = null, content: @Composable () -> Unit) {
    val tip: @Composable () -> Unit = {
        Row(
            Modifier.clip(RoundedCornerShape(6.dp)).background(Palette.surface).border(1.dp, Palette.ink.copy(alpha = 0.15f), RoundedCornerShape(6.dp)).padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(text, fontSize = 12.sp, color = Palette.ink)
            if (keys != null) KeyCaps(keys, small = true)
        }
    }
    var focused by remember { mutableStateOf(false) }
    Box(Modifier.onFocusChanged { focused = it.hasFocus }) {
        androidx.compose.foundation.TooltipArea(
            tooltip = tip, delayMillis = 450, tooltipPlacement = androidx.compose.foundation.TooltipPlacement.CursorPoint(offset = androidx.compose.ui.unit.DpOffset(0.dp, (-44).dp)), content = content,
        )
        if (focused && InputMode.keyboard) androidx.compose.ui.window.Popup(popupPositionProvider = AboveAnchor) { tip() }
    }
}

// Layout, graph and sweep-to-draw bands adapted from Mochy Music (GPL-3.0), see licenses/Mochy-Music-NOTICE.txt

package com.volvasight.muvyn.ui.settings

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.volvasight.muvyn.data.AutoEqSource
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import com.volvasight.muvyn.ui.Icons
import com.volvasight.muvyn.player.eqHzAt
import com.volvasight.muvyn.player.eqHzPos
import com.volvasight.muvyn.player.eqQAt
import com.volvasight.muvyn.player.eqQPos
import com.volvasight.muvyn.player.eqQText
import com.volvasight.muvyn.data.Settings
import com.volvasight.muvyn.player.EQ_BANDS
import com.volvasight.muvyn.player.EqShape
import com.volvasight.muvyn.player.EQ_MAX_MB
import com.volvasight.muvyn.player.EQ_PRESETS
import com.volvasight.muvyn.player.EqDesign
import com.volvasight.muvyn.player.Spectrum
import com.volvasight.muvyn.player.SpectrumTap
import com.volvasight.muvyn.ui.components.ScreenHeader
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt

/** A new way to shape the sound gets its tab here. */
private val TABS = listOf("Graph", "Bands", "Headphone", "Tuning")
private const val STEP_MB = 50
private val MAX_GRAPH = 300.dp
private val MIN_GRAPH = 180.dp
/** The graph's height on a page [page] tall with [bottomInset] taken by the mini player: all it can have, between the limits. */
internal fun graphHeight(page: Dp, bottomInset: Dp) = (page - bottomInset - ABOVE_GRAPH).coerceIn(MIN_GRAPH, MAX_GRAPH)

/** The preset chips in order: the presets, then Custom last, only while none is picked, so no chip ever moves. */
internal fun presetChips(preset: String?) = EQ_PRESETS.map { it.first } + listOfNotNull("Custom".takeIf { EQ_PRESETS.none { p -> p.first == preset } })

/** Everything above the graph's drawing at normal text size: header, switch, tabs, presets, the point's label. */
private val ABOVE_GRAPH = 440.dp
/** How close to a point a press has to land to grab it. Further off, the touch scrolls the page instead. */
private val GRAB = 16.dp
private const val MIN_HZ = 20.0
private const val MAX_HZ = 20_000.0
private const val CURVE_POINTS = 160
private val CURVE_HZ = DoubleArray(CURVE_POINTS) { MIN_HZ * (MAX_HZ / MIN_HZ).pow(it.toDouble() / (CURVE_POINTS - 1)) }
private val GRID_HZ = listOf(20 to "20", 50 to "50", 100 to "100", 200 to "200", 500 to "500", 1000 to "1k", 2000 to "2k", 5000 to "5k", 10_000 to "10k", 20_000 to "20k")
private val GRID_MB = listOf(1200 to "+12", 600 to "+6", 0 to "0", -600 to "−6", -1200 to "−12")

/** Where frequencies and levels sit inside a drawing. Top is +12 dB. */
internal class EqPlot(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun x(hz: Double) = left + (log10(hz / MIN_HZ) / log10(MAX_HZ / MIN_HZ)).toFloat() * (right - left)
    fun y(mb: Float) = top + (EQ_MAX_MB - mb) / (2f * EQ_MAX_MB) * (bottom - top)
    /** The level at [y], held to the range, in half-dB steps. */
    fun mbAt(y: Float): Int {
        val mb = EQ_MAX_MB - (y - top) / (bottom - top) * 2 * EQ_MAX_MB
        return ((mb / STEP_MB).roundToInt() * STEP_MB).coerceIn(-EQ_MAX_MB, EQ_MAX_MB)
    }
}

/** The band whose column holds [x] across a drawing [width] wide. */
internal fun bandAt(x: Float, width: Float) = (x / width * EQ_BANDS).toInt().coerceIn(0, EQ_BANDS - 1)

/**
 * A finger moved from one band's column to another. A quick sweep can jump over columns, so those get levels along the
 * line between the two; the rest of the page sees every band on the way.
 */
internal fun sweep(fromBand: Int, fromMb: Int, toBand: Int, toMb: Int): List<Pair<Int, Int>> {
    if (fromBand == toBand) return listOf(toBand to toMb)
    val dir = if (toBand > fromBand) 1 else -1
    return generateSequence(fromBand + dir) { it + dir }.takeWhile { it != toBand + dir }.map { b ->
        val t = (b - fromBand).toFloat() / (toBand - fromBand)
        b to ((fromMb + (toMb - fromMb) * t) / STEP_MB).roundToInt() * STEP_MB
    }.toList()
}

@Composable
fun EqualizerScreen(settings: Settings, tap: SpectrumTap, autoEq: AutoEqSource, isPlaying: Boolean, onBack: () -> Unit, bottomInset: Dp) {
    val on by settings.eqOn.collectAsStateWithLifecycle()
    val preset by settings.eqPreset.collectAsStateWithLifecycle()
    val levels by settings.eqLevels.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val tune by settings.tune.collectAsStateWithLifecycle()
    val compare by settings.compare.collectAsStateWithLifecycle()
    val bands by settings.eqShape.collectAsStateWithLifecycle()
    val base by settings.eqBase.collectAsStateWithLifecycle()
    val perDevice by settings.perDevice.collectAsStateWithLifecycle()
    val soundSet by settings.soundSet.collectAsStateWithLifecycle()
    val scheme = MaterialTheme.colorScheme
    // any shaping means the user wants to hear it, so it also turns the equalizer on; kept when the finger lifts
    val shape = { changes: List<Pair<Int, Int>> ->
        val next = settings.eqLevels.value.toMutableList()
        changes.forEach { (band, mb) -> next[band] = mb }
        settings.setEq(null, next, save = false)
        if (!settings.eqOn.value) settings.setEqOn(true)
    }
    val dim by animateFloatAsState(if (on) 1f else .55f, label = "dim")

    BoxWithConstraints(Modifier.fillMaxSize()) {
    // on a short screen the graph gives a little height, so it ends above the mini player instead of under it
    val graphHeight = graphHeight(maxHeight, bottomInset)
    // the app shell makes room for the keyboard, so the field being typed in scrolls into view
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = bottomInset + 24.dp)) {
        ScreenHeader("Equalizer & tuning", onBack = onBack, trailing = { ComparePill(compare, settings::setCompare) })
        Column(Modifier.padding(horizontal = 16.dp).padding(top = 12.dp)) {
            SoundSetCard(settings, perDevice, soundSet)
            Spacer(Modifier.height(12.dp))
            Card {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(on, role = Role.Switch, onValueChange = settings::setEqOn).padding(horizontal = 16.dp, vertical = 8.dp),
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(14.dp).clip(CircleShape).background(if (on) scheme.primary else scheme.outline))
                    Column(Modifier.weight(1f)) {
                        Text("Equalizer", style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
                        Text(if (on) "On · ${preset ?: "Custom"}" else if (!tune.neutral) "Off · Tuning still works" else "Off", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    }
                    Switch(on, null, colors = switchColors())
                }
            }
            Segments(TABS.mapIndexed { i, name -> if (i == 3 && !tune.neutral) "$name •" else name }, tab, Modifier.padding(top = 14.dp).fillMaxWidth(), fill = true) { tab = it }
            Column(Modifier.padding(top = 18.dp)) {
                if (tab != 3) Column(Modifier.alpha(dim)) {
                Label("Presets") {
                    Text(
                        "Reset", Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { settings.setEq("Flat", List(EQ_BANDS) { 0 }) }.padding(horizontal = 10.dp, vertical = 10.dp),
                        style = MaterialTheme.typography.labelLarge, color = scheme.onSurface,
                    )
                }
                val chips = presetChips(preset)
                // opening the page shows the picked chip, even when it's far along the row; only the row moves, not the page
                val chipRow = rememberLazyListState(initialFirstVisibleItemIndex = (chips.indexOf(preset).takeIf { it >= 0 } ?: chips.lastIndex).minus(1).coerceAtLeast(0))
                LazyRow(Modifier.fillMaxWidth().selectableGroup(), chipRow, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(chips) { name ->
                        val l = EQ_PRESETS.firstOrNull { it.first == name }?.second
                        // Custom is only in the row while it's the one picked
                        Chip(name, l == null || preset == name) { if (l != null) { settings.setEq(name, l); settings.setEqOn(true) } }
                    }
                }
                }
                Spacer(Modifier.height(18.dp))
                Crossfade(tab, label = "tab") { page ->
                    // the headphone list and the tuning work with the equalizer off, so they aren't dimmed like the rest; Compare dims all
                    Column(Modifier.alpha((if (page >= 2) 1f else dim) * if (compare) .45f else 1f)) {
                        when (page) {
                            0 -> GraphTab(tap, isPlaying, on, levels, bands, shape, settings::saveEq, graphHeight)
                            1 -> BandsTab(levels, bands, base, shape, settings::saveEq, settings)
                            2 -> AutoEqTab(settings, autoEq, preset, on)
                            else -> TuningTab(settings)
                        }
                    }
                }
            }
        }
    }
    }
}

/** Hear the music without the equalizer and the tuning. Orange and "Original" while it is on. */
@Composable
private fun ComparePill(on: Boolean, set: (Boolean) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    // a fixed height, so the header row stays as tall as its back button
    Box(
        Modifier.height(36.dp).clip(CircleShape).background(if (on) scheme.primary else scheme.surfaceContainerHigh)
            .clickable(role = Role.Switch, onClickLabel = "Hear the music without your changes") { set(!on) }.padding(horizontal = 14.dp),
        Alignment.Center,
    ) { Text(if (on) "Original" else "Compare", style = MaterialTheme.typography.labelLarge, color = if (on) scheme.onPrimary else scheme.onSurface, maxLines = 1) }
}

@Composable
internal fun Card(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(MaterialTheme.colorScheme.surface), content = content)

@Composable
private fun Label(text: String, actions: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(text.uppercase(), style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.4.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        actions()
    }
}

@Composable
internal fun Chip(label: String, selected: Boolean, role: Role = Role.RadioButton, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier.heightIn(min = 40.dp).clip(CircleShape)
            .then(if (selected) Modifier.background(scheme.primary) else Modifier.background(scheme.surfaceContainerHigh))
            .then(if (role == Role.RadioButton) Modifier.selectable(selected, role = role, onClick = onClick) else Modifier.clickable(role = role, onClick = onClick))
            .padding(horizontal = 16.dp),
        Alignment.Center,
    ) { Text(label, style = MaterialTheme.typography.labelLarge, color = if (selected) scheme.onPrimary else scheme.onSurface, maxLines = 1) }
}

/** The dark box a drawing sits in. */
private val stageShape = RoundedCornerShape(18.dp)

@Composable
private fun Modifier.stage(): Modifier {
    val scheme = MaterialTheme.colorScheme
    return clip(stageShape).background(scheme.background).border(BorderStroke(1.dp, scheme.outline), stageShape)
}

/** What a screen reader gets for one band: a slider, in its own column over the drawing. */
@Composable
private fun BandSemantics(levels: List<Int>, hz: List<Double>, modifier: Modifier, set: (List<Pair<Int, Int>>) -> Unit, done: () -> Unit) {
    Row(modifier) {
        for (band in 0 until EQ_BANDS) {
            val mb = levels[band]
            Box(
                Modifier.weight(1f).fillMaxHeight().semantics {
                    contentDescription = hzText(hz[band].roundToInt()); stateDescription = "${dbText(mb)} dB"
                    progressBarRangeInfo = ProgressBarRangeInfo(mb.toFloat(), -EQ_MAX_MB.toFloat()..EQ_MAX_MB.toFloat())
                    setProgress { v -> set(listOf(band to ((v / STEP_MB).roundToInt() * STEP_MB).coerceIn(-EQ_MAX_MB, EQ_MAX_MB))); done(); true }
                },
            )
        }
    }
}

/**
 * The real curve (every band's own hill, and the sum you hear) over the music as it plays. One point per band: a press
 * near a point grabs it and it follows the finger up and down; a press anywhere else scrolls the page.
 */
@Composable
private fun GraphTab(tap: SpectrumTap, isPlaying: Boolean, on: Boolean, levels: List<Int>, bands: EqShape, set: (List<Pair<Int, Int>>) -> Unit, done: () -> Unit, height: Dp) {
    val scheme = MaterialTheme.colorScheme
    val current by rememberUpdatedState(levels)
    val change by rememberUpdatedState(set)
    val finished by rememberUpdatedState(done)
    var selected by rememberSaveable { mutableIntStateOf(0) }
    var dragging by remember { mutableIntStateOf(-1) }
    val pulse by animateFloatAsState(if (dragging >= 0) 1f else 0f, spring(dampingRatio = .6f, stiffness = 500f), label = "pulse")
    val haptics = LocalHapticFeedback.current
    val measurer = rememberTextMeasurer(cacheSize = 32)
    val picture = rememberLivePicture(tap, isPlaying)
    val design = remember(levels, bands) { EqDesign(levels, shape = bands) }
    val bandHz by rememberUpdatedState(bands.hz)
    val total = remember(design) { FloatArray(CURVE_POINTS) { design.responseDb(CURVE_HZ[it]).toFloat() * 100 } }
    val hills = remember(design) { List(EQ_BANDS) { b -> FloatArray(CURVE_POINTS) { design.bandDb(b, CURVE_HZ[it]).toFloat() * 100 } } }
    // music gets quieter toward the high notes; tilting the picture up 3 dB per octave (level at 1 kHz) keeps the
    // highs moving instead of lying on the floor, and the bass off the ceiling. Like most music analyzers.
    val tilt = remember { FloatArray(Spectrum.BANDS) { 3f * log2(Spectrum.bandCenterHz(it) / 1000f) } }
    // the music as it comes out: shaped by the curve and turned down by its preamp, which only counts while the equalizer is on
    val shaped = remember(design, on) {
        val preampDb = 20 * log10(design.preamp).toFloat()
        FloatArray(Spectrum.BANDS) { if (on) design.responseDb(Spectrum.bandCenterHz(it).toDouble()).toFloat() + preampDb else 0f }
    }
    val labels = MaterialTheme.typography.labelSmall.copy(color = scheme.onSurfaceVariant, fontSize = 10.sp)

    Card {
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 14.dp), Arrangement.SpaceBetween) {
            Text(hzText(bands.hz[selected].roundToInt()), style = MaterialTheme.typography.labelLarge, color = scheme.onSurface)
            Text("${dbText(levels[selected])} dB", style = MaterialTheme.typography.labelLarge, color = scheme.primary)
        }
        Box(
            Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp).fillMaxWidth().height(height).stage()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val plot = plotIn(size.width.toFloat(), size.height.toFloat(), 30.dp.toPx(), 10.dp.toPx(), 24.dp.toPx())
                        val hit = (0 until EQ_BANDS).minBy { hypot(down.position.x - plot.x(bandHz[it]), down.position.y - plot.y(current[it].toFloat())) }
                        if (hypot(down.position.x - plot.x(bandHz[hit]), down.position.y - plot.y(current[hit].toFloat())) > GRAB.toPx()) return@awaitEachGesture
                        selected = hit
                        // a tap or a wobble only picks the point; it moves once the finger really does
                        val start = awaitTouchSlopOrCancellation(down.id) { move, _ -> move.consume() } ?: return@awaitEachGesture
                        dragging = hit
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        // keeps the finger's distance from the point, so grabbing it doesn't make it jump
                        val offset = plot.y(current[hit].toFloat()) - start.position.y
                        try {
                            drag(start.id) { move ->
                                move.consume()
                                val to = plot.mbAt(move.position.y + offset)
                                // preset values sit off the half-dB steps; a sideways drag must not turn them into Custom
                                if (to != current[hit] && to != plot.mbAt(plot.y(current[hit].toFloat()))) {
                                    if (to == 0) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    change(listOf(hit to to))
                                }
                            }
                        } finally { dragging = -1; finished() }
                    }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val plot = plotIn(size.width, size.height, 30.dp.toPx(), 10.dp.toPx(), 24.dp.toPx())
                val faint = scheme.onSurface.copy(alpha = .07f)
                GRID_MB.forEach { (mb, text) ->
                    val y = plot.y(mb.toFloat())
                    drawLine(if (mb == 0) scheme.onSurface.copy(alpha = .22f) else faint, Offset(plot.left, y), Offset(plot.right, y), 1.dp.toPx())
                    val t = measurer.measure(text, labels)
                    drawText(t, topLeft = Offset(plot.left - t.size.width - 6.dp.toPx(), y - t.size.height / 2f))
                }
                GRID_HZ.forEach { (hz, text) ->
                    val x = plot.x(hz.toDouble())
                    drawLine(faint, Offset(x, plot.top), Offset(x, plot.bottom), 1.dp.toPx())
                    val t = measurer.measure(text, labels)
                    drawText(t, topLeft = Offset((x - t.size.width / 2f).coerceIn(plot.left - 4.dp.toPx(), plot.right - t.size.width), plot.bottom + 6.dp.toPx()))
                }

                // the music, faintly, so you can see what you're shaping: -75 dB on the floor, 0 dB near the top
                picture.frame.let { }
                val px = { i: Int -> plot.x(Spectrum.bandCenterHz(i).toDouble()) }
                val py = { i: Int -> plot.bottom - ((picture.shown[i] + tilt[i] + shaped[i] + 75f) / 75f).coerceIn(0f, 1f) * (plot.bottom - plot.top) * .7f }
                val line = Path().apply {
                    // the analysis covers 40 Hz to 16 kHz; its end values are held out to the edges of the box
                    moveTo(plot.left, py(0))
                    lineTo(px(0), py(0))
                    for (i in 1 until Spectrum.BANDS - 1) quadraticTo(px(i), py(i), (px(i) + px(i + 1)) / 2, (py(i) + py(i + 1)) / 2)
                    lineTo(px(Spectrum.BANDS - 1), py(Spectrum.BANDS - 1))
                    lineTo(plot.right, py(Spectrum.BANDS - 1))
                }
                val under = Path().apply { addPath(line); lineTo(plot.right, plot.bottom); lineTo(plot.left, plot.bottom); close() }
                drawPath(under, Brush.verticalGradient(listOf(scheme.onSurface.copy(alpha = .16f), scheme.onSurface.copy(alpha = .02f)), plot.top, plot.bottom))
                drawPath(line, scheme.onSurface.copy(alpha = .18f), style = Stroke(1.dp.toPx()))

                clipRect(plot.left, plot.top, plot.right, plot.bottom) {
                    val zero = plot.y(0f)
                    fun curve(of: FloatArray) = Path().apply {
                        for (i in 0 until CURVE_POINTS) plot.x(CURVE_HZ[i]).let { x -> plot.y(of[i]).let { y -> if (i == 0) moveTo(x, y) else lineTo(x, y) } }
                    }
                    hills.forEachIndexed { b, hill ->
                        if (levels[b] == 0 && b != selected) return@forEachIndexed
                        val strength = if (b == selected) 1f else .5f
                        val path = curve(hill)
                        drawPath(Path().apply { addPath(path); lineTo(plot.right, zero); lineTo(plot.left, zero); close() }, scheme.primary.copy(alpha = .18f * strength))
                        drawPath(path, scheme.primary.copy(alpha = .75f * strength), style = Stroke(1.2.dp.toPx()))
                    }
                    drawPath(curve(total), scheme.onSurface, style = Stroke(2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }

                for (b in 0 until EQ_BANDS) {
                    val at = Offset(plot.x(bands.hz[b]), plot.y(levels[b].toFloat()))
                    val r = (if (b == selected) 8.5.dp.toPx() + 3.dp.toPx() * pulse else 6.5.dp.toPx())
                    if (b == selected) drawCircle(scheme.primary.copy(alpha = .18f + .1f * pulse), r * 2.1f, at)
                    drawCircle(scheme.background, r + 2.dp.toPx(), at)
                    drawCircle(scheme.primary, r, at)
                    if (b == selected) drawCircle(scheme.onSurface, r + 2.dp.toPx(), at, style = Stroke(1.5.dp.toPx()))
                }
            }
            BandSemantics(levels, bands.hz, Modifier.matchParentSize(), set, done)
        }
        Text(
            "Drag a point up for more of that sound, down for less.",
            Modifier.padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 14.dp), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
        )
    }
}

private fun plotIn(width: Float, height: Float, left: Float, inset: Float, below: Float) = EqPlot(left, inset, width - inset, height - below)

/**
 * The ten bands as sliders. One sweep of a finger across them draws the curve; a tap picks a band, and the box below sets
 * where it sits, its level and how wide it is.
 */
@Composable
private fun BandsTab(levels: List<Int>, bands: EqShape, base: String?, set: (List<Pair<Int, Int>>) -> Unit, done: () -> Unit, settings: Settings) {
    val scheme = MaterialTheme.colorScheme
    val current by rememberUpdatedState(levels)
    val change by rememberUpdatedState(set)
    val finished by rememberUpdatedState(done)
    var active by remember { mutableIntStateOf(-1) }
    var selected by rememberSaveable { mutableIntStateOf(0) }
    val haptics = LocalHapticFeedback.current
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val small = MaterialTheme.typography.labelSmall.copy(color = scheme.onSurfaceVariant, fontSize = 10.sp)

    // the last preset picked comes back with its own levels and every band in its usual place; with none, only the places
    val presetLevels = EQ_PRESETS.firstOrNull { it.first == base }?.second
    val canGoBack = !bands.isDefault || (presetLevels != null && levels != presetLevels)
    Label("Bands") {
        Text(
            if (presetLevels != null) "Back to $base" else "Reset bands",
            Modifier.alpha(if (canGoBack) 1f else .4f).clip(RoundedCornerShape(12.dp))
                .clickable(enabled = canGoBack, role = Role.Button) { if (presetLevels != null) settings.setEq(base, presetLevels) else settings.setEqShape(EqShape.DEFAULT) }
                .padding(horizontal = 10.dp, vertical = 10.dp),
            style = MaterialTheme.typography.labelLarge, color = scheme.onSurface, maxLines = 1,
        )
    }
    Card {
        Box(
            Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp).fillMaxWidth().height(260.dp).stage()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val w = size.width.toFloat()
                        val plot = EqPlot(0f, 30.dp.toPx(), w, size.height - 30.dp.toPx())
                        var band = bandAt(down.position.x, w)
                        // away from a thumb: a tap picks the band for the box below, anything else scrolls the page
                        if (abs(down.position.y - plot.y(current[band].toFloat())) > GRAB.toPx()) {
                            if (waitForUpOrCancellation() != null) selected = band
                            return@awaitEachGesture
                        }
                        selected = band
                        // only once the finger really moves
                        val start = awaitTouchSlopOrCancellation(down.id) { move, _ -> move.consume() } ?: return@awaitEachGesture
                        var mb = current[band]
                        // keeps the finger's distance from the thumb, so grabbing it doesn't make it jump
                        val offset = plot.y(mb.toFloat()) - start.position.y
                        active = band
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        try {
                            drag(start.id) { move ->
                                move.consume()
                                val toBand = bandAt(move.position.x, w)
                                val toMb = plot.mbAt(move.position.y + offset)
                                if (toBand != band) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (toBand != band || (toMb != current[toBand] && toMb != plot.mbAt(plot.y(current[toBand].toFloat())))) change(sweep(band, mb, toBand, toMb))
                                band = toBand; mb = toMb; active = toBand; selected = toBand
                            }
                        } finally { active = -1; finished() }
                    }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val plot = EqPlot(0f, 30.dp.toPx(), size.width, size.height - 30.dp.toPx())
                val column = size.width / EQ_BANDS
                val zero = plot.y(0f)
                drawRoundRect(scheme.primary.copy(alpha = .12f), Offset(column * selected + 2.dp.toPx(), 4.dp.toPx()), Size(column - 4.dp.toPx(), size.height - 8.dp.toPx()), CornerRadius(12.dp.toPx()))
                drawLine(
                    scheme.onSurface.copy(alpha = .2f), Offset(10.dp.toPx(), zero), Offset(size.width - 10.dp.toPx(), zero), 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 6.dp.toPx())),
                )
                // a smooth line through the thumbs (Catmull-Rom), behind them
                val points = List(EQ_BANDS) { Offset(column * (it + .5f), plot.y(levels[it].toFloat())) }
                val line = Path().apply {
                    moveTo(points[0].x, points[0].y)
                    for (k in 0 until EQ_BANDS - 1) {
                        val p0 = points[maxOf(k - 1, 0)]; val p1 = points[k]; val p2 = points[k + 1]; val p3 = points[minOf(k + 2, EQ_BANDS - 1)]
                        cubicTo(p1.x + (p2.x - p0.x) / 6, p1.y + (p2.y - p0.y) / 6, p2.x - (p3.x - p1.x) / 6, p2.y - (p3.y - p1.y) / 6, p2.x, p2.y)
                    }
                }
                drawPath(line, scheme.onSurface.copy(alpha = .3f), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
                val track = 4.dp.toPx()
                for (b in 0 until EQ_BANDS) {
                    val at = points[b]
                    drawRoundRect(scheme.onSurface.copy(alpha = .1f), Offset(at.x - track / 2, plot.top), Size(track, plot.bottom - plot.top), CornerRadius(track / 2))
                    drawRoundRect(scheme.primary, Offset(at.x - track / 2, minOf(at.y, zero)), Size(track, abs(at.y - zero)), CornerRadius(track / 2))
                    val big = b == active || b == selected
                    val thumbW = (if (big) 28.dp else 24.dp).toPx().coerceAtMost(column - 2.dp.toPx())
                    val thumbH = (if (b == active) 14.dp else 12.dp).toPx()
                    drawRoundRect(if (b == selected) scheme.primary else scheme.onSurface, Offset(at.x - thumbW / 2, at.y - thumbH / 2), Size(thumbW, thumbH), CornerRadius(thumbH / 2))
                    val value = measurer.measure(dbText(levels[b]), if (big) small.copy(color = scheme.onSurface) else small)
                    drawText(value, topLeft = Offset(at.x - value.size.width / 2f, plot.top - value.size.height - 8.dp.toPx()))
                    // a band moved from its usual place shows its own frequency in the accent colour, with a dot under it
                    val hz = bands.hz[b].roundToInt()
                    val moved = bands.moved(b)
                    val name = measurer.measure(if (hz < 1000) "$hz" else "%.1f".format(java.util.Locale.US, hz / 1000f).removeSuffix(".0") + "k", if (moved) small.copy(color = scheme.primary, fontWeight = FontWeight.Bold) else small)
                    drawText(name, topLeft = Offset(at.x - name.size.width / 2f, plot.bottom + 7.dp.toPx()))
                    if (moved) drawCircle(scheme.primary, 2.dp.toPx(), Offset(at.x, size.height - 5.dp.toPx()))
                }
            }
            BandSemantics(levels, bands.hz, Modifier.matchParentSize(), set, done)
        }
        Text(
            "Drag a slider, or sweep across them. Tap one to fine-tune it below.",
            Modifier.padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 14.dp), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
        )
    }
    Spacer(Modifier.height(12.dp))
    BandEditor(selected, levels[selected], bands, { selected = (selected + it).coerceIn(0, EQ_BANDS - 1) }, set, done, settings)
}

/** One band's frequency, level and width. Moving or widening a band makes the curve the user's own, like a drag does. */
@Composable
private fun BandEditor(band: Int, mb: Int, bands: EqShape, step: (Int) -> Unit, set: (List<Pair<Int, Int>>) -> Unit, done: () -> Unit, settings: Settings) {
    val scheme = MaterialTheme.colorScheme
    val default = EqShape.DEFAULT
    val move = { next: EqShape -> settings.setEqShape(next, save = false); if (!settings.eqOn.value) settings.setEqOn(true) }
    Card {
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Band ${band + 1} of $EQ_BANDS", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
            IconButton({ step(-1) }, enabled = band > 0) { Icon(Icons.Back, "Previous band", Modifier.size(20.dp)) }
            IconButton({ step(1) }, enabled = band < EQ_BANDS - 1) { Icon(Icons.Back, "Next band", Modifier.size(20.dp).graphicsLayer { scaleX = -1f }) }
        }
        TuneSlider(
            "Frequency", hzText(bands.hz[band].roundToInt()), bands.hz[band] != default.hz[band], eqHzPos(bands.hz[band]), 0f..1f, eqHzPos(default.hz[band]), Fill.CENTRE,
            { move(bands.with(band, hz = eqHzAt(it))) }, done, hint = "Which part of the sound this band changes.",
        )
        TuneSlider(
            "Level", "${dbText(mb)} dB", mb != 0, mb / 100f, -EQ_MAX_MB / 100f..EQ_MAX_MB / 100f, 0f, Fill.CENTRE,
            { set(listOf(band to ((it * 100 / STEP_MB).roundToInt() * STEP_MB).coerceIn(-EQ_MAX_MB, EQ_MAX_MB))) }, done,
        )
        TuneSlider(
            "Width", eqQText(bands.q[band]), bands.q[band] != default.q[band], eqQPos(bands.q[band]), 0f..1f, eqQPos(default.q[band]), Fill.CENTRE,
            { move(bands.with(band, q = eqQAt(it))) }, done, hint = "Narrow fixes one spot. Wide shapes a whole range.", divider = false,
        )
        Row(Modifier.fillMaxWidth().padding(end = 8.dp, bottom = 6.dp), Arrangement.End) {
            TextButton({ settings.setEqShape(bands.with(band, default.hz[band], default.q[band])) }, enabled = bands.moved(band)) { Text("Reset this band") }
        }
    }
}

/**
 * Headphones and the phone speaker each keep their own sound, when switched on. The page then says whose sound it is
 * changing; the app switches by itself as headphones come and go.
 */
@Composable
private fun SoundSetCard(settings: Settings, on: Boolean, set: String) {
    val scheme = MaterialTheme.colorScheme
    val context = androidx.compose.ui.platform.LocalContext.current
    // what plays now; read again whenever the set changes, which is when the output did
    val output = remember(set, on) { com.volvasight.muvyn.player.outputInfo(context) }
    Card {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .toggleable(on, role = Role.Switch) { settings.setPerDevice(it, com.volvasight.muvyn.player.soundSetFor(output.kind)) }
                .padding(horizontal = 16.dp, vertical = 8.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Separate sound for headphones", style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
                Text(if (on) "On · switches by itself" else "Off · one sound for everything", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
            Switch(on, null, colors = switchColors())
        }
        if (on) {
            val headphones = set == Settings.HEADPHONES
            val what = when {
                !headphones -> "Built in"
                output.kind == com.volvasight.muvyn.player.OutputKind.Phone -> "Headphones"
                output.kind == com.volvasight.muvyn.player.OutputKind.Bluetooth -> "${output.name} · Bluetooth"
                else -> "${output.name} · Wired"
            }
            Row(
                Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(scheme.background).padding(12.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
            ) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(scheme.primary.copy(alpha = .18f)), contentAlignment = Alignment.Center) {
                    Icon(if (headphones) Icons.Headphones else Icons.Phone, null, Modifier.size(20.dp), tint = scheme.primary)
                }
                Column(Modifier.weight(1f)) {
                    Text("For: " + if (headphones) "Headphones" else "Phone speaker", style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
                    Text(
                        "$what. Changes on this page are for ${if (headphones) "these headphones" else "the speaker"} only.",
                        style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                if (headphones) "Disconnect them to set the phone speaker's sound." else "Connect headphones to set their sound.",
                Modifier.padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 14.dp), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
            )
        }
    }
}

private class LivePicture {
    val shown = FloatArray(Spectrum.BANDS) { Spectrum.FLOOR_DB }
    /** Counts drawn frames; reading it is what makes the graph redraw with the music. */
    var frame by mutableIntStateOf(0)
}

/** The level of each [Spectrum] band to draw now, following the music smoothly; sinks to the floor when paused. */
@Composable
private fun rememberLivePicture(tap: SpectrumTap, isPlaying: Boolean): LivePicture {
    val playing by rememberUpdatedState(isPlaying)
    val target = remember { FloatArray(Spectrum.BANDS) { Spectrum.FLOOR_DB } }
    val picture = remember { LivePicture() }
    val context = LocalContext.current
    // with animations turned off in the phone's settings the wave drifts slowly instead of jumping to the beat
    val reduced = remember { android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    LifecycleResumeEffect(Unit) { tap.clear(); tap.listening = true; onPauseOrDispose { tap.listening = false } }
    LaunchedEffect(Unit) {
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            tap.next((now - last) / 1e6f)?.let { f ->
                // neighbours mixed in a little, so one loud band shows as a hill, not a spike
                for (i in target.indices) target[i] = (f[maxOf(i - 1, 0)] + 2 * f[i] + f[minOf(i + 1, f.size - 1)]) / 4
            }
            last = now
            for (i in picture.shown.indices) {
                val to = if (playing) target[i] else Spectrum.FLOOR_DB
                picture.shown[i] += (to - picture.shown[i]) * if (reduced) .03f else if (to > picture.shown[i]) .45f else .2f
            }
            picture.frame++
        }
    }
    return picture
}

/** "+3", "−1.5", "0". */
internal fun dbText(mb: Int): String {
    val db = abs(mb) / 100f
    val text = if (mb % 100 == 0) "${db.toInt()}" else "%.1f".format(java.util.Locale.US, db)
    return if (mb > 0) "+$text" else if (mb < 0) "−$text" else text
}

/** "62 Hz", "910 Hz", "3.6 kHz", "14 kHz". */
internal fun hzText(hz: Int): String = when {
    hz < 1000 -> "$hz Hz"
    hz < 10_000 -> "%.1f".format(java.util.Locale.US, hz / 1000f).removeSuffix(".0") + " kHz"
    else -> "${(hz / 1000f).roundToInt()} kHz"
}

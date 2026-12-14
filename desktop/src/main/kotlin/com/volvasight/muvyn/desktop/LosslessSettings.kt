package com.volvasight.muvyn.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.volvasight.muvyn.data.Settings
import com.volvasight.muvyn.data.source.AddOn
import com.volvasight.muvyn.data.source.AddOnProblem
import com.volvasight.muvyn.data.source.AddOnRefused
import com.volvasight.muvyn.data.source.AddOnStatus
import com.volvasight.muvyn.data.source.AddOns
import com.volvasight.muvyn.data.source.StatusTone
import com.volvasight.muvyn.data.source.addOnHost
import com.volvasight.muvyn.data.source.addOnStatusText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

/** Monochrome and the add-ons in one ordered list, opened from Sound & playback. Drag a row, or use its up and down buttons. */
@Composable
internal fun LosslessSettings(services: Services, addOns: AddOns, onBack: () -> Unit) {
    val s = services.library.settings
    val order by s.losslessOrder.collectAsState()
    val list by s.addOns.collectAsState()
    val monochrome by s.monochrome.collectAsState()
    val now by produceState(System.currentTimeMillis()) { while (true) { delay(20_000); value = System.currentTimeMillis() } }
    var dragging by remember { mutableStateOf<String?>(null) }
    var dragY by remember { mutableFloatStateOf(0f) }
    fun nameOf(origin: String) = if (origin == Settings.MONOCHROME) "Monochrome" else list.firstOrNull { it.origin == origin }?.name ?: origin

    Column(Modifier.padding(top = 14.dp)) {
        val back = remember { MutableInteractionSource() }
        Row(Modifier.clip(RoundedCornerShape(8.dp)).press(back, shape = RoundedCornerShape(8.dp), onClick = onBack).padding(end = 10.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Back, null, Modifier.size(20.dp), tint = Palette.accent)
            Text("Sound & playback", color = Palette.accent, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        }
        Text("Lossless", fontFamily = Heading, fontSize = 24.sp, color = Palette.ink, modifier = Modifier.padding(top = 10.dp))
        Text("FLAC, 5–10× the data. Unofficial: any source here can stop working.", color = Palette.ink2, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
        Kicker("Sources", Modifier.padding(start = 4.dp, top = 22.dp, bottom = 4.dp))
        Text("All are asked at once. When more than one has the song, the higher one plays. Drag to change the order.", color = Palette.ink2, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp, bottom = 10.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.surface).border(1.dp, Palette.line, RoundedCornerShape(14.dp))) {
            order.forEachIndexed { i, origin ->
                key(origin) {
                    val a = list.firstOrNull { it.origin == origin }
                    val status by (if (a != null) addOns.status(a.key) else remember { MutableStateFlow<AddOnStatus>(AddOnStatus.Unknown) }).collectAsState()
                    val (text, tone) = when {
                        a != null -> addOnStatusText(a, status, false, now)
                        monochrome -> "Unofficial, can stop working any day." to StatusTone.PLAIN
                        else -> "Off" to StatusTone.IDLE
                    }
                    val hover = remember { MutableInteractionSource() }
                    val hovered by hover.collectIsHoveredAsState()
                    var focused by remember { mutableStateOf(false) }
                    var rowPx by remember { mutableIntStateOf(1) }
                    val lifted = dragging == origin
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 64.dp).zIndex(if (lifted) 1f else 0f).onSizeChanged { rowPx = it.height }
                            .graphicsLayer { translationY = if (lifted) dragY else 0f }
                            .background(if (lifted) Palette.high else Color.Transparent)
                            .hoverable(hover).onFocusChanged { focused = it.hasFocus }
                            .padding(start = 6.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            Modifier.size(32.dp, 40.dp).pointerHoverIcon(PointerIcon.Hand).pointerInput(origin) {
                                detectDragGestures(
                                    onDragStart = { dragging = origin; dragY = 0f },
                                    onDragEnd = { dragging = null; dragY = 0f },
                                    onDragCancel = { dragging = null; dragY = 0f },
                                ) { change, amount ->
                                    change.consume()
                                    dragY += amount.y
                                    // past half a row it swaps with its neighbour; the lift stays under the pointer
                                    val cur = s.losslessOrder.value
                                    val at = cur.indexOf(origin)
                                    if (dragY > rowPx / 2f && at < cur.lastIndex) { s.moveLossless(origin, at + 1); dragY -= rowPx }
                                    else if (dragY < -rowPx / 2f && at > 0) { s.moveLossless(origin, at - 1); dragY += rowPx }
                                }
                            },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.DragHandle, "Drag to move", Modifier.size(18.dp), tint = Palette.ink2) }
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(nameOf(origin), fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = Palette.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (a == null) Text("Built in", Modifier.padding(start = 8.dp).clip(RoundedCornerShape(6.dp)).background(Palette.high).padding(horizontal = 6.dp, vertical = 1.dp),
                                    fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Palette.ink2)
                            }
                            if (a != null) Text(addOnHost(a.base), color = Palette.ink2, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        StatusText(text, tone, Modifier.widthIn(max = 260.dp))
                        // shown on hover and keyboard focus, always there for Tab to reach
                        Row(Modifier.alpha(if (hovered || focused) 1f else 0f)) {
                            MoveButton("Move up", -90f, i > 0) { s.moveLossless(origin, i - 1) }
                            MoveButton("Move down", 90f, i < order.lastIndex) { s.moveLossless(origin, i + 1) }
                        }
                        val on = a?.on ?: monochrome
                        Box(Modifier.press(shape = CircleShape) { if (a != null) s.setAddOn(a.copy(on = !on)) else s.setMonochrome(!on) }) { OnOffSwitch(on) }
                        Box(Modifier.widthIn(min = 64.dp), contentAlignment = Alignment.CenterEnd) {
                            if (a != null) Box(Modifier.clip(RoundedCornerShape(8.dp)).press(shape = RoundedCornerShape(8.dp)) { s.removeAddOn(a.key) }.padding(horizontal = 6.dp, vertical = 4.dp)) { Action("Remove", danger = true) }
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.line))
                }
            }
            AddBox(s, addOns)
        }
        Text("Add-ons get the song’s title, artist and length, nothing else.", color = Palette.ink2, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp, top = 12.dp))
    }
}

@Composable
private fun StatusText(text: String, tone: StatusTone, modifier: Modifier) {
    val ok = if (Palette.dark) Color(0xFF5CCB8F) else Color(0xFF1B7F4B)
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val dot = Modifier.size(8.dp).clip(CircleShape)
        when (tone) {
            StatusTone.OK -> Box(dot.background(ok))
            StatusTone.BAD -> Box(dot.background(Palette.danger))
            StatusTone.IDLE -> Box(dot.border(1.5.dp, Palette.ink2, CircleShape))
            StatusTone.PLAIN -> Box(dot.background(Palette.ink.copy(alpha = 0.25f)))
        }
        Text(text, fontSize = 13.sp, color = when (tone) { StatusTone.OK -> Palette.ink; StatusTone.BAD -> Palette.danger; else -> Palette.ink2 }, maxLines = 2)
    }
}

@Composable
private fun MoveButton(label: String, turn: Float, enabled: Boolean, onClick: () -> Unit) = Tip(label) {
    Box(Modifier.size(30.dp).clip(CircleShape).press(enabled = enabled, shape = CircleShape, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(Icons.Chevron, label, Modifier.size(18.dp).rotate(turn), tint = if (enabled) Palette.ink2 else Palette.ink2.copy(alpha = 0.3f))
    }
}

private sealed interface Check {
    data object Empty : Check
    data object Checking : Check
    data class Found(val addOn: AddOn) : Check
    data class Refused(val problem: AddOnProblem) : Check
}

/** "Add an add-on" opens right in the list: paste a link, see the add-on's name and host, then Add puts it at the bottom. */
@Composable
private fun AddBox(s: Settings, addOns: AddOns) {
    var open by remember { mutableStateOf(false) }
    var link by remember { mutableStateOf("") }
    var check by remember { mutableStateOf<Check>(Check.Empty) }
    fun close() { open = false; link = ""; check = Check.Empty }
    LaunchedEffect(link) {
        if (link.isBlank()) { check = Check.Empty; return@LaunchedEffect }
        delay(500)
        check = Check.Checking
        check = try { Check.Found(addOns.read(link)) } catch (e: AddOnRefused) { Check.Refused(e.problem) } catch (e: CancellationException) { throw e } catch (_: Exception) { Check.Refused(AddOnProblem.UNREACHABLE) }
    }
    if (!open) {
        Row(Modifier.fillMaxWidth().press { open = true }.padding(horizontal = 18.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Plus, null, Modifier.size(18.dp), tint = Palette.accent)
            Text("Add an add-on", color = Palette.accent, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        }
        return
    }
    val found = (check as? Check.Found)?.addOn
    fun add() { found?.let(s::addAddOn); close() }
    Column(Modifier.fillMaxWidth().padding(18.dp)) {
        Text("Add an add-on", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = Palette.ink)
        Text("Paste the link its maker gave you.", color = Palette.ink2, fontSize = 13.sp)
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val bad = check is Check.Refused
            Box(
                Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(10.dp)).background(Palette.ink.copy(alpha = 0.06f))
                    .border(if (bad) 2.dp else 1.dp, if (bad) Palette.danger else Palette.line, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (link.isEmpty()) Text("https://…", color = Palette.ink2, fontSize = 14.sp)
                BasicTextField(link, { link = it.trim() }, singleLine = true, textStyle = TextStyle(color = Palette.ink, fontSize = 14.sp), cursorBrush = SolidColor(Palette.accent), modifier = Modifier.fillMaxWidth())
            }
            if (found == null) { Buttons(false, ::close, ::add) }
        }
        when (val c = check) {
            Check.Checking -> Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(16.dp), color = Palette.accent, strokeWidth = 2.dp)
                Text("Checking the link…", color = Palette.ink2, fontSize = 13.sp)
            }
            is Check.Found -> Row(
                Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.accent.copy(alpha = 0.12f))
                    .border(1.dp, Palette.accent.copy(alpha = 0.35f), RoundedCornerShape(12.dp)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Palette.accent), contentAlignment = Alignment.Center) {
                    Text(c.addOn.name.take(1).uppercase(), color = Palette.onAccent, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                }
                Column(Modifier.weight(1f)) {
                    Text(c.addOn.name, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Palette.ink)
                    Text(listOfNotNull(addOnHost(c.addOn.base), c.addOn.version.takeIf { it.isNotEmpty() }?.let { "version $it" }, "goes to the bottom of the list").joinToString(" · "),
                        color = Palette.ink2, fontSize = 13.sp)
                }
                Buttons(true, ::close, ::add)
            }
            is Check.Refused -> Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(if (c.problem.text.endsWith(".")) c.problem.text else "${c.problem.text}.") }
                    if (c.problem.hint.isNotEmpty()) append(" ${c.problem.hint}")
                },
                color = Palette.danger, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp),
            )
            Check.Empty -> {}
        }
    }
}

@Composable
private fun Buttons(canAdd: Boolean, cancel: () -> Unit, add: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.clip(RoundedCornerShape(18.dp)).press(shape = RoundedCornerShape(18.dp), onClick = cancel).padding(horizontal = 14.dp, vertical = 8.dp)) { Action("Cancel") }
        Box(
            Modifier.clip(RoundedCornerShape(18.dp)).background(if (canAdd) Palette.accent else Palette.ink.copy(alpha = 0.08f))
                .press(enabled = canAdd, shape = RoundedCornerShape(18.dp), onClick = add).padding(horizontal = 18.dp, vertical = 8.dp),
        ) { Text("Add", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = if (canAdd) Palette.onAccent else Palette.ink2) }
    }
}

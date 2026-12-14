package com.volvasight.muvyn.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.volvasight.muvyn.data.source.Song

/** Which songs of a page are ticked (by place in the list) and whether picking is on. Leaving the page drops it. */
class Picks {
    var active by mutableStateOf(false); private set
    var ids by mutableStateOf(emptySet<Int>()); private set
    private var last = -1

    fun start() { active = true }
    fun toggle(i: Int) { active = true; ids = if (i in ids) ids - i else ids + i; last = i }
    /** Ticks from the last toggled song to [to]; with none toggled yet, only [to]. */
    fun range(to: Int) {
        active = true
        val from = if (last < 0) to else last
        ids = ids + (minOf(from, to)..maxOf(from, to))
        last = to
    }
    fun all(count: Int) { ids = (0 until count).toSet() }
    fun none() { ids = emptySet() }
    fun leave() { active = false; ids = emptySet(); last = -1 }
}

/** Remembers the page's [Picks] and hands them to the window so Esc can leave; gone with the page. */
@Composable
fun rememberPicks(services: Services, key: Any?): Picks {
    val picks = remember(key) { Picks() }
    DisposableEffect(picks) { services.picks = picks; onDispose { if (services.picks === picks) services.picks = null } }
    return picks
}

/** Writes whether Ctrl/Cmd (0) and Shift (1) were down at the last press into [held]. */
fun Modifier.tickKeys(held: BooleanArray): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            if (e.type == PointerEventType.Press) { held[0] = e.keyboardModifiers.isCtrlPressed || e.keyboardModifiers.isMetaPressed; held[1] = e.keyboardModifiers.isShiftPressed }
        }
    }
}

/** The tick box; [on] null is "some ticked". */
@Composable
fun TickBox(on: Boolean?) {
    val filled = on != false
    Box(
        Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).then(if (filled) Modifier.background(Palette.accent) else Modifier.border(2.dp, Palette.ink.copy(alpha = 0.4f), RoundedCornerShape(6.dp))),
        contentAlignment = Alignment.Center,
    ) {
        if (on == true) Icon(Icons.Check, null, Modifier.size(16.dp), tint = Color.White)
        else if (on == null) Box(Modifier.width(10.dp).height(2.dp).background(Color.White))
    }
}

/** What stands at the front of the line above the songs: Select songs, or while picking the box that ticks all or none. */
@Composable
fun SelectLine(picks: Picks, count: Int, modifier: Modifier = Modifier, lead: @Composable () -> Unit) {
    Row(modifier.fillMaxWidth().height(52.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        if (picks.active) {
            val n = picks.ids.count { it < count }
            val every = n == count
            Row(
                Modifier.testTag("select-all").height(36.dp).clip(RoundedCornerShape(8.dp)).press(shape = RoundedCornerShape(8.dp)) { if (every) picks.none() else picks.all(count) }.padding(end = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TickBox(if (every) true else if (n > 0) null else false)
                Text(if (every) "Select none" else "Select all", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = Palette.ink)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                KeyHint("Shift"); Text("-click picks a range", color = Palette.ink2, fontSize = 13.sp)
                Text("·", color = Palette.ink2.copy(alpha = 0.5f), modifier = Modifier.padding(horizontal = 4.dp))
                KeyHint("Esc"); Text("stops picking", color = Palette.ink2, fontSize = 13.sp)
            }
        } else {
            lead()
            Tip("Or Ctrl-click a song to pick it. Shift-click picks every song in between.") {
                Row(
                    Modifier.testTag("select-songs").height(36.dp).clip(RoundedCornerShape(18.dp)).border(1.dp, Palette.ink.copy(alpha = 0.2f), RoundedCornerShape(18.dp))
                        .press(shape = RoundedCornerShape(18.dp)) { picks.start() }.padding(start = 11.dp, end = 14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Check, null, Modifier.size(18.dp), tint = Palette.ink)
                    Text("Select songs", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = Palette.ink)
                }
            }
        }
    }
}

@Composable
private fun KeyHint(text: String) = Box(Modifier.height(22.dp).widthIn(min = 22.dp).clip(RoundedCornerShape(6.dp)).background(Palette.high).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
    Text(text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Palette.ink2)
}

/** The bar over the player bar while picking. */
@Composable
fun SelectBar(services: Services, picks: Picks, songs: List<Song>, savedIds: Set<String>, modifier: Modifier = Modifier) {
    val picked = songs.filterIndexed { i, _ -> i in picks.ids }
    val n = picked.size
    val saved = picked.count { it.id in savedIds }
    val toSave = n - saved
    val line = when {
        n == 0 -> "Tick songs to save them"
        saved == 0 -> "$toSave ${if (toSave == 1) "song" else "songs"} to save"
        saved == 1 -> "1 of these is already saved. It won’t be saved again."
        else -> "$saved of these are already saved. They won’t be saved again."
    }
    val allSaved = n > 0 && toSave == 0
    Row(
        modifier.padding(start = 24.dp, end = 16.dp).fillMaxWidth().height(72.dp).clip(RoundedCornerShape(18.dp)).background(Palette.surface)
            .border(1.dp, Palette.ink.copy(alpha = 0.1f), RoundedCornerShape(18.dp)).testTag("select-bar").padding(start = 12.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Tip("Stop picking", "Esc") {
            Box(Modifier.size(40.dp).clip(CircleShape).press(shape = CircleShape) { picks.leave() }.testTag("select-leave"), contentAlignment = Alignment.Center) {
                Icon(Icons.Close, "Stop picking", Modifier.size(22.dp), tint = Palette.ink2)
            }
        }
        Column(Modifier.weight(1f)) {
            Text("$n selected", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Palette.ink, maxLines = 1)
            Text(line, fontSize = 12.5.sp, color = Palette.ink2, maxLines = 1)
        }
        val done = { picks.leave() }
        Pill(if (allSaved) "Copy to Music folder" else "Save and copy to Music folder", Icons.Folder, enabled = n > 0) { services.saveMany(picked, export = true, done = done) }
        Pill(if (allSaved) "Already saved" else "Save on this computer", Icons.Download, accent = true, enabled = toSave > 0) { services.saveMany(picked, export = false, done = done) }
    }
}

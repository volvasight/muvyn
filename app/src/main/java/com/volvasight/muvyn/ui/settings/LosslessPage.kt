package com.volvasight.muvyn.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.volvasight.muvyn.data.Settings
import com.volvasight.muvyn.data.source.AddOn
import com.volvasight.muvyn.data.source.AddOnProblem
import com.volvasight.muvyn.data.source.AddOnRefused
import com.volvasight.muvyn.data.source.AddOnStatus
import com.volvasight.muvyn.data.source.AddOns
import com.volvasight.muvyn.data.source.StatusTone
import com.volvasight.muvyn.data.source.addOnHost
import com.volvasight.muvyn.data.source.addOnStatusText
import com.volvasight.muvyn.data.source.ordinal
import com.volvasight.muvyn.ui.Icons
import com.volvasight.muvyn.ui.theme.isDark
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** HiFi, Monochrome and the add-ons in one ordered list: the higher one with the song plays. */
@Composable
fun LosslessSettings(vm: SettingsViewModel, onBack: () -> Unit, bottomInset: Dp) {
    val addOns = vm.addOns ?: return
    val s = vm.settings
    val order by s.losslessOrder.collectAsStateWithLifecycle()
    val list by s.addOns.collectAsStateWithLifecycle()
    val hifi by s.hifi.collectAsStateWithLifecycle()
    val monochrome by s.monochrome.collectAsStateWithLifecycle()
    val headStart by s.losslessHeadStart.collectAsStateWithLifecycle()
    val upgradeOnMobile by s.upgradeOnMobileData.collectAsStateWithLifecycle()
    // "tries again in N min" counts down while the page is open
    val now by produceState(System.currentTimeMillis()) { while (true) { delay(20_000); value = System.currentTimeMillis() } }
    var options by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf<String?>(null) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val scheme = MaterialTheme.colorScheme
    fun nameOf(origin: String) = when (origin) {
        Settings.HIFI -> "HiFi"
        Settings.MONOCHROME -> "Monochrome"
        else -> list.firstOrNull { it.origin == origin }?.name ?: origin
    }

    Page("Lossless", onBack, bottomInset) {
        Text("FLAC, 5–10× the data. Unofficial: any source here can stop working.", Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp)) {
            Text("Sources", style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
            Text("All are asked at once. When more than one has the song, the higher one plays. Hold the dots on the left to move one.",
                Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
        Group("") {
            order.forEach { origin ->
                key(origin) {
                    val a = list.firstOrNull { it.origin == origin }
                    val status by (if (a != null) addOns.status(a.key) else remember { MutableStateFlow<AddOnStatus>(AddOnStatus.Unknown) }).collectAsStateWithLifecycle()
                    val builtInOn = if (origin == Settings.HIFI) hifi else monochrome
                    val (text, tone) = when {
                        a != null -> addOnStatusText(a, status, addOns.metered(), now)
                        !builtInOn -> "Off" to StatusTone.IDLE
                        origin == Settings.HIFI -> "Several public servers, all asked at once. Unofficial, can stop working any day." to StatusTone.PLAIN
                        else -> "Unofficial, can stop working any day." to StatusTone.PLAIN
                    }
                    var rowPx by remember { mutableIntStateOf(1) }
                    val lifted = dragging == origin
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 76.dp).zIndex(if (lifted) 1f else 0f).onSizeChanged { rowPx = it.height }
                            .graphicsLayer { translationY = if (lifted) dragY else 0f }
                            .background(if (lifted) scheme.surfaceContainerHigh else Color.Transparent)
                            .clickable(onClickLabel = "Options") { options = origin }.padding(start = 4.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
                        Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(44.dp, 52.dp).pointerInput(origin) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { dragging = origin; dragY = 0f },
                                    onDragEnd = { dragging = null; dragY = 0f },
                                    onDragCancel = { dragging = null; dragY = 0f },
                                ) { change, amount ->
                                    change.consume()
                                    dragY += amount.y
                                    // past half a row it swaps with its neighbour; the lift is kept under the finger
                                    val cur = s.losslessOrder.value
                                    val i = cur.indexOf(origin)
                                    if (dragY > rowPx / 2f && i < cur.lastIndex) { vm.moveLossless(origin, i + 1); dragY -= rowPx }
                                    else if (dragY < -rowPx / 2f && i > 0) { vm.moveLossless(origin, i - 1); dragY += rowPx }
                                }
                            },
                            Alignment.Center,
                        ) { Icon(Icons.DragHandle, "Hold to move", Modifier.size(20.dp), tint = scheme.onSurfaceVariant) }
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(nameOf(origin), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (a == null) Text("Built in", Modifier.padding(start = 6.dp).clip(RoundedCornerShape(6.dp)).background(scheme.surfaceContainerHigh).padding(horizontal = 6.dp),
                                    fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = scheme.onSurfaceVariant)
                            }
                            if (a != null) Text(addOnHost(a.base) + if (a.wifiOnly) " · Only on Wi-Fi" else "", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            StatusLine(text, tone)
                        }
                        val on = a?.on ?: builtInOn
                        Switch(on, { v ->
                            when {
                                a != null -> vm.setAddOn(a.copy(on = v))
                                origin == Settings.HIFI -> vm.setHifi(v)
                                else -> vm.setMonochrome(v)
                            }
                        }, colors = switchColors())
                    }
                    HorizontalDivider(color = scheme.outlineVariant)
                }
            }
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { adding = true }.padding(horizontal = 16.dp),
                Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
            ) {
                Icon(Icons.Plus, null, Modifier.size(22.dp), tint = scheme.primary)
                Text("Add an add-on", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = scheme.primary)
            }
        }
        Text("HiFi servers and add-ons get the song's title, artist and length, nothing else.", Modifier.padding(start = 22.dp, end = 22.dp, top = 12.dp),
            style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        Group("When lossless wins") {
            SwitchItem("Wait a moment for lossless", "A tapped song gives lossless about 2 seconds before YouTube starts it, so the first play is FLAC more often. Songs may start a little slower.", headStart, vm::setLosslessHeadStart)
            SwitchItem("Upgrade on mobile data", "A better copy found after a song started is downloaded on mobile data too, not only on Wi-Fi. FLAC is 5–10× the data.", upgradeOnMobile, vm::setUpgradeOnMobileData)
        }
    }

    options?.let { origin ->
        val i = order.indexOf(origin)
        if (i >= 0) OptionsSheet(vm, origin, list.firstOrNull { it.origin == origin }, i, order, ::nameOf) { options = null }
    }
    if (adding) AddSheet(vm, addOns) { adding = false }
}

@Composable
private fun StatusLine(text: String, tone: StatusTone) {
    val scheme = MaterialTheme.colorScheme
    val ok = if (isDark()) Color(0xFF5CCB8F) else Color(0xFF1B7F4B)
    Row(Modifier.padding(top = 1.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        val dot = Modifier.size(8.dp).clip(CircleShape)
        when (tone) {
            StatusTone.OK -> Box(dot.background(ok))
            StatusTone.BAD -> Box(dot.background(scheme.error))
            StatusTone.IDLE -> Box(dot.border(1.5.dp, scheme.onSurfaceVariant, CircleShape))
            StatusTone.PLAIN -> Box(dot.background(scheme.outline))
        }
        Text(text, style = MaterialTheme.typography.bodySmall, color = when (tone) { StatusTone.OK -> scheme.onSurface; StatusTone.BAD -> scheme.error; else -> scheme.onSurfaceVariant })
    }
}

/** One source's options: Only on Wi-Fi, move up or down for anyone who can't drag, and Remove for an add-on. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OptionsSheet(vm: SettingsViewModel, origin: String, a: AddOn?, i: Int, order: List<String>, nameOf: (String) -> String, onClose: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = scheme.surface) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 24.dp)) {
            Text(nameOf(origin), Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(listOfNotNull(a?.let { addOnHost(it.base) }, "${ordinal(i + 1)} in the list").joinToString(" · "),
                Modifier.padding(start = 24.dp, end = 24.dp, top = 2.dp), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
            Group("") {
                if (a != null) SwitchItem("Only on Wi-Fi", "On mobile data it waits. Saves data.", a.wifiOnly) { vm.setAddOn(a.copy(wifiOnly = it)) }
                if (i > 0) Item("Move up", "Ask it before ${nameOf(order[i - 1])}", onClick = { vm.moveLossless(origin, i - 1) }) { Icon(Icons.Chevron, null, Modifier.rotate(-90f), tint = scheme.onSurfaceVariant) }
                if (i < order.lastIndex) Item("Move down", "Ask ${nameOf(order[i + 1])} before it", onClick = { vm.moveLossless(origin, i + 1) }) { Icon(Icons.Chevron, null, Modifier.rotate(90f), tint = scheme.onSurfaceVariant) }
            }
            if (a != null) Group("") { Item("Remove add-on", "Songs you saved from it stay saved.", danger = true, onClick = { vm.removeAddOn(a.key); onClose() }) }
        }
    }
}

private sealed interface Check {
    data object Empty : Check
    data object Checking : Check
    data class Found(val addOn: AddOn) : Check
    data class Refused(val problem: AddOnProblem) : Check
}

/** The problem's words with its second sentence. */
internal fun problemText(p: AddOnProblem) = listOf(if (p.text.endsWith(".")) p.text else "${p.text}.", p.hint).filter { it.isNotEmpty() }.joinToString(" ")

/**
 * Paste a link, see which host it names, and only when Check is tapped is that host contacted; then its name and
 * host show before Add. Nothing is fetched for a link merely pasted — it may have come from anywhere.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddSheet(vm: SettingsViewModel, addOns: AddOns, onClose: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf("") }
    var check by remember { mutableStateOf<Check>(Check.Empty) }
    // read off the pasted text alone, no fetch: the host Check would contact
    val host = link.trim().trimEnd('/').removeSuffix("/manifest.json").trimEnd('/')
        .takeIf { it.isNotEmpty() && it.toHttpUrlOrNull() != null }?.let(::addOnHost)
    fun checkNow() {
        val target = link
        check = Check.Checking
        scope.launch {
            val result = try { Check.Found(addOns.read(target)) } catch (e: AddOnRefused) { Check.Refused(e.problem) } catch (e: CancellationException) { throw e } catch (_: Exception) { Check.Refused(AddOnProblem.UNREACHABLE) }
            if (link == target) check = result
        }
    }
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = scheme.surface) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 24.dp)) {
            Text("Add an add-on", Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("Paste the link its maker gave you.", Modifier.padding(start = 24.dp, end = 24.dp, top = 2.dp), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
            OutlinedTextField(
                link, { link = it.trim(); check = Check.Empty }, Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 18.dp), singleLine = true,
                label = { Text("Add-on link") }, isError = check is Check.Refused,
                trailingIcon = {
                    TextButton({
                        context.getSystemService(android.content.ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }
                            ?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()?.let { link = it; check = Check.Empty }
                    }) { Text("Paste") }
                },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(autoCorrectEnabled = false, keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri),
            )
            if (link.isNotBlank() && check !is Check.Found) {
                Text(
                    if (host != null) "Nothing is contacted yet. Check will ask $host for its add-on manifest."
                    else "Paste the whole link, starting with https:// (or http:// on your home network).",
                    Modifier.padding(start = 24.dp, end = 24.dp, top = 6.dp), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
                )
            }
            when (val c = check) {
                Check.Checking -> Row(
                    Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(scheme.surfaceContainerHigh).padding(14.dp, 14.dp),
                    Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.5.dp)
                    Text("Checking the link…", style = MaterialTheme.typography.bodyLarge)
                }
                is Check.Found -> {
                    Row(
                        Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(scheme.primary.copy(alpha = .12f))
                            .border(1.dp, scheme.primary.copy(alpha = .35f), RoundedCornerShape(16.dp)).padding(14.dp, 14.dp),
                        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(scheme.primary), Alignment.Center) {
                            Text(c.addOn.name.take(1).uppercase(), color = scheme.onPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                        }
                        Column {
                            Text(c.addOn.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                            Text(listOfNotNull(addOnHost(c.addOn.base), c.addOn.version.takeIf { it.isNotEmpty() }?.let { "version $it" }).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                        }
                    }
                    Text("It goes to the bottom of the list. It will get the song's title, artist and length, nothing else.",
                        Modifier.padding(start = 24.dp, end = 24.dp, top = 6.dp), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                }
                is Check.Refused -> Text(problemText(c.problem), Modifier.padding(start = 24.dp, end = 24.dp, top = 6.dp), style = MaterialTheme.typography.bodySmall, color = scheme.error)
                Check.Empty -> {}
            }
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 22.dp), Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(onClose) { Text("Cancel") }
                val found = (check as? Check.Found)?.addOn
                if (found != null) {
                    Button({ vm.addAddOn(found); onClose() },
                        colors = ButtonDefaults.buttonColors(containerColor = scheme.primary, contentColor = scheme.onPrimary)) { Text("Add") }
                } else {
                    Button(::checkNow, enabled = host != null && check != Check.Checking,
                        colors = ButtonDefaults.buttonColors(containerColor = scheme.primary, contentColor = scheme.onPrimary)) {
                        Text(if (check == Check.Checking) "Checking…" else "Check")
                    }
                }
            }
        }
    }
}

package com.volvasight.muvyn.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.volvasight.muvyn.ui.Icons

/** The line over the select buttons when some picked songs are saved already; null when none are. */
fun skipLine(alreadySaved: Int): String? = when (alreadySaved) {
    0 -> null
    1 -> "1 of these is already saved. It won’t be saved again."
    else -> "$alreadySaved of these are already saved. They won’t be saved again."
}

/** Select mode's top bar: × leaves, the count, and Select all (Select none once every song is ticked). */
@Composable
fun SelectTopBar(count: Int, allPicked: Boolean, onClose: () -> Unit, onAll: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).then(modifier).height(64.dp).padding(start = 4.dp, end = 8.dp),
        Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
    ) {
        IconButton(onClose, Modifier.size(48.dp)) { Icon(Icons.Close, "Close") }
        Text("$count selected", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold))
        TextButton(onAll, Modifier.height(48.dp)) { Text(if (allPicked) "Select none" else "Select all", fontWeight = FontWeight.SemiBold) }
    }
}

/**
 * Select mode's two actions, in place of the mini player and tabs. Greyed out with nothing picked; when every picked
 * song is saved already ([allSaved]) the first reads "Already saved" and the second only exports.
 */
@Composable
fun SelectBottomBar(
    count: Int, allSaved: Boolean, skipLine: String?, canExport: Boolean, onSave: () -> Unit, onSaveExport: () -> Unit, modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp), color = scheme.surface, shadowElevation = 12.dp) {
        Column(Modifier.navigationBarsPadding().padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (skipLine != null) Row(Modifier.padding(horizontal = 8.dp, vertical = 2.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Icon(Icons.Download, null, Modifier.size(14.dp), tint = scheme.primary)
                Text(skipLine, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
            Button(onSave, Modifier.fillMaxWidth().height(48.dp), enabled = count > 0 && !allSaved) {
                Label(Icons.Download, if (allSaved) "Already saved" else "Save on this phone")
            }
            if (canExport) Button(
                onSaveExport, Modifier.fillMaxWidth().height(48.dp), enabled = count > 0,
                colors = ButtonDefaults.buttonColors(containerColor = scheme.surfaceContainerHigh, contentColor = scheme.onSurface),
            ) { Label(Icons.Folder, if (allSaved) "Export to Music folder" else "Save and export to Music folder") }
        }
    }
}

@Composable
private fun Label(icon: ImageVector, text: String) {
    Icon(icon, null, Modifier.size(20.dp))
    Spacer(Modifier.width(8.dp))
    Text(text, fontWeight = FontWeight.SemiBold)
}

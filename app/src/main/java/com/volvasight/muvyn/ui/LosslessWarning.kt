package com.volvasight.muvyn.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun LosslessWarning(count: Int, losslessMb: Int, normalMb: Int, onLossless: () -> Unit, onNormal: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Lossless is on") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("These $count songs will save as large lossless files.")
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp)) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        SizeRow("In Lossless", "about $losslessMb MB")
                        SizeRow("Normal quality", "about $normalMb MB")
                    }
                }
            }
        },
        confirmButton = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onLossless, Modifier.fillMaxWidth()) { Text("Save in Lossless") }
                FilledTonalButton(onNormal, Modifier.fillMaxWidth()) { Text("Save in normal quality") }
                TextButton(onCancel, Modifier.fillMaxWidth()) { Text("Cancel") }
            }
        },
    )
}

@Composable
private fun SizeRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

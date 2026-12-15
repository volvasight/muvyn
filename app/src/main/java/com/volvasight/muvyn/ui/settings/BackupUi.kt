package com.volvasight.muvyn.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.volvasight.muvyn.data.BackupError
import com.volvasight.muvyn.data.BackupFile
import com.volvasight.muvyn.data.BackupPartlyApplied
import com.volvasight.muvyn.data.Backups
import com.volvasight.muvyn.data.addOnsForRestore
import com.volvasight.muvyn.data.backupFileName
import com.volvasight.muvyn.data.droppedAddOns
import com.volvasight.muvyn.data.readBackup
import com.volvasight.muvyn.data.source.AddOn
import com.volvasight.muvyn.data.source.host
import com.volvasight.muvyn.data.summary
import com.volvasight.muvyn.data.writeBackup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.InputStream
import java.io.OutputStream

sealed interface BackupStep {
    data object None : BackupStep
    data class Working(val text: String) : BackupStep
    data class Note(val title: String, val text: String) : BackupStep
    /** [addOns] are the ones the restore would add, switched off; [droppedAddOns] break the add-on rules and stay out. */
    data class Confirm(val file: BackupFile, val unusableSettings: Int = 0, val addOns: List<AddOn> = emptyList(), val droppedAddOns: Int = 0) : BackupStep
}

/** Survives Android's file dialog and a rotation; the dialogs below only draw [step]. */
class BackupViewModel(
    private val backups: Backups,
    private val output: (Uri) -> OutputStream?,
    private val input: (Uri) -> InputStream?,
    private val restart: () -> Unit,
) : ViewModel() {
    private val _step = MutableStateFlow<BackupStep>(BackupStep.None)
    val step: StateFlow<BackupStep> = _step

    fun save(uri: Uri) = viewModelScope.launch(Dispatchers.IO) {
        _step.value = BackupStep.Working("Saving your backup…")
        _step.value = try {
            val backup = backups.build()
            (output(uri) ?: throw java.io.IOException("no file")).use { writeBackup(backup, it) }
            BackupStep.Note("Backup saved", "Saved ${backup.summary()}. It holds your listening history, so keep it somewhere private.")
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            BackupStep.Note("Couldn't save the backup", "Check that there's room on the phone, then try again.")
        }
    }

    fun read(uri: Uri) = viewModelScope.launch(Dispatchers.IO) {
        _step.value = BackupStep.Working("Reading the backup…")
        _step.value = try {
            val file = (input(uri) ?: throw BackupError(CANT_OPEN)).use(::readBackup)
            BackupStep.Confirm(file, backups.unusableSettings(file).size, file.addOnsForRestore(), file.droppedAddOns())
        } catch (e: CancellationException) { throw e } catch (e: BackupError) {
            BackupStep.Note("Couldn't restore", e.message.orEmpty())
        } catch (e: Exception) {
            BackupStep.Note("Couldn't restore", CANT_OPEN)
        }
    }

    fun restore(file: BackupFile) = viewModelScope.launch(Dispatchers.IO) {
        _step.value = BackupStep.Working("Restoring…")
        try {
            backups.restore(file)
            restart()
        } catch (e: CancellationException) { throw e } catch (e: BackupPartlyApplied) {
            _step.value = BackupStep.Note("Restored only in part", "Your playlists, songs and history were added, but your settings or trims may not have been. Restoring the same file again is safe.")
        } catch (e: Exception) {
            _step.value = BackupStep.Note("Couldn't restore", "Something went wrong, so nothing was added. Try again.")
        }
    }

    fun dismiss() { _step.value = BackupStep.None }

    private companion object { const val CANT_OPEN = "Couldn't open that file. Nothing was changed." }
}

class BackupActions(val save: () -> Unit, val restore: () -> Unit)

/** Android's two file dialogs, and the messages around them. Call once; the actions work from any screen. */
@Composable
fun rememberBackupActions(vm: BackupViewModel): BackupActions {
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { it?.let(vm::save) }
    // some file apps call a zip a plain binary file
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::read) }
    val step by vm.step.collectAsStateWithLifecycle()
    when (val s = step) {
        BackupStep.None -> {}
        is BackupStep.Working -> AlertDialog(onDismissRequest = {}, confirmButton = {}, text = { Text(s.text) })
        is BackupStep.Note -> AlertDialog(
            onDismissRequest = vm::dismiss, title = { Text(s.title) }, text = { Text(s.text) },
            confirmButton = { TextButton(vm::dismiss) { Text("OK") } },
        )
        is BackupStep.Confirm -> AlertDialog(
            onDismissRequest = vm::dismiss,
            title = { Text("Restore this backup?") },
            text = {
                val left = s.unusableSettings
                val skipped = if (left == 0) "" else " $left ${if (left == 1) "setting" else "settings"} in the file can't be used and ${if (left == 1) "stays" else "stay"} as ${if (left == 1) "it is" else "they are"} here."
                val addOns = if (s.addOns.isEmpty()) "" else "\n\nAdd-ons in this backup: " +
                    s.addOns.joinToString(", ") { "${it.name} (${it.host})" } +
                    ". ${if (s.addOns.size == 1) "It is" else "They are"} added switched off; turn ${if (s.addOns.size == 1) "it" else "them"} on in Settings only if you trust ${if (s.addOns.size == 1) "it" else "them"}."
                val dropped = if (s.droppedAddOns == 0) "" else "\n\n${s.droppedAddOns} add-on${if (s.droppedAddOns == 1) "" else "s"} in the file ${if (s.droppedAddOns == 1) "doesn't" else "don't"} follow the add-on rules (https, or http only on your home network) and won't be added."
                Text("${s.file.summary()}.\n\nThese join what's on this phone; nothing newer is overwritten. Your settings are replaced by the ones in the backup.$skipped$addOns$dropped\n\nThe app restarts, so music stops.")
            },
            confirmButton = { TextButton({ vm.restore(s.file) }) { Text("Restore") } },
            dismissButton = { TextButton(vm::dismiss) { Text("Cancel") } },
        )
    }
    return remember(create, open) {
        BackupActions({ create.launch(backupFileName()) }, { open.launch(arrayOf("application/zip", "application/octet-stream")) })
    }
}

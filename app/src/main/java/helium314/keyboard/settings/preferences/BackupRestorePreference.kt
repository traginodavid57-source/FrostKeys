// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.preferences

import android.content.Context
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import helium314.keyboard.latin.R
import helium314.keyboard.latin.backup.BackupCategory
import helium314.keyboard.latin.backup.FrostKeysBackupManager
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.settings.Setting
import helium314.keyboard.settings.dialogs.ConfirmationDialog
import helium314.keyboard.settings.dialogs.FrostKeysBackupDialog
import java.io.InputStream

@Composable
fun BackupRestorePreference(setting: Setting) {
    var showChoice by rememberSaveable { mutableStateOf(false) }
    // null = no operation, false = backup, true = restore.
    var restoreMode by rememberSaveable { mutableStateOf<Boolean?>(null) }

    Preference(name = setting.title, onClick = { showChoice = true })
    if (showChoice) {
        ConfirmationDialog(
            onDismissRequest = { showChoice = false },
            title = { Text(stringResource(R.string.backup_restore_title)) },
            content = { Text(stringResource(R.string.backup_restore_message)) },
            confirmButtonText = stringResource(R.string.button_backup),
            neutralButtonText = stringResource(R.string.button_restore),
            onConfirmed = { restoreMode = false },
            onNeutral = {
                showChoice = false
                restoreMode = true
            },
        )
    }
    restoreMode?.let { restore ->
        FrostKeysBackupDialog(restore = restore) { restoreMode = null }
    }
}

// Used only for the factory backup included with the app.
fun restoreSilently(ctx: Context, inputStream: InputStream): Boolean = try {
    FrostKeysBackupManager.restoreStream(ctx, inputStream, BackupCategory.entries.toSet())
    FrostKeysBackupManager.refreshAfterRestore(ctx, false)
    true
} catch (e: Exception) {
    Log.w("BackupRestorePreference", "error during default restore", e)
    false
}

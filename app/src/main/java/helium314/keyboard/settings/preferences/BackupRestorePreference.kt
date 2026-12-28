// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.preferences

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import helium314.keyboard.latin.backup.BackupCategory
import helium314.keyboard.latin.backup.FrostKeysBackupManager
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.settings.Setting
import helium314.keyboard.settings.dialogs.FrostKeysBackupDialog
import java.io.InputStream

@Composable
fun BackupRestorePreference(setting: Setting) {
    var showDialog by rememberSaveable { mutableStateOf(false) }
    Preference(name = setting.title, onClick = { showDialog = true })
    if (showDialog) FrostKeysBackupDialog { showDialog = false }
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

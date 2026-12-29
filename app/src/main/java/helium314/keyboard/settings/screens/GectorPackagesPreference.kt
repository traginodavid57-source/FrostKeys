// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.screens

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import helium314.keyboard.latin.R
import helium314.keyboard.latin.localai.gector.GectorEngine
import helium314.keyboard.latin.localai.gector.GectorModels
import helium314.keyboard.settings.preferences.Preference

@Composable
internal fun GectorPackagesPreference(title: String) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val packs = remember(context) { GectorModels.all(context) }
    val state by GectorModels.status.collectAsState()
    val available = remember { GectorEngine.available }
    var show by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Pair<GectorModels.Pack, Boolean>?>(null) }
    LaunchedEffect(context) { GectorModels.refresh(context) }
    Preference(
        name = title,
        description = if (available) stringResource(R.string.gector_package_count, state.installed.size, packs.size)
            else stringResource(R.string.gector_unavailable),
        onClick = { show = true }
    )
    if (show) {
        AlertDialog(
            onDismissRequest = { show = false },
            title = { Text(title) },
            text = {
                Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.gector_download_info), style = MaterialTheme.typography.bodySmall)
                    if (!available) Text(stringResource(R.string.gector_unavailable), color = MaterialTheme.colorScheme.error)
                    for (pack in packs.sortedBy { it.label(locale) }) {
                        val installed = pack.id in state.installed
                        val busy = state.active == pack.id
                        HorizontalDivider()
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(pack.label(locale), style = MaterialTheme.typography.titleSmall)
                                Text(pack.license,
                                    style = MaterialTheme.typography.bodySmall)
                                if (installed) Text(stringResource(if (pack.id in state.compact) R.string.gector_installed_compact else R.string.gector_installed), color = MaterialTheme.colorScheme.primary)
                                if (state.failed == pack.id) Text(stringResource(R.string.gector_download_failed),
                                    color = MaterialTheme.colorScheme.error)
                            }
                            if (busy) {
                                if (state.progress != null) TextButton(onClick = GectorModels::cancel) {
                                    Text(stringResource(android.R.string.cancel))
                                }
                            } else {
                                TextButton(enabled = state.active == null && (installed || available),
                                    onClick = { pending = pack to !installed }) {
                                    Text(stringResource(if (installed) R.string.local_ai_delete else R.string.gector_compact))
                                }
                            }
                        }
                        if (!busy && !installed) {
                            TextButton(enabled = state.active == null && available, onClick = { pending = pack to false }) {
                                Text(stringResource(R.string.gector_original, Formatter.formatFileSize(context, pack.size)))
                            }
                        }
                        if (busy) {
                            if (state.progress != null) {
                                LinearProgressIndicator(progress = { (state.progress ?: 0) / 100f }, modifier = Modifier.fillMaxWidth())
                                Text("${state.progress}%", style = MaterialTheme.typography.bodySmall)
                            } else LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    }
                    Text(stringResource(R.string.gector_attribution), style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { show = false }) { Text(stringResource(android.R.string.ok)) } }
        )
    }
    pending?.let { (pack, compact) ->
        val installed = pack.id in state.installed
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(pack.label(locale)) },
            text = {
                Text(if (installed) stringResource(R.string.gector_delete_confirm)
                    else if (compact) stringResource(R.string.gector_compact_confirm)
                    else stringResource(R.string.gector_download_confirm, Formatter.formatFileSize(context, pack.size)))
            },
            confirmButton = {
                TextButton(onClick = {
                    pending = null
                    if (installed) GectorModels.delete(context, pack) else GectorModels.download(context, pack, compact)
                }) { Text(stringResource(if (installed) R.string.local_ai_delete else R.string.translation_download)) }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text(stringResource(android.R.string.cancel)) } }
        )
    }
}

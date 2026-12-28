// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.screens

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import helium314.keyboard.latin.R
import helium314.keyboard.latin.translation.TranslationModels
import helium314.keyboard.settings.SearchScreen
import helium314.keyboard.settings.SettingsActivity
import helium314.keyboard.latin.utils.getActivity
import helium314.keyboard.settings.dialogs.ConfirmationDialog
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
fun TranslationPackagesScreen(onClickBack: () -> Unit) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val requested = remember {
        (context.getActivity() as? SettingsActivity)?.intent?.getStringArrayExtra("translation_pairs").orEmpty()
    }
    val fromBackup = remember {
        (context.getActivity() as? SettingsActivity)?.intent?.getBooleanExtra("translation_backup", false) == true
    }
    val packages = remember { TranslationModels.allPackages(context) }
    val scope = rememberCoroutineScope()
    var downloadingBackup by remember { mutableStateOf(false) }
    val states = packages.associateWith { it.status.collectAsState().value }
    val total = states.values.sumOf { it.bytes }
    val allowed = TranslationModels.networkAllowed(context)
    var deleting by remember { mutableStateOf<TranslationModels.ModelPackage?>(null) }

    SearchScreen(
        onClickBack = onClickBack,
        title = { Text(stringResource(R.string.translation_packages)) },
        filteredItems = { query ->
            val search = query.trim()
            val matches = packages.filter {
                it.label(locale).contains(search, ignoreCase = true) || it.direction.contains(search, ignoreCase = true) ||
                    it.engineName.contains(search, ignoreCase = true)
            }.sortedWith(compareByDescending<TranslationModels.ModelPackage> { it.id in requested }
                .thenByDescending { states.getValue(it).installed }
                .thenBy { it.label(locale) })
            listOf(null) + matches
        },
        itemKey = { it?.id ?: "summary" },
        itemContent = { model ->
            if (model == null) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        stringResource(R.string.translation_storage, Formatter.formatFileSize(context, total)),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (!allowed) Text(stringResource(R.string.translation_network), color = MaterialTheme.colorScheme.error)
                    if (fromBackup && requested.isNotEmpty()) {
                        Text(stringResource(R.string.backup_requested_models))
                        val missing = packages.filter { it.id in requested && !states.getValue(it).installed }
                        if (missing.isNotEmpty()) {
                            FilledTonalButton(
                                enabled = allowed && !downloadingBackup,
                                onClick = {
                                    downloadingBackup = true
                                    scope.launch {
                                        try {
                                            for (model in missing) {
                                                // Wait for initial inspection or an existing download.
                                                model.status.first { !it.busy }
                                                if (!TranslationModels.networkAllowed(context)) break
                                                if (!model.status.value.installed) {
                                                    model.download()
                                                    model.status.first { !it.busy }
                                                    if (!model.status.value.installed) break
                                                }
                                            }
                                        } finally {
                                            downloadingBackup = false
                                        }
                                    }
                                }
                            ) { Text(stringResource(R.string.backup_download_missing_models)) }
                        }
                    }
                }
            } else {
                val state = states.getValue(model)
                Card(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (state.installed) MaterialTheme.colorScheme.secondaryContainer
                        else MaterialTheme.colorScheme.surfaceContainer,
                    ),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(model.label(locale), style = MaterialTheme.typography.titleMedium)
                        Text(model.engineName + " · " + model.license, style = MaterialTheme.typography.bodySmall)
                        Text(
                            stringResource(if (state.installed) R.string.translation_installed else R.string.translation_available) +
                                " · " + Formatter.formatFileSize(context, model.size),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (state.failed) Text(stringResource(R.string.translation_failed), color = MaterialTheme.colorScheme.error)
                        val progress = state.progress
                        if (progress != null) {
                            LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("$progress%", Modifier.weight(1f))
                                TextButton(onClick = model::cancel) { Text(stringResource(R.string.cancel)) }
                            }
                        } else if (state.busy) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        } else {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                if (state.bytes > 0) {
                                    TextButton(onClick = { deleting = model }) { Text(stringResource(R.string.delete)) }
                                }
                                FilledTonalButton(onClick = model::download, enabled = allowed) {
                                    val action = when {
                                        state.failed -> R.string.translation_retry
                                        state.installed -> R.string.translation_update
                                        else -> R.string.translation_download
                                    }
                                    Text(stringResource(action))
                                }
                            }
                        }
                    }
                }
            }
        },
    )
    deleting?.let { model ->
        ConfirmationDialog(
            title = { Text(stringResource(R.string.translation_delete, model.label(locale) + " · " + model.engineName)) },
            confirmButtonText = stringResource(R.string.delete),
            onDismissRequest = { deleting = null },
            onConfirmed = { model.delete() },
        )
    }
}

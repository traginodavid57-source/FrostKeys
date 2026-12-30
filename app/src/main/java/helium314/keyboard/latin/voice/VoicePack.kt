// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import helium314.keyboard.latin.R
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.settings.preferences.Preference
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

internal object VoiceNative {
    val available by lazy { runCatching { System.loadLibrary("frost_voice") }.isSuccess }
    external fun decode(path: ByteArray, language: ByteArray, audio: ShortArray, count: Int, id: Long): ByteArray?
    external fun cancel(id: Long)
}

object VoicePack {
    const val KEY = "pref_whisper_offline"
    private const val SMALL = 190085487L
    private const val SMALL_HASH = "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb"
    private const val URL = "https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-"
    internal fun file(c: Context) = File(c.noBackupFilesDir, "whisper-q5_1.bin")
    fun enabled(c: Context) = c.prefs().getBoolean(KEY, false)
    internal fun permitted(c: Context) = c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    internal fun installed(c: Context) = file(c).length() in listOf(SMALL, 59707625L)
    internal val progress = MutableStateFlow(-1)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cancelled = AtomicBoolean()
    @Volatile private var call: okhttp3.Call? = null
    internal fun cancel() { cancelled.set(true); call?.cancel() }
    internal fun download(c: Context, small: Boolean) {
        val size = if (small) SMALL else 59707625L
        val hash = if (small) SMALL_HASH else "422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898"
        val url = URL + if (small) "small-q5_1.bin" else "base-q5_1.bin"
        if (progress.value >= 0) return
        val app = c.applicationContext
        cancelled.set(false)
        progress.value = 0
        scope.launch {
            val target = file(app)
            val tmp = File(app.noBackupFilesDir, "whisper.part")
            var success = false
            try {
                check(app.noBackupFilesDir.usableSpace > size + 16_000_000)
                val transfer = OkHttpClient().newCall(Request.Builder().url(url).build())
                call = transfer
                check(!cancelled.get())
                val digest = MessageDigest.getInstance("SHA-256")
                var count = 0L
                transfer.execute().use { response ->
                    check(response.isSuccessful)
                    val input = checkNotNull(response.body).byteStream()
                    tmp.outputStream().buffered().use { output ->
                        val buf = ByteArray(65536)
                        while (!cancelled.get()) {
                            val n = input.read(buf)
                            if (n < 0) break
                            count += n
                            check(count <= size)
                            output.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            progress.value = (100 * count / size).toInt()
                        }
                    }
                }
                check(count == size && digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == hash)
                check(!cancelled.get() && tmp.renameTo(target))
                success = true
            } catch (_: Exception) {
                // Never log network details or user data.
            } finally {
                tmp.delete()
                call = null
                progress.value = if (success || cancelled.get()) -1 else -2
            }
        }
    }
}

@Composable
internal fun VoicePreference(title: String) {
    val c = LocalContext.current
    val progress by VoicePack.progress.collectAsState()
    var small by remember { mutableStateOf(true) }
    var show by remember { mutableStateOf(false) }
    var enabled by remember { mutableStateOf(VoicePack.enabled(c)) }
    var denied by remember { mutableStateOf(false) }
    fun enable(value: Boolean) {
        c.prefs().edit().putBoolean(VoicePack.KEY, value).apply()
        enabled = value
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        denied = !ok
        enable(ok && VoicePack.installed(c))
    }
    val installed = VoicePack.installed(c)
    Preference(name = title, description = when {
        progress >= 0 -> "Whisper · $progress%"
        enabled && installed -> stringResource(R.string.voice_on)
        else -> stringResource(R.string.voice_description)
    }, onClick = { show = true })
    if (show) AlertDialog(onDismissRequest = { show = false }, title = { Text(title) },
        text = {
            androidx.compose.foundation.layout.Column {
            if (!installed && progress < 0 && VoiceNative.available) {
                TextButton(onClick = { small = true }) { Text((if (small) "✓ " else "") + "Small · 190 MB") }
                TextButton(onClick = { small = false }) { Text((if (!small) "✓ " else "") + "Base · 60 MB") }
            }
            if (installed) Text(if (VoicePack.file(c).length() == 59707625L) "Base · 60 MB" else "Small · 190 MB")
            Text(stringResource(when {
                !VoiceNative.available -> R.string.voice_unsupported
                progress >= 0 -> R.string.voice_description
                progress == -2 -> R.string.voice_failed
                denied -> R.string.voice_permission
                installed -> R.string.voice_ready
                else -> R.string.voice_description
            }) + if (progress >= 0) "\n$progress%" else "")
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when {
                    !VoiceNative.available -> show = false
                    progress >= 0 -> VoicePack.cancel()
                    !installed -> VoicePack.download(c, small)
                    enabled -> { enable(false); show = false }
                    else -> { denied = false; permission.launch(Manifest.permission.RECORD_AUDIO) }
                }
            }) { Text(stringResource(when {
                !VoiceNative.available -> android.R.string.ok
                progress >= 0 -> android.R.string.cancel
                !installed -> R.string.translation_download
                enabled -> R.string.voice_off
                else -> R.string.voice_enable
            })) }
        },
        dismissButton = {
            TextButton(onClick = {
                if (installed && !enabled && progress < 0) VoicePack.file(c).delete()
                show = false
            }) { Text(stringResource(if (installed && !enabled && progress < 0) R.string.local_ai_delete else android.R.string.cancel)) }
        })
}

// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.localai

import android.content.Context
import helium314.keyboard.latin.utils.prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

internal object LocalWritingModel {
    const val PREF_ENABLED = "pref_local_writing_ai"
    const val MODEL_SETTING = "local_writing_model"
    private const val SIZE = 491400032L
    private const val SHA256 = "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db"
    private const val URL = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/6dd44a1fb35d11b5d1b28902876ce3cc9e882d0e/qwen2.5-0.5b-instruct-q4_k_m.gguf"
    data class Status(val installed: Boolean = false, val busy: Boolean = false, val progress: Int = 0, val failed: Boolean = false)
    private val mutableStatus = MutableStateFlow(Status())
    val status = mutableStatus.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient()
    @Volatile private var call: Call? = null
    private fun directory(context: Context) = File(context.noBackupFilesDir, "local-writing")
    fun file(context: Context) = File(directory(context), "qwen2.5-0.5b-instruct-q4_k_m.gguf")
    fun installed(context: Context) = file(context).let { it.isFile && it.length() == SIZE }
    fun enabled(context: Context) = context.prefs().getBoolean(PREF_ENABLED, false)

    @Synchronized fun refresh(context: Context) {
        if (!mutableStatus.value.busy) mutableStatus.value = mutableStatus.value.copy(installed = installed(context))
    }

    @Synchronized fun download(context: Context) {
        val app = context.applicationContext
        if (mutableStatus.value.busy || installed(app)) return
        val request = client.newCall(Request.Builder().url(URL).build())
        call = request
        mutableStatus.value = Status(busy = true)
        scope.launch {
            val dir = directory(app)
            val part = File(dir, "model.part")
            var success = false
            try {
                check(dir.isDirectory || dir.mkdirs())
                check(dir.usableSpace >= SIZE + 16_000_000)
                val digest = MessageDigest.getInstance("SHA-256")
                var total = 0L
                request.execute().use { response ->
                    check(response.isSuccessful)
                    val body = checkNotNull(response.body)
                    check(body.contentLength() == -1L || body.contentLength() == SIZE)
                    body.byteStream().use { input ->
                        part.outputStream().buffered().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                check(!request.isCanceled())
                                val count = input.read(buffer)
                                if (count == -1) break
                                total += count
                                check(total <= SIZE)
                                digest.update(buffer, 0, count)
                                output.write(buffer, 0, count)
                                mutableStatus.value = Status(busy = true, progress = (total * 100 / SIZE).toInt())
                            }
                        }
                    }
                }
                val hash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
                check(total == SIZE && hash == SHA256 && !request.isCanceled())
                check(part.renameTo(file(app)))
                success = true
            } catch (_: Exception) {
                // Never persist unverified files or include typed text in a network request.
            } finally {
                part.delete()
                synchronized(this@LocalWritingModel) {
                    call = null
                    mutableStatus.value = Status(installed = installed(app), failed = !success && !request.isCanceled())
                }
            }
        }
    }

    fun cancel() { call?.cancel() }

    @Synchronized fun delete(context: Context) {
        if (mutableStatus.value.busy) return
        LocalWritingEngine.cancel()
        file(context).delete()
        mutableStatus.value = Status(installed = installed(context))
    }
}

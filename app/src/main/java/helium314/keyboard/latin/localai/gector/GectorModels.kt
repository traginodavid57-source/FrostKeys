// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.localai.gector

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
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

internal object GectorModels {
    const val LIVE = "pref_offline_grammar_live"
    const val PREF_ENABLED = "pref_offline_grammar"
    const val PACKAGES_SETTING = "offline_grammar_packages"
    internal val modelLock = ReentrantLock()

    data class ModelFile(val name: String, val size: Long, val sha256: String)
    data class Pack(val id: String, val revision: String, val license: String, val files: List<ModelFile>) {
        val locale: Locale get() = Locale.forLanguageTag(id)
        val size: Long get() = files.sumOf { it.size }
        val source: String get() = "https://huggingface.co/proofbird/gector-bert-$id"
        fun label(displayLocale: Locale): String = locale.getDisplayName(displayLocale).replaceFirstChar { it.titlecase(displayLocale) }
        fun url(file: ModelFile) = "$source/resolve/$revision/${file.name}"
        fun directory(context: Context) = File(GectorModels.root(context), "$id-${revision.take(12)}")
        val compactBase: String get() = "https://github.com/traginodavid57-source/FrostKeys/releases/download/gector-int8-v1-$id-${revision.take(12)}"
        fun compactFile(manifest: JSONObject): ModelFile {
            val original = files.first { it.name == "model.onnx" }
            require(manifest.getString("id") == id && manifest.getString("revision") == revision)
            require(manifest.getString("originalSha256") == original.sha256)
            val size = manifest.getLong("size")
            val hash = manifest.getString("sha256")
            require(size in 1..(original.size / 2) && hash.matches(Regex("[0-9a-f]{64}")))
            return ModelFile(original.name, size, hash)
        }
        fun installed(context: Context): Boolean = directory(context).let { dir ->
            val marker = File(dir, "compact.json")
            val model = if (marker.isFile) runCatching {
                require(marker.length() in 1..8192)
                compactFile(JSONObject(marker.readText()))
            }.getOrNull() ?: return false else files.first { it.name == "model.onnx" }
            files.all { file ->
                File(dir, file.name).let { it.isFile && it.length() == if (file.name == model.name) model.size else file.size }
            }
        }
        fun isCompact(context: Context) = installed(context) && File(directory(context), "compact.json").isFile
    }

    data class Status(val installed: Set<String> = emptySet(), val active: String? = null,
                      val progress: Int? = null, val failed: String? = null, val compact: Set<String> = emptySet())

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient()
    private val state = MutableStateFlow(Status())
    val status = state.asStateFlow()
    private val cancelled = AtomicBoolean(false)
    @Volatile private var call: Call? = null
    @Volatile private var catalog: List<Pack>? = null

    private fun root(context: Context) = File(context.noBackupFilesDir, "offline-grammar")
    fun enabled(context: Context) = context.prefs().getBoolean(PREF_ENABLED, false)

    @Synchronized fun all(context: Context): List<Pack> {
        catalog?.let { return it }
        val array = JSONArray(context.assets.open("gector-models.json").bufferedReader().use { it.readText() })
        return List(array.length()) { i ->
            val item = array.getJSONObject(i)
            val files = item.getJSONArray("files")
            Pack(item.getString("id"), item.getString("revision"), item.getString("license"), List(files.length()) { j ->
                val file = files.getJSONObject(j)
                ModelFile(file.getString("name"), file.getLong("size"), file.getString("sha256"))
            })
        }.also { catalog = it }
    }

    // Detection identifies the language; the selected keyboard distinguishes PT-BR from PT-PT.
    // Do not silently use a model of another language when the requested pack is absent.
    fun languageId(language: String, keyboard: Locale): String = when (language) {
        "pt" -> if (keyboard.country.equals("PT", true) && keyboard.language == "pt") "pt-pt" else "pt-br"
        else -> language.lowercase(Locale.ROOT)
    }

    @Synchronized fun refresh(context: Context) {
        if (state.value.active == null) state.value = state.value.copy(
            installed = all(context).filter { it.installed(context) }.map { it.id }.toSet(),
            compact = all(context).filter { it.isCompact(context) }.map { it.id }.toSet()
        )
    }

    @Synchronized fun download(context: Context, pack: Pack, compact: Boolean = false) {
        val app = context.applicationContext
        if (state.value.active != null || pack.installed(app)) return
        cancelled.set(false)
        state.value = state.value.copy(active = pack.id, progress = 0, failed = null)
        scope.launch {
            val parent = root(app)
            val staging = File(parent, "${pack.id}.part")
            var success = false
            try {
                check(parent.isDirectory || parent.mkdirs())
                val manifest = if (compact) {
                    val transfer = client.newCall(Request.Builder().url("${pack.compactBase}/manifest.json").build())
                    call = transfer
                    check(!cancelled.get())
                    transfer.execute().use { response ->
                        check(response.isSuccessful)
                        val body = checkNotNull(response.body)
                        val output = ByteArrayOutputStream()
                        body.byteStream().use { input ->
                            val buffer = ByteArray(1024)
                            while (true) {
                                check(!cancelled.get())
                                val n = input.read(buffer)
                                if (n < 0) break
                                check(output.size() + n <= 8192)
                                output.write(buffer, 0, n)
                            }
                        }
                        JSONObject(output.toString("UTF-8"))
                    }
                } else null
                val compactFile = manifest?.let(pack::compactFile)
                val files = pack.files.map { if (it.name == "model.onnx") compactFile ?: it else it }
                val totalSize = files.sumOf { it.size }
                check(parent.usableSpace >= totalSize + 16_000_000)
                check(staging.deleteRecursively() && staging.mkdirs())
                var previous = 0L
                for (file in files) {
                    check(!cancelled.get())
                    val url = if (compact && file.name == "model.onnx") "${pack.compactBase}/model.onnx" else pack.url(file)
                    val transfer = client.newCall(Request.Builder().url(url).build())
                    call = transfer
                    check(!cancelled.get())
                    val digest = MessageDigest.getInstance("SHA-256")
                    var received = 0L
                    transfer.execute().use { response ->
                        check(response.isSuccessful)
                        val body = checkNotNull(response.body)
                        check(body.contentLength() == -1L || body.contentLength() == file.size)
                        body.byteStream().use { input ->
                            File(staging, file.name).outputStream().buffered().use { output ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    check(!cancelled.get())
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    received += n
                                    check(received <= file.size)
                                    digest.update(buffer, 0, n)
                                    output.write(buffer, 0, n)
                                    val progress = ((previous + received) * 100 / totalSize).toInt()
                                    if (state.value.progress != progress) state.value = state.value.copy(progress = progress)
                                }
                            }
                        }
                    }
                    val hash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
                    check(received == file.size && hash == file.sha256)
                    previous += received
                }
                if (manifest != null) File(staging, "compact.json").writeText(manifest.toString())
                modelLock.withLock {
                    check(!cancelled.get())
                    val destination = pack.directory(app)
                    check(destination.deleteRecursively() && staging.renameTo(destination))
                }
                success = true
            } catch (_: Exception) {
                // Model URLs are fixed and no typed text ever reaches these requests.
            } finally {
                call = null
                staging.deleteRecursively()
                synchronized(this@GectorModels) {
                    state.value = Status(
                        installed = all(app).filter { it.installed(app) }.map { it.id }.toSet(),
                        failed = pack.id.takeIf { !success && !cancelled.get() },
                        compact = all(app).filter { it.isCompact(app) }.map { it.id }.toSet()
                    )
                }
            }
        }
    }

    fun cancel() {
        cancelled.set(true)
        call?.cancel()
    }

    @Synchronized fun delete(context: Context, pack: Pack) {
        if (state.value.active != null) return
        val app = context.applicationContext
        state.value = state.value.copy(active = pack.id, progress = null, failed = null)
        scope.launch {
            val success = modelLock.withLock { GectorEngine.releaseCached(); pack.directory(app).deleteRecursively() }
            synchronized(this@GectorModels) {
                state.value = Status(all(app).filter { it.installed(app) }.map { it.id }.toSet(),
                    failed = pack.id.takeUnless { success },
                    compact = all(app).filter { it.isCompact(app) }.map { it.id }.toSet())
            }
        }
    }
}

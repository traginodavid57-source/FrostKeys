// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.translation

import android.content.Context
import android.content.SharedPreferences
import helium314.keyboard.latin.cloud.CloudManager
import helium314.keyboard.latin.utils.prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale

internal const val MODEL_VERSION = "0.3.3"
private const val BASE_URL = "https://storage.googleapis.com/bergamot-models-sandbox/$MODEL_VERSION"
private const val MOZILLA_ATTACHMENTS_URL = "https://firefox-settings-attachments.cdn.mozilla.net"

internal fun languageName(code: String, locale: Locale): String =
    Locale.forLanguageTag(code).getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }

internal fun route(pairs: Set<String>, source: String, target: String): List<String> {
    if (source == target) return emptyList()
    val direct = source + target
    if (direct in pairs) return listOf(direct)
    val viaEnglish = listOf(source + "en", "en" + target)
    return if (pairs.containsAll(viaEnglish)) viaEnglish else emptyList()
}

internal data class ModelFile(
    val key: String,
    val name: String,
    val size: Long,
    val hash: String,
    val attachmentLocation: String? = null,
) {
    // Both origins are pinned in assets. No user text is ever part of a request.
    fun downloadUrl(pair: String): String = attachmentLocation?.let {
        "$MOZILLA_ATTACHMENTS_URL/$it"
    } ?: "$BASE_URL/$pair/$name"

    val localName = key + if (key in setOf("vocab", "srcvocab", "trgvocab")) ".spm" else ".bin"

    fun verify(input: InputStream, destination: File? = null, progress: (Long) -> Unit = {}) {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var received = 0L
        destination?.outputStream().use { output ->
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                received += count
                if (received > size) throw IOException()
                output?.write(buffer, 0, count)
                digest.update(buffer, 0, count)
                progress(received)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
        if (received != size || actual != hash) throw IOException()
    }
}

// Separate catalog metadata from package state so both formats can be tested
// without loading the native library.
internal fun readModelDefinitions(context: Context, includeExtended: Boolean): Map<String, List<ModelFile>> {
    val assets = listOf("bergamot-$MODEL_VERSION.json", "bergamot-mozilla-v1.json") +
        if (includeExtended) listOf("bergamot-mozilla-v2.json") else emptyList()
    val packages = linkedMapOf<String, List<ModelFile>>()
    for (asset in assets) {
        val registry = context.assets.open(asset).bufferedReader().use { JSONObject(it.readText()) }
        for (pair in registry.keys().asSequence().sorted()) {
            if (pair in packages) continue
            val entry = registry.getJSONObject(pair)
            val shared = entry.has("vocab")
            val source = entry.has("srcvocab")
            val target = entry.has("trgvocab")
            require((shared && !source && !target) || (!shared && source && target)) {
                "Invalid vocabulary layout for $pair"
            }
            val keys = listOf("model", "lex") +
                if (shared) listOf("vocab") else listOf("srcvocab", "trgvocab")
            packages[pair] = keys.map { key ->
                val spec = entry.getJSONObject(key)
                ModelFile(
                    key, spec.getString("name"), spec.getLong("size"),
                    spec.getString("expectedSha256Hash"),
                    if (spec.has("attachmentLocation")) spec.getString("attachmentLocation") else null,
                )
            }
        }
    }
    return packages.toSortedMap()
}

internal data class PackageStatus(
    val installed: Boolean = false,
    val bytes: Long = 0,
    val progress: Int? = null,
    val busy: Boolean = false,
    val failed: Boolean = false,
)

internal object TranslationModels {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    internal val engineLock = Mutex()
    private var catalog: Map<String, ModelPackage>? = null

    @Synchronized
    fun catalog(context: Context): Map<String, ModelPackage> {
        catalog?.let { return it }
        val app = context.applicationContext
        val root = File(app.noBackupFilesDir, "bergamot")
        // Keep installed legacy models and their paths unchanged. The additional
        // directions only become available with a matching rebuilt native bridge.
        return readModelDefinitions(app, BergamotBridge.supportsExtendedModels)
            .mapValues { (pair, files) -> ModelPackage(app, root, pair, files) }
            .also { catalog = it }
    }

    class ModelPackage(
        private val app: Context,
        root: File,
        val pair: String,
        private val files: List<ModelFile>,
        private val client: Call.Factory = CloudManager.client,
        val engine: TranslationEngine = BergamotTranslationEngine,
    ) {
        val source = pair.take(2)
        val target = pair.takeLast(2)
        val size = files.sumOf { it.size }
        val direction = "$source->$target"
        val directory = File(root, pair)
        private val staging = File(root, "$pair.download")
        private val backup = File(root, "$pair.previous")
        private val state = MutableStateFlow(PackageStatus(busy = true))
        val status = state.asStateFlow()
        @Volatile private var cancelled = false
        @Volatile private var call: Call? = null

        init {
            scope.launch {
                if (backup.exists() && !directory.exists() && !backup.renameTo(directory)) {
                    state.value = PackageStatus(bytes = backup.listFiles()?.sumOf { it.length() } ?: 0L, failed = true)
                    return@launch
                }
                if (directory.exists()) backup.deleteRecursively()
                staging.deleteRecursively()
                state.value = inspect()
            }
        }

        fun label(locale: Locale) = "${languageName(source, locale)} → ${languageName(target, locale)}"

        private fun inspect(): PackageStatus {
            val bytes = directory.listFiles()?.sumOf { it.length() } ?: 0L
            val installed = files.all { File(directory, it.localName).length() == it.size }
            return PackageStatus(installed, bytes, failed = bytes > 0 && !installed)
        }

        fun verify() {
            try {
                files.forEach { file -> File(directory, file.localName).inputStream().use { file.verify(it) } }
            } catch (error: IOException) {
                state.value = inspect().copy(installed = false, failed = true)
                throw error
            }
        }

        @Synchronized
        fun cancel() {
            if (state.value.progress == null) return
            cancelled = true
            call?.cancel()
        }

        @Synchronized
        fun delete() {
            if (state.value.busy) return
            state.value = state.value.copy(busy = true)
            scope.launch {
                engineLock.withLock {
                    OfflineTranslator.unload(directory)
                    val removed = directory.deleteRecursively() && backup.deleteRecursively()
                    state.value = inspect().copy(failed = !removed)
                }
            }
        }

        @Synchronized
        fun download() {
            if (state.value.busy || !networkAllowed(app)) return
            cancelled = false
            val original = state.value
            state.value = original.copy(busy = true, progress = 0, failed = false)
            scope.launch {
                val prefs = app.prefs()
                val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                    if (key == CloudManager.PREF_ENABLE_CLOUD_FEATURES && !networkAllowed(app)) cancel()
                }
                prefs.registerOnSharedPreferenceChangeListener(listener)
                var installed = false
                var failed = false
                try {
                    if (staging.exists() && !staging.deleteRecursively()) throw IOException()
                    if (!staging.mkdirs()) throw IOException()
                    var completed = 0L
                    for (file in files) {
                        if (cancelled) throw IOException()
                        val request = Request.Builder().url(file.downloadUrl(pair)).build()
                        val transfer = client.newCall(request)
                        call = transfer
                        if (!networkAllowed(app)) throw IOException()
                        if (cancelled) throw IOException()
                        transfer.execute().use { response ->
                            if (!response.isSuccessful) throw IOException()
                            val body = response.body ?: throw IOException()
                            body.byteStream().use { input ->
                                file.verify(input, File(staging, file.localName)) { received ->
                                    if (cancelled) throw IOException()
                                    val percent = ((completed + received) * 100 / size).toInt()
                                    if (percent != state.value.progress) {
                                        state.value = state.value.copy(progress = percent, bytes = original.bytes + completed + received)
                                    }
                                }
                            }
                        }
                        completed += file.size
                    }
                    engineLock.withLock {
                        if (cancelled) throw IOException()
                        OfflineTranslator.unload(directory)
                        if (backup.exists() && !directory.exists() && !backup.renameTo(directory)) throw IOException()
                        if (backup.exists() && !backup.deleteRecursively()) throw IOException()
                        if (directory.exists() && !directory.renameTo(backup)) throw IOException()
                        if (!staging.renameTo(directory)) {
                            backup.renameTo(directory)
                            throw IOException()
                        }
                        backup.deleteRecursively()
                        installed = true
                    }
                } catch (_: IOException) {
                    failed = !cancelled
                } finally {
                    call = null
                    prefs.unregisterOnSharedPreferenceChangeListener(listener)
                    staging.deleteRecursively()
                    state.value = if (!installed) {
                        original.copy(failed = failed || original.failed)
                    } else inspect()
                }
            }
        }
    }

    fun networkAllowed(context: Context) = CloudManager.isFeatureAllowed(context, CloudManager.CloudFeature.TRANSLATION_MODELS)
}

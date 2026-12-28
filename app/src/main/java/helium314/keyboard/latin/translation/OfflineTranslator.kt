// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.translation

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// Each backend implements the same operations. The coordinator owns serialization,
// model verification, caching and cancellation; the UI does not implement inference.
internal interface TranslationEngine {
    fun init(directory: File, direction: String): Boolean
    fun translate(text: String, direction: String): String?
    fun cancel()
    fun release()
}

internal object BergamotTranslationEngine : TranslationEngine {
    override fun init(directory: File, direction: String) =
        BergamotBridge.init(directory.path, direction, 1) == BergamotBridge.OK

    override fun translate(text: String, direction: String) = BergamotBridge.translate(text, direction)
    override fun cancel() { BergamotBridge.cancel() }
    override fun release() { BergamotBridge.release() }
}

internal object OfflineTranslator {
    private val loaded = mutableSetOf<File>()
    private var activeEngine: TranslationEngine? = null

    suspend fun translate(text: String, steps: List<TranslationModels.ModelPackage>): String = withContext(Dispatchers.IO) {
        TranslationModels.engineLock.withLock {
            require(steps.isNotEmpty())
            val route = steps.map { it.directory }
            if (loaded.any { it !in route }) releaseModels()
            var result = text
            for (step in steps) {
                ensureActive()
                check(step.status.value.installed)
                val engine = step.engine
                if (activeEngine !== engine) {
                    releaseModels()
                    activeEngine = engine
                }
                if (step.directory !in loaded) {
                    step.verify()
                    ensureActive()
                }
                if (!engine.init(step.directory, step.direction)) {
                    releaseModels()
                    error("Model initialization failed")
                }
                loaded.add(step.directory)
                ensureActive()
                result = suspendCancellableCoroutine { continuation ->
                    continuation.invokeOnCancellation { engine.cancel() }
                    try {
                        continuation.resume(checkNotNull(engine.translate(result, step.direction)))
                    } catch (error: Exception) {
                        continuation.resumeWithException(error)
                    }
                }
            }
            result
        }
    }

    // Called under engineLock, including before replacing or removing a package.
    fun unload(directory: File) {
        if (directory in loaded) releaseModels()
    }

    private fun releaseModels() {
        try {
            activeEngine?.release()
        } finally {
            activeEngine = null
            loaded.clear()
        }
    }

    fun release() {
        CoroutineScope(Dispatchers.IO).launch {
            TranslationModels.engineLock.withLock { releaseModels() }
        }
    }
}

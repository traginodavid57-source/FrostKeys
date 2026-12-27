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

internal object OfflineTranslator {
    private val loaded = mutableSetOf<File>()

    suspend fun translate(text: String, steps: List<TranslationModels.ModelPackage>): String = withContext(Dispatchers.IO) {
        TranslationModels.engineLock.withLock {
            require(steps.isNotEmpty())
            val route = steps.map { it.directory }
            if (loaded.any { it !in route }) releaseModels()
            var result = text
            for (step in steps) {
                ensureActive()
                check(step.status.value.installed)
                if (step.directory !in loaded) {
                    step.verify()
                    ensureActive()
                }
                if (BergamotBridge.init(step.directory.path, step.direction, 1) != BergamotBridge.OK) {
                    releaseModels()
                    error("Model initialization failed")
                }
                loaded.add(step.directory)
                ensureActive()
                result = suspendCancellableCoroutine { continuation ->
                    continuation.invokeOnCancellation { BergamotBridge.cancel() }
                    try {
                        continuation.resume(checkNotNull(BergamotBridge.translate(result, step.direction)))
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
        if (loaded.isEmpty()) return
        BergamotBridge.release()
        loaded.clear()
    }

    fun release() {
        CoroutineScope(Dispatchers.IO).launch {
            TranslationModels.engineLock.withLock { releaseModels() }
        }
    }
}

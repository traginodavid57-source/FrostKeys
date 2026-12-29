// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.localai

import android.content.Context
import android.app.ActivityManager
import android.util.Log
import androidx.annotation.Keep
import com.optimaize.langdetect.LanguageDetectorBuilder
import com.optimaize.langdetect.ngram.NgramExtractors
import com.optimaize.langdetect.profiles.LanguageProfileReader
import helium314.keyboard.latin.translation.detectTranslationLanguage
import java.util.Locale
import helium314.keyboard.latin.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

@Keep
internal object LocalWritingEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val busy = AtomicBoolean(false)
    private val cancelled = AtomicBoolean(false)
    val available: Boolean by lazy { runCatching { System.loadLibrary("frost_local_writing") }.isSuccess }
    private external fun nativeGenerate(
        path: String, prompt: ByteArray, maxTokens: Int, continuation: Boolean, sample: Boolean
    ): ByteArray?
    private external fun nativeLastStatus(): String
    private external fun nativeReset()
    private external fun nativeCancel()

    // Detection is local and only initialized on explicit writing-tool requests.
    private val detector by lazy {
        LanguageDetectorBuilder.create(NgramExtractors.standard())
            .withProfiles(LanguageProfileReader().readAllBuiltIn())
            .minimalConfidence(0.75)
            .build()
    }

    internal fun detectLanguage(text: String): String? =
        runCatching { detectTranslationLanguage(detector, text) }.getOrNull()

    fun generate(context: Context, tool: String, text: String, keyboardLocale: Locale, callback: (String?, Exception?) -> Unit) {
        val app = context.applicationContext
        if (!available || !LocalWritingModel.installed(app)) {
            callback(null, IllegalStateException(app.getString(R.string.local_ai_model_required)))
            return
        }
        val memory = ActivityManager.MemoryInfo()
        (app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
        if (memory.lowMemory || memory.availMem < 750L * 1024 * 1024) {
            callback(null, IllegalStateException(app.getString(R.string.local_ai_memory)))
            return
        }
        if (text.length > 600) {
            callback(null, IllegalArgumentException(app.getString(R.string.local_ai_text_limit)))
            return
        }
        if (!busy.compareAndSet(false, true)) {
            callback(null, IllegalStateException(app.getString(R.string.local_ai_busy)))
            return
        }
        cancelled.set(false)
        nativeReset()
        scope.launch {
            val result = try {
                val detected = detectLanguage(text)
                val language = detected ?: keyboardLocale.language.takeIf { it.isNotBlank() } ?: Locale.getDefault().language
                val continuation = tool == "Continue"
                val expected = if (tool == "Old English") "en" else language
                val budget = if (continuation) 48 else 256
                val model = LocalWritingModel.file(app).absolutePath
                fun request(retry: Boolean): String? {
                    if (cancelled.get()) return null
                    val bytes = nativeGenerate(
                        model, LocalWritingPrompts.build(tool, text, language, retry), budget,
                        continuation, continuation && retry
                    )
                    val value = bytes?.toString(Charsets.UTF_8)?.trim()?.takeIf { it.isNotBlank() && !it.contains('\uFFFD') }
                    if (continuation) {
                        // Diagnostics contain status codes only, never typed text or generated text.
                        val status = nativeLastStatus()
                        val accepted = value?.let { LocalWritingPrompts.appendContinuation(text, it) } != null
                        Log.d("FrostLocalWriting", "Continue retry=$retry native=$status usable=$accepted")
                    }
                    return value?.takeUnless { cancelled.get() }
                }
                fun wrongLanguage(value: String): Boolean =
                    value.count { it.isLetter() } >= (if (continuation) 24 else 12) &&
                        detectLanguage(value)?.let { it != expected } == true
                if (continuation) {
                    LocalWritingPrompts.continueText(text, ::request) { suffix ->
                        val wrong = wrongLanguage(suffix)
                        if (wrong) Log.d("FrostLocalWriting", "Continue rejected: language mismatch")
                        !wrong && !cancelled.get()
                    }
                } else {
                    var generated = request(false)
                    // Preserve the existing, working rewrite/grammar behavior.
                    if (generated != null && wrongLanguage(generated)) {
                        generated = request(true)?.takeUnless { wrongLanguage(it) }
                    }
                    generated
                }
            } catch (e: Exception) {
                Log.w("FrostLocalWriting", "Generation failed: ${e.javaClass.simpleName}")
                null
            } finally {
                busy.set(false)
            }
            withContext(Dispatchers.Main) {
                callback(result, if (result == null) IllegalStateException(app.getString(R.string.local_ai_failed)) else null)
            }
        }
    }

    fun cancel() {
        if (busy.get() && available) {
            cancelled.set(true)
            nativeCancel()
        }
    }
}

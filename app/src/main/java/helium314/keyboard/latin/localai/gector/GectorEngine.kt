// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.localai.gector

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.app.ActivityManager
import android.content.Context
import android.util.Log
import helium314.keyboard.latin.R
import helium314.keyboard.latin.localai.LocalWritingEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.text.BreakIterator
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.withLock
import kotlin.math.exp

/** Optional local editing model. No session, text or network access on the typing hot path. */
internal object GectorEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val busy = AtomicBoolean(false)
    private val cancelled = AtomicBoolean(false)
    private val runLock = Any()
    private var activeRun: OrtSession.RunOptions? = null
    private class UserError(message: String) : IllegalStateException(message)

    val available: Boolean by lazy { runCatching { OrtEnvironment.getEnvironment() }.isSuccess }

    @Volatile private var liveRequest = false
    private var cached: Model? = null
    private var expiry: kotlinx.coroutines.Job? = null

    // Called with modelLock held, including before deleting a pack.
    fun releaseCached() {
        expiry?.cancel()
        expiry = null
        cached?.close()
        cached = null
    }

    private fun modelFor(pack: GectorModels.Pack, app: Context): Model {
        val directory = pack.directory(app)
        if (cached?.dir != directory) releaseCached()
        val model = cached ?: Model(directory, pack.locale).also { cached = it }
        expiry?.cancel()
        expiry = scope.launch {
            kotlinx.coroutines.delay(45000L)
            GectorModels.modelLock.withLock {
                if (expiry === coroutineContext[kotlinx.coroutines.Job]) releaseCached()
            }
        }
        return model
    }

    fun cancelLive() { if (liveRequest) cancel() }

    fun generate(context: Context, text: String, keyboard: Locale, callback: (String?, Exception?) -> Unit) =
        generate(context, text, keyboard, false, callback)

    fun generate(context: Context, text: String, keyboard: Locale, live: Boolean, callback: (String?, Exception?) -> Unit) {
        val app = context.applicationContext
        if (!available || !GectorModels.enabled(app)) {
            callback(null, IllegalStateException(app.getString(R.string.gector_unavailable)))
            return
        }
        if (text.isBlank() || text.length > 600) {
            callback(null, IllegalArgumentException(app.getString(R.string.local_ai_text_limit)))
            return
        }
        if (!busy.compareAndSet(false, true)) {
            callback(null, IllegalStateException(app.getString(R.string.local_ai_busy)))
            return
        }
        liveRequest = live
        cancelled.set(false)
        scope.launch {
            var error: Exception? = null
            val result = try {
                val detected = if (text.count { it.isLetter() } >= 18) LocalWritingEngine.detectLanguage(text) else null
                val id = GectorModels.languageId(detected ?: keyboard.language, keyboard)
                val pack = GectorModels.all(app).firstOrNull { it.id == id }
                GectorModels.modelLock.withLock {
                    checkActive()
                    if (pack == null || !pack.installed(app)) {
                        throw UserError(app.getString(R.string.gector_missing,
                            Locale.forLanguageTag(id).getDisplayName(Locale.getDefault())))
                    }
                    val memory = ActivityManager.MemoryInfo()
                    (app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
                    if (memory.lowMemory || memory.availMem < 900L * 1024 * 1024) {
                        releaseCached()
                        throw UserError(app.getString(R.string.local_ai_memory))
                    }
                    val model = modelFor(pack, app)
                    checkActive()
                    val corrected = model.correct(text)
                    if (live) LivePunctuation.suggest(text, corrected, pack.locale.language) else corrected
                }
            } catch (e: Exception) {
                // Never log typed or corrected text.
                Log.d("FrostGector", "Correction stopped: ${e.javaClass.simpleName}")
                error = if (e is UserError) e else IllegalStateException(app.getString(R.string.gector_failed))
                null
            } finally {
                liveRequest = false
                busy.set(false)
            }
            withContext(Dispatchers.Main) { callback(result, error) }
        }
    }

    fun cancel() {
        if (!busy.get()) return
        synchronized(runLock) {
            cancelled.set(true)
            try { activeRun?.setTerminate(true) } catch (_: Exception) { /* result discarded */ }
        }
    }

    private fun checkActive() {
        if (cancelled.get()) throw CancellationException()
    }

    private fun run(session: OrtSession, inputs: Map<String, OnnxTensor>): OrtSession.Result {
        OrtSession.RunOptions().use { options ->
            synchronized(runLock) {
                checkActive()
                activeRun = options
            }
            try { return session.run(inputs, options) }
            finally { synchronized(runLock) { activeRun = null } }
        }
    }

    private class Model(directory: File, private val locale: Locale) {
        val dir = directory
        private val env = OrtEnvironment.getEnvironment()
        private val config = JSONObject(File(dir, "config.json").readText())
        private val meta = JSONObject(File(dir, "gector-meta.json").readText()).getJSONObject("defaults")
        private val rules = JSONObject(File(dir, "language-rules.json").readText())
        private val guards = JSONObject(File(dir, "gector-guards.json").readText()).getJSONArray("guards")
        private val labelMap = config.getJSONObject("id2label")
        private val labels = List(labelMap.length()) { labelMap.getString(it.toString()) }
        private val keep = labels.indexOf(config.optString("keep_label", "\$KEEP"))
        private val incorrect = config.getJSONObject("d_id2label").let { map ->
            map.keys().asSequence().first { map.getString(it) == config.optString("incorrect_label", "\$INCORRECT") }.toInt()
        }
        // Conservative threshold while the Android port is being validated.
        private val threshold = maxOf(0.80, meta.optDouble("min_error_prob", 0.8))
        private val keepConfidence = meta.optDouble("keep_confidence", 0.0)
        private val passes = meta.optInt("n_iteration", 5).coerceIn(1, 5)
        private val tokenizer = JSONObject(File(dir, "tokenizer.json").readText())
        private val vocabulary = tokenizer.getJSONObject("model").getJSONObject("vocab").let { v ->
            v.keys().asSequence().associateWith { v.getInt(it) }
        }
        private val glued = (rules.optJSONObject("elision")?.optJSONArray("nonElidingArticles")
            ?: rules.optJSONArray("nonElidingArticles")).strings().toSet()
        private val verbs = buildMap {
            File(dir, "verb-form-vocab.txt").forEachLine { line ->
                val fields = line.trim().split(':', limit = 2)
                if (fields.size == 2) {
                    val forms = fields[0].split('_', limit = 2)
                    if (forms.size == 2) put(forms[0] + "_" + fields[1], forms[1])
                }
            }
        }
        private val guardList = List(guards.length()) { guards.getJSONObject(it) }
        private val knownWrong = guardList.filter { it.optString("type") == "known_wrong_edits" }
            .flatMap { it.optJSONArray("entries").strings() }
        private val protectedWords = guardList.filter { it.optString("type") == "keep_numbers" }
            .flatMap { it.optString("words").split('|') }.toSet()
        private val protectedPhrases = guardList.filter { it.optString("type") == "keep_after_phrase" }
            .flatMap { it.optString("words").split('|') }.filter { it.isNotBlank() }
        private val skipPattern = Regex("https?://|www\\.|[\\w.+-]+@[\\w.-]+\\.[a-z]{2,}|[\u200b\u200d\ufeff]", RegexOption.IGNORE_CASE)

        init {
            require(keep >= 0 && incorrect in 0..1 && labels.size in 2..10000)
            require(tokenizer.getJSONObject("model").getString("type") == "WordPiece")
            require(!tokenizer.getJSONObject("normalizer").optBoolean("lowercase", false))
        }

        private fun tensor(ids: LongArray) =
            OnnxTensor.createTensor(env, LongBuffer.wrap(ids), longArrayOf(1, ids.size.toLong()))

        private fun probability(buffer: FloatBuffer, start: Int, count: Int, selected: Int): Double {
            var max = Float.NEGATIVE_INFINITY
            for (i in 0 until count) max = maxOf(max, buffer.get(start + i))
            var sum = 0.0
            for (i in 0 until count) sum += exp((buffer.get(start + i) - max).toDouble())
            return exp((buffer.get(start + selected) - max).toDouble()) / sum
        }

        private fun tags(session: OrtSession, encoded: GectorText.Encoded): List<String> {
            tensor(encoded.ids).use { input ->
                tensor(LongArray(encoded.ids.size) { 1L }).use { mask ->
                    run(session, mapOf("input_ids" to input, "attention_mask" to mask)).use { result ->
                        val logits = (result.get("logits_labels").orElseThrow() as OnnxTensor).floatBuffer
                        val wrong = (result.get("logits_d").orElseThrow() as OnnxTensor).floatBuffer
                        require(logits.limit() == encoded.ids.size * labels.size && wrong.limit() == encoded.ids.size * 2)
                        val hasError = encoded.starts.any { probability(wrong, it * 2, 2, incorrect) >= threshold }
                        if (!hasError) return List(encoded.starts.size) { "\$KEEP" }
                        return encoded.starts.mapIndexed { index, token ->
                            if (index in encoded.unknown) return@mapIndexed "\$KEEP"
                            val offset = token * labels.size
                            var best = keep
                            var bestLogit = Float.NEGATIVE_INFINITY
                            for (i in labels.indices) {
                                val value = logits.get(offset + i)
                                if (value > bestLogit) { bestLogit = value; best = i }
                            }
                            val p = probability(logits, offset, labels.size, best)
                            val keepP = probability(logits, offset, labels.size, keep) + keepConfidence
                            if (p < threshold || keepP >= p) "\$KEEP" else labels[best]
                        }
                    }
                }
            }
        }

        private fun allowed(words: List<GectorText.Word>, index: Int, original: String, replacement: String): Boolean {
            if (original.any { it.isDigit() }) return false
            val lower = original.lowercase(Locale.ROOT)
            val prev = words.take((index - 1).coerceAtLeast(0)).joinToString(" ") { it.text }
            val next = words.drop(index).joinToString(" ") { it.text }
            if (replacement.isEmpty() && (lower in protectedWords ||
                    (index > 1 && original.firstOrNull()?.isUpperCase() == true))) return false
            if (original.isNotEmpty() && protectedPhrases.any {
                    val p = prev.lowercase(Locale.ROOT)
                    p == it || p.endsWith(" $it")
                }) return false
            if (original.isNotEmpty() && knownWrong.any { entry ->
                    val mark = "[$original -> $replacement]"
                    val location = entry.indexOf(mark)
                    location >= 0 && prev.endsWith(entry.substring(0, location).trimEnd()) &&
                        next.startsWith(entry.substring(location + mark.length).trimStart())
                }) return false
            val nextWord = words.getOrNull(index)?.text?.lowercase(Locale.ROOT)
            if (guardList.any { g ->
                    g.optString("type") == "epicene_article" && nextWord != null && nextWord in g.optString("words").split('|') &&
                        "$lower>${replacement.lowercase(Locale.ROOT)}" in g.optString("pairs").split('|')
                }) return false
            return true
        }

        private fun sentence(session: OrtSession, source: String): String {
            if (source.isBlank() || skipPattern.containsMatchIn(source)) return source
            var current = source
            val seen = mutableSetOf(source)
            repeat(passes) {
                checkActive()
                val words = GectorText.words(current, glued)
                if (words.isEmpty()) return current
                val encoded = GectorText.encode(words, vocabulary) ?: return current
                val tags = tags(session, encoded)
                val edited = GectorText.apply(current, words, tags, verbs) { i, old, new -> allowed(words, i, old, new) }
                if (edited.isBlank() || edited.length > source.length * 2 + 64 || !seen.add(edited)) return current
                current = edited
            }
            return current
        }

        private val session = OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(2)
            options.setInterOpNumThreads(1)
            env.createSession(File(dir, "model.onnx").path, options)
        }

        fun close() { session.close() }

        fun correct(text: String): String {
            checkActive()
            require(session.inputNames.containsAll(listOf("input_ids", "attention_mask")))
            require(session.outputNames.containsAll(listOf("logits_labels", "logits_d")))
            val result = StringBuilder()
            val iterator = BreakIterator.getSentenceInstance(locale)
            // Keep line separators exactly; never merge words across a newline.
            val chunks = Regex("[^\\r\\n]+|[\\r\\n]+").findAll(text)
            for (chunk in chunks) {
                val part = chunk.value
                if (part.all { it == '\r' || it == '\n' }) { result.append(part); continue }
                iterator.setText(part)
                var start = iterator.first()
                var end = iterator.next()
                while (end != BreakIterator.DONE) {
                    result.append(sentence(session, part.substring(start, end)))
                    start = end
                    end = iterator.next()
                }
            }
            checkActive()
            return result.toString()
        }

        private fun JSONArray?.strings(): List<String> =
            if (this == null) emptyList() else List(length()) { getString(it) }
    }
}

// Conservative sentence cues for live suggestions only. The user confirms the edit.
internal object LivePunctuation {
    private data class Cues(val question: String, val contrast: String, val statement: String)
    private val rules = mapOf(
        "pt" to Cues("como (?:você|voce|vc|tu|vai|está|estão|foi)|onde (?:você|voce|vc|fica|está|estão)|que horas|qual (?:é|o|a)|quanto custa|por que (?:você|vc|ele|ela)|quando (?:você|vc|vamos)|tudo bem|o que (?:você|vc|aconteceu)|quem (?:é|foi)", "mas|porém", "(?:eu|nós|ele|ela|eles|elas) (?:vou|vamos|fui|fomos|foi|foram|estou|estamos|está|estão|tenho|temos|gosto|cheguei|acordei|terminei)"),
        "en" to Cues("how (?:are|is|do|did)|where (?:is|are|do|did)|what (?:is|are|time|do|did)|why (?:is|are|do|did)|can you|could you|do you|are you", "but", "(?:i|we|they|she|he) (?:am|are|is|went|have|finished|arrived)"),
        "es" to Cues("cómo (?:estás|está|te)|dónde (?:está|estás|queda)|qué hora|cuánto cuesta|por qué|quién es", "pero", "(?:yo|nosotros) (?:voy|vamos|estoy|estamos|fui|fuimos)"),
        "fr" to Cues("comment (?:ça va|allez-vous|vas-tu)|où (?:est|sont)|quelle heure|est-ce que|combien coûte", "mais", "(?:je|nous) (?:suis|sommes|vais|allons|avons)"),
        "de" to Cues("wie geht|wo (?:ist|sind)|wie viel kostet|wann (?:ist|kommt)|kannst du|was ist", "aber", "(?:ich|wir) (?:bin|sind|habe|haben|gehe|gehen)"),
        "it" to Cues("come (?:stai|sta|va)|dove (?:sei|si trova)|che ore|quanto costa|chi è", "ma", "(?:io|noi) (?:sono|siamo|ho|abbiamo|vado|andiamo)"),
        "nl" to Cues("hoe gaat|waar (?:is|zijn)|hoe laat|wat is|kun je|wat kost", "maar", "(?:ik|wij) (?:ben|zijn|heb|hebben|ga|gaan)")
    )
    private val unsafe = Regex("""[/:@#\x60<>{}\[\]"“”()\\]|[\p{Cf}\p{So}]|\w\.\w|[\r\n]""")
    private val greeting = Regex("""^(oi|olá|ola|oie|bom dia|boa tarde|boa noite)(,?) +(?=como |tudo bem\b|onde |que horas |qual |você |vc )""", RegexOption.IGNORE_CASE)
    private val incomplete = Regex("""\b(e|ou|que|de|em|no|na|o|a|os|as|um|uma|para|pra|com|por|mas|do|da|ao|and|or|the|to|in|of|with|but|y|el|la|en|con|et|le|les|à|und|der|die|das|mit|il|di|per|een|van)$""")
    private val word = Regex("""\p{L}+""")

    fun suggest(original: String, corrected: String, language: String): String {
        val cues = rules[language] ?: return corrected
        if (original.isBlank() || corrected.isBlank() || unsafe.containsMatchIn(original) ||
            unsafe.containsMatchIn(corrected)) return corrected
        val leading = corrected.takeWhile { it.isWhitespace() }
        var body = corrected.drop(leading.length)
        if (body.isBlank() || Regex("""[.!?…].""").containsMatchIn(body)) return corrected
        val hello = if (language == "pt") greeting.find(body) else null
        val clause = body.drop(hello?.value?.length ?: 0).removePrefix("¿").lowercase(Locale.ROOT)
        val question = Regex("^(?:${cues.question})(?: |$)").containsMatchIn(clause.trimEnd('.', '?', '!'))
        if (hello != null && hello.groupValues[2].isEmpty()) {
            val pos = hello.groupValues[1].length
            body = body.substring(0, pos) + "," + body.substring(pos)
        }
        val contrast = Regex("""(?<=\p{L})( +)(?:${cues.contrast}) +(?=\p{L})""", RegexOption.IGNORE_CASE).find(body)
        if (contrast != null && word.findAll(body.take(contrast.range.first)).count() >= 2 &&
            word.findAll(body.drop(contrast.range.last + 1)).count() >= 2) {
            val pos = contrast.range.first
            body = body.substring(0, pos) + "," + body.substring(pos)
        }
        if (!original.last().isLetterOrDigit() || incomplete.containsMatchIn(clause) ||
            clause in setOf("como você", "como voce", "como vc", "como tu", "onde você", "onde vc", "onde voce", "por que você", "o que você", "o que vc", "how are", "can you", "do you", "are you", "what is", "where is", "que horas")) return leading + body
        if (question && (body.last().isLetterOrDigit() || body.endsWith('.'))) {
            if (language == "es" && !body.startsWith("¿")) body = "¿$body"
            body = body.removeSuffix(".") + "?"
        } else if (body.last().isLetter() && word.findAll(clause).count() >= 4 &&
            Regex("^(?:${cues.statement}) ").containsMatchIn(clause)) {
            body += "."
        }
        return leading + body
    }
}

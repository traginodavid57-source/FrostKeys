// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.translation

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.json.JSONObject
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.concurrent.CancellationException

// The model vocabulary is not the same as the SentencePiece vocabulary IDs.
// Encode/decode pieces with SentencePiece and map IDs using OPUS's vocab.json.
private class SentencePieceTokenizer(file: File) : AutoCloseable {
    private var handle = BergamotBridge.nativeTokenizerOpen(file.path).also { check(it != 0L) }
    fun encode(text: String) = checkNotNull(BergamotBridge.nativeTokenizerEncode(handle, text))
    fun decode(pieces: Array<String>) = checkNotNull(BergamotBridge.nativeTokenizerDecode(handle, pieces))
    override fun close() {
        if (handle != 0L) BergamotBridge.nativeTokenizerClose(handle)
        handle = 0
    }
}

internal object OnnxTranslationEngine : TranslationEngine {
    val available: Boolean by lazy {
        BergamotBridge.supportsTokenizer && try {
            OrtEnvironment.getEnvironment()
            true
        } catch (_: Throwable) { false }
    }

    private var model: Model? = null
    private var loadedDirectory: File? = null
    private var loadedDirection: String? = null
    private val runLock = Any()
    @Volatile private var cancelled = false
    private var activeRun: OrtSession.RunOptions? = null

    override fun init(directory: File, direction: String): Boolean {
        if (!available) return false
        synchronized(runLock) { cancelled = false }
        if (model != null && loadedDirectory == directory && loadedDirection == direction) return true
        release()
        return try {
            model = Model(directory)
            loadedDirectory = directory
            loadedDirection = direction
            true
        } catch (_: Exception) {
            release()
            false
        }
    }

    override fun translate(text: String, direction: String): String? {
        if (direction != loadedDirection) return null
        checkNotCancelled()
        return model?.translate(text)
    }

    override fun cancel() {
        synchronized(runLock) {
            cancelled = true
            try { activeRun?.setTerminate(true) } catch (_: Exception) { /* caller discards result */ }
        }
    }

    override fun release() {
        try { model?.close() } finally {
            model = null
            loadedDirectory = null
            loadedDirection = null
        }
    }

    private fun checkNotCancelled() {
        if (cancelled) throw CancellationException()
    }

    private fun run(session: OrtSession, inputs: Map<String, OnnxTensor>): OrtSession.Result {
        OrtSession.RunOptions().use { options ->
            synchronized(runLock) {
                checkNotCancelled()
                activeRun = options
            }
            try {
                return session.run(inputs, options)
            } finally {
                synchronized(runLock) { activeRun = null }
            }
        }
    }

    // EngineLock serializes init, inference and release. Only RunOptions
    // termination is called across threads, never tensor/session disposal.
    private class Model(directory: File) : AutoCloseable {
        private val env = OrtEnvironment.getEnvironment()
        private val config = JSONObject(File(directory, "config.json").readText())
        private val generation = JSONObject(File(directory, "generation.json").readText())
        private val vocab = JSONObject(File(directory, "tokenmap.json").readText())
        private val vocabSize = config.getInt("vocab_size")
        private val eos = generation.getInt("eos_token_id")
        private val pad = generation.getInt("pad_token_id")
        private val start = generation.getInt("decoder_start_token_id")
        private val maxPositions = config.getInt("max_position_embeddings")
        private val heads = config.getInt("decoder_attention_heads")
        private val dim = config.getInt("d_model") / heads
        private val idToPiece = Array(vocabSize) { "<unk>" }
        private val unknown = vocab.getInt("<unk>")
        private val resources = mutableListOf<AutoCloseable>()
        private fun <T : AutoCloseable> own(resource: T): T {
            resources.add(resource)
            return resource
        }
        private val sourceTokenizer: SentencePieceTokenizer
        private val targetTokenizer: SentencePieceTokenizer
        private val encoder: OrtSession
        private val decoder: OrtSession
        private val cacheNames: List<String>

        init {
            try {
                require(vocabSize in 1..100000 && maxPositions >= 128 && heads > 0 && dim > 0)
                for (piece in vocab.keys()) {
                    val id = vocab.getInt(piece)
                    require(id in idToPiece.indices)
                    idToPiece[id] = piece
                }
                sourceTokenizer = own(SentencePieceTokenizer(File(directory, "srcvocab.spm")))
                targetTokenizer = own(SentencePieceTokenizer(File(directory, "trgvocab.spm")))
                val sessions = OrtSession.SessionOptions().use { options ->
                    // Keep the input method responsive and avoid competing thread pools.
                    options.setIntraOpNumThreads(2)
                    options.setInterOpNumThreads(1)
                    own(env.createSession(File(directory, "encoder.onnx").path, options)) to
                        own(env.createSession(File(directory, "decoder.onnx").path, options))
                }
                encoder = sessions.first
                decoder = sessions.second
                cacheNames = decoder.inputNames.filter { it.startsWith("past_key_values.") }
                require(cacheNames.size == config.getInt("decoder_layers") * 4)
                require("use_cache_branch" in decoder.inputNames)
            } catch (error: Exception) {
                close()
                throw error
            }
        }

        private fun longs(values: LongArray): OnnxTensor =
            OnnxTensor.createTensor(env, LongBuffer.wrap(values), longArrayOf(1, values.size.toLong()))

        private fun OrtSession.Result.tensor(name: String): OnnxTensor =
            get(name).orElseThrow { IllegalStateException("Missing model output") } as OnnxTensor

        fun translate(text: String): String {
            val pieces = sourceTokenizer.encode(text)
            if (pieces.isEmpty()) return ""
            // Long messages are translated in bounded chunks, never silently truncated.
            val chunkSize = minOf(180, maxPositions - 2)
            return pieces.asList().chunked(chunkSize).joinToString(" ") { chunk ->
                checkNotCancelled()
                val ids = LongArray(chunk.size + 1) { index ->
                    if (index == chunk.size) eos.toLong()
                    else vocab.optInt(chunk[index], unknown).toLong()
                }
                translateChunk(ids)
            }
        }

        private fun translateChunk(ids: LongArray): String {
            longs(ids).use { input ->
                longs(LongArray(ids.size) { 1L }).use { mask ->
                    run(encoder, mapOf("input_ids" to input, "attention_mask" to mask)).use { encoded ->
                        OnnxTensor.createTensor(env, FloatBuffer.wrap(FloatArray(heads * dim)),
                            longArrayOf(1, heads.toLong(), 1, dim.toLong())).use { dummy ->
                            var first: OrtSession.Result? = null
                            var previous: OrtSession.Result? = null
                            var token = start
                            val output = mutableListOf<String>()
                            try {
                                repeat(minOf(maxPositions - 1, 400, ids.size * 4 + 32)) { step ->
                                    checkNotCancelled()
                                    longs(longArrayOf(token.toLong())).use { currentToken ->
                                        OnnxTensor.createTensor(env, booleanArrayOf(step != 0)).use { useCache ->
                                            val inputs = mutableMapOf(
                                                "input_ids" to currentToken,
                                                "encoder_attention_mask" to mask,
                                                "encoder_hidden_states" to encoded.tensor("last_hidden_state"),
                                                "use_cache_branch" to useCache,
                                            )
                                            for (name in cacheNames) {
                                                val outputName = name.replaceFirst("past_key_values.", "present.")
                                                inputs[name] = if (step == 0) dummy else {
                                                    val owner = if (".encoder." in name) first else previous
                                                    checkNotNull(owner).tensor(outputName)
                                                }
                                            }
                                            val result = run(decoder, inputs)
                                            if (previous !== first) previous?.close()
                                            previous = result
                                            if (step == 0) first = result
                                            val logits = result.tensor("logits").floatBuffer
                                            var best = -1
                                            var score = Float.NEGATIVE_INFINITY
                                            for (id in 0 until vocabSize) {
                                                val value = logits.get(id)
                                                if (id != pad && value > score) {
                                                    score = value
                                                    best = id
                                                }
                                            }
                                            check(best >= 0)
                                            token = best
                                            if (token == eos) {
                                                checkNotCancelled()
                                                return targetTokenizer.decode(output.toTypedArray())
                                            }
                                            output.add(idToPiece[token])
                                        }
                                    }
                                }
                                // A runaway decoder or overlong output is an error,
                                // not permission to overwrite the editor with partial text.
                                error("ONNX decoding did not finish")
                            } finally {
                                if (previous !== first) previous?.close()
                                first?.close()
                            }
                        }
                    }
                }
            }
        }

        override fun close() {
            for (resource in resources.asReversed()) {
                try { resource.close() } catch (_: Exception) { /* close remaining resources */ }
            }
            resources.clear()
        }
    }
}

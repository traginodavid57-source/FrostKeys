/*
 * SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
 */
package helium314.keyboard.latin.translation

/**
 * Ponte JNI para o engine offline Bergamot/Marian (`libbergamot_bridge.so`).
 *
 * O pacote precisa ser exatamente `helium314.keyboard.latin.translation`: é o
 * que `bridge.cpp` usa nos símbolos `Java_..._BergamotBridge_*`.
 *
 * Nenhum desses métodos pode ser chamado na thread principal — [translate]
 * bloqueia até a tradução terminar (ou 30 s).
 */
object BergamotBridge {

    const val OK = 0
    const val NOT_READY = -1
    const val MODEL_MISSING = -2
    const val NATIVE_FAILURE = -3
    const val CANCELLED = -4

    /**
     * Falso quando a biblioteca não existe nesta ABI (o APK só carrega
     * `arm64-v8a`). Nesse caso o provedor precisa declarar indisponibilidade
     * explícita, sem cair para tradução simulada.
     */
    private val loadedVersion: String = try {
        System.loadLibrary("bergamot_bridge")
        nativeVersion()
    } catch (t: Throwable) {
        "unavailable"
    }

    // Version 2 remains usable for the previously shipped models. Version 3
    // is required to expose the extended catalog (including split vocabularies).
    val supportsTokenizer = loadedVersion.startsWith("frostkeys-bergamot-4 ")
    val supportsExtendedModels = supportsTokenizer || loadedVersion.startsWith("frostkeys-bergamot-3 ")
    val available = supportsExtendedModels || loadedVersion.startsWith("frostkeys-bergamot-2 ")

    private external fun nativeInit(modelDir: String, pair: String, cpuThreads: Int): Int
    private external fun nativeTranslate(text: String?, languagePair: String): String?
    private external fun nativeCancel()
    private external fun nativeRelease()
    private external fun nativeIsReady(): Boolean
    private external fun nativeVersion(): String

    external fun nativeTokenizerOpen(path: String): Long
    external fun nativeTokenizerEncode(handle: Long, text: String): Array<String>?
    external fun nativeTokenizerDecode(handle: Long, pieces: Array<String>): String?
    external fun nativeTokenizerClose(handle: Long)

    fun version(): String = if (available) loadedVersion else "unavailable"

    /** Idempotente no lado nativo: repetir com o mesmo diretório e par não recarrega. */
    fun init(modelDir: String, pair: String, cpuThreads: Int = 2): Int =
        if (available) nativeInit(modelDir, pair, cpuThreads) else NOT_READY

    fun isReady(): Boolean = available && nativeIsReady()

    /** Nulo significa cancelado/indisponível; exceção significa falha nativa. */
    fun translate(text: String?, languagePair: String): String? =
        if (available) nativeTranslate(text, languagePair) else null

    fun cancel() {
        if (available) nativeCancel()
    }

    fun release() {
        if (available) nativeRelease()
    }
}

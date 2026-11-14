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

    /** Único par suportado. Pares diferentes são recusados, nunca simulados. */
    const val PAIR = "en->pt"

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
    val available: Boolean = try {
        System.loadLibrary("bergamot_bridge")
        true
    } catch (t: Throwable) {
        false
    }

    private external fun nativeInit(modelDir: String, cpuThreads: Int): Int
    private external fun nativeTranslate(text: String?, languagePair: String): String?
    private external fun nativeCancel()
    private external fun nativeRelease()
    private external fun nativeIsReady(): Boolean
    private external fun nativeVersion(): String

    fun version(): String = if (available) nativeVersion() else "unavailable"

    /** Idempotente no lado nativo: repetir com o mesmo diretório não recarrega. */
    fun init(modelDir: String, cpuThreads: Int = 2): Int =
        if (available) nativeInit(modelDir, cpuThreads) else NOT_READY

    fun isReady(): Boolean = available && nativeIsReady()

    /** Nulo significa cancelado/indisponível; exceção significa falha nativa. */
    fun translate(text: String?, languagePair: String = PAIR): String? =
        if (available) nativeTranslate(text, languagePair) else null

    fun cancel() {
        if (available) nativeCancel()
    }

    fun release() {
        if (available) nativeRelease()
    }
}

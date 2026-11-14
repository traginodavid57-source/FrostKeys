/*
 * SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
 */
package helium314.keyboard.latin.common

import android.content.Context
import kotlin.coroutines.CoroutineContext

/**
 * Contrato de um provedor de tradução.
 *
 * A implementação prevista para o FrostKeys é offline, baseada em
 * Bergamot/Marian (ver spike em /tmp/opencode/spike): sem inferência
 * simulada, sem dicionário de frases fixas e sem fallback online.
 */
interface TranslationProvider {

    /** Pares de idiomas suportados por este provedor, no formato "en->pt". */
    val supportedPairs: List<String>

    /**
     * Traduz [text] de forma assíncrona.
     *
     * @param text texto a traduzir (nulo ou vazio = cancelar/limpar)
     * @param languagePair par no formato "en->pt"; deve constar em [supportedPairs]
     * @param context contexto Android
     * @param callback chamado com o texto traduzido, ou nulo em caso de erro
     */
    fun translate(
        text: String?,
        languagePair: String,
        context: Context,
        callback: (String?) -> Unit
    )

    /** Libera os recursos do engine (modelos em memória, threads). */
    fun release()

    /** Nome legível de um par de idiomas, para exibição na UI. */
    fun getPairDisplayName(languagePair: String): String
}

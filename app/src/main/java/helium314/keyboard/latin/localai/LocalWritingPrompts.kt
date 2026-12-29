// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.localai

import java.util.Locale

internal object LocalWritingPrompts {
    private fun escape(text: String) = text.replace("<|", "< |")

    fun build(tool: String, text: String, language: String, retry: Boolean = false): ByteArray {
        val target = if (tool == "Old English") "en" else language
        val portuguese = target == "pt"
        val system = if (portuguese) {
            "Você é um revisor de português do Brasil. Responda somente em português do Brasil. " +
                "Preserve o significado, a intenção e quem pratica cada ação. Não traduza nem explique. Retorne apenas o texto final."
        } else {
            val name = Locale.forLanguageTag(target).getDisplayLanguage(Locale.ENGLISH).ifBlank { target }
            "You are a writing assistant. Answer only in $name. Keep the original meaning, intent and speaker. " +
                "Never explain or translate to another language. Return only the final text."
        }
        val instruction = if (portuguese) when (tool) {
            "Fix Grammar" -> "Corrija apenas a gramática, a ortografia e a pontuação. Não mude o sentido."
            "Proofread" -> "Revise a ortografia, a gramática, a pontuação e a clareza sem mudar o sentido."
            "Rewrite" -> "Reescreva de forma natural e clara, sem adicionar informações."
            "Professional" -> "Reescreva de forma profissional e educada. Se for um pedido, mantenha-o como pedido; " +
                "não troque quem deve realizar a ação. Exemplo: 'me manda o relatório' vira " +
                "'Poderia me enviar o relatório, por favor?'"
            "Friendly" -> "Reescreva de forma amigável e informal, mantendo o sentido."
            "Continue" -> "Complete o texto abaixo com uma continuação natural e curta, em português. " +
                "Escreva uma única frase completa. Comece exatamente com o texto dado."
            else -> "Melhore o texto sem mudar o sentido."
        } else when (tool) {
            "Fix Grammar" -> "Correct only grammar, spelling and punctuation."
            "Proofread" -> "Proofread for spelling, grammar, punctuation and clarity."
            "Rewrite" -> "Rewrite naturally and concisely without adding information."
            "Professional" -> "Rewrite politely and professionally. Keep requests as requests and preserve who performs each action. " +
                "Example: 'send me the report' becomes 'Could you please send me the report?'"
            "Friendly" -> "Rewrite in a friendly informal style, retaining the meaning."
            "Old English" -> "Rewrite in Shakespearean English while preserving the meaning."
            "Continue" -> "Complete the supplied text with one short natural sentence. Begin with the exact text provided."
            else -> "Improve the text without changing its meaning."
        }
        val insist = if (!retry) "" else if (portuguese)
            " Atenção: a resposta anterior estava no idioma errado. Escreva exclusivamente em português." else
            " The previous response was in the wrong language. Use only the requested language."
        val label = if (portuguese) "Texto" else "Text"
        val prefix = if (tool == "Continue") escape(text) else ""
        return ("<|im_start|>system\n" + system + insist + "<|im_end|>\n" +
            "<|im_start|>user\n" + instruction + "\n$label:\n" + escape(text) +
            "<|im_end|>\n<|im_start|>assistant\n" + prefix).toByteArray(Charsets.UTF_8)
    }

    private fun isUnspacedScript(char: Char?): Boolean = char != null &&
        (char in '\u3040'..'\u30ff' || char in '\u3400'..'\u9fff' || char in '\u0e00'..'\u0e7f')

    /** Append only a continuation; the user's already typed text must never be rewritten. */
    fun appendContinuation(original: String, generated: String): String? {
        var suffix = generated.trim()
        if (suffix.startsWith(original.trim())) suffix = suffix.removePrefix(original.trim()).trim()
        if (suffix.none { it.isLetterOrDigit() }) return null
        val separator = if (original.lastOrNull()?.isWhitespace() == true ||
            suffix.first() in ".,!?;:…。，！？" || isUnspacedScript(original.lastOrNull()) && isUnspacedScript(suffix.first())) "" else " "
        return original + separator + suffix
    }
}

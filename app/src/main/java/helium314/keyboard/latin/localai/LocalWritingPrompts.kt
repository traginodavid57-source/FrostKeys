// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.localai

import java.util.Locale

internal object LocalWritingPrompts {
    private fun escape(text: String) = text.replace("<|", "< |")

    fun build(tool: String, text: String, language: String, retry: Boolean = false): ByteArray {
        if (tool == "Continue") return continuationPrompt(text, language, retry)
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
            else -> "Melhore o texto sem mudar o sentido."
        } else when (tool) {
            "Fix Grammar" -> "Correct only grammar, spelling and punctuation."
            "Proofread" -> "Proofread for spelling, grammar, punctuation and clarity."
            "Rewrite" -> "Rewrite naturally and concisely without adding information."
            "Professional" -> "Rewrite politely and professionally. Keep requests as requests and preserve who performs each action. " +
                "Example: 'send me the report' becomes 'Could you please send me the report?'"
            "Friendly" -> "Rewrite in a friendly informal style, retaining the meaning."
            "Old English" -> "Rewrite in Shakespearean English while preserving the meaning."
            else -> "Improve the text without changing its meaning."
        }
        val insist = if (!retry) "" else if (portuguese)
            " Atenção: a resposta anterior estava no idioma errado. Escreva exclusivamente em português." else
            " The previous response was in the wrong language. Use only the requested language."
        val label = if (portuguese) "Texto" else "Text"
        return ("<|im_start|>system\n" + system + insist + "<|im_end|>\n" +
            "<|im_start|>user\n" + instruction + "\n$label:\n" + escape(text) +
            "<|im_end|>\n<|im_start|>assistant\n").toByteArray(Charsets.UTF_8)
    }

    // Qwen Instruct follows a complete chat turn more reliably than a partially
    // prefilled assistant message. The second attempt uses a different prompt
    // and sampling, instead of repeating the same greedy request.
    private fun continuationPrompt(text: String, language: String, retry: Boolean): ByteArray {
        val pt = language == "pt"
        val name = Locale.forLanguageTag(language).getDisplayLanguage(Locale.ENGLISH).ifBlank { language }
        val system = if (pt) {
            "Você completa frases em português do Brasil. Escreva apenas as palavras que faltam, " +
                "sem repetir o trecho original. Não responda ao texto como uma conversa."
        } else {
            "Complete unfinished text in $name. Return only the new words, not the original text. " +
                "Do not answer the text as a conversation."
        }
        val example = if (pt) "Depois do almoço eu" else "After lunch I"
        val answer = if (pt) "vou descansar um pouco." else "will go for a walk."
        val exampleTurn = if (pt || language == "en") {
            "<|im_start|>user\n$example<|im_end|>\n<|im_start|>assistant\n$answer<|im_end|>\n"
        } else ""
        val instruction = if (pt) {
            if (retry) "Sugira de 3 a 8 palavras para continuar este trecho. Escreva só a continuação:\n"
            else ""
        } else {
            if (retry) "Suggest 3 to 8 new words to continue the text, in $name. Only the continuation:\n"
            else ""
        }
        return ("<|im_start|>system\n$system<|im_end|>\n" + exampleTurn +
            "<|im_start|>user\n" + instruction + escape(text) + "<|im_end|>\n" +
            "<|im_start|>assistant\n").toByteArray(Charsets.UTF_8)
    }

    // The original is never replaced by a model-generated rewrite. Retry for
    // empty, punctuation-only, repetitive or wrong-language results as well.
    fun continueText(original: String, request: (Boolean) -> String?, accept: (String) -> Boolean): String? {
        for (retry in listOf(false, true)) {
            val candidate = request(retry)?.let { appendContinuation(original, it) } ?: continue
            if (accept(candidate.removePrefix(original))) return candidate
        }
        return null
    }

    private fun isUnspacedScript(char: Char?): Boolean = char != null &&
        (char in '\u3040'..'\u30ff' || char in '\u3400'..'\u9fff' || char in '\u0e00'..'\u0e7f')

    /** Append only a continuation; the user's already typed text must never be rewritten. */
    fun appendContinuation(original: String, generated: String): String? {
        var suffix = generated.trim()
            .replaceFirst(Regex("^(?:continuação|resposta|continuation|answer):\\s*", RegexOption.IGNORE_CASE), "")
        if ((suffix.startsWith("\"") && suffix.endsWith("\"")) ||
            (suffix.startsWith("“") && suffix.endsWith("”"))) {
            suffix = suffix.drop(1).dropLast(1).trim()
        }
        val prefix = original.trim()
        if (prefix.isNotEmpty() && suffix.startsWith(prefix, ignoreCase = true) &&
            (suffix.length == prefix.length || !suffix[prefix.length].isLetterOrDigit() ||
                !prefix.last().isLetterOrDigit() || isUnspacedScript(prefix.last()))) {
            suffix = suffix.substring(prefix.length).trim()
        }
        // Keep the first meaningful line, including leading punctuation when
        // it introduces a continuation. A lone period is not a suggestion.
        suffix = suffix.lineSequence().firstOrNull { line -> line.any { it.isLetterOrDigit() } }?.trim() ?: return null
        val firstWord = suffix.indexOfFirst { it.isLetterOrDigit() }
        val sentenceEnd = (firstWord + 1 until suffix.length).firstOrNull { index ->
            suffix[index] in "。！？" || (suffix[index] in ".!?" &&
                (index == suffix.lastIndex || suffix[index + 1].isWhitespace()))
        }
        if (sentenceEnd != null) suffix = suffix.substring(0, sentenceEnd + 1)
        val separator = if (original.lastOrNull()?.isWhitespace() == true ||
            suffix.first() in ".,!?;:…。，！？" || isUnspacedScript(original.lastOrNull()) && isUnspacedScript(suffix.first())) "" else " "
        return original + separator + suffix
    }
}

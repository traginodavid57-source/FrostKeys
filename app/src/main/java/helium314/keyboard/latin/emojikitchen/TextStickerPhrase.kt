// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.emojikitchen

internal const val TEXT_STICKER_CONTEXT_LIMIT = 192
internal const val TEXT_STICKER_MAX_LENGTH = 90
internal const val TEXT_STICKER_TRANSPARENT_STYLE_COUNT = 14
internal const val TEXT_STICKER_STYLE_COUNT = 20

internal data class TextStickerPhrase(val text: String, val suffix: String)

internal fun isStickerPunctuation(codePoint: Int): Boolean =
    when (codePoint) {
        '.'.code, '!'.code, '?'.code, '。'.code, '！'.code, '？'.code -> true
        else -> false
    }

private val sentenceBoundary = Regex("[.!?。！？][ \\t]+|[\\r\\n]+")

/** Work only with a complete, bounded sentence directly before the cursor. */
internal fun textStickerPhrase(before: String): TextStickerPhrase? {
    val end = before.trimEnd(' ', '\t')
    if (end.isEmpty() || !isStickerPunctuation(end.last().code)) return null
    val start = sentenceBoundary.findAll(end).lastOrNull()?.range?.last?.plus(1) ?: 0
    // If the entire read window was filled, we cannot know whether its first word was truncated.
    if (before.length >= TEXT_STICKER_CONTEXT_LIMIT && start == 0) return null
    val raw = end.substring(start)
    val text = raw.trimStart()
    if (text.length !in 3..TEXT_STICKER_MAX_LENGTH || text.count { it.isLetter() } < 2) return null
    // Avoid URLs/email-like text and control characters in generated media.
    if (text.contains("://") || text.contains('@') || text.any { it.isISOControl() }) return null
    return TextStickerPhrase(text, before.substring(start + raw.length - text.length))
}

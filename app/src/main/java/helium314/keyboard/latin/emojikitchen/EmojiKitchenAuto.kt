// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.emojikitchen

import android.content.Context
import android.icu.text.BreakIterator

/** Exact UTF-16 suffix used for suggestions and safe replacement. */
internal data class EmojiKitchenSuffix(val emojis: List<String>, val text: String) {
    val first get() = emojis.first()
    val second get() = emojis.last()
}

internal fun trailingEmojiSuffix(text: String): EmojiKitchenSuffix? {
    if (text.isEmpty()) return null
    // Android ICU handles variation selectors, skin tones and ZWJ sequences as a single grapheme.
    val iterator = BreakIterator.getCharacterInstance()
    iterator.setText(text)
    var end = iterator.last()
    val reversed = ArrayList<String>(2)
    repeat(2) {
        val start = iterator.previous()
        if (start == BreakIterator.DONE) return@repeat
        val grapheme = text.substring(start, end)
        if (!EmojiKitchenHelper.isEmoji(grapheme) || grapheme.any { it.isWhitespace() }) {
            return if (reversed.isEmpty()) null else EmojiKitchenSuffix(reversed.reversed(), text.substring(end))
        }
        reversed.add(grapheme)
        end = start
    }
    if (reversed.isEmpty()) return null
    return EmojiKitchenSuffix(reversed.reversed(), text.substring(end))
}

// Keep the same limit and ranking policy for the automatic suggestion strip in both modes.
internal const val MAX_EMOJI_KITCHEN_SUGGESTIONS = 12

internal data class LocalEmojiSuggestion(val left: String, val right: String, val variant: Int)

internal fun offlineEmojiSuggestions(left: String, right: String): List<LocalEmojiSuggestion> {
    val anchors = listOfNotNull(LocalEmojiMixer.supported(left), LocalEmojiMixer.supported(right)).distinct()
    if (anchors.isEmpty()) return emptyList()
    val result = ArrayList<LocalEmojiSuggestion>(MAX_EMOJI_KITCHEN_SUGGESTIONS)
    val first = anchors.first()
    val second = anchors.last()
    // Start with the existing three designs for the exact pair (or the single supported emoji).
    repeat(LocalEmojiMixer.VARIANTS) { result.add(LocalEmojiSuggestion(first, second, it)) }
    val seen = mutableSetOf(setOf(first, second))
    for (partner in LocalEmojiMixer.emojis) {
        for (anchor in anchors) {
            if (partner in anchors || !seen.add(setOf(anchor, partner))) continue
            result.add(LocalEmojiSuggestion(anchor, partner, 0))
            if (result.size == MAX_EMOJI_KITCHEN_SUGGESTIONS) return result
        }
    }
    return result
}

internal fun onlineEmojiSuggestions(context: Context, left: String, right: String): List<EmojiKitchenCombo> {
    val result = ArrayList<EmojiKitchenCombo>(MAX_EMOJI_KITCHEN_SUGGESTIONS)
    val seen = HashSet<String>()
    fun add(combo: EmojiKitchenCombo?) {
        if (combo != null && result.size < MAX_EMOJI_KITCHEN_SUGGESTIONS && seen.add(combo.url)) {
            result.add(combo)
        }
    }
    add(EmojiKitchenHelper.getCombination(context, left, right))
    // Interleave related combinations for both input emojis, without duplicating image URLs.
    val anchors = listOfNotNull(
        EmojiKitchenHelper.canonicalEmoji(context, left),
        EmojiKitchenHelper.canonicalEmoji(context, right)
    ).distinct()
    val choices = anchors.map { EmojiKitchenHelper.getCombinations(context, it, MAX_EMOJI_KITCHEN_SUGGESTIONS * 2) }
    for (index in 0 until (choices.maxOfOrNull { it.size } ?: 0)) {
        for (list in choices) {
            add(list.getOrNull(index))
            if (result.size == MAX_EMOJI_KITCHEN_SUGGESTIONS) return result
        }
    }
    return result
}

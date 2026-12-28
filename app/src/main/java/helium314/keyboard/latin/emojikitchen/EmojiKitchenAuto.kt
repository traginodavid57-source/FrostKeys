// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.emojikitchen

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

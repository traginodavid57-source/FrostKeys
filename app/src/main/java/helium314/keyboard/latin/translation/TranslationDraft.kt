// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.translation

internal const val TRANSLATION_DRAFT_LIMIT = 2000

/** Source text and cursor, independent of the app receiving the translated text. */
internal data class TranslationDraft(val text: String = "", val cursor: Int = text.length) {
    fun moveTo(offset: Int): TranslationDraft {
        var position = offset.coerceIn(0, text.length)
        if (position in 1 until text.length && Character.isLowSurrogate(text[position]) &&
            Character.isHighSurrogate(text[position - 1])) position--
        return copy(cursor = position)
    }

    fun moveByCodePoint(direction: Int): TranslationDraft {
        if (direction == -1 && cursor > 0 || direction == 1 && cursor < text.length)
            return moveTo(text.offsetByCodePoints(cursor, direction))
        return this
    }

    fun insert(value: String): TranslationDraft {
        if (text.length + value.length > TRANSLATION_DRAFT_LIMIT) return this
        return TranslationDraft(text.substring(0, cursor) + value + text.substring(cursor), cursor + value.length)
    }

    fun deleteBackward(): TranslationDraft {
        if (cursor == 0) return this
        val start = text.offsetByCodePoints(cursor, -1)
        return TranslationDraft(text.removeRange(start, cursor), start)
    }
}

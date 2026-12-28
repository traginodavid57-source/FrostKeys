// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.translation

internal const val TRANSLATION_DRAFT_LIMIT = 2000

/** Source text and selection, independent of the app receiving the translated text. */
internal data class TranslationDraft(
    val text: String = "",
    val cursor: Int = text.length,
    val selectionStart: Int = cursor,
) {
    private val start get() = minOf(cursor, selectionStart)
    private val end get() = maxOf(cursor, selectionStart)

    private fun safePosition(offset: Int): Int {
        var position = offset.coerceIn(0, text.length)
        if (position in 1 until text.length && Character.isLowSurrogate(text[position]) &&
            Character.isHighSurrogate(text[position - 1])) position--
        return position
    }

    fun select(anchor: Int, offset: Int): TranslationDraft =
        copy(cursor = safePosition(offset), selectionStart = safePosition(anchor))

    fun moveTo(offset: Int): TranslationDraft = select(offset, offset)

    fun moveByCodePoint(direction: Int): TranslationDraft {
        if (start != end) return moveTo(if (direction < 0) start else end)
        if (direction == -1 && cursor > 0 || direction == 1 && cursor < text.length)
            return moveTo(text.offsetByCodePoints(cursor, direction))
        return this
    }

    private fun lineStart(position: Int) = text.lastIndexOf('\n', position - 1) + 1
    private fun lineEnd(position: Int) = text.indexOf('\n', position).let { if (it < 0) text.length else it }

    fun moveLineEdge(toEnd: Boolean) = moveTo(if (toEnd) lineEnd(cursor) else lineStart(cursor))

    fun moveLine(direction: Int): TranslationDraft {
        val column = cursor - lineStart(cursor)
        val nextStart = if (direction < 0) {
            val currentStart = lineStart(cursor)
            if (currentStart == 0) return moveTo(0)
            lineStart(currentStart - 1)
        } else {
            val currentEnd = lineEnd(cursor)
            if (currentEnd == text.length) return moveTo(text.length)
            currentEnd + 1
        }
        return moveTo((nextStart + column).coerceAtMost(lineEnd(nextStart)))
    }

    fun insert(value: String): TranslationDraft {
        if (text.length - (end - start) + value.length > TRANSLATION_DRAFT_LIMIT) return this
        return TranslationDraft(text.replaceRange(start, end, value), start + value.length)
    }

    fun deleteBackward(): TranslationDraft {
        if (start != end) return insert("")
        if (cursor == 0) return this
        val previous = text.offsetByCodePoints(cursor, -1)
        return TranslationDraft(text.removeRange(previous, cursor), previous)
    }
}

/** A confirmation must not finalize a stale translation while the latest draft is still pending. */
internal fun canFinishTranslation(draftText: String, rendered: String, publishedDraftText: String?): Boolean =
    publishedDraftText == draftText || (draftText.isBlank() && rendered.isEmpty())

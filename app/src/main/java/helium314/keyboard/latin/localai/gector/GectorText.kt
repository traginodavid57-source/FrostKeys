// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.localai.gector

import java.text.Normalizer
import java.util.Locale

/** WordPiece input and local, offset-based edits; unaffected text stays byte-for-byte unchanged. */
internal object GectorText {
    private val wordPattern = Regex("[\\p{L}\\p{M}\\p{N}_]+(?:['’][\\p{L}\\p{M}\\p{N}_]+)?|[^\\s]")
    private val piecePattern = Regex("[\\p{L}\\p{M}\\p{N}]+|[^\\s]")
    private val diaPattern = Regex("(\\d+)([^\\d])")
    data class Word(val text: String, val start: Int, val end: Int)
    data class Encoded(val ids: LongArray, val starts: IntArray, val unknown: Set<Int>)
    private data class Edit(val start: Int, val end: Int, val value: String)

    fun words(text: String, glued: Set<String> = emptySet()): List<Word> = wordPattern.findAll(text).flatMap { m ->
        val word = m.value.replace('’', '\'')
        val apostrophe = word.indexOf('\'')
        if (apostrophe > 0 && apostrophe < word.lastIndex &&
            word.substring(0, apostrophe).lowercase(Locale.ROOT) in glued &&
            word[apostrophe + 1].lowercaseChar() in "aeiouhàèéìíòóùú" &&
            !(word.first().isUpperCase() && word[apostrophe + 1].isUpperCase())) {
            sequenceOf(Word(word.substring(0, apostrophe), m.range.first, m.range.first + apostrophe + 1),
                Word(word.substring(apostrophe + 1), m.range.first + apostrophe + 1, m.range.last + 1))
        } else sequenceOf(Word(word, m.range.first, m.range.last + 1))
    }.toList()

    fun encode(words: List<Word>, vocab: Map<String, Int>, max: Int = 512): Encoded? {
        val cls = vocab["[CLS]"] ?: return null
        val sep = vocab["[SEP]"] ?: return null
        val unk = vocab["[UNK]"] ?: return null
        val ids = mutableListOf(cls.toLong())
        val starts = mutableListOf(0)
        val unknown = mutableSetOf<Int>()
        for ((i, word) in words.withIndex()) {
            starts.add(ids.size)
            val parts = piecePattern.findAll(word.text).map { it.value }.toList()
            if (parts.isEmpty()) return null
            for (part in parts) {
                val pieces = mutableListOf<Int>()
                var start = 0
                if (part.length <= 100) {
                    while (start < part.length) {
                        var end = part.length
                        var token: Int? = null
                        while (end > start) {
                            token = vocab[(if (start == 0) "" else "##") + part.substring(start, end)]
                            if (token != null) break
                            end--
                        }
                        if (token == null) break
                        pieces.add(token)
                        start = end
                    }
                }
                if (start != part.length || pieces.isEmpty()) {
                    ids.add(unk.toLong())
                    unknown.add(i + 1)
                } else ids.addAll(pieces.map { it.toLong() })
            }
            if (ids.size >= max) return null // never silently truncate a correction
        }
        ids.add(sep.toLong())
        return Encoded(ids.toLongArray(), starts.toIntArray(), unknown)
    }

    private fun base(c: Char): Char = Normalizer.normalize(c.lowercaseChar().toString(), Normalizer.Form.NFD).first()

    fun transform(word: String, tag: String, verbs: Map<String, String>): String? {
        return when {
            tag.startsWith("\$REPLACE_") -> tag.removePrefix("\$REPLACE_")
            tag == "\$DELETE" -> ""
            tag.startsWith("\$TRANSFORM_SUF_") -> {
                val pair = tag.removePrefix("\$TRANSFORM_SUF_").split('_', limit = 2)
                if (pair.size != 2 || !word.endsWith(pair[0])) null else word.dropLast(pair[0].length) + pair[1]
            }
            tag.startsWith("\$TRANSFORM_VERB_") -> verbs[word + "_" + tag.removePrefix("\$TRANSFORM_VERB_")]
            tag == "\$TRANSFORM_CASE_CAPITAL" -> word.lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) }
            tag == "\$TRANSFORM_CASE_LOWER" -> word.lowercase(Locale.ROOT)
            tag == "\$TRANSFORM_CASE_UPPER" -> word.uppercase(Locale.ROOT)
            tag.startsWith("\$TRANSFORM_DIA_") -> {
                val body = tag.removePrefix("\$TRANSFORM_DIA_")
                val items = diaPattern.findAll(body).toList()
                if (items.joinToString("") { it.value } != body) return null
                val chars = word.toCharArray()
                for (item in items) {
                    val index = item.groupValues[1].toIntOrNull()?.minus(1) ?: return null
                    val letter = item.groupValues[2].first()
                    val at = chars.indices.filter { base(chars[it]) == base(letter) }.getOrNull(index) ?: return null
                    chars[at] = if (chars[at].isUpperCase()) letter.uppercaseChar() else letter
                }
                String(chars)
            }
            tag.startsWith("\$TRANSFORM_SWAP_") -> {
                val parts = tag.removePrefix("\$TRANSFORM_SWAP_").split('_')
                if (parts.size != 3 || parts[1].isEmpty()) return null
                val count = parts[0].toIntOrNull()?.takeIf { it in 1..100 } ?: return null
                var at = -1
                repeat(count) {
                    at = word.indexOf(parts[1], at + 1, ignoreCase = true)
                    if (at < 0) return null
                }
                val new = if (word[at].isUpperCase()) parts[2].replaceFirstChar { it.titlecase(Locale.ROOT) } else parts[2]
                word.replaceRange(at, at + parts[1].length, new)
            }
            else -> null // unsupported edit tags must never become literal text
        }
    }

    private fun closing(value: String) = value.firstOrNull()?.let { it in ".,;:!?)]}%»”" } == true
    private fun isHorizontal(c: Char) = c == ' ' || c == '\t'

    /** Apply edits in decreasing original offset order, avoiding conflicting spans. */
    fun apply(text: String, words: List<Word>, tags: List<String>, verbs: Map<String, String>,
              allow: (Int, String, String) -> Boolean = { _, _, _ -> true }): String {
        if (tags.size != words.size + 1) return text
        val edits = mutableListOf<Edit>()
        for (i in tags.indices) {
            val tag = tags[i]
            val word = words.getOrNull(i - 1)
            val next = words.getOrNull(i)
            if (tag.startsWith("\$APPEND_")) {
                val added = tag.removePrefix("\$APPEND_")
                if (added.isBlank() || !allow(i, "", added)) continue
                if (word == null) {
                    val at = next?.start ?: 0
                    edits.add(Edit(at, at, added + if (next != null && !closing(added)) " " else ""))
                } else {
                    val addSpace = !closing(added) && word.text.last() !in "([{«“"
                    val after = if (next != null && next.start == word.end && !closing(next.text) && added.last().isLetterOrDigit()) " " else ""
                    edits.add(Edit(word.end, word.end, (if (addSpace) " " else "") + added + after))
                }
            } else if (word != null) {
                if (tag == "\$MERGE_SPACE" || tag == "\$MERGE_HYPHEN") {
                    if (next != null && word.text.any { it.isLetter() } && next.text.any { it.isLetter() } &&
                        next.start > word.end && text.substring(word.end, next.start).all(::isHorizontal) &&
                        allow(i, word.text, word.text + next.text)) {
                        edits.add(Edit(word.end, next.start, if (tag == "\$MERGE_HYPHEN") "-" else ""))
                    }
                    continue
                }
                val replacement = transform(word.text, tag, verbs) ?: continue
                if (replacement == word.text || !allow(i, word.text, replacement)) continue
                // Preserve emoji, numbers, and unknown punctuation by default.
                if (!word.text.any { it.isLetter() } && word.text !in listOf(",", ".", "!", "?", ";", ":")) continue
                var start = word.start
                var end = word.end
                if (replacement.isEmpty()) {
                    if (end < text.length && isHorizontal(text[end])) end++
                    else if (start > 0 && isHorizontal(text[start - 1])) start--
                }
                edits.add(Edit(start, end, replacement))
            }
        }
        var result = text
        var boundary = text.length
        for (edit in edits.sortedWith(compareByDescending<Edit> { it.start }.thenByDescending { it.end })) {
            if (edit.end > boundary) continue
            result = result.replaceRange(edit.start, edit.end, edit.value)
            boundary = edit.start
        }
        return result
    }
}

// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.translation

import kotlin.test.Test
import kotlin.test.assertEquals

class TranslationDraftTest {
    @Test fun spacesArePreservedAndCursorMoves() {
        val draft = TranslationDraft().insert("Oi").insert(" ")
        assertEquals("Oi ", draft.text)
        assertEquals(3, draft.cursor)
        assertEquals(TranslationDraft("Oi tudo", 7), draft.insert("tudo"))
        assertEquals(TranslationDraft("Oi", 2), draft.deleteBackward())
    }

    @Test fun editInMiddleOfSentence() {
        val draft = TranslationDraft("Oi como está?").moveTo(8).insert("você ")
        assertEquals("Oi como você está?", draft.text)
        assertEquals(13, draft.cursor)
        assertEquals("Oi como você está?", draft.moveByCodePoint(-1).text)
        assertEquals(12, draft.moveByCodePoint(-1).cursor)
    }

    @Test fun cursorAndBackspaceKeepSurrogatePairsIntact() {
        val draft = TranslationDraft("a😀b")
        assertEquals(1, draft.moveTo(2).cursor)
        assertEquals(1, draft.moveTo(3).moveByCodePoint(-1).cursor)
        assertEquals(TranslationDraft("ab", 1), draft.moveTo(3).deleteBackward())
        assertEquals(draft, draft.moveByCodePoint(1))
    }

    @Test fun doesNotExceedTranslationLimit() {
        val draft = TranslationDraft("a".repeat(TRANSLATION_DRAFT_LIMIT))
        assertEquals(draft, draft.moveTo(0).insert("b").moveTo(draft.cursor))
        assertEquals(TranslationDraft(), TranslationDraft().deleteBackward())
    }
}

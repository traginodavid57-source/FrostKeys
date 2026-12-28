// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.translation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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

    @Test fun selectionCanBeReplacedOrDeletedInEitherDirection() {
        val draft = TranslationDraft("olá mundo")
        assertEquals(TranslationDraft("olá David"), draft.select(4, 9).insert("David"))
        assertEquals(TranslationDraft("olá "), draft.select(9, 4).deleteBackward())
        assertEquals(TranslationDraft("olá mundo", 4), draft.select(9, 4).moveByCodePoint(-1))
        assertEquals(TranslationDraft("olá mundo", 9), draft.select(4, 9).moveByCodePoint(1))
    }

    @Test fun selectionRespectsSurrogatePairsAndLimit() {
        val draft = TranslationDraft("a😀b")
        assertEquals(TranslationDraft("ab", 1), draft.select(2, 3).deleteBackward())
        val full = TranslationDraft("a".repeat(TRANSLATION_DRAFT_LIMIT))
        assertEquals(TRANSLATION_DRAFT_LIMIT, full.select(0, 1).insert("b").text.length)
    }

    @Test fun multilineCursorDoesNotLeaveTheSource() {
        val draft = TranslationDraft("abcd\nef\nghi").moveTo(3)
        assertEquals(7, draft.moveLine(1).cursor)
        assertEquals(0, draft.moveLineEdge(false).cursor)
        assertEquals(4, draft.moveLineEdge(true).cursor)
        assertEquals(2, draft.moveTo(7).moveLine(-1).cursor)
    }

    @Test fun confirmationWaitsForTheMostRecentTranslation() {
        assertFalse(canFinishTranslation("olá mundo", "hello", "olá"))
        assertTrue(canFinishTranslation("olá mundo", "hello world", "olá mundo"))
        assertFalse(canFinishTranslation("", "hello world", "olá mundo"))
        assertTrue(canFinishTranslation("", "", null))
        assertFalse(canFinishTranslation("olá", "hello", null))
    }

    @Test fun doesNotExceedTranslationLimit() {
        val draft = TranslationDraft("a".repeat(TRANSLATION_DRAFT_LIMIT))
        assertEquals(draft, draft.moveTo(0).insert("b").moveTo(draft.cursor))
        assertEquals(TranslationDraft(), TranslationDraft().deleteBackward())
    }
}

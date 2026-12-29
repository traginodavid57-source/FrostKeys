// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.localai.gector

import org.junit.Assert.*
import org.junit.Test

class GectorTextTest {
    @Test fun wordPieceKeepsOffsetsAndUnknowns() {
        val vocabulary = mapOf("[CLS]" to 1, "[SEP]" to 2, "[UNK]" to 3, "ca" to 4, "##sa" to 5, "." to 6)
        val words = GectorText.words("casa. 😀")
        val encoded = GectorText.encode(words, vocabulary)!!
        assertArrayEquals(longArrayOf(1, 4, 5, 6, 3, 2), encoded.ids)
        assertEquals(setOf(3), encoded.unknown)
    }

    @Test fun editsPreserveSpacesAndEmoji() {
        val original = "A  casa são muito bonito. 😀"
        val tags = listOf("\$KEEP", "\$KEEP", "\$KEEP", "\$REPLACE_é", "\$KEEP", "\$TRANSFORM_SUF_o_a", "\$KEEP", "\$KEEP")
        assertEquals("A  casa é muito bonita. 😀", GectorText.apply(original, GectorText.words(original), tags, emptyMap()))
    }

    @Test fun supportedTransformations() {
        assertEquals("você", GectorText.transform("voce", "\$TRANSFORM_DIA_1ê", emptyMap()))
        assertEquals("bonita", GectorText.transform("bonito", "\$TRANSFORM_SUF_o_a", emptyMap()))
        assertEquals("é", GectorText.transform("são", "\$TRANSFORM_VERB_P3P_P3S", mapOf("são_P3P_P3S" to "é")))
        assertNull(GectorText.transform("voce", "\$UNKNOWN_TAG", emptyMap()))
    }
}

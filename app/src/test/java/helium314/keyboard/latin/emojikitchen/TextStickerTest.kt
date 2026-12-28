// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.emojikitchen

import android.graphics.Color
import android.graphics.Typeface
import org.robolectric.RuntimeEnvironment
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TextStickerTest {
    @Test fun onlyTheLastCompletePhraseIsUsed() {
        assertEquals(TextStickerPhrase("Tudo bem com vc?", "Tudo bem com vc?"),
            textStickerPhrase("Tudo bem com vc?"))
        assertEquals(TextStickerPhrase("Até logo!", "Até logo!  "),
            textStickerPhrase("Olá! Até logo!  "))
        assertEquals(TextStickerPhrase("Bom dia!", "Bom dia!"),
            textStickerPhrase("Outra linha\nBom dia!"))
        assertEquals(TextStickerPhrase("你好！", "你好！"), textStickerPhrase("你好！"))
    }

    @Test fun incompleteOrUnsafeSuffixDoesNotTrigger() {
        assertNull(textStickerPhrase("Tudo bem com vc"))
        assertNull(textStickerPhrase("Oi! novo texto"))
        assertNull(textStickerPhrase("123."))
        assertNull(textStickerPhrase("https://frostkeys.example?"))
        assertNull(textStickerPhrase("nome@example.com!"))
        assertNull(textStickerPhrase("a".repeat(TEXT_STICKER_CONTEXT_LIMIT) + "?"))
        assertNull(textStickerPhrase("a".repeat(TEXT_STICKER_MAX_LENGTH) + "!"))
        assertNull(textStickerPhrase("Oi!\n"))
    }

    @Test fun twentyDistinctStylesIncludeFourteenWithoutBackground() {
        val checksums = HashSet<Int>()
        repeat(TEXT_STICKER_STYLE_COUNT) { style ->
            val bitmap = TextStickerRenderer.render(RuntimeEnvironment.getApplication(), "Oi!", style, 256)
            try {
                assertEquals(256, bitmap.width)
                assertEquals(256, bitmap.height)
                assertEquals(0, Color.alpha(bitmap.getPixel(0, 0)))
                if (style < TEXT_STICKER_TRANSPARENT_STYLE_COUNT) {
                    // The side of the text area, inside the old badge bounds, is truly transparent.
                    assertEquals(0, Color.alpha(bitmap.getPixel(30, 128)))
                } else {
                    assertTrue(Color.alpha(bitmap.getPixel(128, 128)) > 0)
                }
                val pixels = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                assertTrue(pixels.count { Color.alpha(it) > 0 } > 200)
                checksums.add(pixels.contentHashCode())
            } finally {
                bitmap.recycle()
            }
        }
        assertEquals(14, TEXT_STICKER_TRANSPARENT_STYLE_COUNT)
        assertEquals(20, checksums.size)
    }

    @Test fun bundledFontAndMultilingualTextRender() {
        val context = RuntimeEnvironment.getApplication()
        Typeface.createFromAsset(context.assets, "text_sticker_fonts/Fredoka-Bold.ttf")
        for (phrase in listOf("Olá, coração! Tudo bem com você?", "你好！", "أهلاً وسهلاً!")) {
            val bitmap = TextStickerRenderer.render(context, phrase, 0, 256)
            try {
                val pixels = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                assertTrue(pixels.count { Color.alpha(it) > 0 } > 200)
            } finally {
                bitmap.recycle()
            }
        }
    }
}

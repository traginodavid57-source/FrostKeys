// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.emojikitchen

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class EmojiKitchenCatalogTest {
    @Test fun catalogContainsAllPairsInEitherOrder() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val emojis = EmojiKitchenHelper.getSupportedEmojis(context)
        assertEquals(619, emojis.size)
        val urls = HashSet<String>()
        for (emoji in emojis) {
            for (pair in EmojiKitchenHelper.getCombinations(context, emoji, Int.MAX_VALUE)) {
                val partner = EmojiKitchenHelper.fromCodepoint(pair.rightCodepoint)
                assertEquals(pair.url, EmojiKitchenHelper.getCombination(context, partner, emoji)?.url)
                urls.add(pair.url)
            }
        }
        assertEquals(149741, urls.size)
    }

    @Test fun lookupNormalizesVariationSelectorsAndRejectsUnknownEmoji() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("❤️", EmojiKitchenHelper.canonicalEmoji(context, "❤"))
        val pair = assertNotNull(EmojiKitchenHelper.getCombination(context, "😂", "❤️"))
        assertTrue(pair.url.startsWith("https://www.gstatic.com/android/keyboard/emojikitchen/"))
        assertEquals(pair.url, EmojiKitchenHelper.getCombination(context, "❤️", "😂")?.url)
        assertNull(EmojiKitchenHelper.getCombination(context, "not emoji", "😂"))
    }
}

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

@RunWith(RobolectricTestRunner::class)
class EmojiKitchenAutoTest {
    @Test fun onlyTheMostRecentEmojiPairIsUsed() {
        val suffix = assertNotNull(trailingEmojiSuffix("Oi 😀😂🔥"))
        assertEquals(listOf("😂", "🔥"), suffix.emojis)
        assertEquals("😂🔥", suffix.text)
        assertEquals("😀", trailingEmojiSuffix("Oi😀")?.text)
        assertNull(trailingEmojiSuffix("😀🔥 oi"))
        assertNull(trailingEmojiSuffix("😀🔥 "))
        assertNull(trailingEmojiSuffix("abc"))
    }

    @Test fun variationSelectorsAndZwjStayTogether() {
        val suffix = assertNotNull(trailingEmojiSuffix("x👩‍🔬❤️"))
        assertEquals(listOf("👩‍🔬", "❤️"), suffix.emojis)
        assertEquals("👩‍🔬❤️", suffix.text)
    }

    @Test fun packagedCatalogRetainsGzipAndLooksUpConfirmedPair() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.assets.open("emojikitchen/emojikitchen_data.pack").use {
            assertEquals(0x1f, it.read())
            assertEquals(0x8b, it.read())
        }
        assertEquals(619, EmojiKitchenHelper.getSupportedEmojis(context).size)
        val pair = assertNotNull(EmojiKitchenHelper.getCombination(context, "😀", "🔥"))
        assertEquals("https://www.gstatic.com/android/keyboard/emojikitchen/20201001/u1f600/u1f600_u1f525.png", pair.url)
    }
}

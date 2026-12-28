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

    @Test fun offlineSuggestionsKeepThreeExactDesignsAndFillTwelveSlots() {
        val suggestions = offlineEmojiSuggestions("😀", "🔥")
        assertEquals(12, suggestions.size)
        assertEquals((0 until LocalEmojiMixer.VARIANTS).map {
            LocalEmojiSuggestion("😀", "🔥", it)
        }, suggestions.take(LocalEmojiMixer.VARIANTS))
        val related = suggestions.drop(LocalEmojiMixer.VARIANTS)
        assertEquals(related.size, related.map { setOf(it.left, it.right) }.distinct().size)
        assertTrue(related.all { it.left == "😀" || it.left == "🔥" })
        assertTrue(related.any { it.left == "😀" } && related.any { it.left == "🔥" })
        assertTrue(suggestions.all {
            LocalEmojiMixer.assetName(it.left) != null && LocalEmojiMixer.assetName(it.right) != null
        })
    }

    @Test fun offlineSuggestionsWorkWithOneSupportedEmoji() {
        assertEquals(12, offlineEmojiSuggestions("🔥", "🔥").size)
        assertEquals(12, offlineEmojiSuggestions("🔥", "🧬").size)
        assertTrue(offlineEmojiSuggestions("🧬", "🧪").isEmpty())
    }

    @Test fun onlineSuggestionsStartWithExactMatchAndAlternateRelatedPairs() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val suggestions = onlineEmojiSuggestions(context, "😀", "🔥")
        assertEquals(12, suggestions.size)
        assertEquals(EmojiKitchenHelper.getCombination(context, "😀", "🔥"), suggestions.first())
        assertEquals(suggestions.size, suggestions.map { it.url }.distinct().size)
        val anchors = listOf("1f600", "1f525")
        assertTrue(suggestions.all { it.leftCodepoint in anchors })
        assertTrue(anchors.all { anchor -> suggestions.drop(1).any { it.leftCodepoint == anchor } })
        assertEquals(12, onlineEmojiSuggestions(context, "🔥", "🔥").size)
    }
}

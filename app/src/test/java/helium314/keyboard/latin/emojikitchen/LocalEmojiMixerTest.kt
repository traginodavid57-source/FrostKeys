// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.emojikitchen

import android.content.Context
import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LocalEmojiMixerTest {
    @Test fun everySupportedEmojiHasLocalArtwork() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(40, LocalEmojiMixer.emojis.distinct().size)
        for (emoji in LocalEmojiMixer.emojis) {
            val path = assertNotNull(LocalEmojiMixer.assetName(emoji))
            val bitmap = context.assets.open(path).use { BitmapFactory.decodeStream(it) }
            assertNotNull(bitmap)
            assertTrue(bitmap.width > 0 && bitmap.height > 0)
            bitmap.recycle()
        }
        assertEquals(LocalEmojiMixer.assetName("❤️"), LocalEmojiMixer.assetName("❤"))
        assertNull(LocalEmojiMixer.assetName("not an emoji"))
    }

    @Test fun allVariantsHaveStickerDimensions() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        for (variant in 0 until LocalEmojiMixer.VARIANTS) {
            val bitmap = LocalEmojiMixer.render(context, "😂", "❤️", variant)
            assertEquals(512, bitmap.width)
            assertEquals(512, bitmap.height)
            assertTrue(bitmap.hasAlpha())
            bitmap.recycle()
        }
    }
}

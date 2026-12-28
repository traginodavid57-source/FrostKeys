// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.emojikitchen

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF

/** Original sticker compositions using the bundled, Apache-licensed Noto Emoji artwork. */
internal object LocalEmojiMixer {
    const val SIZE = 512
    const val VARIANTS = 3
    private const val ASSETS = "local_emoji_mixer"
    val emojis = listOf(
        "😀", "😂", "🤣", "😍", "🥰", "😎", "😢", "😭", "😠", "😱",
        "🤔", "🙄", "😉", "😜", "🥳", "🥺", "😈", "💀", "😺", "🐱",
        "🐶", "🐻", "🦊", "🐸", "👸", "❤️", "💔", "🔥", "✨", "⭐",
        "🌈", "🌹", "🌟", "🎂", "🎁", "🎉", "🚀", "👻", "🎃", "🎈"
    )
    private fun normalized(emoji: String) = emoji.replace("\uFE0F", "").replace("\uFE0E", "")
    private val emojiCodes = emojis.associateBy { normalized(it) }

    fun supported(emoji: String): String? = emojiCodes[normalized(emoji)]

    fun assetName(emoji: String): String? = supported(emoji)?.let {
        "$ASSETS/" + normalized(it).codePoints().toArray().joinToString("_") { cp -> cp.toString(16) } + ".webp"
    }

    private fun load(context: Context, emoji: String): Bitmap {
        val path = requireNotNull(assetName(emoji))
        return context.assets.open(path).use { requireNotNull(BitmapFactory.decodeStream(it)) }
    }

    fun render(context: Context, left: String, right: String, variant: Int): Bitmap {
        require(variant in 0 until VARIANTS)
        val first = load(context, left)
        try {
            val second = load(context, right)
            try {
                val result = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(result)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                fun draw(image: Bitmap, centerX: Float, centerY: Float, size: Float, rotation: Float = 0f) {
                    val scale = size / maxOf(image.width, image.height)
                    val w = image.width * scale / 2
                    val h = image.height * scale / 2
                    canvas.save()
                    canvas.rotate(rotation, centerX, centerY)
                    canvas.drawBitmap(image, null, RectF(centerX - w, centerY - h, centerX + w, centerY + h), paint)
                    canvas.restore()
                }
                when (variant) {
                    0 -> {
                        draw(first, 256f, 266f, 405f)
                        draw(second, 94f, 100f, 146f, -21f)
                        draw(second, 417f, 107f, 146f, 21f)
                    }
                    1 -> {
                        draw(first, 177f, 210f, 310f, -14f)
                        draw(second, 335f, 317f, 310f, 14f)
                    }
                    2 -> {
                        draw(second, 244f, 240f, 386f, -7f)
                        draw(first, 366f, 365f, 221f, 14f)
                    }
                }
                return result
            } finally {
                second.recycle()
            }
        } finally {
            first.recycle()
        }
    }
}

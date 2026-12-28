// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.emojikitchen

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import kotlin.math.cos
import kotlin.math.sin

/** Original vector decorations and Android system typefaces; no network or external model. */
internal object TextStickerRenderer {
    private data class Style(val ink: Int, val accent: Int, val surface: Int, val font: String, val motif: Int)

    private fun rgb(hex: String) = Color.parseColor("#" + hex)
    private val styles = listOf(
        Style(rgb("F5E9FF"), rgb("B9A1F1"), rgb("342B51"), "sans-serif-black", 0),
        Style(rgb("132D39"), rgb("E8AD5C"), rgb("DDF8EE"), "sans-serif-condensed", 1),
        Style(rgb("472C33"), rgb("FF7C91"), rgb("FFE5D9"), "serif", 2),
        Style(rgb("FCE9BB"), rgb("55D8E1"), rgb("172C45"), "monospace", 3),
        Style(rgb("4B285A"), rgb("A867D5"), rgb("F1E6FA"), "casual", 4),
        Style(rgb("173A27"), rgb("87B75C"), rgb("E7F4C9"), "sans-serif-medium", 5),
        Style(rgb("FFF4D6"), rgb("FFB054"), rgb("863747"), "sans-serif-black", 1),
        Style(rgb("202D50"), rgb("5D8DE9"), rgb("DDE9FF"), "serif", 3),
        Style(rgb("FCF2FF"), rgb("EA87B7"), rgb("56375B"), "casual", 2),
        Style(rgb("2D3747"), rgb("3DABBF"), rgb("EEF3F6"), "monospace", 0),
        Style(rgb("F8F7F1"), rgb("A9EA9A"), rgb("234C40"), "sans-serif-condensed", 4),
        Style(rgb("4B321C"), rgb("E8953C"), rgb("FFF1C8"), "sans-serif-medium", 5)
    )

    fun render(text: String, index: Int, size: Int = 512): Bitmap {
        require(index in styles.indices && size in 128..512 && text.length <= TEXT_STICKER_MAX_LENGTH && text.isNotBlank())
        val style = styles[index]
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(size / 512f, size / 512f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val bounds = RectF(36f, 83f, 476f, 429f)

        paint.color = style.surface
        when (style.motif) {
            0 -> canvas.drawRoundRect(bounds, 63f, 63f, paint)
            1 -> {
                canvas.save()
                canvas.rotate(-4f, 256f, 256f)
                canvas.drawRoundRect(bounds, 38f, 38f, paint)
                canvas.restore()
            }
            2 -> canvas.drawRoundRect(bounds, 94f, 94f, paint)
            3 -> {
                canvas.drawRoundRect(bounds, 24f, 24f, paint)
                paint.color = style.accent
                canvas.drawRoundRect(52f, 99f, 460f, 111f, 6f, 6f, paint)
                canvas.drawRoundRect(52f, 401f, 460f, 413f, 6f, 6f, paint)
            }
            4 -> canvas.drawOval(RectF(25f, 62f, 487f, 450f), paint)
            5 -> canvas.drawRoundRect(bounds, 78f, 30f, paint)
        }

        paint.color = style.accent
        when (style.motif) {
            0 -> {
                star(canvas, paint, 85f, 86f, 37f)
                star(canvas, paint, 431f, 427f, 31f)
                star(canvas, paint, 412f, 77f, 18f)
            }
            1 -> {
                for (i in 0..4) {
                    canvas.drawRoundRect(42f + i * 28, 54f - i % 2 * 17, 54f + i * 28,
                        76f - i % 2 * 17, 5f, 5f, paint)
                    canvas.drawCircle(451f - i * 21, 450f + i % 2 * 17, 6f + i % 3, paint)
                }
            }
            2 -> {
                heart(canvas, paint, 82f, 66f, 35f)
                heart(canvas, paint, 438f, 434f, 38f)
            }
            3 -> {
                for (i in 0..2) {
                    canvas.drawCircle(78f + i * 23, 59f, 7f, paint)
                    canvas.drawCircle(434f - i * 23, 453f, 7f, paint)
                }
            }
            4 -> {
                flower(canvas, paint, 106f, 72f, 32f)
                flower(canvas, paint, 405f, 436f, 35f)
            }
            5 -> {
                for (i in 0..4) {
                    canvas.save()
                    canvas.rotate(i * 19f - 38f, 256f, 256f)
                    canvas.drawRoundRect(244f, 28f, 268f, 64f, 12f, 12f, paint)
                    canvas.drawRoundRect(244f, 448f, 268f, 484f, 12f, 12f, paint)
                    canvas.restore()
                }
            }
        }

        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = style.ink
            typeface = Typeface.create(style.font, Typeface.BOLD)
        }

        val width = if (style.motif == 4) 338 else 368
        val maxHeight = 255
        fun buildLayout(): StaticLayout = StaticLayout.Builder.obtain(text, 0, text.length, textPaint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
            .setIncludePad(false)
            .setLineSpacing(0f, 0.97f)
            .build()
        textPaint.textSize = 84f
        var layout = buildLayout()
        while (layout.height > maxHeight && textPaint.textSize > 22f) {
            textPaint.textSize -= 3f
            layout = buildLayout()
        }
        canvas.save()
        canvas.translate((512 - width) / 2f, (512 - layout.height) / 2f)
        layout.draw(canvas)
        canvas.restore()
        return bitmap
    }

    private fun star(canvas: Canvas, paint: Paint, x: Float, y: Float, radius: Float) {
        val path = Path()
        repeat(8) { i ->
            val a = Math.PI / 4 * i - Math.PI / 2
            val r = if (i % 2 == 0) radius else radius * 0.32f
            val px = x + (cos(a) * r).toFloat()
            val py = y + (sin(a) * r).toFloat()
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
        canvas.drawPath(path, paint)
    }

    private fun heart(canvas: Canvas, paint: Paint, x: Float, y: Float, r: Float) {
        val path = Path().apply {
            moveTo(x, y + r)
            cubicTo(x - 2 * r, y - r * 0.3f, x - r * 0.7f, y - 1.6f * r, x, y - r * 0.4f)
            cubicTo(x + r * 0.7f, y - 1.6f * r, x + 2 * r, y - r * 0.3f, x, y + r)
            close()
        }
        canvas.drawPath(path, paint)
    }

    private fun flower(canvas: Canvas, paint: Paint, x: Float, y: Float, r: Float) {
        repeat(6) { i ->
            val a = i * Math.PI / 3
            canvas.drawCircle(x + (cos(a) * r * 0.65).toFloat(), y + (sin(a) * r * 0.65).toFloat(), r * 0.45f, paint)
        }
        canvas.drawCircle(x, y, r * 0.3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
    }
}

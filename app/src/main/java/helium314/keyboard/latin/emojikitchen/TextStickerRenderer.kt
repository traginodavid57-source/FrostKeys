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
        // Floating lettering with genuinely transparent space around the artwork.
        Style(rgb("F69AB6"), rgb("D94B66"), Color.TRANSPARENT, "serif", 6),
        Style(rgb("A8D88B"), rgb("F6BD5A"), Color.TRANSPARENT, "sans-serif-black", 7),
        Style(rgb("F78BAE"), rgb("E73E69"), Color.TRANSPARENT, "casual", 8),
        Style(rgb("76CDE2"), rgb("FBC75E"), Color.TRANSPARENT, "sans-serif-condensed", 9),
        Style(rgb("D0A5F8"), rgb("AE78E2"), Color.TRANSPARENT, "sans-serif-black", 10),
        Style(rgb("FFBD77"), rgb("F68C4A"), Color.TRANSPARENT, "sans-serif-medium", 11),
        Style(rgb("95D7AB"), rgb("EC7098"), Color.TRANSPARENT, "serif", 12),
        Style(rgb("9FBEFB"), rgb("F5A4C6"), Color.TRANSPARENT, "monospace", 13),
        // Keep all twelve original badge styles after the new transparent designs.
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
            6 -> {
                rose(canvas, 112f, 65f, 42f, style.accent)
                rose(canvas, 402f, 426f, 42f, style.accent)
                paint.color = rgb("FFD0DE")
                star(canvas, paint, 410f, 68f, 17f)
                star(canvas, paint, 95f, 444f, 18f)
            }
            7 -> {
                flower(canvas, paint, 86f, 78f, 35f)
                paint.color = rgb("91CFAF")
                flower(canvas, paint, 156f, 56f, 24f)
                flower(canvas, paint, 356f, 452f, 23f)
                paint.color = style.accent
                flower(canvas, paint, 428f, 430f, 34f)
            }
            8 -> {
                heart(canvas, paint, 88f, 76f, 36f)
                paint.color = rgb("FFC4D9")
                heart(canvas, paint, 151f, 58f, 18f)
                heart(canvas, paint, 359f, 449f, 20f)
                paint.color = style.accent
                heart(canvas, paint, 424f, 427f, 39f)
            }
            9 -> {
                star(canvas, paint, 104f, 66f, 40f)
                star(canvas, paint, 408f, 439f, 40f)
                paint.color = rgb("8DE0F1")
                star(canvas, paint, 168f, 85f, 15f)
                star(canvas, paint, 346f, 424f, 15f)
                star(canvas, paint, 405f, 53f, 12f)
            }
            10 -> {
                butterfly(canvas, 109f, 72f, 38f, style.accent)
                butterfly(canvas, 415f, 434f, 40f, rgb("F2A4D6"))
                paint.color = style.accent
                star(canvas, paint, 186f, 63f, 15f)
                star(canvas, paint, 337f, 451f, 16f)
            }
            11 -> {
                for (i in 0..4) {
                    canvas.save()
                    canvas.rotate(i * 24f - 48f, 256f, 256f)
                    canvas.drawRoundRect(248f, 38f, 264f, 75f, 8f, 8f, paint)
                    canvas.drawRoundRect(248f, 437f, 264f, 474f, 8f, 8f, paint)
                    canvas.restore()
                }
                paint.color = rgb("FCE18A")
                star(canvas, paint, 100f, 75f, 16f)
                star(canvas, paint, 412f, 437f, 16f)
            }
            12 -> {
                rose(canvas, 96f, 63f, 36f, style.accent)
                rose(canvas, 163f, 55f, 29f, rgb("F6A9BE"))
                rose(canvas, 350f, 432f, 29f, rgb("F6A9BE"))
                rose(canvas, 414f, 423f, 36f, style.accent)
                paint.color = rgb("A4DDB6")
                star(canvas, paint, 421f, 70f, 18f)
            }
            13 -> {
                val rainbow = intArrayOf(rgb("F5A4C6"), rgb("F7C877"), rgb("ACE3B9"), rgb("91CFF0"))
                paint.style = Paint.Style.STROKE
                paint.strokeCap = Paint.Cap.ROUND
                paint.strokeWidth = 10f
                for (i in rainbow.indices) {
                    paint.color = rainbow[i]
                    val inset = i * 14f
                    canvas.drawArc(174f + inset, 26f + inset, 338f - inset, 190f - inset,
                        205f, 130f, false, paint)
                }
                paint.style = Paint.Style.FILL
                paint.color = style.accent
                star(canvas, paint, 118f, 438f, 28f)
                star(canvas, paint, 396f, 438f, 28f)
            }
        }

        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = style.ink
            typeface = Typeface.create(style.font, Typeface.BOLD)
        }

        val transparent = style.surface == Color.TRANSPARENT
        val width = if (style.motif == 4) 338 else 368
        val maxHeight = if (transparent) 246 else 255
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
        if (transparent) {
            // Small dark outline keeps colored lettering readable over both light and dark chats.
            textPaint.style = Paint.Style.STROKE
            textPaint.strokeJoin = Paint.Join.ROUND
            textPaint.strokeWidth = (textPaint.textSize * 0.065f).coerceAtLeast(2f)
            textPaint.color = rgb("303044")
            layout.draw(canvas)
            textPaint.style = Paint.Style.FILL
            textPaint.color = style.ink
        }
        layout.draw(canvas)
        canvas.restore()
        return bitmap
    }

    /** Original vector rose: curved stem, paired leaves, layered petals and curled center. */
    private fun rose(canvas: Canvas, x: Float, y: Float, r: Float, petalColor: Int) {
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(r / 40f, r / 40f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = rgb("459B70")
            style = Paint.Style.STROKE
            strokeWidth = 5f
            strokeCap = Paint.Cap.ROUND
        }
        val stem = Path().apply {
            moveTo(0f, 15f)
            cubicTo(-12f, 26f, 13f, 39f, 4f, 59f)
        }
        canvas.drawPath(stem, paint)
        paint.style = Paint.Style.FILL
        val leftLeaf = Path().apply {
            moveTo(3f, 42f)
            quadTo(-6f, 20f, -29f, 22f)
            quadTo(-21f, 43f, 3f, 42f)
            close()
        }
        val rightLeaf = Path().apply {
            moveTo(7f, 49f)
            quadTo(13f, 28f, 30f, 31f)
            quadTo(25f, 50f, 7f, 49f)
            close()
        }
        canvas.drawPath(leftLeaf, paint)
        paint.color = rgb("73BF89")
        canvas.drawPath(rightLeaf, paint)
        paint.color = petalColor
        canvas.drawOval(-38f, -23f, 10f, 21f, paint)
        canvas.drawOval(-10f, -23f, 38f, 21f, paint)
        paint.color = rgb("F6A4B8")
        canvas.drawOval(-24f, -36f, 24f, 10f, paint)
        paint.color = petalColor
        val cup = Path().apply {
            moveTo(-36f, -8f)
            cubicTo(-22f, 10f, -9f, -7f, 2f, 9f)
            cubicTo(13f, -6f, 25f, 9f, 36f, -8f)
            cubicTo(29f, 34f, -29f, 34f, -36f, -8f)
            close()
        }
        canvas.drawPath(cup, paint)
        paint.color = rgb("A83559")
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3.4f
        val spiral = Path().apply {
            moveTo(-15f, -11f)
            cubicTo(-15f, -28f, 23f, -26f, 18f, -12f)
            cubicTo(15f, -4f, -5f, -4f, -5f, -13f)
            quadTo(-4f, -19f, 7f, -15f)
        }
        canvas.drawPath(spiral, paint)
        canvas.restore()
    }

    private fun butterfly(canvas: Canvas, x: Float, y: Float, r: Float, color: Int) {
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(r / 40f, r / 40f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        for (direction in listOf(-1f, 1f)) {
            canvas.save()
            canvas.scale(direction, 1f)
            val wing = Path().apply {
                moveTo(0f, 0f)
                cubicTo(10f, -36f, 43f, -35f, 38f, -10f)
                cubicTo(35f, 1f, 20f, 4f, 7f, 4f)
                cubicTo(40f, 12f, 18f, 35f, 0f, 14f)
                close()
            }
            paint.color = color
            canvas.drawPath(wing, paint)
            paint.color = rgb("FCE0AC")
            canvas.drawCircle(21f, -15f, 6f, paint)
            canvas.drawCircle(14f, 17f, 4f, paint)
            canvas.restore()
        }
        paint.color = rgb("40394E")
        canvas.drawRoundRect(-3.5f, -20f, 3.5f, 23f, 4f, 4f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = 2.5f
        canvas.drawLine(0f, -16f, -10f, -29f, paint)
        canvas.drawLine(0f, -16f, 10f, -29f, paint)
        canvas.restore()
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

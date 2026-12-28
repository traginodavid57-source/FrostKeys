// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.emojikitchen

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.Spannable
import android.text.SpannableString
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import kotlin.math.cos
import kotlin.math.sin

/** Original expressive lettering and illustrations, generated entirely on device. */
internal object TextStickerRenderer {
    private data class Style(
        val ink: Int, val secondary: Int, val accent: Int, val surface: Int,
        val font: String, val motif: Int
    )
    private data class LetterLine(
        val fill: StaticLayout, val outline: StaticLayout?,
        val angle: Float, val offset: Float
    )

    private fun rgb(hex: String) = Color.parseColor("#" + hex)
    private fun style(ink: String, secondary: String, accent: String, surface: String?,
                      font: String, motif: Int) = Style(
        rgb(ink), rgb(secondary), rgb(accent),
        surface?.let(::rgb) ?: Color.TRANSPARENT, font, motif
    )

    private val styles = listOf(
        // Fourteen open compositions: colored typography and decorative art, without a block behind the text.
        style("FF9BB0", "F15C82", "C84B76", null, "rounded", 6),
        style("B7D77E", "66C7A5", "F9BE56", null, "rounded", 7),
        style("F797C4", "E45F83", "FF8896", null, "rounded", 8),
        style("83C8F2", "FFD378", "64C9DF", null, "rounded", 9),
        style("C8A1F6", "EA9BCF", "A47FDF", null, "rounded", 10),
        style("FFAE66", "FCD477", "F58661", null, "sans-serif-black", 11),
        style("9ED7A5", "F4A8BE", "DE6F91", null, "rounded", 12),
        style("9CBEFB", "F9A8D1", "8FE0CE", null, "rounded", 13),
        style("FFD66E", "F6A67D", "F0BC64", null, "rounded", 0),
        style("A1D7F7", "C2A8F5", "EFA5D5", null, "casual", 1),
        style("FF9E96", "F0C6B0", "F27E9D", null, "rounded", 2),
        style("86CDDA", "C5E693", "75C7D5", null, "rounded", 3),
        style("F4B2D6", "AFD2F4", "EFC576", null, "casual", 4),
        style("FFC97A", "E79B9B", "F0A765", null, "rounded", 5),
        // Six softly shaped backdrops, also with playful lettering, when more contrast is useful.
        style("F7EAFF", "C8B4F9", "EDA8C1", "3A324F", "rounded", 0),
        style("243D48", "30684E", "E69A50", "DDF7EA", "rounded", 7),
        style("74334B", "A44753", "F27791", "FFE6DB", "rounded", 6),
        style("FFEEB6", "A3E6EB", "6BD3D9", "26374F", "sans-serif-black", 9),
        style("58386A", "8A3770", "AF7DD4", "F2E5FA", "rounded", 10),
        style("FFF0CF", "FCB7C7", "FFAD73", "693A46", "rounded", 8)
    )

    @Volatile private var roundedTypeface: Typeface? = null

    private fun typeface(context: Context, name: String): Typeface {
        if (name != "rounded") return Typeface.create(name, Typeface.BOLD)
        roundedTypeface?.let { return it }
        return synchronized(this) {
            roundedTypeface ?: runCatching {
                Typeface.createFromAsset(context.assets, "text_sticker_fonts/Fredoka-Bold.ttf")
            }.getOrElse { Typeface.create("sans-serif-black", Typeface.BOLD) }.also { roundedTypeface = it }
        }
    }

    private fun layout(text: CharSequence, paint: TextPaint, width: Int): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
            .setIncludePad(true)
            .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
            .build()

    private fun lineScale(index: Int, line: Int, last: Boolean): Float = when (index % 5) {
        0 -> if (line == 0) 1.11f else 0.94f
        1 -> if (last) 1.12f else 0.94f
        2 -> if (line % 2 == 0) 1.08f else 0.86f
        3 -> if (line == 1) 1.13f else 0.95f
        else -> 1f
    }

    private fun blockHeight(lines: List<LetterLine>): Float =
        lines.sumOf { it.fill.height }.toFloat() + (lines.size - 1).coerceAtLeast(0) * 2f

    private fun buildLettering(context: Context, text: String, style: Style, index: Int): List<LetterLine> {
        val face = typeface(context, style.font)
        val scaleX = when (index % 4) {
            0 -> 1.04f
            1 -> 0.93f
            2 -> 1.1f
            else -> 1f
        }
        fun paint(size: Float) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = face
            textSize = size
            textScaleX = scaleX
            color = style.ink
        }
        val lineWidth = 416
        var baseSize = if (text.length <= 10) 124f else 103f
        while (true) {
            val wrapped = layout(text, paint(baseSize), 382)
            val lines = ArrayList<LetterLine>()
            var colorIndex = index % 2
            for (line in 0 until wrapped.lineCount) {
                val raw = text.substring(wrapped.getLineStart(line), wrapped.getLineEnd(line)).trim()
                if (raw.isEmpty()) continue
                val textPaint = paint(baseSize * lineScale(index, line, line == wrapped.lineCount - 1))
                val measured = Layout.getDesiredWidth(raw, textPaint)
                if (measured > lineWidth - 12) textPaint.textSize *= (lineWidth - 12) / measured
                // Colored words keep their original spelling, case and punctuation.
                val colored = SpannableString(raw)
                val palette = if (style.surface == Color.TRANSPARENT) {
                    intArrayOf(style.ink, style.secondary, style.accent)
                } else {
                    intArrayOf(style.ink, style.secondary)
                }
                Regex("""\S+""").findAll(raw).forEach { word ->
                    colored.setSpan(ForegroundColorSpan(palette[colorIndex++ % palette.size]),
                        word.range.first, word.range.last + 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                val fill = layout(colored, textPaint, lineWidth)
                val outline = if (style.surface == Color.TRANSPARENT) {
                    val stroke = TextPaint(textPaint).apply {
                        color = rgb("383044")
                        this.style = Paint.Style.STROKE
                        strokeJoin = Paint.Join.ROUND
                        strokeWidth = (textSize * 0.048f).coerceAtLeast(1.8f)
                    }
                    layout(raw, stroke, lineWidth)
                } else null
                val angle = when (index % 5) {
                    0 -> if (line % 2 == 0) -4f else -1f
                    1 -> if (line % 2 == 0) 2f else 4f
                    2 -> if (line % 2 == 0) -2f else 2f
                    3 -> -2f
                    else -> 0f
                }
                val offset = when (index % 4) {
                    0 -> if (line % 2 == 0) -9f else 9f
                    1 -> if (line % 2 == 0) 12f else -12f
                    else -> 0f
                }
                lines.add(LetterLine(fill, outline, angle, offset))
            }
            if (blockHeight(lines) <= 264f || baseSize <= 18f) return lines
            baseSize -= 4f
        }
    }

    fun render(context: Context, text: String, index: Int, size: Int = 512): Bitmap {
        require(index in styles.indices && size in 128..512 && text.length <= TEXT_STICKER_MAX_LENGTH && text.isNotBlank())
        val style = styles[index]
        val lines = buildLettering(context, text, style, index)
        val height = blockHeight(lines)
        val top = (512f - height) / 2f
        val bottom = top + height
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(size / 512f, size / 512f)
        if (style.surface != Color.TRANSPARENT) drawBackdrop(canvas, style, index, top, bottom)
        drawDecorations(canvas, style, top, bottom)

        var y = top
        for (line in lines) {
            val x = (512f - line.fill.width) / 2f + line.offset
            canvas.save()
            canvas.translate(x, y)
            canvas.rotate(line.angle, line.fill.width / 2f, line.fill.height / 2f)
            line.outline?.draw(canvas)
            line.fill.draw(canvas)
            canvas.restore()
            y += line.fill.height + 2f
        }
        return bitmap
    }

    private fun drawBackdrop(canvas: Canvas, style: Style, index: Int, top: Float, bottom: Float) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = style.surface }
        val y1 = (top - 25f).coerceAtLeast(75f)
        val y2 = (bottom + 25f).coerceAtMost(437f)
        // Rounded, irregular outlines rather than a plain rectangle behind every phrase.
        val path = Path().apply {
            when (index % 3) {
                0 -> {
                    moveTo(46f, y1 + 45f)
                    cubicTo(20f, y1 + 6f, 87f, y1 - 14f, 143f, y1 + 2f)
                    cubicTo(237f, y1 - 10f, 344f, y1 - 13f, 415f, y1 + 5f)
                    cubicTo(489f, y1 + 3f, 489f, y2 - 39f, 456f, y2 - 34f)
                    cubicTo(443f, y2 + 10f, 369f, y2 + 16f, 314f, y2 - 1f)
                    cubicTo(222f, y2 + 17f, 87f, y2 + 12f, 54f, y2 - 14f)
                    cubicTo(18f, y2 - 27f, 18f, y1 + 65f, 46f, y1 + 45f)
                }
                1 -> {
                    // A softly scalloped cloud.
                    moveTo(57f, y1 + 30f)
                    cubicTo(28f, y1 + 4f, 97f, y1 - 22f, 151f, y1 + 3f)
                    cubicTo(195f, y1 - 22f, 264f, y1 - 18f, 295f, y1 + 2f)
                    cubicTo(358f, y1 - 19f, 469f, y1 - 14f, 465f, y1 + 38f)
                    cubicTo(495f, y2 - 55f, 468f, y2 + 4f, 402f, y2 - 3f)
                    cubicTo(348f, y2 + 24f, 289f, y2 + 9f, 256f, y2 - 5f)
                    cubicTo(187f, y2 + 20f, 102f, y2 + 10f, 68f, y2 - 10f)
                    cubicTo(17f, y2 - 13f, 19f, y1 + 47f, 57f, y1 + 30f)
                }
                else -> {
                    // A flowing label, with a curved upper and lower edge.
                    moveTo(38f, y1 + 23f)
                    quadTo(61f, y1 - 5f, 116f, y1 + 1f)
                    cubicTo(220f, y1 + 14f, 330f, y1 - 14f, 432f, y1 + 1f)
                    quadTo(485f, y1 - 2f, 472f, y1 + 43f)
                    quadTo(461f, (y1 + y2) / 2f, 478f, y2 - 23f)
                    quadTo(488f, y2 + 7f, 423f, y2 + 4f)
                    cubicTo(312f, y2 - 11f, 185f, y2 + 15f, 87f, y2 + 3f)
                    quadTo(24f, y2 + 4f, 35f, y2 - 33f)
                    quadTo(47f, (y1 + y2) / 2f, 38f, y1 + 23f)
                }
            }
            close()
        }
        canvas.save()
        canvas.rotate(if (index % 2 == 0) -3f else 3f, 256f, 256f)
        canvas.drawPath(path, paint)
        canvas.restore()
    }

    private fun drawDecorations(canvas: Canvas, style: Style, textTop: Float, textBottom: Float) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = style.accent }
        // Anchor art to the text block, so short phrases don't have large empty margins.
        val top = (textTop - 39f).coerceIn(57f, 168f)
        val bottom = (textBottom + 39f).coerceIn(344f, 455f)
        when (style.motif) {
            0, 9 -> {
                star(canvas, paint, 110f, top, 37f)
                star(canvas, paint, 402f, bottom, 35f)
                paint.color = style.secondary
                star(canvas, paint, 176f, top + 5f, 15f)
                star(canvas, paint, 335f, bottom - 4f, 18f)
            }
            1 -> {
                for (i in 0..4) {
                    canvas.drawRoundRect(76f + i * 29, top - 15f - i % 2 * 12,
                        88f + i * 29, top + 10f - i % 2 * 12, 6f, 6f, paint)
                    canvas.drawCircle(432f - i * 22, bottom + i % 2 * 10, 6f + i % 3, paint)
                }
                paint.color = style.secondary
                star(canvas, paint, 411f, top, 22f)
            }
            2, 8 -> {
                heart(canvas, paint, 109f, top, 33f)
                heart(canvas, paint, 400f, bottom, 33f)
                paint.color = style.secondary
                heart(canvas, paint, 169f, top + 8f, 17f)
                heart(canvas, paint, 339f, bottom + 8f, 18f)
            }
            3 -> {
                for (i in 0..2) {
                    canvas.drawCircle(116f + i * 24, top, 8f, paint)
                    canvas.drawCircle(396f - i * 24, bottom, 8f, paint)
                }
                smile(canvas, 402f, top, 30f, style.secondary)
            }
            4, 7 -> {
                flower(canvas, paint, 104f, top, 34f)
                paint.color = style.secondary
                flower(canvas, paint, 171f, top - 5f, 24f)
                flower(canvas, paint, 339f, bottom + 5f, 24f)
                paint.color = style.accent
                flower(canvas, paint, 410f, bottom, 34f)
            }
            5, 11 -> {
                paint.strokeCap = Paint.Cap.ROUND
                paint.strokeWidth = 10f
                for (i in 0..4) {
                    val angle = (i - 2) * Math.PI / 7
                    val x1 = 256f + (sin(angle) * 33).toFloat()
                    val x2 = 256f + (sin(angle) * 61).toFloat()
                    val y1 = (cos(angle) * 14).toFloat()
                    val y2 = (cos(angle) * 39).toFloat()
                    canvas.drawLine(x1, top + 14f - y1, x2, top + 14f - y2, paint)
                    canvas.drawLine(x1, bottom - 14f + y1, x2, bottom - 14f + y2, paint)
                }
                paint.color = style.secondary
                star(canvas, paint, 109f, top, 19f)
                star(canvas, paint, 403f, bottom, 19f)
            }
            6, 12 -> {
                rose(canvas, 112f, top - 9f, 34f, style.accent)
                rose(canvas, 398f, bottom - 15f, 34f, style.accent)
                if (style.motif == 12) {
                    rose(canvas, 179f, top - 18f, 25f, style.secondary)
                    rose(canvas, 331f, bottom - 22f, 25f, style.secondary)
                }
                paint.color = style.secondary
                star(canvas, paint, 407f, top, 19f)
                star(canvas, paint, 105f, bottom, 19f)
            }
            10 -> {
                butterfly(canvas, 111f, top, 36f, style.accent)
                butterfly(canvas, 402f, bottom, 36f, style.secondary)
                star(canvas, paint, 184f, top, 15f)
                star(canvas, paint, 329f, bottom, 15f)
            }
            13 -> {
                val rainbow = intArrayOf(rgb("F5A4C6"), rgb("F7C877"), rgb("ACE3B9"), rgb("91CFF0"))
                paint.style = Paint.Style.STROKE
                paint.strokeCap = Paint.Cap.ROUND
                paint.strokeWidth = 8f
                for (i in rainbow.indices) {
                    paint.color = rainbow[i]
                    val inset = i * 12f
                    canvas.drawArc(185f + inset, top - 27f + inset, 327f - inset, top + 115f - inset,
                        205f, 130f, false, paint)
                }
                paint.style = Paint.Style.FILL
                paint.color = style.accent
                star(canvas, paint, 119f, bottom, 28f)
                star(canvas, paint, 393f, bottom, 28f)
            }
        }
    }

    private fun smile(canvas: Canvas, x: Float, y: Float, radius: Float, color: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        canvas.drawCircle(x, y, radius, paint)
        paint.color = rgb("4B3948")
        canvas.drawCircle(x - radius * 0.3f, y - radius * 0.2f, radius * 0.11f, paint)
        canvas.drawCircle(x + radius * 0.3f, y - radius * 0.2f, radius * 0.11f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 4.5f
        paint.strokeCap = Paint.Cap.ROUND
        canvas.drawArc(RectF(x - radius * 0.45f, y - radius * 0.28f,
            x + radius * 0.45f, y + radius * 0.53f), 15f, 150f, false, paint)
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

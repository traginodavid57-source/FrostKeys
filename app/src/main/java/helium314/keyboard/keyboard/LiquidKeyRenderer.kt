// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import kotlin.math.min

/** Local lens lighting only. Window blur is owned by FrostedGlassHelper. */
internal class LiquidKeyRenderer(private val density: Float) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = (density * .75f).coerceAtLeast(1f)
    }
    private val shades = android.util.SparseArray<Shader>()
    private val edges = android.util.SparseArray<Shader>()
    private var lens: Shader? = null
    private var triedLens = false

    fun draw(canvas: Canvas, x: Int, y: Int, width: Int, height: Int, tint: Int,
             pressed: Boolean, pill: Boolean) {
        val gap = min(density * 1.25f, min(width, height) * .08f)
        val w = width - 2 * gap
        val h = height - 2 * gap
        if (w <= 0 || h <= 0) return
        val radius = min(w, h) * if (pill) .5f else .38f
        val save = canvas.save()
        canvas.translate(x + gap, y + gap)
        if (pressed) canvas.scale(.95f, .95f, w / 2, h / 2)
        paint.shader = null
        paint.color = 0x23000a20
        canvas.drawRoundRect(0f, gap * .65f, w, h + gap * .65f, radius, radius, paint)
        paint.color = tint
        canvas.drawRoundRect(0f, 0f, w, h, radius, radius, paint)
        if (Build.VERSION.SDK_INT >= 33 && canvas.isHardwareAccelerated && !triedLens) {
            triedLens = true
            lens = runCatching { Lens.create() }.getOrNull()
        }
        val effect = if (canvas.isHardwareAccelerated) lens else null
        if (Build.VERSION.SDK_INT >= 33 && effect != null) {
            Lens.configure(effect, w, h, radius, density, pressed)
            paint.color = Color.WHITE
            paint.shader = effect
            canvas.drawRoundRect(0f, 0f, w, h, radius, radius, paint)
        } else {
            paint.color = Color.WHITE
            paint.shader = shades[height] ?: LinearGradient(0f, 0f, 0f, h,
                intArrayOf(0x48ffffff, 0x06ffffff, 0x021f4972, 0x25aaeaff),
                floatArrayOf(0f, .28f, .72f, 1f), Shader.TileMode.CLAMP).also { shades.put(height, it) }
            canvas.drawRoundRect(0f, 0f, w, h, radius, radius, paint)
        }
        if (Color.alpha(tint) == 0 && !pressed) {
            canvas.restoreToCount(save)
            return
        }
        rim.shader = edges[height] ?: LinearGradient(0f, 0f, h * .28f, h,
            intArrayOf(0xaaffffff.toInt(), 0x26e4f6ff, 0x13ffffff, 0x71d5edff),
            floatArrayOf(0f, .36f, .68f, 1f), Shader.TileMode.CLAMP).also { edges.put(height, it) }
        rim.alpha = if (pressed) 255 else 190
        canvas.drawRoundRect(0f, 0f, w, h, radius, radius, rim)
        canvas.restoreToCount(save)
    }

    @RequiresApi(33)
    private object Lens {
        fun create(): Shader = RuntimeShader("""
            uniform float2 extent;
            uniform float radius;
            uniform float density;
            uniform float press;
            half4 main(float2 xy) {
                float2 p = xy - extent;
                float2 q = abs(p) - extent + radius;
                float2 corner = max(q, float2(0.0));
                float dist = max(0.0, radius - length(corner) - min(max(q.x, q.y), 0.0));
                float2 normal = sign(p) * corner / max(length(corner), 0.001);
                float edge = 1.0 - smoothstep(0.0, min(radius, 5.0*density), dist);
                float light = dot(normal, float2(-0.6, -0.8));
                float glint = pow(abs(light), 5.0) * edge;
                float2 uv = (p - normal * edge * density * 2.0) / extent;
                float band = 1.0 - smoothstep(0.0, 0.65, abs(uv.y + 0.63 + 0.21 * uv.x));
                float alpha = 0.08 * band + 0.06 * edge + 0.32 * glint + press * 0.13;
                float3 rgb = mix(float3(0.54,0.83,1.0), float3(1.0), 0.5 + light * 0.5);
                return half4(rgb * alpha, alpha);
            }
        """.trimIndent())

        fun configure(shader: Shader, w: Float, h: Float, r: Float, scale: Float, pressed: Boolean) {
            val lens = shader as RuntimeShader
            lens.setFloatUniform("extent", w / 2, h / 2)
            lens.setFloatUniform("radius", r)
            lens.setFloatUniform("density", scale)
            lens.setFloatUniform("press", if (pressed) 1f else 0f)
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import kotlin.math.min

/** One highlight layer below all keyboard children. The window supplies the actual backdrop blur. */
internal class LiquidPanelRenderer(private val density: Float) {
    private val surface = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = (density * .85f).coerceAtLeast(1f)
    }
    private val outline = android.graphics.Path()
    private var oldWidth = 0
    private var oldHeight = 0
    private var oldRadius = -1f
    private var oldFloating = false
    private var oldHardware = false

    fun draw(canvas: Canvas, width: Int, height: Int, radius: Float, floating: Boolean) {
        val hardware = canvas.isHardwareAccelerated
        if (width != oldWidth || height != oldHeight || radius != oldRadius ||
            floating != oldFloating || hardware != oldHardware) {
            oldWidth = width
            oldHeight = height
            oldRadius = radius
            oldFloating = floating
            oldHardware = hardware
            val w = width.toFloat()
            val h = height.toFloat()
            val r = min(radius, min(w, h) / 2)
            val bottom = if (floating) r else 0f
            val inset = rim.strokeWidth / 2
            outline.rewind()
            outline.addRoundRect(inset, inset, w - inset, h - inset,
                floatArrayOf(r, r, r, r, bottom, bottom, bottom, bottom), android.graphics.Path.Direction.CW)
            rim.shader = LinearGradient(0f, 0f, w * .38f, h,
                intArrayOf(0xaaffffff.toInt(), 0x35eeffff, 0x16d4eaff, 0x68e2f4ff),
                floatArrayOf(0f, .28f, .72f, 1f), Shader.TileMode.CLAMP)
            val lens = if (Build.VERSION.SDK_INT >= 33 && hardware) {
                runCatching { Lens.create(w, h, r, density, floating) }.getOrNull()
            } else null
            surface.shader = lens ?: LinearGradient(0f, 0f, w * .25f, h,
                intArrayOf(0x32ffffff, 0x0affffff, 0x03123456, 0x1bbdeaff),
                floatArrayOf(0f, .2f, .78f, 1f), Shader.TileMode.CLAMP)
        }
        canvas.drawPath(outline, surface)
        canvas.drawPath(outline, rim)
    }

    @RequiresApi(33)
    private object Lens {
        fun create(w: Float, h: Float, r: Float, scale: Float, floating: Boolean): Shader = RuntimeShader("""
            uniform float2 extent;
            uniform float2 radii;
            uniform float density;
            half4 main(float2 xy) {
                float2 p = xy - extent;
                float radius = p.y < 0.0 ? radii.x : radii.y;
                float2 q = abs(p) - extent + radius;
                float2 corner = max(q, float2(0.0));
                float dist = max(0.0, radius - length(corner) - min(max(q.x, q.y), 0.0));
                float2 side = q.x > q.y ? float2(1.0, 0.0) : float2(0.0, 1.0);
                float2 normal = sign(p) * (length(corner) > 0.001 ? normalize(corner) : side);
                float edge = 1.0 - smoothstep(0.0, 12.0 * density, dist);
                float light = dot(normal, float2(-0.6, -0.8));
                float2 uv = (p - normal * edge * density * 4.0) / extent;
                float band = 1.0 - smoothstep(0.0, 0.55, abs(uv.y + 0.83 + 0.24 * uv.x));
                float glint = pow(abs(light), 4.0) * edge;
                float a = 0.055 * band + 0.045 * edge + 0.19 * glint;
                float3 rgb = mix(float3(0.57,0.83,1.0), float3(1.0), 0.5 + light * 0.5);
                return half4(rgb * a, a);
            }
        """.trimIndent()).apply {
            setFloatUniform("extent", w / 2, h / 2)
            setFloatUniform("radii", r, if (floating) r else 0f)
            setFloatUniform("density", scale)
        }
    }
}

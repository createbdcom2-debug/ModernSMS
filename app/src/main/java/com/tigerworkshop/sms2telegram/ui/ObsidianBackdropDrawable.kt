package com.tigerworkshop.sms2telegram.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.content.Context
import android.graphics.drawable.Drawable
import android.util.DisplayMetrics
import kotlin.math.max

/**
 * Obsidian (#090b10) backdrop with radial cyan glow, 32dp horizontal scanlines
 * and centered 900dp vertical hairline framing borders.
 */
class ObsidianBackdropDrawable(context: Context) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val density = context.resources.displayMetrics.density / DisplayMetrics.DENSITY_DEFAULT

    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        if (w <= 0 || h <= 0) return
        val hairline = max(1f, density)

        paint.shader = null
        paint.color = Color.parseColor("#090B10")
        canvas.drawRect(bounds, paint)

        // Radial cyan glow: circle at 50% 20%, rgba(0,240,255,0.08) -> transparent at 60%
        val centerX = w / 2f
        val centerY = h * 0.2f
        val glowRadius = max(w, h) * 0.6f
        paint.shader = RadialGradient(
            centerX, centerY, glowRadius,
            intArrayOf(
                Color.argb(0x14, 0x00, 0xF0, 0xFF),
                Color.argb(0x00, 0x00, 0xF0, 0xFF)
            ),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(bounds, paint)
        paint.shader = null

        // Subtle horizontal scanline grid: 1px line every 32dp at 2% white
        val step = 32f * density
        paint.color = 0x05FFFFFF.toInt()
        var y = 0f
        while (y < h) {
            canvas.drawRect(0f, y, w, y + hairline, paint)
            y += step
        }

        // Centered framing vertical hairline borders (max-width: 900px / 900dp)
        val halfFrame = 450f * density
        if (w > halfFrame * 2) {
            paint.color = 0x0AFFFFFF.toInt()
            val leftLine = centerX - halfFrame
            val rightLine = centerX + halfFrame - hairline
            canvas.drawRect(leftLine, 0f, leftLine + hairline, h, paint)
            canvas.drawRect(rightLine, 0f, rightLine + hairline, h, paint)
        }
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity(): Int = android.graphics.PixelFormat.OPAQUE
}

package com.tigerworkshop.sms2telegram.ui

import android.content.Context
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Shader
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatTextView
import com.tigerworkshop.sms2telegram.R

/** Vertical-gradient text used for the dual-tone NOTEPAD wordmark. */
class GradientTextView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : AppCompatTextView(context, attrs) {
    private var topColor = Color.WHITE
    private var middleColor = Color.WHITE
    private var bottomColor = Color.WHITE
    private var glowColor: Int? = null
    private var glowRadius = 0f

    init {
        val a = context.obtainStyledAttributes(attrs, R.styleable.GradientTextView)
        try {
            topColor = a.getColor(R.styleable.GradientTextView_gradientTop, Color.WHITE)
            middleColor = a.getColor(R.styleable.GradientTextView_gradientMiddle, topColor)
            bottomColor = a.getColor(R.styleable.GradientTextView_gradientBottom, middleColor)
            if (a.hasValue(R.styleable.GradientTextView_glowColor)) {
                glowColor = a.getColor(R.styleable.GradientTextView_glowColor, Color.TRANSPARENT)
            }
            glowRadius = a.getDimension(R.styleable.GradientTextView_glowRadius, 0f)
        } finally {
            a.recycle()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        applyGradient()
    }

    private fun applyGradient() {
        if (height <= 0) return
        paint.shader = LinearGradient(
            0f, 0f, 0f, height.toFloat(),
            intArrayOf(topColor, middleColor, bottomColor),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        glowColor?.let { setShadowLayer(glowRadius, 0f, 0f, it) }
    }
}

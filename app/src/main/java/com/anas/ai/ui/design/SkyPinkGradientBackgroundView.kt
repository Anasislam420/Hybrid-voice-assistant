package com.anas.ai.ui.design

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View

/**
 * হালকা আকাশি (Sky Blue) থেকে হালকা গোলাপি (Soft Pink) গ্র্যাডিয়েন্ট ব্যাকগ্রাউন্ড (শেডার/Canvas ভিত্তিক)।
 * APK সাইজ শূন্য বৃদ্ধিতে মসৃণ অ্যাম্বিয়েন্ট গ্লো তৈরি করে।
 */
class SkyPinkGradientBackgroundView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val skyGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pinkGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var tokens: AnasColorTokens = AnasTheme.tokens

    fun applyTokens(newTokens: AnasColorTokens = AnasTheme.tokens) {
        tokens = newTokens
        rebuildShaders(width, height)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildShaders(w, h)
    }

    private fun rebuildShaders(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        basePaint.shader = LinearGradient(
            0f, 0f, w * 0.6f, h.toFloat(),
            intArrayOf(tokens.bgGradientTop, tokens.bgGradientMid, tokens.bgGradientBottom),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        skyGlowPaint.shader = RadialGradient(
            w * 0.22f, h * 0.18f, maxOf(w, h) * 0.55f,
            intArrayOf(tokens.ambientSkyGlow, 0x00000000),
            null,
            Shader.TileMode.CLAMP
        )
        pinkGlowPaint.shader = RadialGradient(
            w * 0.82f, h * 0.72f, maxOf(w, h) * 0.58f,
            intArrayOf(tokens.ambientPinkGlow, 0x00000000),
            null,
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), basePaint)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), skyGlowPaint)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), pinkGlowPaint)
    }
}

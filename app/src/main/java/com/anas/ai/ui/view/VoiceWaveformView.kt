package com.anas.ai.ui.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.sin

class VoiceWaveformView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var barCount = 12
    private var currentAudioLevel = 0f
    private var smoothedAudioLevel = 0f
    private var animPhase = 0f

    private val cyanColor = Color.parseColor("#00F2FE")
    private val purpleColor = Color.parseColor("#8B5CF6")

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val barRect = RectF()
    private val barFractions = floatArrayOf(
        0.35f, 0.55f, 0.85f, 0.65f, 0.95f, 0.75f,
        0.90f, 0.60f, 0.80f, 0.50f, 0.70f, 0.40f,
        0.60f, 0.85f, 0.45f, 0.30f
    )

    fun setBarCount(count: Int) {
        barCount = count.coerceIn(4, 24)
        invalidate()
    }

    fun setAudioLevel(level: Float) {
        currentAudioLevel = level.coerceIn(0f, 1f)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        postInvalidateOnAnimation()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            try {
                barPaint.shader = LinearGradient(
                    0f, 0f, 0f, h.toFloat(),
                    cyanColor, purpleColor,
                    Shader.TileMode.CLAMP
                )
            } catch (_: Throwable) {}
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        try {
            smoothedAudioLevel += (currentAudioLevel - smoothedAudioLevel) * 0.2f
            animPhase += 0.08f

            val totalSpacingRatio = 0.35f
            val barWidth = (w * (1f - totalSpacingRatio)) / barCount.toFloat()
            val spacing = (w * totalSpacingRatio) / (barCount + 1).toFloat()
            val centerY = h / 2f
            val minBarHeight = (h * 0.12f).coerceAtLeast(4f)
            val maxAmplitude = ((h * 0.85f) - minBarHeight).coerceAtLeast(0f)

            var currentX = spacing

            for (i in 0 until barCount) {
                val baseFraction = barFractions[i % barFractions.size]
                val waveOscillation = (sin((animPhase + i * 0.6).toDouble()).toFloat() * 0.5f + 0.5f)

                val activity = if (smoothedAudioLevel > 0.01f) {
                    (baseFraction * smoothedAudioLevel * 0.85f) + (waveOscillation * smoothedAudioLevel * 0.35f)
                } else {
                    waveOscillation * 0.20f
                }

                val barHeight = minBarHeight + (maxAmplitude * activity.coerceIn(0f, 1f))
                val halfHeight = barHeight / 2f
                val top = (centerY - halfHeight).coerceAtLeast(2f)
                val bottom = (centerY + halfHeight).coerceAtMost(h - 2f)

                if (bottom > top && barWidth > 0f) {
                    barRect.set(currentX, top, currentX + barWidth, bottom)
                    val cornerRadius = (barWidth / 2f).coerceAtLeast(1f)
                    canvas.drawRoundRect(barRect, cornerRadius, cornerRadius, barPaint)
                }

                currentX += barWidth + spacing
            }

            postInvalidateOnAnimation()
        } catch (_: Throwable) {}
    }
}

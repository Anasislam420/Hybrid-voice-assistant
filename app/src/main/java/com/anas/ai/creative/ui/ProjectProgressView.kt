package com.anas.ai.creative.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.animation.LinearInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import com.anas.ai.creative.models.GenerationState
import com.anas.ai.creative.models.StudioProgress
import com.anas.ai.ui.design.AnasTheme

/**
 * ANAS AI Creative Studio-এর লাইভ প্রগ্রেস বার ও স্টেট ইন্ডিকেটর।
 * শুধুমাত্র আসল জেনারেশন ধাপ ও ফাইলের শতাংশ দেখায় (কোনো ভুয়া কাউন্টার নয়)।
 */
class ProjectProgressView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    private val dm = resources.displayMetrics
    private fun dp(v: Int) = (v * dm.density).toInt()
    private fun dpf(v: Float) = v * dm.density

    private val stateBadge: TextView
    private val percentText: TextView
    private val detailText: TextView
    private val barView: GlowProgressBar

    init {
        orientation = VERTICAL
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xCC0D1630.toInt(), 0xCC121430.toInt())
        ).apply {
            cornerRadius = dpf(16f)
            setStroke(dp(1), 0x4400E5FF)
        }

        val topRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        stateBadge = TextView(context).apply {
            text = "IDLE"
            setTextColor(0xFF00E5FF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.MONOSPACE
            setPadding(dp(9), dp(3), dp(9), dp(3))
            background = GradientDrawable().apply {
                cornerRadius = dpf(20f)
                setColor(0x2600E5FF)
                setStroke(dp(1), 0x6600E5FF)
            }
        }
        topRow.addView(stateBadge)

        val spacer = TextView(context)
        topRow.addView(spacer, LayoutParams(0, 1, 1f))

        percentText = TextView(context).apply {
            text = "0%"
            setTextColor(0xFFE0F7FF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        topRow.addView(percentText)
        addView(topRow, LayoutParams(-1, -2))

        barView = GlowProgressBar(context)
        val barLp = LayoutParams(-1, dp(8)).apply {
            topMargin = dp(9)
            bottomMargin = dp(7)
        }
        addView(barView, barLp)

        detailText = TextView(context).apply {
            text = "একটি ওয়েবসাইট, ল্যান্ডিং পেজ বা HTML5 গেমের নির্দেশনা দিন।"
            setTextColor(0xFFA8BDD8.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        AnasTheme.applyBengaliSafeTypography(detailText, 1.15f)
        addView(detailText, LayoutParams(-1, -2))
    }

    fun render(progress: StudioProgress) {
        val tag = if (progress.isPaused) "PAUSED" else progress.state.statusTag
        stateBadge.text = tag

        val (badgeColor, strokeColor, bgColor) = when {
            progress.isPaused -> Triple(0xFFFFB74D.toInt(), 0x88FFB74D.toInt(), 0x26FFB74D)
            progress.state == GenerationState.FAILED -> Triple(0xFFFF5252.toInt(), 0x88FF5252.toInt(), 0x26FF5252)
            progress.state == GenerationState.CANCELLED -> Triple(0xFF9EADC8.toInt(), 0x669EADC8, 0x209EADC8)
            progress.state == GenerationState.COMPLETED || progress.state == GenerationState.PROJECT_READY ->
                Triple(0xFF00E676.toInt(), 0x8800E676.toInt(), 0x2200E676)
            progress.state.isActive -> Triple(0xFF00E5FF.toInt(), 0x8800E5FF.toInt(), 0x2600E5FF)
            else -> Triple(0xFF8FB8E8.toInt(), 0x558FB8E8, 0x1A8FB8E8)
        }
        stateBadge.setTextColor(badgeColor)
        stateBadge.background = GradientDrawable().apply {
            cornerRadius = dpf(20f)
            setColor(bgColor)
            setStroke(dp(1), strokeColor)
        }

        val pct = progress.progressPercent.coerceIn(0, 100)
        percentText.text = "$pct%"
        detailText.text = progress.errorMessage?.takeIf { progress.state == GenerationState.FAILED }
            ?: progress.statusDetail
        detailText.setTextColor(
            if (progress.state == GenerationState.FAILED) 0xFFFF8A80.toInt() else 0xFFB8CCE4.toInt()
        )
        barView.setProgress(pct, active = progress.state.isActive && !progress.isPaused, failed = progress.state == GenerationState.FAILED)
    }

    private class GlowProgressBar(context: Context) : android.view.View(context) {
        private var progressPct = 0f
        private var isActive = false
        private var isFailed = false
        private var shimmerOffset = 0f

        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF14213D.toInt() }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { alpha = 100 }
        private val rect = RectF()
        private val fillRect = RectF()

        private val shimmerAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1400L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                shimmerOffset = it.animatedValue as Float
                invalidate()
            }
        }

        fun setProgress(pct: Int, active: Boolean, failed: Boolean) {
            progressPct = pct.coerceIn(0, 100).toFloat()
            isActive = active
            isFailed = failed
            if (active && !shimmerAnim.isStarted) shimmerAnim.start()
            else if (!active && shimmerAnim.isStarted) shimmerAnim.cancel()
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            val r = h / 2f
            rect.set(0f, 0f, w, h)
            canvas.drawRoundRect(rect, r, r, trackPaint)

            val fillW = (w * (progressPct / 100f)).coerceAtLeast(if (isActive) h * 2f else 0f)
            if (fillW > 1f) {
                val colors = if (isFailed) {
                    intArrayOf(0xFFFF5252.toInt(), 0xFFFF8A65.toInt())
                } else {
                    intArrayOf(0xFF00E5FF.toInt(), 0xFF3B82F6.toInt(), 0xFFEC4899.toInt())
                }
                val shift = if (isActive) (shimmerOffset - 0.5f) * w * 0.6f else 0f
                fillPaint.shader = LinearGradient(
                    shift, 0f, fillW + shift, 0f, colors, null, Shader.TileMode.CLAMP
                )
                glowPaint.color = if (isFailed) 0x55FF5252 else 0x5500E5FF
                fillRect.set(0f, 0f, fillW.coerceAtMost(w), h)
                canvas.drawRoundRect(fillRect, r, r, glowPaint)
                canvas.drawRoundRect(fillRect, r, r, fillPaint)
            }
        }

        override fun onDetachedFromWindow() {
            shimmerAnim.cancel()
            super.onDetachedFromWindow()
        }
    }
}

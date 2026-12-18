package com.anas.ai.ui.view

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import com.anas.ai.core.AssistantState
import kotlin.math.PI
import kotlin.math.sin

/**
 * বিরু (Beru) মোডের সিনেমাটিক বেগুনি-ইন্ডিগো এজ গ্লো ও পালস VFX লেয়ার।
 * - স্ক্রিনের চারপাশের বর্ডারে সফট ভায়োলেট/ইন্ডিগো ভিনিয়েট গ্লো আঁকে; মাঝখানের ভিডিও পরিষ্কার রাখে।
 * - SPEAKING অবস্থায় অডিও অ্যামপ্লিটিউড অনুযায়ী মসৃণভাবে পালস করে; নীরব থাকলে হালকা শ্বাস-প্রশ্বাসের মতো গ্লো থাকে।
 */
class BeruEdgeGlowView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var currentState: AssistantState = AssistantState.OFFLINE
    private var targetLevel: Float = 0f
    private var smoothedLevel: Float = 0f
    private var breathPhase: Float = 0f
    private var pausedByLifecycle = false

    private val topPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bottomPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val leftPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rightPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var edgeWidthPx = 0f
    private var edgeHeightPx = 0f

    private val pulseAnimator = ValueAnimator.ofFloat(0f, (2.0 * PI).toFloat()).apply {
        duration = 3200L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { anim ->
            breathPhase = anim.animatedValue as Float
            val decayTarget = if (currentState == AssistantState.SPEAKING) targetLevel else 0f
            smoothedLevel = smoothedLevel * 0.78f + decayTarget * 0.22f
            invalidate()
        }
    }

    var state: AssistantState
        get() = currentState
        set(value) {
            if (currentState != value) {
                currentState = value
                invalidate()
            }
        }

    var audioLevel: Float
        get() = targetLevel
        set(value) {
            targetLevel = value.coerceIn(0f, 1f)
        }

    fun pauseAnimation() {
        pausedByLifecycle = true
        if (pulseAnimator.isStarted) {
            pulseAnimator.pause()
        }
    }

    fun resumeAnimation() {
        pausedByLifecycle = false
        if (visibility == VISIBLE && isAttachedToWindow) {
            startAnimatorIfNeeded()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!pausedByLifecycle && visibility == VISIBLE) {
            startAnimatorIfNeeded()
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        pulseAnimator.cancel()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && !pausedByLifecycle && isAttachedToWindow) {
            startAnimatorIfNeeded()
        } else {
            if (pulseAnimator.isRunning) pulseAnimator.pause()
        }
    }

    private fun startAnimatorIfNeeded() {
        if (!pulseAnimator.isStarted) {
            pulseAnimator.start()
        } else if (pulseAnimator.isPaused) {
            pulseAnimator.resume()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return

        edgeHeightPx = (h * 0.22f).coerceAtLeast(120f)
        edgeWidthPx = (w * 0.18f).coerceAtLeast(90f)

        val colors = intArrayOf(
            Color.argb(215, 49, 46, 129),   // Deep Indigo (#312E81)
            Color.argb(135, 124, 58, 237),  // Shadow Violet (#7C3AED)
            Color.argb(40, 147, 51, 234),   // Soft Aura (#9333EA)
            Color.TRANSPARENT
        )
        val stops = floatArrayOf(0f, 0.34f, 0.68f, 1f)

        topPaint.shader = LinearGradient(0f, 0f, 0f, edgeHeightPx, colors, stops, Shader.TileMode.CLAMP)
        bottomPaint.shader = LinearGradient(0f, h.toFloat(), 0f, h - edgeHeightPx, colors, stops, Shader.TileMode.CLAMP)
        leftPaint.shader = LinearGradient(0f, 0f, edgeWidthPx, 0f, colors, stops, Shader.TileMode.CLAMP)
        rightPaint.shader = LinearGradient(w.toFloat(), 0f, w - edgeWidthPx, 0f, colors, stops, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val breath = (0.5f + 0.5f * sin(breathPhase))
        val targetAlpha = when (currentState) {
            AssistantState.OFFLINE -> 0.18f + breath * 0.08f
            AssistantState.CONNECTING -> 0.26f + breath * 0.14f
            AssistantState.LISTENING -> 0.24f + breath * 0.12f
            AssistantState.THINKING -> 0.34f + breath * 0.18f
            AssistantState.SPEAKING -> (0.36f + smoothedLevel * 0.48f + breath * 0.08f).coerceIn(0.32f, 0.90f)
        }

        val alphaInt = (targetAlpha * 255f).toInt().coerceIn(20, 230)
        val sideAlphaInt = (alphaInt * 0.85f).toInt().coerceIn(16, 210)

        topPaint.alpha = alphaInt
        bottomPaint.alpha = alphaInt
        leftPaint.alpha = sideAlphaInt
        rightPaint.alpha = sideAlphaInt

        canvas.drawRect(0f, 0f, w, edgeHeightPx, topPaint)
        canvas.drawRect(0f, h - edgeHeightPx, w, h, bottomPaint)
        canvas.drawRect(0f, 0f, edgeWidthPx, h, leftPaint)
        canvas.drawRect(w - edgeWidthPx, 0f, w, h, rightPaint)
    }
}

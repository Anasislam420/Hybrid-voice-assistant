package com.anas.ai.gaming.ludo

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.OvershootInterpolator
import kotlin.math.min

/**
 * উজ্জ্বল সাদা, সম্পূর্ণ অস্বচ্ছ 3D লুডো ছক্কা ভিউ।
 *
 * - ২–৬ এর ফোঁটা: গাঢ় কালো (`#111111`)।
 * - ১ (পুট): মাঝের বড় ফোঁটা লাল (`#D81E1E`)।
 * - ঘোরার সময়, থামার পর, disabled অবস্থা ও AI-এর দানেও সবসময় একই উজ্জ্বল সাদা রং (কোনো ধূসর overlay/tint/কম alpha নেই)।
 */
class LudoDiceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var diceValue: Int = 6
        set(value) {
            field = value.coerceIn(1, 6)
            invalidate()
        }

    var accentColor: Int = 0xFF111111.toInt()

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var spinAngle = 0f
    private var animScale = 1f
    private var animator: ValueAnimator? = null

    init {
        alpha = 1f
    }

    override fun setAlpha(alpha: Float) {
        // ছক্কা কখনো আবছা বা কালচে হবে না
        super.setAlpha(1f)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val wMode = MeasureSpec.getMode(widthMeasureSpec)
        val hMode = MeasureSpec.getMode(heightMeasureSpec)
        val fallback = (44f * resources.displayMetrics.density).toInt()
        val resolvedW = if (wMode == MeasureSpec.UNSPECIFIED) fallback else w
        val resolvedH = if (hMode == MeasureSpec.UNSPECIFIED) fallback else h
        val sz = min(resolvedW, resolvedH).coerceAtLeast(1)
        setMeasuredDimension(sz, sz)
    }

    fun playRollAnimation(finalValue: Int, onDone: (() -> Unit)? = null) {
        animator?.cancel()
        var tick = 0
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ROLL_DURATION_MS
            interpolator = OvershootInterpolator(1.22f)
            addUpdateListener {
                val f = it.animatedValue as Float
                spinAngle = f * 540f
                animScale = if (f < 0.45f) 1f + f * 0.24f else 1f + (1f - f) * 0.20f
                if (f < 0.82f && tick++ % 3 == 0) {
                    diceValue = ((tick % 6) + 1)
                } else if (f >= 0.82f) {
                    diceValue = finalValue
                }
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    spinAngle = 0f
                    animScale = 1f
                    diceValue = finalValue
                    invalidate()
                    if (!cancelled) onDone?.invoke()
                }
            })
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val sz = min(width, height).toFloat() * 0.88f
        if (sz <= 4f) return
        val cx = width * 0.5f
        val cy = height * 0.5f

        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(spinAngle)
        canvas.scale(animScale, animScale)

        val half = sz * 0.5f
        val corner = sz * 0.22f

        // হালকা 3D নিচের/ডানের কিনারা
        rect.set(-half + 1f, -half + 2.5f, half + 1f, half + 2.5f)
        paint.style = Paint.Style.FILL
        paint.color = 0xFFD1D5DB.toInt()
        canvas.drawRoundRect(rect, corner, corner, paint)

        // উজ্জ্বল বিশুদ্ধ সাদা মুখ (পুরো অস্বচ্ছ)
        rect.set(-half, -half, half, half)
        paint.color = Color.WHITE
        canvas.drawRoundRect(rect, corner, corner, paint)

        // সূক্ষ্ম 3D আউটলাইন
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.0f
        paint.color = 0xFFE2E8F0.toInt()
        canvas.drawRoundRect(rect, corner, corner, paint)

        // ফোঁটা (পুট/১ = বড় লাল #D81E1E, ২–৬ = গাঢ় কালো #111111)
        paint.style = Paint.Style.FILL
        if (diceValue == 1) {
            paint.color = PUT_RED_COLOR
            canvas.drawCircle(0f, 0f, sz * 0.145f, paint)
        } else {
            paint.color = PIP_BLACK_COLOR
            val d = sz * 0.255f
            val r = sz * 0.095f
            val coords = when (diceValue) {
                2 -> listOf(-d to -d, d to d)
                3 -> listOf(-d to -d, 0f to 0f, d to d)
                4 -> listOf(-d to -d, d to -d, -d to d, d to d)
                5 -> listOf(-d to -d, d to -d, 0f to 0f, -d to d, d to d)
                else -> listOf(-d to -d, d to -d, -d to 0f, d to 0f, -d to d, d to d)
            }
            coords.forEach { (px, py) -> canvas.drawCircle(px, py, r, paint) }
        }

        canvas.restore()
    }

    companion object {
        const val ROLL_DURATION_MS = 600L
        const val PIP_BLACK_COLOR = 0xFF111111.toInt()
        const val PUT_RED_COLOR = 0xFFD81E1E.toInt()
    }
}

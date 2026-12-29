package com.anas.ai.gaming.ludo

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.OvershootInterpolator

/**
 * ক্লাসিক রিয়েলিস্টিক 3D সাদা ছক্কা ভিউ — প্রায় ০.৬ সেকেন্ড গড়িয়ে ও লাফিয়ে থামে।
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

    var accentColor: Int = 0xFF1E293B.toInt()
        set(value) {
            field = value
            invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var spinAngle = 0f
    private var animScale = 1f
    private var animator: ValueAnimator? = null

    fun playRollAnimation(finalValue: Int, onDone: (() -> Unit)? = null) {
        animator?.cancel()
        var tick = 0
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ROLL_DURATION_MS
            interpolator = OvershootInterpolator(1.25f)
            addUpdateListener {
                val f = it.animatedValue as Float
                spinAngle = f * 540f
                animScale = if (f < 0.45f) 1f + f * 0.34f else 1f + (1f - f) * 0.30f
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
        val sz = minOf(width, height).toFloat() * 0.84f
        if (sz <= 4f) return
        val cx = width * 0.5f
        val cy = height * 0.5f

        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(spinAngle)
        canvas.scale(animScale, animScale)

        // নিচের হালকা ছায়া
        rect.set(-sz * 0.5f, -sz * 0.46f + sz * 0.05f, sz * 0.5f, sz * 0.54f)
        paint.style = Paint.Style.FILL
        paint.shader = null
        paint.color = 0x44000000
        canvas.drawRoundRect(rect, sz * 0.23f, sz * 0.23f, paint)

        // গ্লসি সাদা 3D ছক্কা বডি
        rect.set(-sz * 0.5f, -sz * 0.5f, sz * 0.5f, sz * 0.5f)
        paint.shader = LinearGradient(
            -sz * 0.5f, -sz * 0.5f, sz * 0.5f, sz * 0.5f,
            intArrayOf(0xFFFFFFFF.toInt(), 0xFFF1F5F9.toInt(), 0xFFCBD5E1.toInt()),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, sz * 0.22f, sz * 0.22f, paint)
        paint.shader = null

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.4f
        paint.color = Color.WHITE
        canvas.drawRoundRect(rect, sz * 0.22f, sz * 0.22f, paint)

        // ডট (রেফারেন্সের মতো স্পষ্ট গাঢ় পিপস)
        paint.style = Paint.Style.FILL
        paint.color = 0xFF0F172A.toInt()
        val d = sz * 0.25f
        val r = sz * 0.095f
        val coords = when (diceValue) {
            1 -> listOf(0f to 0f)
            2 -> listOf(-d to -d, d to d)
            3 -> listOf(-d to -d, 0f to 0f, d to d)
            4 -> listOf(-d to -d, d to -d, -d to d, d to d)
            5 -> listOf(-d to -d, d to -d, 0f to 0f, -d to d, d to d)
            else -> listOf(-d to -d, d to -d, -d to 0f, d to 0f, -d to d, d to d)
        }
        coords.forEach { (px, py) -> canvas.drawCircle(px, py, r, paint) }

        canvas.restore()
    }

    companion object {
        const val ROLL_DURATION_MS = 600L
    }
}

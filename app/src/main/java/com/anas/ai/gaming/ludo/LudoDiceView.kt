package com.anas.ai.gaming.ludo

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
 * আকাশি-গোলাপি গ্লাস স্টাইলের অ্যানিমেটেড ছক্কা ভিউ।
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

    var accentColor: Int = 0xFF3656C9.toInt()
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
            duration = 460L
            interpolator = OvershootInterpolator(1.2f)
            addUpdateListener {
                val f = it.animatedValue as Float
                spinAngle = f * 360f
                animScale = if (f < 0.5f) 1f + f * 0.25f else 1f + (1f - f) * 0.25f
                if (f < 0.8f && tick++ % 3 == 0) {
                    diceValue = ((tick % 6) + 1)
                } else if (f >= 0.8f) {
                    diceValue = finalValue
                }
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    spinAngle = 0f
                    animScale = 1f
                    diceValue = finalValue
                    invalidate()
                    onDone?.invoke()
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
        val sz = minOf(width, height).toFloat() * 0.82f
        if (sz <= 4f) return
        val cx = width * 0.5f
        val cy = height * 0.5f

        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(spinAngle)
        canvas.scale(animScale, animScale)

        rect.set(-sz * 0.5f, -sz * 0.5f, sz * 0.5f, sz * 0.5f)
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(
            -sz * 0.5f, -sz * 0.5f, sz * 0.5f, sz * 0.5f,
            intArrayOf(0xFFFFFFFF.toInt(), 0xFFEEF5FF.toInt(), 0xFFFCE7F3.toInt()),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, sz * 0.24f, sz * 0.24f, paint)
        paint.shader = null

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        paint.color = accentColor
        canvas.drawRoundRect(rect, sz * 0.24f, sz * 0.24f, paint)

        paint.style = Paint.Style.FILL
        paint.color = if (diceValue == 6) 0xFFE11D48.toInt() else accentColor
        val d = sz * 0.24f
        val r = sz * 0.088f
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
}

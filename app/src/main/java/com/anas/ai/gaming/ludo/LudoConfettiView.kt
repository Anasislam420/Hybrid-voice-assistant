package com.anas.ai.gaming.ludo

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.sin
import kotlin.random.Random

/**
 * বিজয়ের মুহূর্তে হালকা Canvas কনফেটি অ্যানিমেশন (কোনো বাহ্যিক লাইব্রেরি নয়)।
 */
class LudoConfettiView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private data class Piece(
        var x: Float,
        var y: Float,
        val vx: Float,
        val vy: Float,
        val size: Float,
        val color: Int,
        var rot: Float,
        val rotSpeed: Float,
        val phase: Float
    )

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pieces = mutableListOf<Piece>()
    private var animator: ValueAnimator? = null
    private var progress = 0f

    fun startBurst() {
        if (width <= 0 || height <= 0) {
            post { startBurst() }
            return
        }
        animator?.cancel()
        pieces.clear()
        val colors = intArrayOf(
            0xFFFACC15.toInt(), 0xFFEF4444.toInt(), 0xFF22C55E.toInt(),
            0xFF3B82F6.toInt(), 0xFFF472B6.toInt(), 0xFFFFFFFF.toInt()
        )
        repeat(65) {
            pieces.add(
                Piece(
                    x = Random.nextFloat() * width,
                    y = -Random.nextFloat() * height * 0.45f,
                    vx = (Random.nextFloat() - 0.5f) * 140f,
                    vy = 260f + Random.nextFloat() * 340f,
                    size = 10f + Random.nextFloat() * 14f,
                    color = colors[it % colors.size],
                    rot = Random.nextFloat() * 360f,
                    rotSpeed = (Random.nextFloat() - 0.5f) * 280f,
                    phase = Random.nextFloat() * 6.28f
                )
            )
        }
        visibility = VISIBLE
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 3200L
            interpolator = LinearInterpolator()
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    pieces.clear()
                    visibility = GONE
                }
            })
            start()
        }
    }

    fun stop() {
        animator?.cancel()
        pieces.clear()
        visibility = GONE
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (pieces.isEmpty()) return
        val t = progress * 3.2f
        val alpha = ((1f - (progress - 0.72f).coerceAtLeast(0f) / 0.28f) * 255).toInt().coerceIn(0, 255)
        paint.alpha = alpha
        for (p in pieces) {
            val px = p.x + p.vx * t + sin(t * 3.5f + p.phase) * 22f
            val py = p.y + p.vy * t
            canvas.save()
            canvas.translate(px, py)
            canvas.rotate(p.rot + p.rotSpeed * t)
            paint.color = p.color
            paint.alpha = alpha
            canvas.drawRect(-p.size * 0.5f, -p.size * 0.28f, p.size * 0.5f, p.size * 0.28f, paint)
            canvas.restore()
        }
    }
}

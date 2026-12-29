package com.anas.ai.gaming.ludo

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.drawable.Drawable

/**
 * রেফারেন্স ছবির মতো রয়াল ব্লু তির্যক স্ট্রাইপ ব্যাকগ্রাউন্ড (`#103076` ও `#194193`)।
 */
class LudoRoyalBackgroundDrawable : Drawable() {

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stripePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x266FA8FF
        style = Paint.Style.FILL
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        if (w <= 0f || h <= 0f) return

        bgPaint.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(0xFF0E2D72.toInt(), 0xFF19449A.toInt(), 0xFF0D2866.toInt()),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawRect(b, bgPaint)

        // ৪৫-ডিগ্রি সূক্ষ্ম স্ট্রাইপ প্যাটার্ন
        canvas.save()
        canvas.clipRect(b)
        val stripeW = (w * 0.075f).coerceAtLeast(24f)
        val step = stripeW * 2f
        val span = w + h
        stripePaint.strokeWidth = stripeW
        var x = -h
        while (x < span) {
            canvas.drawLine(x, 0f, x + h, h, stripePaint)
            x += step
        }
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {
        bgPaint.alpha = alpha
        stripePaint.alpha = (alpha * 0.15f).toInt()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        bgPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}

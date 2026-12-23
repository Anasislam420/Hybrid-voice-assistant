package com.anas.ai.onboarding

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * ধাপ ২ (সিস্টেম স্ক্যান ও ক্যালিব্রেশন)-এর জন্য সূক্ষ্ম Cine-HUD এনার্জি রিং ও রাডার ভিজ্যুয়ালাইজার।
 * সায়ান-ভায়োলেট হেয়ারলাইন রিং, পালসিং ওয়েভ হারমোনিক্স ও রিয়েল প্রগ্রেস ইন্ডিকেটর আঁকে।
 */
class CosmicCalibrationHudView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var progress: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
        }

    var pulseIntensity: Float = 0.5f
        set(value) {
            field = value.coerceIn(0.1f, 1.5f)
        }

    var customCenterTitle: String? = null
    var customCenterTag: String? = null

    private var phase = 0f
    private var sweepDeg = 0f
    private var lastFrameMs = 0L
    private var running = false
    private var manuallyPaused = false

    private val cyan = 0xFF22D3EE.toInt()
    private val violet = 0xFF8B5CF6.toInt()
    private val emerald = 0xFF10B981.toInt()

    private val density = resources.displayMetrics.density
    private val arcRect = RectF()
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hairlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.1f * density
        color = 0x4422D3EE
    }
    private val dashRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
        color = 0x708B5CF6
        pathEffect = DashPathEffect(floatArrayOf(6f * density, 6f * density), 0f)
    }
    private val sweepPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val progressArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.6f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFE2E8F0.toInt()
        textAlign = Paint.Align.CENTER
        textSize = 22f * resources.displayMetrics.scaledDensity
        isFakeBoldText = true
    }
    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF94A3B8.toInt()
        textAlign = Paint.Align.CENTER
        textSize = 10.5f * resources.displayMetrics.scaledDensity
        letterSpacing = 0.14f
    }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            val nowMs = frameTimeNanos / 1_000_000L
            val dt = if (lastFrameMs == 0L) 0.016f else ((nowMs - lastFrameMs).coerceIn(8L, 50L)) / 1000f
            lastFrameMs = nowMs
            phase = (phase + dt * (2.6f + pulseIntensity * 1.4f)) % (2f * PI.toFloat())
            sweepDeg = (sweepDeg + dt * 68f) % 360f
            invalidate()
            if (running) Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun startHud() {
        manuallyPaused = false
        syncState()
    }

    fun pauseHud() {
        manuallyPaused = true
        syncState()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncState()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        stopLoop()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        syncState()
    }

    private fun syncState() {
        val active = !manuallyPaused && isAttachedToWindow && visibility == VISIBLE
        if (active) startLoop() else stopLoop()
    }

    private fun startLoop() {
        if (running) return
        running = true
        lastFrameMs = SystemClock.uptimeMillis()
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stopLoop() {
        if (!running) return
        running = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cx = w * 0.5f
        val cy = h * 0.5f
        val maxR = (min(w, h) * 0.46f).coerceAtLeast(16f)

        // ১. সূক্ষ্ম সায়ান-ভায়োলেট অ্যাম্বিয়েন্ট গ্লো
        val pulse = 0.5f + 0.5f * sin(phase)
        val auraAlpha = (48 + pulse * 36 * pulseIntensity).toInt().coerceIn(30, 125)
        glowPaint.shader = RadialGradient(
            cx, cy, maxR,
            intArrayOf(
                Color.argb(auraAlpha, Color.red(cyan), Color.green(cyan), Color.blue(cyan)),
                Color.argb((auraAlpha * 0.6f).toInt(), Color.red(violet), Color.green(violet), Color.blue(violet)),
                Color.TRANSPARENT
            ),
            floatArrayOf(0.18f, 0.62f, 1.0f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, maxR, glowPaint)
        glowPaint.shader = null

        // ২. কনসেন্ট্রিক হেয়ারলাইন রিং ও ড্যাশড অরবিট
        canvas.drawCircle(cx, cy, maxR * 0.94f, hairlinePaint)
        canvas.save()
        canvas.rotate(sweepDeg * 0.4f, cx, cy)
        canvas.drawCircle(cx, cy, maxR * 0.80f, dashRingPaint)
        canvas.restore()

        // ৩. অডিও-সিঙ্কড ওয়েভ হারমোনিক্স রিং (৩৬টি সূক্ষ্ম টেলিমেট্রি বার)
        val waveInnerR = maxR * 0.61f
        val barCount = 36
        for (i in 0 until barCount) {
            val angle = (i.toFloat() / barCount) * 2f * PI.toFloat()
            val amp = (0.35f + 0.65f * absWave(phase * 1.4f + i * 0.52f)) * pulseIntensity
            val barLen = (3.5f + amp * 7.5f) * density
            val x1 = cx + cos(angle) * waveInnerR
            val y1 = cy + sin(angle) * waveInnerR
            val x2 = cx + cos(angle) * (waveInnerR + barLen)
            val y2 = cy + sin(angle) * (waveInnerR + barLen)
            barPaint.color = if (progress >= 0.85f) {
                Color.argb(190, Color.red(emerald), Color.green(emerald), Color.blue(emerald))
            } else if (i % 2 == 0) {
                Color.argb(180, Color.red(cyan), Color.green(cyan), Color.blue(cyan))
            } else {
                Color.argb(160, Color.red(violet), Color.green(violet), Color.blue(violet))
            }
            canvas.drawLine(x1, y1, x2, y2, barPaint)
        }

        // ৪. ঘূর্ণায়মান রাডার সুইপ আর্ক
        val rSweep = maxR * 0.88f
        arcRect.set(cx - rSweep, cy - rSweep, cx + rSweep, cy + rSweep)
        sweepPaint.shader = SweepGradient(
            cx, cy,
            intArrayOf(Color.TRANSPARENT, 0x2222D3EE, 0xCC22D3EE.toInt(), 0xAA8B5CF6.toInt()),
            floatArrayOf(0f, 0.58f, 0.88f, 1.0f)
        )
        canvas.save()
        canvas.rotate(sweepDeg, cx, cy)
        canvas.drawArc(arcRect, 250f, 105f, false, sweepPaint)
        canvas.restore()
        sweepPaint.shader = null

        // ৫. মূল প্রগ্রেস আর্ক (0% -> 100%)
        val rProg = maxR * 0.94f
        arcRect.set(cx - rProg, cy - rProg, cx + rProg, cy + rProg)
        progressArcPaint.color = if (progress >= 0.85f) emerald else cyan
        canvas.drawArc(arcRect, -90f, 360f * progress, false, progressArcPaint)

        // ৬. কেন্দ্রে শতাংশ ও HUD লেবেল
        val pct = (progress * 100f).toInt().coerceIn(0, 100)
        val centerMain = customCenterTitle ?: "$pct%"
        canvas.drawText(centerMain, cx, cy + (4f * density), textPaint)
        val tag = customCenterTag ?: if (progress >= 0.85f) "CALIBRATED" else "SCANNING"
        canvas.drawText(tag, cx, cy + (20f * density), subTextPaint)
    }

    private fun absWave(x: Float): Float {
        val v = sin(x.toDouble()).toFloat()
        return if (v < 0f) -v else v
    }
}

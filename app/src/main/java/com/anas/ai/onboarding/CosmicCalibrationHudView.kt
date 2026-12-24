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
import android.graphics.Typeface
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * ধাপ ২–৭-এর জন্য হাই-টেক Cine-HUD এনার্জি রিং, মাল্টি-লেয়ার রাডার সুইপ ও নিউরাল কোর ভিজ্যুয়ালাইজার।
 * `hackerMode = true` হলে ৩ স্তরের বিপরীতমুখী রিং ও হালকা হেক্স টেলিমেট্রি মার্কার আঁকে।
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
    var hackerMode: Boolean = false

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
    private val innerDashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
        color = 0x6622D3EE
        pathEffect = DashPathEffect(floatArrayOf(3f * density, 5f * density), 0f)
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.0f * density
        color = 0x5522D3EE
    }
    private val sweepPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val progressArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.8f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val hexTagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x5538BDF8
        textAlign = Paint.Align.CENTER
        typeface = Typeface.MONOSPACE
        textSize = 7.5f * resources.displayMetrics.scaledDensity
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

        // ১. সূক্ষ্ম সায়ান-ভায়োলেট অ্যাম্বিয়েন্ট নিউরাল কোর গ্লো
        val pulse = 0.5f + 0.5f * sin(phase)
        val auraAlpha = (48 + pulse * 36 * pulseIntensity).toInt().coerceIn(30, 130)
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

        // ২. স্তর ১ (আউটার টিক/হেয়ারলাইন রিং - ঘড়ির কাঁটার দিকে ধীর গতিতে)
        canvas.drawCircle(cx, cy, maxR * 0.94f, hairlinePaint)
        if (hackerMode) {
            val tickCount = 48
            val tickOuter = maxR * 0.99f
            val tickInner = maxR * 0.955f
            canvas.save()
            canvas.rotate(sweepDeg * 0.2f, cx, cy)
            for (i in 0 until tickCount) {
                val a = (i.toFloat() / tickCount) * 2f * PI.toFloat()
                val major = i % 6 == 0
                val inner = if (major) maxR * 0.93f else tickInner
                tickPaint.color = if (major) 0x8838BDF8.toInt() else 0x3822D3EE
                canvas.drawLine(
                    cx + cos(a) * inner,
                    cy + sin(a) * inner,
                    cx + cos(a) * tickOuter,
                    cy + sin(a) * tickOuter,
                    tickPaint
                )
            }
            canvas.restore()

            val hexTags = arrayOf("0x7F", "SYNC", "0xA4", "CORE")
            for (k in hexTags.indices) {
                val a = ((k * 90f) + sweepDeg * 0.15f) * (PI.toFloat() / 180f)
                val tr = maxR * 0.85f
                canvas.drawText(hexTags[k], cx + cos(a) * tr, cy + sin(a) * tr + 3f * density, hexTagPaint)
            }
        }

        // ৩. স্তর ২ (মিডল ভায়োলেট ড্যাশড রিং - বিপরীতমুখী ঘূর্ণন)
        canvas.save()
        canvas.rotate(-sweepDeg * 0.55f, cx, cy)
        canvas.drawCircle(cx, cy, maxR * 0.80f, dashRingPaint)
        canvas.restore()

        // ৪. স্তর ৩ (ইনার সায়ান ড্যাশড রিং - ঘড়ির কাঁটার দিকে)
        canvas.save()
        canvas.rotate(sweepDeg * 0.95f, cx, cy)
        canvas.drawCircle(cx, cy, maxR * 0.54f, innerDashPaint)
        canvas.restore()

        // ৫. অডিও-সিঙ্কড ওয়েভ হারমোনিক্স রিং (৩৬টি সূক্ষ্ম টেলিমেট্রি বার)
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

        // ৬. ঘূর্ণায়মান রাডার সুইপ বিম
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

        // ৭. মূল প্রগ্রেস আর্ক (0% -> 100%)
        val rProg = maxR * 0.94f
        arcRect.set(cx - rProg, cy - rProg, cx + rProg, cy + rProg)
        progressArcPaint.color = if (progress >= 0.85f) emerald else cyan
        canvas.drawArc(arcRect, -90f, 360f * progress, false, progressArcPaint)

        // ৮. কেন্দ্রে শতাংশ ও HUD লেবেল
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

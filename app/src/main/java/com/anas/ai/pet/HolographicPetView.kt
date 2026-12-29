package com.anas.ai.pet

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * ANAS AI Next-Gen হোলোগ্রাফিক ৩ডি-স্টাইল এআই পেট ভিউ।
 *
 * বৈশিষ্ট্য:
 * - মুক্তা-সাদা ও নীল/সায়ান রোবোটিক ডিজাইন, গ্লসি ব্ল্যাক ডিজিটাল ডিসপ্লে, হেডফোন ও বুকে জ্বলজ্বলে "A" এমব্লেম
 * - ১০টি এক্সপ্রেসিভ অ্যানিমেশন স্টেট (Idle, Listening, Thinking, Speaking, Happy, Funny, Sad, Angry, Sleepy, Dancing)
 * - স্মুথ স্টেট ট্রানজিশন, ভয়েস লেভেল সিঙ্কড মুখ, এবং লো-পাওয়ার অ্যাডাপ্টিভ ফ্রেম লুপ
 * - লুকানো বা ডিট্যাচ হলে রেন্ডারিং সম্পূর্ণ বন্ধ থাকে (ব্যাটারি সাশ্রয়ী)
 */
class HolographicPetView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var animState: PetAnimState = PetAnimState.IDLE
        set(value) {
            if (field != value) {
                field = value
                if (isActiveForRender()) scheduleNextFrame(immediate = true)
            }
        }

    var audioLevel: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
        }

    var showParticles: Boolean = true
    var reducedMotion: Boolean = false
    var showHologramBase: Boolean = true

    /** ট্রান্সফর্ম/ড্র্যাগ লিফট ইফেক্ট (লং-প্রেস ড্র্যাগিংয়ে হালকা বড় হয়) */
    var isLifted: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (isActiveForRender()) scheduleNextFrame(immediate = true)
            }
        }

    private var paused: Boolean = false
    private var loopScheduled: Boolean = false
    private var phase: Float = 0f
    private var frameCounter: Int = 0
    private var smoothLevel: Float = 0f
    private var smoothTilt: Float = 0f
    private var smoothBobY: Float = 0f
    private var smoothScale: Float = 1f
    private var smoothGlowMix: Float = 0f

    // প্রি-অ্যালোকেটেড পেইন্ট/পাথ/রেকট (GC-ফ্রি স্মুথ রেন্ডারিং)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val rect = RectF()
    private val headRect = RectF()
    private val visorRect = RectF()
    private val bodyRect = RectF()
    private val path = Path()

    // ক্যাশড শেডারসমূহ (onSizeChanged-এ একবারই তৈরি হয়)
    private var cachedSize = 0
    private var bodyShader: LinearGradient? = null
    private var headShader: LinearGradient? = null
    private var visorShader: LinearGradient? = null
    private var ringShader: LinearGradient? = null
    private var thrusterShader: RadialGradient? = null

    private val frameRunnable = object : Runnable {
        override fun run() {
            loopScheduled = false
            if (!isActiveForRender()) return
            advanceSimulation()
            invalidate()
            scheduleNextFrame(immediate = false)
        }
    }

    fun pauseAnimation() {
        paused = true
        removeCallbacks(frameRunnable)
        loopScheduled = false
    }

    fun resumeAnimation() {
        paused = false
        if (isActiveForRender()) {
            scheduleNextFrame(immediate = true)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (isActiveForRender()) scheduleNextFrame(immediate = true)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(frameRunnable)
        loopScheduled = false
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && isActiveForRender()) {
            scheduleNextFrame(immediate = true)
        } else {
            removeCallbacks(frameRunnable)
            loopScheduled = false
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE && isActiveForRender()) {
            scheduleNextFrame(immediate = true)
        } else {
            removeCallbacks(frameRunnable)
            loopScheduled = false
        }
    }

    private fun isActiveForRender(): Boolean =
        !paused && isAttachedToWindow && visibility == VISIBLE && windowVisibility == VISIBLE

    private fun scheduleNextFrame(immediate: Boolean) {
        if (loopScheduled || !isActiveForRender()) return
        loopScheduled = true
        val delayMs = when {
            immediate -> 0L
            reducedMotion -> 75L
            animState == PetAnimState.SPEAKING || animState == PetAnimState.DANCING ||
                animState == PetAnimState.HAPPY || animState == PetAnimState.LISTENING -> 32L
            animState == PetAnimState.SLEEPY -> 64L
            else -> 44L
        }
        postDelayed(frameRunnable, delayMs)
    }

    private fun advanceSimulation() {
        val speed = when {
            reducedMotion -> 0.045f
            animState == PetAnimState.DANCING -> 0.145f
            animState == PetAnimState.HAPPY -> 0.115f
            animState == PetAnimState.SPEAKING -> 0.095f
            animState == PetAnimState.LISTENING -> 0.08f
            animState == PetAnimState.SLEEPY -> 0.042f
            else -> 0.068f
        }
        phase += speed
        if (phase > (PI * 200.0).toFloat()) phase = 0f
        frameCounter++

        smoothLevel += (audioLevel - smoothLevel) * 0.36f

        val targetTilt = when (animState) {
            PetAnimState.THINKING -> -9f + sin(phase * 0.7f) * 2.5f
            PetAnimState.LISTENING -> 4f + sin(phase * 0.9f) * 3.5f
            PetAnimState.DANCING -> sin(phase * 1.4f) * 11f
            PetAnimState.HAPPY -> sin(phase * 1.2f) * 5.5f
            PetAnimState.SAD -> -5f
            PetAnimState.ANGRY -> sin(phase * 4.5f) * 2.2f
            PetAnimState.SLEEPY -> 6f + sin(phase * 0.5f) * 2f
            else -> sin(phase * 0.55f) * 2.5f
        }
        val targetBob = when (animState) {
            PetAnimState.HAPPY -> -abs(sin(phase * 1.2f)) * 0.055f
            PetAnimState.DANCING -> -abs(sin(phase * 2.0f)) * 0.07f
            PetAnimState.SAD -> 0.045f + sin(phase * 0.6f) * 0.01f
            PetAnimState.SLEEPY -> 0.055f + sin(phase * 0.5f) * 0.012f
            PetAnimState.ANGRY -> sin(phase * 3.0f) * 0.01f
            else -> sin(phase * 0.85f) * 0.028f
        }
        val targetScale = if (isLifted) 1.07f else 1.0f
        val targetGlow = if (animState == PetAnimState.SPEAKING || animState == PetAnimState.LISTENING) 1f else 0.45f

        smoothTilt += (targetTilt - smoothTilt) * 0.2f
        smoothBobY += (targetBob - smoothBobY) * 0.2f
        smoothScale += (targetScale - smoothScale) * 0.25f
        smoothGlowMix += (targetGlow - smoothGlowMix) * 0.2f
    }

    private fun accentColor(): Int = when (animState) {
        PetAnimState.LISTENING -> 0xFF00D4FF.toInt()
        PetAnimState.THINKING -> 0xFF7C8CFF.toInt()
        PetAnimState.SPEAKING -> 0xFF22E5FF.toInt()
        PetAnimState.HAPPY -> 0xFFFF66B2.toInt()
        PetAnimState.FUNNY -> 0xFFFFC93C.toInt()
        PetAnimState.SAD -> 0xFF60A5FA.toInt()
        PetAnimState.ANGRY -> 0xFFFF5277.toInt()
        PetAnimState.SLEEPY -> 0xFF818CF8.toInt()
        PetAnimState.DANCING -> 0xFFC084FC.toInt()
        PetAnimState.IDLE -> 0xFF22D3EE.toInt()
    }

    private fun eyeColor(): Int = when (animState) {
        PetAnimState.ANGRY -> 0xFFFF6B8A.toInt()
        PetAnimState.LISTENING -> 0xFF38F2FF.toInt()
        PetAnimState.SAD -> 0xFF7CC4FF.toInt()
        PetAnimState.SLEEPY -> 0xFF7DD3FC.toInt()
        else -> 0xFF1CEEFF.toInt()
    }

    private fun ensureShaders(u: Float) {
        val sz = width * 31 + height
        if (cachedSize == sz && headShader != null) return
        cachedSize = sz

        headShader = LinearGradient(
            -u * 0.35f, -u * 0.45f, u * 0.38f, u * 0.25f,
            intArrayOf(0xFFFFFFFF.toInt(), 0xFFEEF5FF.toInt(), 0xFFCFE0FA.toInt()),
            floatArrayOf(0f, 0.58f, 1f), Shader.TileMode.CLAMP
        )
        bodyShader = LinearGradient(
            -u * 0.25f, u * 0.05f, u * 0.28f, u * 0.48f,
            intArrayOf(0xFFFFFFFF.toInt(), 0xFFE6F0FF.toInt(), 0xFFBDD4F6.toInt()),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
        visorShader = LinearGradient(
            0f, -u * 0.36f, 0f, u * 0.02f,
            intArrayOf(0xFF0A1429.toInt(), 0xFF050A16.toInt(), 0xFF0C1A33.toInt()),
            floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP
        )
        ringShader = LinearGradient(
            -u * 0.5f, 0f, u * 0.5f, 0f,
            intArrayOf(0xFF22D3EE.toInt(), 0xFF818CF8.toInt(), 0xFFF472B6.toInt()),
            floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP
        )
        thrusterShader = RadialGradient(
            0f, u * 0.46f, (u * 0.22f).coerceAtLeast(1f),
            intArrayOf(0xCC22E5FF.toInt(), 0x443B82F6, 0x0022D3EE),
            floatArrayOf(0f, 0.48f, 1f), Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val u = min(width, height).toFloat() * 0.90f
        if (u <= 4f) return
        ensureShaders(u)

        val cx = width * 0.5f
        val cy = height * 0.50f
        val accent = accentColor()
        val bobPx = smoothBobY * u
        val danceSwayX = if (animState == PetAnimState.DANCING) sin(phase * 1.4f) * u * 0.06f else 0f
        val angryShakeX = if (animState == PetAnimState.ANGRY) sin(phase * 8f) * u * 0.015f else 0f

        canvas.save()
        canvas.translate(cx, cy)

        // ১. হোলোগ্রাফিক বেস রিং ও সফট আভা
        if (showHologramBase) {
            drawHologramBase(canvas, u, accent)
        }

        // ২. চারপাশের পার্টিকেল / হার্ট / Zzz / ? / মিউজিক নোট
        if (showParticles) {
            drawStateEffectsBehind(canvas, u, accent)
        }

        // ৩. মূল রোবট চরিত্র (হোভারিং, টিল্ট ও স্কেল)
        canvas.save()
        canvas.translate(danceSwayX + angryShakeX, bobPx)
        canvas.scale(smoothScale, smoothScale)

        // নিচের থ্রাস্টার গ্লো
        paint.style = Paint.Style.FILL
        paint.shader = thrusterShader
        canvas.save()
        canvas.translate(0f, u * 0.02f)
        canvas.scale(1.1f + 0.12f * sin(phase * 2.2f), 0.55f)
        canvas.drawCircle(0f, u * 0.46f, u * 0.17f, paint)
        canvas.restore()
        paint.shader = null

        // ছোট রোবোটিক পা/বেস টিপস
        drawFloatingLegs(canvas, u, accent)

        // শরীর (Torso) + বুকের "A" এমব্লেম
        drawTorsoAndEmblem(canvas, u, accent)

        // হাত (বাম ও ডান - স্টেট অনুযায়ী নড়ে)
        drawArms(canvas, u, accent)

        // মাথা + হেডফোন + ডিজিটাল ডিসপ্লে + চোখ/মুখ
        canvas.save()
        canvas.translate(0f, -u * 0.11f)
        canvas.rotate(smoothTilt)
        drawHeadphones(canvas, u, accent)
        drawHeadAndVisor(canvas, u, accent)
        drawFaceExpression(canvas, u)
        canvas.restore()

        canvas.restore() // চরিত্র রিস্টোর

        // সামনে ভাসমান রিঅ্যাকশন আইকন (?, ♥, ZzZ, ♪, স্টার, লিসেনিং ওয়েভ)
        if (showParticles) {
            drawStateEffectsFront(canvas, u, accent)
        }

        canvas.restore()
    }

    private fun drawHologramBase(canvas: Canvas, u: Float, accent: Int) {
        // ব্যাক অরা
        paint.style = Paint.Style.FILL
        val auraAlpha = (48 + smoothGlowMix * 44).toInt().coerceIn(24, 110)
        paint.shader = RadialGradient(
            0f, -u * 0.04f, (u * 0.56f).coerceAtLeast(1f),
            intArrayOf(ColorUtils.setAlphaComponent(accent, auraAlpha), 0x00000000),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(0f, -u * 0.04f, u * 0.56f, paint)
        paint.shader = null

        // ডিস্ক শ্যাডো / বেস রিং
        val ringY = u * 0.39f
        val pulse = 1f + 0.05f * sin(phase * 1.8f)
        rect.set(-u * 0.38f * pulse, ringY - u * 0.075f, u * 0.38f * pulse, ringY + u * 0.075f)
        strokePaint.shader = ringShader
        strokePaint.strokeWidth = (u * 0.024f).coerceAtLeast(1.8f)
        strokePaint.alpha = if (animState == PetAnimState.DANCING || animState == PetAnimState.SPEAKING) 235 else 155
        canvas.drawOval(rect, strokePaint)
        strokePaint.shader = null

        // তির্যক অরবিটাল রিং
        canvas.save()
        canvas.rotate(-14f + sin(phase * 0.5f) * 3f)
        rect.set(-u * 0.44f, -u * 0.10f, u * 0.44f, u * 0.24f)
        strokePaint.color = ColorUtils.setAlphaComponent(accent, if (animState == PetAnimState.DANCING) 190 else 110)
        strokePaint.strokeWidth = (u * 0.013f).coerceAtLeast(1.2f)
        canvas.drawArc(rect, 20f, 155f, false, strokePaint)
        canvas.drawArc(rect, 215f, 105f, false, strokePaint)
        canvas.restore()
    }

    private fun drawFloatingLegs(canvas: Canvas, u: Float, accent: Int) {
        val kick = if (animState == PetAnimState.DANCING) sin(phase * 2.8f) * u * 0.03f else 0f
        for (side in intArrayOf(-1, 1)) {
            val lx = side * u * 0.085f
            val ly = u * 0.31f + (if (side < 0) kick else -kick)
            paint.style = Paint.Style.FILL
            paint.color = 0xFFDCE8FB.toInt()
            rect.set(lx - u * 0.05f, ly - u * 0.045f, lx + u * 0.05f, ly + u * 0.055f)
            canvas.drawRoundRect(rect, u * 0.04f, u * 0.04f, paint)
            paint.color = ColorUtils.setAlphaComponent(accent, 210)
            canvas.drawCircle(lx, ly + u * 0.035f, u * 0.018f, paint)
        }
    }

    private fun drawTorsoAndEmblem(canvas: Canvas, u: Float, accent: Int) {
        // শরীরের ওভাল শিল্ড শেপ
        bodyRect.set(-u * 0.19f, u * 0.05f, u * 0.19f, u * 0.32f)
        paint.style = Paint.Style.FILL
        paint.shader = bodyShader
        canvas.drawRoundRect(bodyRect, u * 0.15f, u * 0.14f, paint)
        paint.shader = null

        // সাইড রিম
        strokePaint.color = 0xFF9FC3F8.toInt()
        strokePaint.strokeWidth = (u * 0.012f).coerceAtLeast(1f)
        canvas.drawRoundRect(bodyRect, u * 0.15f, u * 0.14f, strokePaint)

        // বুকের কালো এমব্লেম কোর
        val ecY = u * 0.19f
        rect.set(-u * 0.095f, ecY - u * 0.075f, u * 0.095f, ecY + u * 0.075f)
        paint.color = 0xFF0A142B.toInt()
        canvas.drawOval(rect, paint)
        strokePaint.color = ColorUtils.setAlphaComponent(accent, 200)
        strokePaint.strokeWidth = (u * 0.012f).coerceAtLeast(1f)
        canvas.drawOval(rect, strokePaint)

        // জ্বলজ্বলে "A" (ANAS AI) এমব্লেম
        path.reset()
        val ah = u * 0.05f
        val aw = u * 0.042f
        path.moveTo(0f, ecY - ah * 0.85f)
        path.lineTo(-aw, ecY + ah * 0.72f)
        path.moveTo(0f, ecY - ah * 0.85f)
        path.lineTo(aw, ecY + ah * 0.72f)
        path.moveTo(-aw * 0.56f, ecY + ah * 0.22f)
        path.lineTo(aw * 0.56f, ecY + ah * 0.22f)
        strokePaint.color = 0xFF22F2FF.toInt()
        strokePaint.strokeWidth = (u * 0.022f).coerceAtLeast(1.6f)
        canvas.drawPath(path, strokePaint)
    }

    private fun drawArms(canvas: Canvas, u: Float, accent: Int) {
        val leftAngle: Float
        val rightAngle: Float
        when (animState) {
            PetAnimState.HAPPY -> {
                leftAngle = 24f + sin(phase * 1.4f) * 14f
                rightAngle = -132f + sin(phase * 2.8f) * 26f // হাত নাড়ানো
            }
            PetAnimState.DANCING -> {
                leftAngle = -115f + sin(phase * 2.8f) * 45f
                rightAngle = 115f + sin(phase * 2.8f) * 45f
            }
            PetAnimState.THINKING -> {
                leftAngle = 20f
                rightAngle = -68f // থুতনিতে হাত
            }
            PetAnimState.SAD, PetAnimState.SLEEPY -> {
                leftAngle = 14f
                rightAngle = -14f
            }
            PetAnimState.ANGRY -> {
                leftAngle = 42f
                rightAngle = -42f
            }
            else -> {
                val wave = if ((frameCounter % 240) in 180..220) sin(phase * 3f) * 22f else 0f
                leftAngle = 26f + sin(phase * 0.9f) * 6f
                rightAngle = -26f - sin(phase * 0.9f) * 6f - wave
            }
        }

        drawSingleArm(canvas, u, side = -1, angleDeg = leftAngle, accent = accent)
        drawSingleArm(canvas, u, side = 1, angleDeg = rightAngle, accent = accent)
    }

    private fun drawSingleArm(canvas: Canvas, u: Float, side: Int, angleDeg: Float, accent: Int) {
        canvas.save()
        canvas.translate(side * u * 0.195f, u * 0.135f)
        canvas.rotate(angleDeg)

        paint.style = Paint.Style.FILL
        paint.color = 0xFFF1F6FF.toInt()
        rect.set(-u * 0.048f, -u * 0.02f, u * 0.048f, u * 0.165f)
        canvas.drawRoundRect(rect, u * 0.048f, u * 0.048f, paint)

        strokePaint.color = 0xFF9FC3F8.toInt()
        strokePaint.strokeWidth = (u * 0.01f).coerceAtLeast(1f)
        canvas.drawRoundRect(rect, u * 0.048f, u * 0.048f, strokePaint)

        // হাতের সায়ান রিং কাফ
        paint.color = ColorUtils.setAlphaComponent(accent, 220)
        rect.set(-u * 0.052f, u * 0.095f, u * 0.052f, u * 0.125f)
        canvas.drawRoundRect(rect, u * 0.02f, u * 0.02f, paint)
        canvas.restore()
    }

    private fun drawHeadphones(canvas: Canvas, u: Float, accent: Int) {
        // মাথার ওপর হেডফোন ব্যান্ড
        rect.set(-u * 0.315f, -u * 0.35f, u * 0.315f, u * 0.08f)
        strokePaint.color = 0xFFE6F1FF.toInt()
        strokePaint.strokeWidth = (u * 0.055f).coerceAtLeast(3.5f)
        canvas.drawArc(rect, 188f, 164f, false, strokePaint)

        strokePaint.color = ColorUtils.setAlphaComponent(accent, 220)
        strokePaint.strokeWidth = (u * 0.018f).coerceAtLeast(1.5f)
        canvas.drawArc(rect, 198f, 144f, false, strokePaint)

        // দুই পাশের ইয়ারকাপ
        for (side in intArrayOf(-1, 1)) {
            val ex = side * u * 0.30f
            val ey = -u * 0.06f
            paint.style = Paint.Style.FILL
            paint.color = 0xFF0E2A5C.toInt()
            rect.set(ex - u * 0.065f, ey - u * 0.105f, ex + u * 0.065f, ey + u * 0.105f)
            canvas.drawRoundRect(rect, u * 0.055f, u * 0.055f, paint)

            // নিওন সায়ান রিং
            val ringAlpha = if (animState == PetAnimState.LISTENING || animState == PetAnimState.SPEAKING) 255 else 195
            strokePaint.color = ColorUtils.setAlphaComponent(accent, ringAlpha)
            strokePaint.strokeWidth = (u * 0.022f).coerceAtLeast(1.6f)
            rect.inset(u * 0.014f, u * 0.022f)
            canvas.drawRoundRect(rect, u * 0.04f, u * 0.04f, strokePaint)
        }
    }

    private fun drawHeadAndVisor(canvas: Canvas, u: Float, accent: Int) {
        // সাদা ৩ডি রাউন্ডেড মাথা
        headRect.set(-u * 0.285f, -u * 0.31f, u * 0.285f, u * 0.15f)
        paint.style = Paint.Style.FILL
        paint.shader = headShader
        canvas.drawRoundRect(headRect, u * 0.18f, u * 0.18f, paint)
        paint.shader = null

        strokePaint.color = 0xFF9AC0FA.toInt()
        strokePaint.strokeWidth = (u * 0.014f).coerceAtLeast(1.2f)
        canvas.drawRoundRect(headRect, u * 0.18f, u * 0.18f, strokePaint)

        // টপ স্পেকুলার হাইলাইট
        paint.color = 0xAAFFFFFF.toInt()
        rect.set(-u * 0.14f, -u * 0.285f, u * 0.12f, -u * 0.245f)
        canvas.drawOval(rect, paint)

        // গ্লসি ব্ল্যাক ডিজিটাল ডিসপ্লে (Visor)
        visorRect.set(-u * 0.225f, -u * 0.235f, u * 0.225f, u * 0.085f)
        paint.shader = visorShader
        canvas.drawRoundRect(visorRect, u * 0.125f, u * 0.125f, paint)
        paint.shader = null

        // ভিসর বেজেল রিম
        strokePaint.color = ColorUtils.setAlphaComponent(accent, (120 + smoothGlowMix * 115).toInt())
        strokePaint.strokeWidth = (u * 0.012f).coerceAtLeast(1f)
        canvas.drawRoundRect(visorRect, u * 0.125f, u * 0.125f, strokePaint)

        // ভিসরের কাঁচের গ্লস রিফ্লেকশন
        paint.color = 0x22FFFFFF
        rect.set(-u * 0.175f, -u * 0.21f, u * 0.08f, -u * 0.145f)
        canvas.drawRoundRect(rect, u * 0.04f, u * 0.04f, paint)
    }

    private fun drawFaceExpression(canvas: Canvas, u: Float) {
        val eyeGlow = eyeColor()
        val ey = -u * 0.095f
        val exOff = u * 0.105f
        val blinkPos = frameCounter % 140
        val blinking = animState != PetAnimState.SLEEPY &&
            animState != PetAnimState.HAPPY &&
            animState != PetAnimState.FUNNY &&
            blinkPos < 6
        val blinkScale = if (blinking) (abs(blinkPos - 3) / 3f).coerceIn(0.14f, 1f) else 1f

        when (animState) {
            PetAnimState.HAPPY, PetAnimState.DANCING -> {
                // বাঁকানো হাসিখুশি চোখ (∩ ∩)
                strokePaint.color = eyeGlow
                strokePaint.strokeWidth = (u * 0.036f).coerceAtLeast(2.4f)
                for (side in intArrayOf(-1, 1)) {
                    val x = side * exOff
                    rect.set(x - u * 0.056f, ey - u * 0.045f, x + u * 0.056f, ey + u * 0.055f)
                    canvas.drawArc(rect, 195f, 150f, false, strokePaint)
                }
                drawBlushCheeks(canvas, u, 0xCCFF66B2.toInt())
                // বড় হাসি মুখ
                path.reset()
                rect.set(-u * 0.052f, -u * 0.02f, u * 0.052f, u * 0.048f)
                paint.style = Paint.Style.FILL
                paint.color = eyeGlow
                canvas.drawArc(rect, 0f, 180f, true, paint)
            }
            PetAnimState.FUNNY -> {
                // রেফারেন্সের "দুষ্টু মোড": পিক্সেল সানগ্লাস!
                drawPixelSunglasses(canvas, u, ey)
                // দুষ্টু মুচকি হাসি
                strokePaint.color = eyeGlow
                strokePaint.strokeWidth = (u * 0.022f).coerceAtLeast(1.6f)
                rect.set(-u * 0.045f, -u * 0.005f, u * 0.055f, u * 0.042f)
                canvas.drawArc(rect, 20f, 125f, false, strokePaint)
            }
            PetAnimState.SLEEPY -> {
                // বন্ধ ঘুমন্ত চোখ (∪ ∪)
                strokePaint.color = eyeGlow
                strokePaint.strokeWidth = (u * 0.028f).coerceAtLeast(2f)
                for (side in intArrayOf(-1, 1)) {
                    val x = side * exOff
                    rect.set(x - u * 0.052f, ey - u * 0.02f, x + u * 0.052f, ey + u * 0.045f)
                    canvas.drawArc(rect, 18f, 144f, false, strokePaint)
                }
                drawBlushCheeks(canvas, u, 0x66FF8EC7)
                // ছোট্ট ঘুমের মুখ
                paint.style = Paint.Style.FILL
                paint.color = ColorUtils.setAlphaComponent(eyeGlow, 170)
                canvas.drawCircle(0f, u * 0.022f, u * 0.014f, paint)
            }
            PetAnimState.THINKING -> {
                // জিজ্ঞাসু চোখ (একটু উপরে তাকিয়ে)
                val gx = u * 0.016f + sin(phase * 1.1f) * u * 0.01f
                val gy = -u * 0.014f
                for (side in intArrayOf(-1, 1)) {
                    val x = side * exOff + gx
                    val rad = if (side < 0) u * 0.046f else u * 0.056f
                    strokePaint.color = eyeGlow
                    strokePaint.strokeWidth = (u * 0.024f).coerceAtLeast(1.8f)
                    canvas.drawCircle(x, ey + gy, rad * blinkScale, strokePaint)
                }
                // চিন্তার ছোট্ট মুখ
                strokePaint.color = eyeGlow
                strokePaint.strokeWidth = (u * 0.02f).coerceAtLeast(1.5f)
                canvas.drawLine(-u * 0.028f, u * 0.024f, u * 0.032f, u * 0.015f, strokePaint)
            }
            PetAnimState.SAD -> {
                // ঝুলে পড়া চোখ
                for (side in intArrayOf(-1, 1)) {
                    val x = side * exOff
                    canvas.save()
                    canvas.rotate(side * -14f, x, ey)
                    paint.style = Paint.Style.FILL
                    paint.color = eyeGlow
                    rect.set(x - u * 0.048f, ey - u * 0.034f * blinkScale, x + u * 0.048f, ey + u * 0.038f * blinkScale)
                    canvas.drawRoundRect(rect, u * 0.03f, u * 0.03f, paint)
                    canvas.restore()
                }
                // চোখের জল (ছোট)
                val tearY = ey + u * 0.05f + (phase * u * 0.012f) % (u * 0.06f)
                paint.color = 0xCC7DD3FC.toInt()
                canvas.drawCircle(-exOff, tearY, u * 0.014f, paint)
                // মন খারাপের মুখ
                strokePaint.color = eyeGlow
                strokePaint.strokeWidth = (u * 0.02f).coerceAtLeast(1.5f)
                rect.set(-u * 0.042f, u * 0.016f, u * 0.042f, u * 0.068f)
                canvas.drawArc(rect, 200f, 140f, false, strokePaint)
            }
            PetAnimState.ANGRY -> {
                // সরু রাগী চোখ
                for (side in intArrayOf(-1, 1)) {
                    val x = side * exOff
                    canvas.save()
                    canvas.rotate(side * 19f, x, ey)
                    paint.style = Paint.Style.FILL
                    paint.color = eyeGlow
                    rect.set(x - u * 0.054f, ey - u * 0.022f, x + u * 0.054f, ey + u * 0.024f)
                    canvas.drawRoundRect(rect, u * 0.02f, u * 0.02f, paint)
                    canvas.restore()
                }
                // কড়া মুখ
                strokePaint.color = eyeGlow
                strokePaint.strokeWidth = (u * 0.022f).coerceAtLeast(1.6f)
                rect.set(-u * 0.044f, u * 0.018f, u * 0.044f, u * 0.062f)
                canvas.drawArc(rect, 200f, 140f, false, strokePaint)
            }
            PetAnimState.SPEAKING -> {
                // উজ্জ্বল কথা বলার চোখ
                drawRoundedGlowEyes(canvas, u, exOff, ey, eyeGlow, blinkScale, extraGlow = 1.15f)
                drawBlushCheeks(canvas, u, 0x88FF7AC3.toInt())
                // ভয়েস লেভেল সিঙ্কড ডিজিটাল মুখ (ইকুয়ালাইজার + মাউথ ওভাল)
                val speakAmt = maxOf(smoothLevel, 0.25f + abs(sin(phase * 3.1f)) * 0.45f)
                val barCount = 5
                val totalW = u * 0.145f
                val gap = totalW / (barCount - 1)
                strokePaint.color = 0xFF3BF6FF.toInt()
                strokePaint.strokeWidth = (u * 0.018f).coerceAtLeast(1.6f)
                for (i in 0 until barCount) {
                    val bx = -totalW * 0.5f + i * gap
                    val centerWeight = 1f - abs(i - 2) * 0.24f
                    val bh = u * (0.016f + speakAmt * 0.048f * centerWeight * (0.7f + 0.3f * abs(sin(phase * 4.2f + i))))
                    canvas.drawLine(bx, u * 0.018f - bh, bx, u * 0.018f + bh, strokePaint)
                }
            }
            PetAnimState.LISTENING -> {
                // উজ্জ্বল নীল মনোযোগী চোখ
                drawRoundedGlowEyes(canvas, u, exOff, ey, eyeGlow, blinkScale, extraGlow = 1.25f)
                drawBlushCheeks(canvas, u, 0x66FF85C2)
                strokePaint.color = eyeGlow
                strokePaint.strokeWidth = (u * 0.02f).coerceAtLeast(1.5f)
                rect.set(-u * 0.045f, -u * 0.008f, u * 0.045f, u * 0.036f)
                canvas.drawArc(rect, 18f, 144f, false, strokePaint)
            }
            PetAnimState.IDLE -> {
                drawRoundedGlowEyes(canvas, u, exOff, ey, eyeGlow, blinkScale, extraGlow = 1.0f)
                drawBlushCheeks(canvas, u, 0x77FF7AC3)
                strokePaint.color = eyeGlow
                strokePaint.strokeWidth = (u * 0.022f).coerceAtLeast(1.6f)
                rect.set(-u * 0.044f, -u * 0.012f, u * 0.044f, u * 0.034f)
                canvas.drawArc(rect, 20f, 140f, false, strokePaint)
            }
        }
    }

    private fun drawRoundedGlowEyes(
        canvas: Canvas,
        u: Float,
        exOff: Float,
        ey: Float,
        color: Int,
        blinkScale: Float,
        extraGlow: Float
    ) {
        val ew = u * 0.052f * extraGlow.coerceAtMost(1.15f)
        val eh = u * 0.058f * blinkScale * extraGlow.coerceAtMost(1.15f)
        for (side in intArrayOf(-1, 1)) {
            val x = side * exOff
            paint.style = Paint.Style.FILL
            paint.color = ColorUtils.setAlphaComponent(color, 72)
            rect.set(x - ew * 1.28f, ey - eh * 1.28f, x + ew * 1.28f, ey + eh * 1.28f)
            canvas.drawRoundRect(rect, ew, ew, paint)

            paint.color = color
            rect.set(x - ew, ey - eh, x + ew, ey + eh)
            canvas.drawRoundRect(rect, ew * 0.8f, ew * 0.8f, paint)

            if (blinkScale > 0.5f) {
                paint.color = 0xEEFFFFFF.toInt()
                canvas.drawCircle(x - ew * 0.28f, ey - eh * 0.28f, u * 0.016f, paint)
            }
        }
    }

    private fun drawBlushCheeks(canvas: Canvas, u: Float, color: Int) {
        paint.style = Paint.Style.FILL
        paint.color = color
        for (side in intArrayOf(-1, 1)) {
            rect.set(side * u * 0.145f - u * 0.032f, -u * 0.03f, side * u * 0.145f + u * 0.032f, -u * 0.002f)
            canvas.drawOval(rect, paint)
        }
    }

    private fun drawPixelSunglasses(canvas: Canvas, u: Float, ey: Float) {
        val bw = u * 0.095f
        val bh = u * 0.068f
        paint.style = Paint.Style.FILL
        // ফ্রেম ব্রিজ
        paint.color = 0xFF0A0A0A.toInt()
        canvas.drawRect(-u * 0.21f, ey - u * 0.045f, u * 0.21f, ey - u * 0.015f, paint)
        for (side in intArrayOf(-1, 1)) {
            val gx = side * u * 0.105f
            paint.color = 0xFF05070E.toInt()
            canvas.drawRect(gx - bw * 0.72f, ey - bh * 0.65f, gx + bw * 0.72f, ey + bh * 0.55f, paint)
            // পিক্সেল সাইন বর্ডার
            strokePaint.color = 0xFF38BDF8.toInt()
            strokePaint.strokeWidth = (u * 0.01f).coerceAtLeast(1f)
            canvas.drawRect(gx - bw * 0.72f, ey - bh * 0.65f, gx + bw * 0.72f, ey + bh * 0.55f, strokePaint)
            // সাদা পিক্সেল গ্লিন্ট
            paint.color = Color.WHITE
            val pSz = u * 0.018f
            canvas.drawRect(gx - bw * 0.42f, ey - bh * 0.38f, gx - bw * 0.42f + pSz, ey - bh * 0.38f + pSz, paint)
            canvas.drawRect(gx - bw * 0.16f, ey - bh * 0.12f, gx - bw * 0.16f + pSz, ey - bh * 0.12f + pSz, paint)
        }
    }

    private fun drawStateEffectsBehind(canvas: Canvas, u: Float, accent: Int) {
        if (animState == PetAnimState.LISTENING) {
            // হেডফোনের পাশে লিসেনিং ওয়েভ আর্ক
            strokePaint.color = ColorUtils.setAlphaComponent(accent, (130 + 110 * abs(sin(phase * 2f))).toInt())
            strokePaint.strokeWidth = (u * 0.018f).coerceAtLeast(1.4f)
            val waveR = u * (0.40f + 0.06f * sin(phase * 2.4f))
            rect.set(-waveR, -u * 0.17f - waveR * 0.45f, waveR, -u * 0.17f + waveR * 0.45f)
            canvas.drawArc(rect, -32f, 64f, false, strokePaint)
            canvas.drawArc(rect, 148f, 64f, false, strokePaint)
        }
    }

    private fun drawStateEffectsFront(canvas: Canvas, u: Float, accent: Int) {
        textPaint.color = accent
        when (animState) {
            PetAnimState.HAPPY -> {
                drawTinyHeart(canvas, -u * 0.37f, -u * 0.25f - sin(phase * 2f) * u * 0.03f, u * 0.05f, 0xFFFF5FA2.toInt())
                drawTinyHeart(canvas, u * 0.38f, -u * 0.30f - cos(phase * 1.8f) * u * 0.035f, u * 0.058f, 0xFFFF7EC3.toInt())
                drawTinyHeart(canvas, -u * 0.40f, u * 0.04f - abs(sin(phase * 1.5f)) * u * 0.03f, u * 0.036f, 0xFFF472B6.toInt())
            }
            PetAnimState.THINKING -> {
                textPaint.textSize = u * 0.14f
                textPaint.color = 0xFF7DD3FC.toInt()
                canvas.drawText("?", u * 0.34f, -u * 0.28f + sin(phase * 1.8f) * u * 0.025f, textPaint)
                textPaint.textSize = u * 0.095f
                textPaint.color = 0xFFA78BFA.toInt()
                canvas.drawText("?", u * 0.41f, -u * 0.13f + cos(phase * 1.6f) * u * 0.02f, textPaint)
            }
            PetAnimState.SLEEPY -> {
                val lift = (phase * u * 0.022f) % (u * 0.16f)
                textPaint.color = 0xFFA5B4FC.toInt()
                textPaint.textSize = u * 0.085f
                canvas.drawText("z", u * 0.26f, -u * 0.22f - lift * 0.5f, textPaint)
                textPaint.textSize = u * 0.115f
                canvas.drawText("Z", u * 0.34f, -u * 0.30f - lift * 0.8f, textPaint)
            }
            PetAnimState.FUNNY -> {
                drawSparkle(canvas, -u * 0.38f, -u * 0.24f, u * 0.052f, 0xFFFFD54F.toInt())
                drawSparkle(canvas, u * 0.38f, -u * 0.18f, u * 0.044f, 0xFF38BDF8.toInt())
                drawSparkle(canvas, u * 0.34f, u * 0.16f, u * 0.04f, 0xFFFFD54F.toInt())
            }
            PetAnimState.DANCING -> {
                textPaint.textSize = u * 0.12f
                textPaint.color = 0xFF38F2FF.toInt()
                canvas.drawText("♪", -u * 0.39f, -u * 0.24f + sin(phase * 2.5f) * u * 0.04f, textPaint)
                textPaint.color = 0xFFF472B6.toInt()
                canvas.drawText("♫", u * 0.38f, -u * 0.28f + cos(phase * 2.5f) * u * 0.04f, textPaint)
                drawSparkle(canvas, u * 0.35f, u * 0.12f, u * 0.04f, 0xFFC084FC.toInt())
            }
            PetAnimState.IDLE -> {
                // মৃদু হলোগ্রাফিক স্পার্কেল
                drawSparkle(canvas, u * 0.38f, -u * 0.24f, u * 0.028f * (0.8f + 0.3f * sin(phase)), 0xBB38BDF8.toInt())
            }
            else -> Unit
        }
    }

    private fun drawTinyHeart(canvas: Canvas, x: Float, y: Float, size: Float, color: Int) {
        path.reset()
        path.moveTo(x, y + size * 0.55f)
        path.cubicTo(x - size * 1.1f, y - size * 0.15f, x - size * 0.65f, y - size * 0.9f, x, y - size * 0.25f)
        path.cubicTo(x + size * 0.65f, y - size * 0.9f, x + size * 1.1f, y - size * 0.15f, x, y + size * 0.55f)
        path.close()
        paint.style = Paint.Style.FILL
        paint.color = color
        canvas.drawPath(path, paint)
    }

    private fun drawSparkle(canvas: Canvas, x: Float, y: Float, r: Float, color: Int) {
        path.reset()
        path.moveTo(x, y - r)
        path.quadTo(x, y, x + r, y)
        path.quadTo(x, y, x, y + r)
        path.quadTo(x, y, x - r, y)
        path.quadTo(x, y, x, y - r)
        path.close()
        paint.style = Paint.Style.FILL
        paint.color = color
        canvas.drawPath(path, paint)
    }
}

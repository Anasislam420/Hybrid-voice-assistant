package com.anas.ai.ui.design

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieDrawable
import com.airbnb.lottie.RenderMode
import com.anas.ai.R
import com.anas.ai.core.AssistantState
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * Lottie JSON পৃথিবী অর্ব (res/raw/earth_orb.json) + চারপাশে আকাশি-গোলাপি Radial গ্লো।
 * - কোনো সাদা কার্ড বা বক্স ব্যাকগ্রাউন্ড নেই; অর্ব স্বচ্ছভাবে ভাসমান থাকে।
 * - Lottie লোড ব্যর্থ হলে স্বয়ংক্রিয়ভাবে ProceduralEarthGlobeView ফলব্যাক চালু হয়।
 * - ভয়েস স্টেট (Idle, Listening, Speaking, Thinking) ও অডিও লেভেলে সাড়া দেয়,
 *   এবং ভিউ লুকালে বা ব্যাকগ্রাউন্ডে গেলে অ্যানিমেশন পজ হয়।
 */
class LottieEarthOrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    var shadowAuraMode: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                glowOverlay.shadowMode = value
                glowOverlay.invalidate()
            }
        }

    var state: AssistantState = AssistantState.OFFLINE
        set(value) {
            if (field != value) {
                field = value
                applyOrbDynamics()
            }
        }

    var audioLevel: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            fallbackGlobe.audioLevel = field
        }

    private var smoothedAudio = 0f
    private var pulsePhase = 0f
    private var lastFrameMs = 0L
    private var glowLoopRunning = false
    private var manuallyPaused = false
    private var useFallback = false
    private var compositionLoaded = false

    private val glowOverlay = RadialGlowLayer(context)
    private val lottieView = LottieAnimationView(context)
    private val fallbackGlobe = ProceduralEarthGlobeView(context)

    private val pulseCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!glowLoopRunning) return
            val nowMs = frameTimeNanos / 1_000_000L
            if (lastFrameMs == 0L || nowMs - lastFrameMs >= 20L) {
                val dt = if (lastFrameMs == 0L) 0.02f else ((nowMs - lastFrameMs).coerceIn(10L, 64L)) / 1000f
                lastFrameMs = nowMs
                stepPulseAndScale(dt)
            }
            if (glowLoopRunning) {
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    init {
        clipChildren = false
        clipToPadding = false

        addView(glowOverlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        lottieView.apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER)
            repeatCount = LottieDrawable.INFINITE
            renderMode = RenderMode.AUTOMATIC
            addLottieOnCompositionLoadedListener {
                compositionLoaded = true
                if (!useFallback && shouldBeActive() && !isAnimating) {
                    playAnimation()
                }
            }
            setFailureListener {
                post { switchToFallback() }
            }
            setAnimation(R.raw.earth_orb)
        }
        addView(lottieView)

        fallbackGlobe.visibility = View.GONE
        addView(fallbackGlobe, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        applyOrbDynamics()
    }

    private fun switchToFallback() {
        if (useFallback) return
        useFallback = true
        lottieView.cancelAnimation()
        lottieView.visibility = View.GONE
        glowOverlay.visibility = View.GONE
        fallbackGlobe.visibility = View.VISIBLE
        fallbackGlobe.state = state
        fallbackGlobe.audioLevel = audioLevel
        if (shouldBeActive()) fallbackGlobe.resumeAnimation() else fallbackGlobe.pauseAnimation()
        stopGlowLoop()
    }

    fun pauseOrb() {
        manuallyPaused = true
        syncPlayback()
    }

    fun resumeOrb() {
        manuallyPaused = false
        syncPlayback()
    }

    private fun shouldBeActive(): Boolean =
        !manuallyPaused && isAttachedToWindow && visibility == View.VISIBLE && windowVisibility == View.VISIBLE

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncPlayback()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        pauseInternal()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        syncPlayback()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        syncPlayback()
    }

    private fun syncPlayback() {
        if (shouldBeActive()) resumeInternal() else pauseInternal()
    }

    private fun resumeInternal() {
        if (useFallback) {
            fallbackGlobe.resumeAnimation()
            return
        }
        applyOrbDynamics()
        if (!lottieView.isAnimating) {
            if (compositionLoaded) {
                lottieView.playAnimation()
            } else {
                lottieView.resumeAnimation()
            }
        }
        startGlowLoop()
    }

    private fun pauseInternal() {
        if (useFallback) {
            fallbackGlobe.pauseAnimation()
            return
        }
        if (lottieView.isAnimating) {
            lottieView.pauseAnimation()
        }
        stopGlowLoop()
    }

    private fun applyOrbDynamics() {
        fallbackGlobe.state = state
        if (useFallback) return
        lottieView.speed = when (state) {
            AssistantState.OFFLINE -> 0.6f
            AssistantState.CONNECTING -> 1.2f
            AssistantState.LISTENING -> 1.0f
            AssistantState.THINKING -> 1.75f
            AssistantState.SPEAKING -> 1.15f
        }
    }

    private fun stepPulseAndScale(dt: Float) {
        smoothedAudio += (audioLevel - smoothedAudio) * (dt * 12f).coerceIn(0.10f, 0.50f)
        val pulseFreq = when (state) {
            AssistantState.OFFLINE -> 1.5f
            AssistantState.CONNECTING -> 3.0f
            AssistantState.LISTENING -> 3.4f
            AssistantState.THINKING -> 4.6f
            AssistantState.SPEAKING -> 3.8f
        }
        pulsePhase = (pulsePhase + pulseFreq * dt) % (2f * PI.toFloat())

        val targetScale = when (state) {
            AssistantState.SPEAKING -> 1.0f + (smoothedAudio * 0.08f).coerceIn(0f, 0.08f)
            AssistantState.LISTENING -> 1.0f + (sin(pulsePhase) * 0.015f + 0.015f) + (smoothedAudio * 0.03f)
            AssistantState.THINKING -> 1.02f + sin(pulsePhase) * 0.012f
            else -> 1.0f
        }
        lottieView.scaleX = targetScale
        lottieView.scaleY = targetScale

        if (state == AssistantState.SPEAKING && !useFallback) {
            lottieView.speed = 1.15f + smoothedAudio * 0.35f
        }

        val glowIntensity = when (state) {
            AssistantState.OFFLINE -> 0.28f + 0.08f * ((sin(pulsePhase) + 1f) * 0.5f)
            AssistantState.CONNECTING -> 0.52f + 0.18f * ((sin(pulsePhase) + 1f) * 0.5f)
            AssistantState.LISTENING -> 0.62f + 0.24f * ((sin(pulsePhase) + 1f) * 0.5f) + smoothedAudio * 0.22f
            AssistantState.THINKING -> 0.58f + 0.22f * ((sin(pulsePhase) + 1f) * 0.5f)
            AssistantState.SPEAKING -> 0.55f + smoothedAudio * 0.55f
        }.coerceIn(0.20f, 1.15f)

        glowOverlay.updateGlow(glowIntensity)
    }

    private fun startGlowLoop() {
        if (glowLoopRunning) return
        glowLoopRunning = true
        lastFrameMs = SystemClock.uptimeMillis()
        Choreographer.getInstance().postFrameCallback(pulseCallback)
    }

    private fun stopGlowLoop() {
        if (!glowLoopRunning) return
        glowLoopRunning = false
        Choreographer.getInstance().removeFrameCallback(pulseCallback)
    }

    /**
     * অর্বের চারপাশে ভাসমান আকাশি-গোলাপি নরম Radial গ্লো লেয়ার।
     */
    private class RadialGlowLayer(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var intensity = 0.30f
        var shadowMode = false

        fun updateGlow(nextIntensity: Float) {
            intensity = nextIntensity
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val cx = w * 0.5f
            val cy = h * 0.5f
            val r = (min(w, h) * 0.48f).coerceAtLeast(10f)
            val t = AnasTheme.tokens
            val c1 = if (shadowMode) 0xFF7C3AED.toInt() else t.accentBlue
            val c2 = if (shadowMode) 0xFF312E81.toInt() else t.accentPink

            val alphaBlue = (75 + intensity * 95).toInt().coerceIn(50, 210)
            val alphaPink = (55 + intensity * 85).toInt().coerceIn(35, 185)

            paint.shader = RadialGradient(
                cx, cy, r,
                intArrayOf(
                    Color.argb(alphaBlue, Color.red(c1), Color.green(c1), Color.blue(c1)),
                    Color.argb(alphaPink, Color.red(c2), Color.green(c2), Color.blue(c2)),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0.28f, 0.68f, 1.0f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, r, paint)
            paint.shader = null
        }
    }
}

package com.anas.ai.ui.view

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import com.anas.ai.R
import com.anas.ai.core.AssistantState
import com.anas.ai.ui.design.AnasTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * পুরনো হলোগ্রাফিক অর্ব ভিউ (holographic_earth_sphere ও ic_satellite_sprite সহ),
 * আকাশি-গোলাপি গ্লাস থিমের রিং/গ্লো এবং AssistantState + অডিও লেভেল প্রতিক্রিয়াসহ।
 */
class HolographicEarthView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var earthBitmap: Bitmap? = null
    private var satelliteBitmap: Bitmap? = null

    var shadowAuraMode: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                applyTokens()
            }
        }

    var state: AssistantState = AssistantState.OFFLINE
        set(value) {
            if (field != value) {
                field = value
                if (shouldAnimate()) invalidate()
            }
        }

    // Audio level (0.0f to 1.0f)
    private var currentAudioLevel = 0f
    private var smoothedAudioLevel = 0f
    private var manuallyPaused = false

    // Rotation angles in radians
    private var earthSpinAngle = 0f
    private var orbit1Angle = 0f
    private var orbit2Angle = PI.toFloat() * 0.5f
    private var orbit3Angle = PI.toFloat() * 1.2f
    private var pulsePhase = 0f

    private var skyBlueColor = AnasTheme.tokens.accentBlue
    private var deepBlueColor = AnasTheme.tokens.accentBlueDeep
    private var softPinkColor = AnasTheme.tokens.accentPink

    private val ringPaint1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.6f
        color = skyBlueColor
        pathEffect = DashPathEffect(floatArrayOf(12f, 6f), 0f)
    }

    private val ringPaint2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.1f
        color = deepBlueColor
    }

    private val ringPaint3 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f
        color = softPinkColor
        pathEffect = DashPathEffect(floatArrayOf(8f, 8f), 0f)
    }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val nodePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val scanlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
        color = Color.argb(38, 75, 163, 255)
    }

    private val earthMatrix = Matrix()
    private val satelliteMatrix = Matrix()
    private val earthClipPath = Path()
    private val orbitalArcPath = Path()

    init {
        loadBitmaps()
        applyTokens()
    }

    fun applyTokens() {
        val t = AnasTheme.tokens
        if (shadowAuraMode) {
            skyBlueColor = 0xFF7C3AED.toInt()
            deepBlueColor = 0xFF312E81.toInt()
            softPinkColor = 0xFFA855F7.toInt()
        } else {
            skyBlueColor = t.accentBlue
            deepBlueColor = t.accentBlueDeep
            softPinkColor = t.accentPink
        }
        ringPaint1.color = skyBlueColor
        ringPaint2.color = deepBlueColor
        ringPaint3.color = softPinkColor
        scanlinePaint.color = Color.argb(38, Color.red(skyBlueColor), Color.green(skyBlueColor), Color.blue(skyBlueColor))
        if (shouldAnimate()) invalidate()
    }

    private fun loadBitmaps() {
        try {
            earthBitmap = BitmapFactory.decodeResource(resources, R.drawable.holographic_earth_sphere)
        } catch (_: Throwable) {
            earthBitmap = null
        }
        try {
            satelliteBitmap = BitmapFactory.decodeResource(resources, R.drawable.ic_satellite_sprite)
        } catch (_: Throwable) {
            satelliteBitmap = null
        }
    }

    fun setAudioLevel(level: Float) {
        currentAudioLevel = level.coerceIn(0f, 1f)
    }

    fun pauseAnimation() {
        manuallyPaused = true
    }

    fun resumeAnimation() {
        manuallyPaused = false
        if (shouldAnimate()) postInvalidateOnAnimation()
    }

    private fun shouldAnimate(): Boolean =
        !manuallyPaused && isAttachedToWindow && visibility == VISIBLE && windowVisibility == VISIBLE

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (shouldAnimate()) postInvalidateOnAnimation()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (shouldAnimate()) postInvalidateOnAnimation()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (shouldAnimate()) postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        try {
            val cx = w / 2f
            val cy = h / 2f

            smoothedAudioLevel += (currentAudioLevel - smoothedAudioLevel) * 0.18f

            val speedMul = when (state) {
                AssistantState.OFFLINE -> 1.0f
                AssistantState.CONNECTING -> 1.85f
                AssistantState.LISTENING -> 1.55f
                AssistantState.THINKING -> 2.75f
                AssistantState.SPEAKING -> 1.75f + smoothedAudioLevel * 0.9f
            }

            earthSpinAngle += 0.0045f * speedMul
            orbit1Angle += 0.011f * speedMul
            orbit2Angle -= 0.008f * speedMul
            orbit3Angle += 0.014f * speedMul
            pulsePhase += 0.03f * speedMul

            val stateGlow = when (state) {
                AssistantState.OFFLINE -> 0f
                AssistantState.CONNECTING -> 0.14f
                AssistantState.LISTENING -> 0.22f + smoothedAudioLevel * 0.25f
                AssistantState.THINKING -> 0.18f
                AssistantState.SPEAKING -> 0.16f + smoothedAudioLevel * 0.35f
            }

            val pulseFactor = 1f + (sin(pulsePhase.toDouble()).toFloat() * 0.035f) + (smoothedAudioLevel * 0.20f) + (stateGlow * 0.18f)
            val baseRadius = ((minOf(w, h) * 0.30f) * pulseFactor).coerceAtLeast(10f)

            // ১. আকাশি-গোলাপি বায়ুমণ্ডলীয় গ্লো
            drawAtmosphericAura(canvas, cx, cy, baseRadius * 1.62f, stateGlow)

            // ২. পেছনের ৩ডি অরবিটাল রিং
            drawOrbitalRing(canvas, cx, cy, baseRadius * 1.35f, 0.42f, 28f, ringPaint1, orbit1Angle, skyBlueColor, isFront = false)
            drawOrbitalRing(canvas, cx, cy, baseRadius * 1.65f, 0.36f, -32f, ringPaint2, orbit2Angle, deepBlueColor, isFront = false)
            drawOrbitalRing(canvas, cx, cy, baseRadius * 1.95f, 0.30f, 12f, ringPaint3, orbit3Angle, softPinkColor, isFront = false)

            // ৩. হলোগ্রাফিক স্পিয়ার বেস
            drawHolographicEarth(canvas, cx, cy, baseRadius, stateGlow)

            // ৪. সামনের ৩ডি অরবিটাল রিং
            drawOrbitalRing(canvas, cx, cy, baseRadius * 1.35f, 0.42f, 28f, ringPaint1, orbit1Angle, skyBlueColor, isFront = true)
            drawOrbitalRing(canvas, cx, cy, baseRadius * 1.65f, 0.36f, -32f, ringPaint2, orbit2Angle, deepBlueColor, isFront = true)
            drawOrbitalRing(canvas, cx, cy, baseRadius * 1.95f, 0.30f, 12f, ringPaint3, orbit3Angle, softPinkColor, isFront = true)

            // ৫. প্রদক্ষিণরত স্যাটেলাইট
            drawOrbitingSatellite(canvas, cx, cy, baseRadius * 1.65f, 0.36f, -32f, orbit2Angle)

            if (shouldAnimate()) {
                postInvalidateOnAnimation()
            }
        } catch (_: Throwable) {}
    }

    private fun drawAtmosphericAura(canvas: Canvas, cx: Float, cy: Float, radius: Float, stateGlow: Float) {
        val safeRadius = radius.coerceAtLeast(1f)
        val aBlue = (75 + smoothedAudioLevel * 85 + stateGlow * 120).toInt().coerceIn(40, 235)
        val aPink = (48 + smoothedAudioLevel * 65 + stateGlow * 95).toInt().coerceIn(30, 210)
        val auraShader = RadialGradient(
            cx, cy, safeRadius,
            intArrayOf(
                Color.argb(aBlue, Color.red(skyBlueColor), Color.green(skyBlueColor), Color.blue(skyBlueColor)),
                Color.argb(aPink, Color.red(softPinkColor), Color.green(softPinkColor), Color.blue(softPinkColor)),
                Color.TRANSPARENT
            ),
            floatArrayOf(0.32f, 0.72f, 1.0f),
            Shader.TileMode.CLAMP
        )
        glowPaint.shader = auraShader
        canvas.drawCircle(cx, cy, safeRadius, glowPaint)
        glowPaint.shader = null
    }

    private fun drawHolographicEarth(canvas: Canvas, cx: Float, cy: Float, radius: Float, stateGlow: Float) {
        val safeRadius = radius.coerceAtLeast(1f)
        val bmp = earthBitmap
        if (bmp != null && !bmp.isRecycled && bmp.width > 0 && bmp.height > 0) {
            canvas.save()
            earthClipPath.reset()
            earthClipPath.addCircle(cx, cy, safeRadius, Path.Direction.CW)
            try {
                canvas.clipPath(earthClipPath)
            } catch (_: Throwable) {}

            earthMatrix.reset()
            val scale = (safeRadius * 2f) / bmp.width.toFloat()
            earthMatrix.postScale(scale, scale)
            earthMatrix.postRotate((earthSpinAngle * 180f / PI.toFloat()) % 360f, bmp.width * scale / 2f, bmp.height * scale / 2f)
            earthMatrix.postTranslate(cx - safeRadius, cy - safeRadius)
            canvas.drawBitmap(bmp, earthMatrix, bitmapPaint)

            val lineSpacing = 16f
            var y = cy - safeRadius
            while (y <= cy + safeRadius) {
                canvas.drawLine(cx - safeRadius, y, cx + safeRadius, y, scanlinePaint)
                y += lineSpacing
            }

            canvas.restore()
        } else {
            val sphereShader = RadialGradient(
                cx - safeRadius * 0.3f, cy - safeRadius * 0.3f, (safeRadius * 1.3f).coerceAtLeast(1f),
                intArrayOf(skyBlueColor, deepBlueColor, softPinkColor),
                floatArrayOf(0f, 0.65f, 1f),
                Shader.TileMode.CLAMP
            )
            glowPaint.shader = sphereShader
            canvas.drawCircle(cx, cy, safeRadius, glowPaint)
            glowPaint.shader = null
        }

        // বৃত্তাকার হলোগ্রাফিক ফ্রেম রিম (আকাশি-গোলাপি)
        glowPaint.style = Paint.Style.STROKE
        glowPaint.strokeWidth = (2.6f + stateGlow * 2.4f) * resources.displayMetrics.density * 0.5f
        glowPaint.color = Color.argb(
            (175 + stateGlow * 70).toInt().coerceIn(140, 250),
            Color.red(skyBlueColor),
            Color.green(skyBlueColor),
            Color.blue(softPinkColor)
        )
        canvas.drawCircle(cx, cy, safeRadius, glowPaint)
        glowPaint.style = Paint.Style.FILL
    }

    private fun drawOrbitalRing(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radiusX: Float,
        zRatio: Float,
        tiltAngle: Float,
        paint: Paint,
        nodeAngle: Float,
        nodeColor: Int,
        isFront: Boolean
    ) {
        val radiusY = (radiusX * zRatio).coerceAtLeast(1f)
        val safeRadiusX = radiusX.coerceAtLeast(1f)
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(tiltAngle)

        val oval = RectF(-safeRadiusX, -radiusY, safeRadiusX, radiusY)
        val origAlpha = paint.alpha
        orbitalArcPath.reset()
        if (!isFront) {
            paint.alpha = (origAlpha * 0.45f).toInt()
            orbitalArcPath.arcTo(oval, 180f, 180f, false)
            canvas.drawPath(orbitalArcPath, paint)
        } else {
            paint.alpha = origAlpha
            orbitalArcPath.arcTo(oval, 0f, 180f, false)
            canvas.drawPath(orbitalArcPath, paint)
        }
        paint.alpha = origAlpha

        val nx = safeRadiusX * cos(nodeAngle.toDouble()).toFloat()
        val ny = radiusY * sin(nodeAngle.toDouble()).toFloat()
        val nodeIsFront = ny >= 0f

        if (nodeIsFront == isFront) {
            val nodeRadius = if (isFront) (6f + smoothedAudioLevel * 4f) else 3.5f
            nodePaint.color = nodeColor
            nodePaint.alpha = if (isFront) 255 else 120
            canvas.drawCircle(nx, ny, nodeRadius, nodePaint)

            if (isFront) {
                nodePaint.alpha = (80 + smoothedAudioLevel * 100).toInt().coerceAtMost(255)
                canvas.drawCircle(nx, ny, nodeRadius * 2.2f, nodePaint)
            }
        }

        canvas.restore()
    }

    private fun drawOrbitingSatellite(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radiusX: Float,
        zRatio: Float,
        tiltAngle: Float,
        angle: Float
    ) {
        val bmp = satelliteBitmap ?: return
        if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) return

        val radiusY = (radiusX * zRatio).coerceAtLeast(1f)
        val safeRadiusX = radiusX.coerceAtLeast(1f)
        val localX = safeRadiusX * cos(angle.toDouble()).toFloat()
        val localY = radiusY * sin(angle.toDouble()).toFloat()
        val isFront = localY >= 0f

        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(tiltAngle)

        satelliteMatrix.reset()
        val baseScale = if (isFront) 0.35f else 0.22f
        satelliteMatrix.postScale(baseScale, baseScale)
        satelliteMatrix.postRotate((angle * 180f / PI.toFloat()) + 90f, bmp.width * baseScale / 2f, bmp.height * baseScale / 2f)
        satelliteMatrix.postTranslate(localX - (bmp.width * baseScale / 2f), localY - (bmp.height * baseScale / 2f))

        bitmapPaint.alpha = if (isFront) 255 else 130
        canvas.drawBitmap(bmp, satelliteMatrix, bitmapPaint)
        bitmapPaint.alpha = 255

        canvas.restore()
    }
}

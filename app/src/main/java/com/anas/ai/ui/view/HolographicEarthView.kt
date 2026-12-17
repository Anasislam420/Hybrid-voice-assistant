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
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class HolographicEarthView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var earthBitmap: Bitmap? = null
    private var satelliteBitmap: Bitmap? = null

    // Audio level (0.0f to 1.0f)
    private var currentAudioLevel = 0f
    private var smoothedAudioLevel = 0f

    // Rotation angles in radians
    private var earthSpinAngle = 0f
    private var orbit1Angle = 0f
    private var orbit2Angle = PI.toFloat() * 0.5f
    private var orbit3Angle = PI.toFloat() * 1.2f
    private var pulsePhase = 0f

    private val cyanColor = Color.parseColor("#00F2FE")
    private val purpleColor = Color.parseColor("#8B5CF6")
    private val magentaColor = Color.parseColor("#EC4899")

    private val ringPaint1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
        color = cyanColor
        pathEffect = DashPathEffect(floatArrayOf(12f, 6f), 0f)
    }

    private val ringPaint2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = purpleColor
    }

    private val ringPaint3 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
        color = magentaColor
        pathEffect = DashPathEffect(floatArrayOf(8f, 8f), 0f)
    }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val nodePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val scanlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
        color = Color.argb(40, 0, 242, 254)
    }

    private val earthMatrix = Matrix()
    private val satelliteMatrix = Matrix()
    private val earthClipPath = Path()
    private val orbitalArcPath = Path()

    init {
        loadBitmaps()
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

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        try {
            val cx = w / 2f
            val cy = h / 2f

            // Smooth audio level
            smoothedAudioLevel += (currentAudioLevel - smoothedAudioLevel) * 0.15f

            // Animate phases
            earthSpinAngle += 0.005f
            orbit1Angle += 0.012f
            orbit2Angle -= 0.008f
            orbit3Angle += 0.015f
            pulsePhase += 0.03f

            val pulseFactor = 1f + (sin(pulsePhase.toDouble()).toFloat() * 0.04f) + (smoothedAudioLevel * 0.25f)
            val baseRadius = ((minOf(w, h) * 0.30f) * pulseFactor).coerceAtLeast(10f)

            // 1. Draw outer glowing atmospheric aura
            drawAtmosphericAura(canvas, cx, cy, baseRadius * 1.6f)

            // 2. Draw 3D orbital rings - Back half (behind Earth)
            drawOrbitalRing(canvas, cx, cy, baseRadius * 1.35f, 0.42f, 28f, ringPaint1, orbit1Angle, cyanColor, isFront = false)
            drawOrbitalRing(canvas, cx, cy, baseRadius * 1.65f, 0.36f, -32f, ringPaint2, orbit2Angle, purpleColor, isFront = false)
            drawOrbitalRing(canvas, cx, cy, baseRadius * 1.95f, 0.30f, 12f, ringPaint3, orbit3Angle, magentaColor, isFront = false)

            // 3. Draw Holographic Earth Sphere
            drawHolographicEarth(canvas, cx, cy, baseRadius)

            // 4. Draw 3D orbital rings - Front half (in front of Earth)
            drawOrbitalRing(canvas, cx, cy, baseRadius * 1.35f, 0.42f, 28f, ringPaint1, orbit1Angle, cyanColor, isFront = true)
            drawOrbitalRing(canvas, cx, cy, baseRadius * 1.65f, 0.36f, -32f, ringPaint2, orbit2Angle, purpleColor, isFront = true)
            drawOrbitalRing(canvas, cx, cy, baseRadius * 1.95f, 0.30f, 12f, ringPaint3, orbit3Angle, magentaColor, isFront = true)

            // 5. Draw Orbiting Satellite on middle/outer ring
            drawOrbitingSatellite(canvas, cx, cy, baseRadius * 1.65f, 0.36f, -32f, orbit2Angle)

            // Continue 60 FPS animation loop
            postInvalidateOnAnimation()
        } catch (_: Throwable) {}
    }

    private fun drawAtmosphericAura(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        val safeRadius = radius.coerceAtLeast(1f)
        val auraShader = RadialGradient(
            cx, cy, safeRadius,
            intArrayOf(
                Color.argb((70 + smoothedAudioLevel * 80).toInt().coerceIn(0, 255), 0, 242, 254),
                Color.argb((35 + smoothedAudioLevel * 50).toInt().coerceIn(0, 255), 139, 92, 246),
                Color.TRANSPARENT
            ),
            floatArrayOf(0.3f, 0.7f, 1.0f),
            Shader.TileMode.CLAMP
        )
        glowPaint.shader = auraShader
        canvas.drawCircle(cx, cy, safeRadius, glowPaint)
        glowPaint.shader = null
    }

    private fun drawHolographicEarth(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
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

            // Scanlines over sphere for digital sci-fi projection
            val lineSpacing = 16f
            var y = cy - safeRadius
            while (y <= cy + safeRadius) {
                canvas.drawLine(cx - safeRadius, y, cx + safeRadius, y, scanlinePaint)
                y += lineSpacing
            }

            canvas.restore()
        } else {
            // Fallback holographic sphere if bitmap is missing
            val sphereShader = RadialGradient(
                cx - safeRadius * 0.3f, cy - safeRadius * 0.3f, (safeRadius * 1.3f).coerceAtLeast(1f),
                intArrayOf(cyanColor, purpleColor, Color.parseColor("#070B14")),
                floatArrayOf(0f, 0.6f, 1f),
                Shader.TileMode.CLAMP
            )
            glowPaint.shader = sphereShader
            canvas.drawCircle(cx, cy, safeRadius, glowPaint)
            glowPaint.shader = null
        }

        // Holographic rim light edge
        glowPaint.style = Paint.Style.STROKE
        glowPaint.strokeWidth = 3f
        glowPaint.color = Color.argb(160, 0, 242, 254)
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

        // Calculate orbital node position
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

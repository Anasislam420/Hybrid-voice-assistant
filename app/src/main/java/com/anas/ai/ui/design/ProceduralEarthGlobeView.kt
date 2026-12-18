package com.anas.ai.ui.design

import android.app.ActivityManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import androidx.annotation.RequiresApi
import com.anas.ai.core.AssistantState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * প্রসিডিউরাল অ্যানিমেটেড ঘূর্ণায়মান পৃথিবী (VFX-স্টাইল)।
 * - ইমেজ, ভিডিও বা ভারী লাইব্রেরি ছাড়া API 33+ এ AGSL RuntimeShader এবং পুরনো/লো-এন্ড ফোনে Canvas ফলব্যাক ব্যবহার করে।
 * - Idle = ধীর ঘূর্ণন, Listening = বায়ুমণ্ডলের গ্লো বৃদ্ধি + রিং পালস,
 *   Speaking = অডিও লেভেল অনুযায়ী রিং ও গ্লো কম্পন, Thinking = দ্রুত রিং ঘূর্ণন।
 * - দৃশ্যমান না থাকলে বা ব্যাকগ্রাউন্ডে গেলে অ্যানিমেশন স্বয়ংক্রিয়ভাবে বন্ধ হয়।
 */
class ProceduralEarthGlobeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var state: AssistantState = AssistantState.OFFLINE
        set(value) {
            if (field != value) {
                field = value
                if (isRunning) invalidate()
            }
        }

    var audioLevel: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
        }

    private var smoothedAudio = 0f
    private var spinAngle = 0f
    private var ringAngle = 0f
    private var pulsePhase = 0f
    private var lastFrameMs = 0L
    private var isRunning = false
    private var manuallyPaused = false

    private val isLowEndDevice: Boolean by lazy {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        (am?.isLowRamDevice == true) || Runtime.getRuntime().availableProcessors() <= 4
    }

    private val targetFrameIntervalMs: Long get() = if (isLowEndDevice) 33L else 16L

    private val sphereClip = Path()
    private val auraPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val globePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val detailPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cloudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaintPrimary = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val ringPaintSecondary = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val nodePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private data class Star(val angle: Float, val distMul: Float, val sizeDp: Float, val phase: Float)
    private val stars: List<Star> = List(if (isLowEndDevice) 10 else 22) { idx ->
        Star(
            angle = (idx * 137.5f * (PI.toFloat() / 180f)),
            distMul = 1.24f + ((idx * 37) % 100) / 170f,
            sizeDp = 1.1f + (idx % 3) * 0.65f,
            phase = idx * 0.71f
        )
    }

    private var agslShader: Any? = null
    private val agslSupported: Boolean by lazy {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !isLowEndDevice && initAgsl()
    }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!isRunning) return
            val nowMs = frameTimeNanos / 1_000_000L
            if (lastFrameMs == 0L || nowMs - lastFrameMs >= targetFrameIntervalMs) {
                val dt = if (lastFrameMs == 0L) 0.016f else ((nowMs - lastFrameMs).coerceIn(10L, 64L)) / 1000f
                lastFrameMs = nowMs
                stepSimulation(dt)
                invalidate()
            }
            if (isRunning) {
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    private fun initAgsl(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        return try {
            agslShader = RuntimeShader(AGSL_EARTH_SOURCE)
            true
        } catch (_: Throwable) {
            agslShader = null
            false
        }
    }

    fun pauseAnimation() {
        manuallyPaused = true
        stopLoop()
    }

    fun resumeAnimation() {
        manuallyPaused = false
        syncLoopState()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncLoopState()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        stopLoop()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        syncLoopState()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        syncLoopState()
    }

    private fun syncLoopState() {
        val shouldRun = !manuallyPaused && isAttachedToWindow && visibility == VISIBLE && windowVisibility == VISIBLE
        if (shouldRun) startLoop() else stopLoop()
    }

    private fun startLoop() {
        if (isRunning) return
        isRunning = true
        lastFrameMs = SystemClock.uptimeMillis()
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stopLoop() {
        if (!isRunning) return
        isRunning = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    private fun stepSimulation(dt: Float) {
        smoothedAudio += (audioLevel - smoothedAudio) * (dt * 10f).coerceIn(0.08f, 0.45f)

        val spinSpeed = when (state) {
            AssistantState.OFFLINE -> 0.24f
            AssistantState.CONNECTING -> 0.55f
            AssistantState.LISTENING -> 0.42f
            AssistantState.THINKING -> 0.85f
            AssistantState.SPEAKING -> 0.50f + smoothedAudio * 0.45f
        }
        val ringSpeed = when (state) {
            AssistantState.OFFLINE -> 0.45f
            AssistantState.CONNECTING -> 1.45f
            AssistantState.LISTENING -> 0.95f
            AssistantState.THINKING -> 2.80f
            AssistantState.SPEAKING -> 1.15f + smoothedAudio * 1.40f
        }

        spinAngle = (spinAngle + spinSpeed * dt) % (2f * PI.toFloat())
        ringAngle = (ringAngle + ringSpeed * dt) % (2f * PI.toFloat())
        pulsePhase = (pulsePhase + 2.4f * dt) % (2f * PI.toFloat())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cx = w * 0.5f
        val cy = h * 0.5f
        val t = AnasTheme.tokens
        val d = resources.displayMetrics.density

        val glowBoost = when (state) {
            AssistantState.OFFLINE -> 0.08f + 0.04f * sin(pulsePhase)
            AssistantState.CONNECTING -> 0.30f + 0.14f * sin(pulsePhase * 2f)
            AssistantState.LISTENING -> 0.44f + 0.16f * sin(pulsePhase * 1.6f) + smoothedAudio * 0.35f
            AssistantState.THINKING -> 0.38f + 0.14f * sin(pulsePhase * 2.5f)
            AssistantState.SPEAKING -> 0.35f + smoothedAudio * 0.65f
        }.coerceIn(0f, 1.1f)

        val breathScale = when (state) {
            AssistantState.SPEAKING -> 1f + smoothedAudio * 0.10f
            AssistantState.LISTENING -> 1f + 0.03f * sin(pulsePhase * 1.7f) + smoothedAudio * 0.05f
            AssistantState.THINKING -> 1f + 0.025f * sin(pulsePhase * 2.3f)
            else -> 1f + 0.015f * sin(pulsePhase)
        }

        val radius = (min(w, h) * 0.285f * breathScale).coerceAtLeast(16f * d)

        // ১. তারকা / পার্শ্ববর্তী পার্টিকেল
        drawStars(canvas, cx, cy, radius, d, t, glowBoost)

        // ২. আকাশী-গোলাপি বায়ুমণ্ডলীয় গ্লো
        drawAtmosphereGlow(canvas, cx, cy, radius, t, glowBoost)

        // ৩. পেছনের অরবিট রিং
        drawOrbitRing(canvas, cx, cy, radius * 1.38f, 0.34f, -22f, ringAngle, glowBoost, t, d, frontHalf = false)
        drawOrbitRing(canvas, cx, cy, radius * 1.56f, 0.26f, 26f, -ringAngle * 0.72f, glowBoost * 0.8f, t, d, frontHalf = false)

        // ৪. পৃথিবী গ্লোব (AGSL API 33+ বা Canvas ফলব্যাক)
        if (agslSupported && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            drawAgslGlobe(canvas, cx, cy, radius, glowBoost)
        } else {
            drawCanvasGlobe(canvas, cx, cy, radius, d, glowBoost, t)
        }

        // ৫. সামনের অরবিট রিং ও স্যাটেলাইট নোড
        drawOrbitRing(canvas, cx, cy, radius * 1.38f, 0.34f, -22f, ringAngle, glowBoost, t, d, frontHalf = true)
        drawOrbitRing(canvas, cx, cy, radius * 1.56f, 0.26f, 26f, -ringAngle * 0.72f, glowBoost * 0.8f, t, d, frontHalf = true)
    }

    private fun drawStars(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        d: Float,
        t: AnasColorTokens,
        glowBoost: Float
    ) {
        stars.forEachIndexed { idx, s ->
            val rDist = radius * s.distMul
            val a = s.angle + spinAngle * 0.12f
            val sx = cx + cos(a) * rDist
            val sy = cy + sin(a) * rDist * 0.88f
            val twinkle = 0.35f + 0.65f * ((sin(pulsePhase * 1.4f + s.phase) + 1f) * 0.5f)
            val baseColor = if (idx % 2 == 0) t.accentBlue else t.accentPink
            starPaint.color = Color.argb(
                ((80 + glowBoost * 95) * twinkle).toInt().coerceIn(30, 235),
                Color.red(baseColor),
                Color.green(baseColor),
                Color.blue(baseColor)
            )
            canvas.drawCircle(sx, sy, s.sizeDp * d * (0.85f + twinkle * 0.35f), starPaint)
        }
    }

    private fun drawAtmosphereGlow(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        t: AnasColorTokens,
        glowBoost: Float
    ) {
        val auraRadius = radius * (1.58f + glowBoost * 0.22f)
        val blueAlpha = (85 + glowBoost * 95).toInt().coerceIn(60, 200)
        val pinkAlpha = (65 + glowBoost * 85).toInt().coerceIn(45, 175)
        auraPaint.shader = RadialGradient(
            cx, cy, auraRadius,
            intArrayOf(
                Color.argb(blueAlpha, Color.red(t.accentBlue), Color.green(t.accentBlue), Color.blue(t.accentBlue)),
                Color.argb(pinkAlpha, Color.red(t.accentPink), Color.green(t.accentPink), Color.blue(t.accentPink)),
                Color.TRANSPARENT
            ),
            floatArrayOf(0.55f, 0.78f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, auraRadius, auraPaint)
        auraPaint.shader = null
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun drawAgslGlobe(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        glowBoost: Float
    ) {
        val shader = agslShader as? RuntimeShader ?: return
        val shaderSize = radius * 2.15f
        shader.setFloatUniform("uCenter", cx, cy)
        shader.setFloatUniform("uRadius", radius)
        shader.setFloatUniform("uSpin", spinAngle)
        shader.setFloatUniform("uTime", pulsePhase)
        shader.setFloatUniform("uGlow", glowBoost)
        shader.setFloatUniform("uThink", if (state == AssistantState.THINKING) 1f else 0f)

        globePaint.shader = shader
        canvas.drawCircle(cx, cy, shaderSize * 0.5f, globePaint)
        globePaint.shader = null
    }

    private fun drawCanvasGlobe(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        d: Float,
        glowBoost: Float,
        t: AnasColorTokens
    ) {
        // মহাসাগরীয় গ্লোব বেস
        globePaint.shader = RadialGradient(
            cx - radius * 0.28f,
            cy - radius * 0.30f,
            radius * 1.45f,
            intArrayOf(0xFF56C2FF.toInt(), 0xFF1E78E8.toInt(), 0xFF103A7A.toInt()),
            floatArrayOf(0f, 0.58f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius, globePaint)
        globePaint.shader = null

        canvas.save()
        sphereClip.reset()
        sphereClip.addCircle(cx, cy, radius, Path.Direction.CW)
        canvas.clipPath(sphereClip)

        // ঘূর্ণায়মান প্রসিডিউরাল মহাদেশ ও সবুজ-নীল ভূভাগ
        detailPaint.style = Paint.Style.FILL
        detailPaint.color = 0xCC22C58B.toInt()
        for (i in 0..4) {
            val lon = spinAngle + i * 1.25f
            val xProj = sin(lon)
            if (cos(lon) > -0.25f) {
                val landX = cx + xProj * radius * 0.85f
                val landY = cy + (i - 2) * radius * 0.28f
                val rx = radius * (0.28f + 0.06f * (i % 2)) * cos(lon).coerceAtLeast(0.15f)
                val ry = radius * (0.19f + 0.05f * ((i + 1) % 2))
                canvas.drawOval(landX - rx, landY - ry, landX + rx, landY + ry, detailPaint)
            }
        }

        // ভাসমান মেঘের লেয়ার
        cloudPaint.color = Color.argb((72 + glowBoost * 35).toInt().coerceIn(55, 130), 255, 255, 255)
        for (c in 0..2) {
            val clon = spinAngle * 1.22f + c * 2.1f
            if (cos(clon) > -0.1f) {
                val x = cx + sin(clon) * radius * 0.78f
                val y = cy + (c - 1) * radius * 0.42f
                val cw = radius * 0.46f * cos(clon).coerceAtLeast(0.2f)
                canvas.drawOval(x - cw, y - radius * 0.09f, x + cw, y + radius * 0.09f, cloudPaint)
            }
        }

        // দিন-রাত টার্মিনেটর শেড
        shadowPaint.shader = LinearGradient(
            cx - radius * 0.75f,
            cy - radius * 0.45f,
            cx + radius * 0.98f,
            cy + radius * 0.65f,
            intArrayOf(0x00FFFFFF, 0x18F472B6, 0xA80B1633.toInt()),
            floatArrayOf(0.0f, 0.52f, 1.0f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius, shadowPaint)
        shadowPaint.shader = null
        canvas.restore()

        // বায়ুমণ্ডলীয় পাতলা রিম বর্ডার
        detailPaint.style = Paint.Style.STROKE
        detailPaint.strokeWidth = (1.6f + glowBoost * 1.2f) * d
        detailPaint.color = Color.argb(
            (150 + glowBoost * 90).toInt().coerceIn(120, 245),
            Color.red(t.accentBlue),
            Color.green(t.accentBlue),
            Color.blue(t.accentPink)
        )
        canvas.drawCircle(cx, cy, radius, detailPaint)
    }

    private fun drawOrbitRing(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        rx: Float,
        tiltScaleY: Float,
        rotationDeg: Float,
        nodeAngle: Float,
        glowBoost: Float,
        t: AnasColorTokens,
        d: Float,
        frontHalf: Boolean
    ) {
        val ry = rx * tiltScaleY
        val pulseRx = rx * (1f + if (state == AssistantState.LISTENING || state == AssistantState.SPEAKING) smoothedAudio * 0.08f else 0f)
        val pulseRy = ry * (1f + if (state == AssistantState.LISTENING || state == AssistantState.SPEAKING) smoothedAudio * 0.08f else 0f)

        canvas.save()
        canvas.rotate(rotationDeg, cx, cy)

        val alpha = (105 + glowBoost * 115).toInt().coerceIn(80, 235)
        val paint = if (rotationDeg < 0f) ringPaintPrimary else ringPaintSecondary
        val baseCol = if (rotationDeg < 0f) t.accentBlue else t.accentPink
        paint.color = Color.argb(alpha, Color.red(baseCol), Color.green(baseCol), Color.blue(baseCol))
        paint.strokeWidth = (1.4f + glowBoost * 0.8f) * d

        val startAngle = if (frontHalf) 0f else 180f
        canvas.drawArc(
            cx - pulseRx, cy - pulseRy, cx + pulseRx, cy + pulseRy,
            startAngle, 180f, false, paint
        )

        // অরবিট নোড/স্যাটেলাইট ডট
        val sinVal = sin(nodeAngle)
        val isNodeFront = sinVal >= 0f
        if (isNodeFront == frontHalf) {
            val nx = cx + cos(nodeAngle) * pulseRx
            val ny = cy + sinVal * pulseRy
            val nodeCol = if (state == AssistantState.SPEAKING || state == AssistantState.THINKING) t.accentPink else t.accentBlue
            nodePaint.color = Color.argb(120, Color.red(nodeCol), Color.green(nodeCol), Color.blue(nodeCol))
            canvas.drawCircle(nx, ny, (5.5f + glowBoost * 2f) * d, nodePaint)
            nodePaint.color = Color.WHITE
            canvas.drawCircle(nx, ny, 2.6f * d, nodePaint)
        }
        canvas.restore()
    }

    companion object {
        private const val AGSL_EARTH_SOURCE = """
            uniform float2 uCenter;
            uniform float uRadius;
            uniform float uSpin;
            uniform float uTime;
            uniform float uGlow;
            uniform float uThink;

            float hash2(float2 p) {
                return fract(sin(dot(p, float2(127.1, 311.7))) * 43758.5453123);
            }

            float vnoise(float2 p) {
                float2 i = floor(p);
                float2 f = fract(p);
                float2 u = f * f * (3.0 - 2.0 * f);
                float a = hash2(i);
                float b = hash2(i + float2(1.0, 0.0));
                float c = hash2(i + float2(0.0, 1.0));
                float d = hash2(i + float2(1.0, 1.0));
                return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
            }

            float fbm(float2 p) {
                float v = 0.0;
                float a = 0.5;
                for (int i = 0; i < 4; i++) {
                    v += a * vnoise(p);
                    p = p * 2.04 + float2(1.7, 9.2);
                    a *= 0.5;
                }
                return v;
            }

            half4 main(float2 fragCoord) {
                float2 d = (fragCoord - uCenter) / max(uRadius, 1.0);
                float r2 = dot(d, d);
                if (r2 > 1.15) {
                    return half4(0.0);
                }

                // বায়ুমণ্ডলের বাহ্যিক রিম গ্লো
                if (r2 > 1.0) {
                    float edge = clamp(1.0 - (sqrt(r2) - 1.0) / 0.08, 0.0, 1.0);
                    float3 rimCol = mix(float3(0.29, 0.64, 1.0), float3(0.96, 0.45, 0.71), 0.42 + 0.25 * sin(uTime));
                    float a = pow(edge, 2.2) * (0.45 + uGlow * 0.45);
                    return half4(rimCol * a, a);
                }

                float nz = sqrt(max(0.0, 1.0 - r2));
                float3 n = normalize(float3(d.x, d.y, nz));

                // গোলীয় অক্ষাংশ-দ্রাঘিমাংশ ও ঘূর্ণন
                float lon = atan(n.x, n.z) + uSpin;
                float lat = asin(clamp(n.y, -1.0, 1.0));
                float2 sph = float2(lon * 1.45, lat * 2.15);

                float cont = fbm(sph);
                float landMask = smoothstep(0.49, 0.55, cont);

                float3 ocean = mix(float3(0.09, 0.34, 0.78), float3(0.22, 0.66, 0.98), clamp(cont * 1.2, 0.0, 1.0));
                float3 land = mix(float3(0.11, 0.72, 0.58), float3(0.32, 0.87, 0.66), clamp((cont - 0.48) * 3.0, 0.0, 1.0));
                float3 baseCol = mix(ocean, land, landMask);

                // মেরু বরফ আভা
                float ice = smoothstep(0.78, 0.96, abs(n.y));
                baseCol = mix(baseCol, float3(0.91, 0.96, 1.0), ice * 0.65);

                // ভাসমান মেঘের লেয়ার
                float clouds = fbm(float2((lon + uSpin * 0.25) * 1.9, lat * 2.6 + 4.0));
                float cloudMask = smoothstep(0.54, 0.76, clouds) * 0.55;
                baseCol = mix(baseCol, float3(0.98, 0.99, 1.0), cloudMask);

                // সূর্যের আলো ও দিন-রাত টার্মিনেটর শেড
                float3 lightDir = normalize(float3(-0.55, -0.35, 0.75));
                float ndl = dot(n, lightDir);
                float dayFactor = smoothstep(-0.18, 0.38, ndl);
                float twilight = smoothstep(-0.24, 0.02, ndl) * (1.0 - smoothstep(0.02, 0.28, ndl));

                // রাতের দিকে শহরের আলো
                float citySeed = hash2(floor(sph * 16.0));
                float cityLight = step(0.86, citySeed) * landMask * (1.0 - dayFactor);

                float3 nightCol = baseCol * 0.22 + float3(0.96, 0.55, 0.78) * twilight * 0.30 + float3(0.45, 0.82, 1.0) * cityLight * 0.65;
                float3 litCol = mix(nightCol, baseCol * (0.68 + 0.45 * max(ndl, 0.0)), dayFactor);

                // Fresnel বায়ুমণ্ডলীয় হ্যালো (আকাশী-গোলাপি)
                float fresnel = pow(1.0 - n.z, 2.4);
                float3 atmoCol = mix(float3(0.29, 0.65, 1.0), float3(0.96, 0.45, 0.71), 0.36 + 0.28 * uThink + 0.22 * sin(uTime));
                litCol += atmoCol * fresnel * (0.55 + uGlow * 0.55);

                float aa = smoothstep(1.0, 0.985, sqrt(r2));
                return half4(litCol * aa, aa);
            }
        """
    }
}

package com.anas.ai.gaming.ludo

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.graphics.ColorUtils
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * রেফারেন্স ছবি অনুযায়ী ক্লাসিক রিয়েলিস্টিক লুডো বোর্ড (সোনালি ফ্রেম + গ্লসি পিন আকৃতির গুটি)।
 *
 * - সোনালি বেভেলড বর্ডার, স্পষ্ট ৪টি রঙিন ইয়ার্ড ও সাদা ভিতরের প্যাড।
 * - প্রতিটি গুটি রিয়েলিস্টিক গ্লসি ম্যাপ-পিন (সিলভার/সাদা আউটার ড্রপ + রঙিন গ্লসি ডোম)।
 * - এক ঘরে একাধিক গুটি হলে ছোট করে পাশাপাশি দেখায়।
 * - বৈধ গুটিগুলো হালকা নেচে ও সোনালি আভায় হাইলাইট হয়।
 * - কাটা পড়লে ছোট ঝাঁকুনি ও পার্টিকল বার্স্ট ইফেক্ট।
 */
class LudoBoardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var onTokenTapped: ((Int) -> Unit)? = null
    var onInvalidTokenTapped: (() -> Unit)? = null

    private var gameState: LudoGameState? = null
    private val rulesRef = LudoRulesEngine()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rect = RectF()
    private val path = Path()

    private var pulsePhase = 0f
    private var pulseScheduled = false

    private data class MovePose(
        val seatIdx: Int,
        val tokenId: Int,
        val fromProgress: Int,
        val toProgress: Int,
        val frac: Float,
        val arcHeightRatio: Float
    )

    data class ReturnPose(
        val seatIdx: Int,
        val tokenId: Int,
        val fromProgress: Int,
        val frac: Float
    )

    private data class Spark(
        val angle: Float,
        val speed: Float,
        val color: Int,
        val radius: Float
    )

    private var activeMovePose: MovePose? = null
    private var captureReturnPoses: List<ReturnPose> = emptyList()
    private var pendingHoldVictims: List<CapturedTokenRef> = emptyList()

    // কাটা পার্টিকল বার্স্ট স্টেট
    private var burstX = 0f
    private var burstY = 0f
    private var burstFrac = 1f
    private var sparks: List<Spark> = emptyList()
    private var burstAnimator: ValueAnimator? = null
    private var shakeAnimator: ValueAnimator? = null

    private var boardLeft = 0f
    private var boardTop = 0f
    private var cellSize = 0f
    private var framePx = 0f

    private val pulseRunnable = object : Runnable {
        override fun run() {
            pulseScheduled = false
            val st = gameState
            if (isAttachedToWindow && visibility == VISIBLE && st != null &&
                st.phase == TurnPhase.WAITING_MOVE && st.currentSeat.type == SeatType.HUMAN && st.validTokenIds.isNotEmpty()
            ) {
                pulsePhase += 0.20f
                invalidate()
                schedulePulseIfNeeded()
            }
        }
    }

    fun updateState(state: LudoGameState) {
        gameState = state
        invalidate()
        schedulePulseIfNeeded()
    }

    fun setMovePose(
        seatIdx: Int,
        tokenId: Int,
        fromProgress: Int,
        toProgress: Int,
        frac: Float,
        arcHeightRatio: Float = 0.50f
    ) {
        activeMovePose = MovePose(seatIdx, tokenId, fromProgress, toProgress, frac.coerceIn(0f, 1f), arcHeightRatio)
        invalidate()
    }

    fun setPendingHoldVictims(victims: List<CapturedTokenRef>) {
        pendingHoldVictims = victims
        invalidate()
    }

    fun setCaptureReturnPoses(poses: List<ReturnPose>) {
        pendingHoldVictims = emptyList()
        captureReturnPoses = poses
        invalidate()
    }

    /** কাটা পড়ার ঘরে ছোট ঝাঁকুনি ও রঙিন/সোনালি পার্টিকল বার্স্ট। */
    fun triggerCaptureEffect(victimColor: LudoColor, victimProgress: Int) {
        val (gc, gr) = gridCoordsFor(victimColor, 0, victimProgress)
        burstX = cellCenterX(gc)
        burstY = cellCenterY(gr)
        val palette = intArrayOf(0xFFFDE047.toInt(), 0xFFFFFFFF.toInt(), victimColor.primaryHex)
        sparks = (0 until 14).map { i ->
            val angle = (i * (360f / 14f)) * (Math.PI / 180.0).toFloat()
            Spark(angle, 0.9f + (i % 3) * 0.45f, palette[i % palette.size], 4f + (i % 2) * 2.5f)
        }
        burstAnimator?.cancel()
        burstAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 340L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                burstFrac = it.animatedValue as Float
                invalidate()
            }
            start()
        }

        // ছোট বোর্ড ঝাঁকুনি
        shakeAnimator?.cancel()
        val amp = resources.displayMetrics.density * 5.5f
        shakeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 230L
            addUpdateListener {
                val f = it.animatedValue as Float
                translationX = sin(f * Math.PI * 5).toFloat() * amp * (1f - f)
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    translationX = 0f
                }
            })
            start()
        }
    }

    fun clearTransientAnimations() {
        activeMovePose = null
        captureReturnPoses = emptyList()
        pendingHoldVictims = emptyList()
        invalidate()
    }

    private fun schedulePulseIfNeeded() {
        if (pulseScheduled || !isAttachedToWindow || visibility != VISIBLE) return
        val st = gameState ?: return
        if (st.phase == TurnPhase.WAITING_MOVE && st.currentSeat.type == SeatType.HUMAN && st.validTokenIds.isNotEmpty()) {
            pulseScheduled = true
            postDelayed(pulseRunnable, 42L)
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(pulseRunnable)
        pulseScheduled = false
        burstAnimator?.cancel()
        shakeAnimator?.cancel()
        translationX = 0f
        clearTransientAnimations()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val size = if (h > 0) min(w, h) else w
        setMeasuredDimension(size, size)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        framePx = (min(width, height) * 0.018f).coerceAtLeast(4f)
        val boardSize = min(width, height) - framePx * 2f
        boardLeft = (width - boardSize) * 0.5f
        boardTop = (height - boardSize) * 0.5f
        cellSize = boardSize / 15f

        // সোনালি বেভেলড ফ্রেম
        rect.set(boardLeft - framePx, boardTop - framePx, boardLeft + boardSize + framePx, boardTop + boardSize + framePx)
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(
            rect.left, rect.top, rect.right, rect.bottom,
            intArrayOf(0xFFFDE68A.toInt(), 0xFFD99B1E.toInt(), 0xFFF5C954.toInt(), 0xFF9A6A10.toInt()),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, framePx * 1.6f, framePx * 1.6f, paint)
        paint.shader = null

        // মূল সাদা বোর্ড
        rect.set(boardLeft, boardTop, boardLeft + boardSize, boardTop + boardSize)
        paint.color = Color.WHITE
        canvas.drawRoundRect(rect, cellSize * 0.16f, cellSize * 0.16f, paint)

        // ১. চারটি রঙিন ইয়ার্ড (সবুজ উপরে-বামে, হলুদ উপরে-ডানে, লাল নিচে-বামে, নীল নিচে-ডানে)
        drawYard(canvas, 0, 9, LudoColor.RED)
        drawYard(canvas, 0, 0, LudoColor.GREEN)
        drawYard(canvas, 9, 0, LudoColor.YELLOW)
        drawYard(canvas, 9, 9, LudoColor.BLUE)

        // ২. মূল ৫২ ঘরের ট্র্যাক
        for (i in MAIN_TRACK.indices) {
            val (c, r) = MAIN_TRACK[i]
            val startColor = LudoColor.entries.firstOrNull { it.startCell == i }
            val fill = when {
                startColor != null -> classicColor(startColor)
                else -> Color.WHITE
            }
            drawCell(canvas, c, r, fill, isColored = startColor != null)
            if (startColor != null) {
                drawStar(canvas, cellCenterX(c.toFloat()), cellCenterY(r.toFloat()), cellSize * 0.30f, Color.WHITE, filled = true)
            } else if (i in LudoRulesEngine.STAR_SAFE_CELLS) {
                drawStar(canvas, cellCenterX(c.toFloat()), cellCenterY(r.toFloat()), cellSize * 0.30f, 0xFF475569.toInt(), filled = false)
            }
        }

        // ৩. রঙিন হোম-স্ট্রেচ ঘর (প্রতিটি রঙের ৫টি ঘর)
        LudoColor.entries.forEach { color ->
            for (p in LudoToken.HOME_STRETCH_START..55) {
                val (c, r) = gridCoordsFor(color, 0, p)
                drawCell(canvas, c.toInt(), r.toInt(), classicColor(color), isColored = true)
            }
        }

        // ৪. কেন্দ্রের বিজয় ত্রিভুজ
        drawCenterHome(canvas)

        // ৫. সব সক্রিয় খেলোয়াড়ের গ্লসি পিন গুটি
        val st = gameState ?: return
        val groups = HashMap<Pair<Int, Int>, MutableList<Pair<Int, LudoToken>>>()
        val deferredTopTokens = mutableListOf<Triple<Int, LudoToken, Pair<Float, Float>>>()
        var deferredMoveDraw: (() -> Unit)? = null

        val holdMap = pendingHoldVictims.associateBy { it.seatIndex to it.tokenId }
        val returnMap = captureReturnPoses.associateBy { it.seatIdx to it.tokenId }
        val mv = activeMovePose

        st.seats.forEachIndexed { seatIdx, seat ->
            if (!seat.isActive) return@forEachIndexed
            seat.tokens.forEach { token ->
                if (mv != null && mv.seatIdx == seatIdx && mv.tokenId == token.id) {
                    val (fc, fr) = gridCoordsFor(seat.color, token.id, mv.fromProgress)
                    val (tc, tr) = gridCoordsFor(seat.color, token.id, mv.toProgress)
                    val gc = fc + (tc - fc) * mv.frac
                    val gr = fr + (tr - fr) * mv.frac
                    val lift = sin(mv.frac * Math.PI).toFloat() * cellSize * mv.arcHeightRatio
                    val scale = 1f + sin(mv.frac * Math.PI).toFloat() * 0.20f
                    val cx = cellCenterX(gc)
                    val cy = cellCenterY(gr)
                    deferredMoveDraw = {
                        drawPinToken(canvas, cx, cy, lift, scale, seat.color, isHighlighted = false, isSafe = false, isFinished = false)
                    }
                    return@forEach
                }

                val ret = returnMap[seatIdx to token.id]
                if (ret != null) {
                    val (fc, fr) = gridCoordsFor(seat.color, token.id, ret.fromProgress)
                    val (tc, tr) = gridCoordsFor(seat.color, token.id, LudoToken.IN_YARD)
                    val gc = fc + (tc - fc) * ret.frac
                    val gr = fr + (tr - fr) * ret.frac
                    val lift = sin(ret.frac * Math.PI).toFloat() * cellSize * 0.65f
                    deferredTopTokens.add(Triple(seatIdx, token, (cellCenterX(gc) to (cellCenterY(gr) - lift))))
                    return@forEach
                }

                val hold = holdMap[seatIdx to token.id]
                val effectiveProgress = hold?.fromProgress ?: token.progress
                val effectiveToken = token.copy(progress = effectiveProgress)
                val (c, r) = gridCoordsFor(seat.color, token.id, effectiveProgress)
                val key = (c * 10).toInt() to (r * 10).toInt()
                groups.getOrPut(key) { mutableListOf() }.add(seatIdx to effectiveToken)
            }
        }

        groups.values.forEach { group ->
            val count = group.size
            group.forEachIndexed { idx, (seatIdx, token) ->
                val seat = st.seats[seatIdx]
                val (gc, gr) = gridCoordsFor(seat.color, token.id, token.progress)
                var cx = cellCenterX(gc)
                var cy = cellCenterY(gr)
                val scale = if (count > 1 && !token.isInYard) {
                    val spread = cellSize * 0.22f
                    val ox = if (idx % 2 == 0) -spread else spread
                    val oy = if (count > 2) (if (idx < 2) -spread * 0.65f else spread * 0.65f) else 0f
                    cx += ox
                    cy += oy
                    0.72f
                } else {
                    1f
                }

                val isHumanTurn = st.phase == TurnPhase.WAITING_MOVE &&
                    seatIdx == st.currentSeatIndex &&
                    seat.type == SeatType.HUMAN
                val isHighlighted = isHumanTurn && token.id in st.validTokenIds
                val isSafe = !token.isInYard && !token.isHome && rulesRef.isSafeProgress(seat.color, token.progress)
                val danceLift = if (isHighlighted) abs(sin(pulsePhase)) * cellSize * 0.22f else 0f

                drawPinToken(
                    canvas = canvas,
                    cx = cx,
                    cy = cy,
                    liftPx = danceLift,
                    scale = scale,
                    color = seat.color,
                    isHighlighted = isHighlighted,
                    isSafe = isSafe,
                    isFinished = token.isHome
                )
            }
        }

        deferredTopTokens.forEach { (seatIdx, _, pos) ->
            drawPinToken(canvas, pos.first, pos.second, 0f, 0.90f, st.seats[seatIdx].color, false, false, false)
        }
        deferredMoveDraw?.invoke()

        // ৬. কাটা পড়ার পার্টিকল বার্স্ট
        if (burstFrac < 1f && sparks.isNotEmpty()) {
            val maxDist = cellSize * 1.65f
            val alpha = ((1f - burstFrac) * 255).toInt().coerceIn(0, 255)
            paint.style = Paint.Style.FILL
            paint.shader = null
            for (s in sparks) {
                val dist = maxDist * s.speed * burstFrac
                val sx = burstX + cos(s.angle) * dist
                val sy = burstY + sin(s.angle) * dist
                paint.color = ColorUtils.setAlphaComponent(s.color, alpha)
                canvas.drawCircle(sx, sy, s.radius * (1f - burstFrac * 0.45f), paint)
            }
        }
    }

    private fun classicColor(color: LudoColor): Int = when (color) {
        LudoColor.RED -> 0xFFD92323.toInt()
        LudoColor.GREEN -> 0xFF1A963A.toInt()
        LudoColor.YELLOW -> 0xFFE5A900.toInt()
        LudoColor.BLUE -> 0xFF1967D2.toInt()
    }

    private fun drawYard(canvas: Canvas, colStart: Int, rowStart: Int, color: LudoColor) {
        val left = boardLeft + colStart * cellSize
        val top = boardTop + rowStart * cellSize
        val sz = 6f * cellSize
        val baseCol = classicColor(color)
        val lightCol = ColorUtils.blendARGB(baseCol, Color.WHITE, 0.16f)

        rect.set(left, top, left + sz, top + sz)
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(left, top, left + sz, top + sz, lightCol, baseCol, Shader.TileMode.CLAMP)
        canvas.drawRect(rect, paint)
        paint.shader = null
        strokePaint.color = 0x55000000
        strokePaint.strokeWidth = 1.6f
        canvas.drawRect(rect, strokePaint)

        // ভেতরের সাদা গোলাকার বাক্স
        rect.inset(cellSize * 0.90f, cellSize * 0.90f)
        paint.color = Color.WHITE
        canvas.drawRoundRect(rect, cellSize * 0.50f, cellSize * 0.50f, paint)

        // ৪টি রঙিন গোলাকার গুটির ঘর (গুটি বের হয়ে গেলে শুধু রঙিন গোলক দেখা যাবে — রেফারেন্সের মতো!)
        for (id in 0..3) {
            val (c, r) = gridCoordsFor(color, id, LudoToken.IN_YARD)
            val cx = cellCenterX(c)
            val cy = cellCenterY(r)
            paint.shader = LinearGradient(
                cx, cy - cellSize * 0.5f, cx, cy + cellSize * 0.5f,
                ColorUtils.blendARGB(baseCol, Color.WHITE, 0.25f), baseCol, Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, cellSize * 0.48f, paint)
            paint.shader = null
            strokePaint.color = ColorUtils.blendARGB(baseCol, Color.BLACK, 0.22f)
            strokePaint.strokeWidth = 1.6f
            canvas.drawCircle(cx, cy, cellSize * 0.48f, strokePaint)
        }
    }

    private fun drawCell(canvas: Canvas, col: Int, row: Int, fillColor: Int, isColored: Boolean) {
        val l = boardLeft + col * cellSize
        val t = boardTop + row * cellSize
        rect.set(l, t, l + cellSize, t + cellSize)
        paint.style = Paint.Style.FILL
        if (isColored) {
            paint.shader = LinearGradient(
                l, t, l + cellSize, t + cellSize,
                ColorUtils.blendARGB(fillColor, Color.WHITE, 0.20f), fillColor, Shader.TileMode.CLAMP
            )
        } else {
            paint.shader = null
            paint.color = fillColor
        }
        canvas.drawRect(rect, paint)
        paint.shader = null
        strokePaint.color = if (isColored) 0x88FFFFFF.toInt() else 0xFFCBD5E1.toInt()
        strokePaint.strokeWidth = 1.4f
        canvas.drawRect(rect, strokePaint)
    }

    private fun drawCenterHome(canvas: Canvas) {
        val l = boardLeft + 6f * cellSize
        val t = boardTop + 6f * cellSize
        val r = l + 3f * cellSize
        val b = t + 3f * cellSize
        val cx = (l + r) * 0.5f
        val cy = (t + b) * 0.5f

        fun tri(x1: Float, y1: Float, x2: Float, y2: Float, col: LudoColor) {
            val base = classicColor(col)
            path.reset()
            path.moveTo(cx, cy)
            path.lineTo(x1, y1)
            path.lineTo(x2, y2)
            path.close()
            paint.style = Paint.Style.FILL
            paint.shader = LinearGradient(x1, y1, cx, cy, ColorUtils.blendARGB(base, Color.WHITE, 0.16f), base, Shader.TileMode.CLAMP)
            canvas.drawPath(path, paint)
            paint.shader = null
            strokePaint.color = Color.WHITE
            strokePaint.strokeWidth = 2.6f
            canvas.drawPath(path, strokePaint)
        }
        tri(l, t, r, t, LudoColor.YELLOW)
        tri(r, t, r, b, LudoColor.BLUE)
        tri(r, b, l, b, LudoColor.RED)
        tri(l, b, l, t, LudoColor.GREEN)
    }

    /**
     * রেফারেন্স ছবির মতো গ্লসি ম্যাপ-পিন আকৃতির গুটি (সিলভার-সাদা টিয়ারড্রপ বডি + ভেতরে রঙিন গ্লসি ডোম)।
     */
    private fun drawPinToken(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        liftPx: Float,
        scale: Float,
        color: LudoColor,
        isHighlighted: Boolean,
        isSafe: Boolean,
        isFinished: Boolean
    ) {
        val headR = cellSize * 0.36f * scale
        val tipY = cy + cellSize * 0.32f * scale - liftPx
        val headCy = tipY - headR * 1.48f
        val baseCol = classicColor(color)

        // ১. বৈধ গুটির সোনালি আভা (নাচার সাথে সাথে জ্বলে)
        if (isHighlighted) {
            val glowR = headR * (1.50f + 0.18f * abs(sin(pulsePhase)))
            paint.style = Paint.Style.FILL
            paint.shader = null
            paint.color = 0x77FDE047
            canvas.drawCircle(cx, cy + cellSize * 0.18f * scale, glowR * 0.72f, paint)
            strokePaint.color = 0xFFFACC15.toInt()
            strokePaint.strokeWidth = 3f
            canvas.drawCircle(cx, cy + cellSize * 0.18f * scale, glowR * 0.65f, strokePaint)
        } else if (isSafe) {
            strokePaint.color = 0xBBFACC15.toInt()
            strokePaint.strokeWidth = 2.2f
            canvas.drawCircle(cx, cy + cellSize * 0.18f * scale, headR * 0.85f, strokePaint)
        }

        // ২. মাটির ছায়া
        val shadowScale = (1f - (liftPx / (cellSize * 2.2f))).coerceIn(0.60f, 1f)
        paint.style = Paint.Style.FILL
        paint.shader = null
        paint.color = ColorUtils.setAlphaComponent(Color.BLACK, (88 * shadowScale).toInt())
        canvas.drawOval(
            cx - headR * 0.72f * shadowScale,
            cy + cellSize * 0.18f * scale,
            cx + headR * 0.72f * shadowScale,
            cy + cellSize * 0.44f * scale,
            paint
        )

        // ৩. পিনের সিলভার-সাদা বাইরের টিয়ারড্রপ বডি
        path.reset()
        path.moveTo(cx, tipY)
        path.cubicTo(
            cx - headR * 1.15f, tipY - headR * 0.80f,
            cx - headR * 1.10f, headCy - headR * 0.60f,
            cx, headCy - headR
        )
        path.cubicTo(
            cx + headR * 1.10f, headCy - headR * 0.60f,
            cx + headR * 1.15f, tipY - headR * 0.80f,
            cx, tipY
        )
        path.close()
        paint.shader = LinearGradient(
            cx - headR, headCy - headR, cx + headR, tipY,
            intArrayOf(0xFFFFFFFF.toInt(), 0xFFE2E8F0.toInt(), 0xFF94A3B8.toInt()),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawPath(path, paint)
        paint.shader = null
        strokePaint.color = 0x99334155.toInt()
        strokePaint.strokeWidth = 1.6f
        canvas.drawPath(path, strokePaint)

        // ৪. ভেতরের রঙিন গ্লসি ডোম
        val domeR = headR * 0.68f
        val light = ColorUtils.blendARGB(baseCol, Color.WHITE, 0.38f)
        val dark = ColorUtils.blendARGB(baseCol, Color.BLACK, 0.25f)
        paint.shader = LinearGradient(
            cx - domeR * 0.6f, headCy - domeR, cx + domeR * 0.6f, headCy + domeR,
            intArrayOf(light, baseCol, dark),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, headCy, domeR, paint)
        paint.shader = null

        // ৫. গ্লস স্পেকুলার হাইলাইট
        paint.color = 0xC8FFFFFF.toInt()
        canvas.drawCircle(cx - domeR * 0.30f, headCy - domeR * 0.32f, domeR * 0.26f, paint)

        // ৬. ফিনিশড গুটিতে সোনালি তারা
        if (isFinished) {
            drawStar(canvas, cx, headCy, domeR * 0.56f, 0xFFFDE047.toInt(), filled = true)
        }
    }

    private fun drawStar(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int, filled: Boolean) {
        path.reset()
        val inner = r * 0.44f
        for (i in 0 until 10) {
            val rad = if (i % 2 == 0) r else inner
            val angle = Math.toRadians((i * 36 - 90).toDouble())
            val x = cx + (cos(angle) * rad).toFloat()
            val y = cy + (sin(angle) * rad).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        paint.shader = null
        if (filled) {
            paint.style = Paint.Style.FILL
            paint.color = color
            canvas.drawPath(path, paint)
        } else {
            strokePaint.color = color
            strokePaint.strokeWidth = 2.2f
            canvas.drawPath(path, strokePaint)
        }
    }

    private fun cellCenterX(col: Float): Float = boardLeft + (col + 0.5f) * cellSize
    private fun cellCenterY(row: Float): Float = boardTop + (row + 0.5f) * cellSize

    private fun gridCoordsFor(color: LudoColor, tokenId: Int, progress: Int): Pair<Float, Float> {
        if (progress == LudoToken.IN_YARD) {
            val base = when (color) {
                LudoColor.RED -> 0f to 9f
                LudoColor.GREEN -> 0f to 0f
                LudoColor.YELLOW -> 9f to 0f
                LudoColor.BLUE -> 9f to 9f
            }
            val off = when (tokenId) {
                0 -> 1.6f to 1.6f
                1 -> 3.4f to 1.6f
                2 -> 1.6f to 3.4f
                else -> 3.4f to 3.4f
            }
            return (base.first + off.first) to (base.second + off.second)
        }
        if (progress in 0..LudoToken.MAX_MAIN_PROGRESS) {
            val idx = (color.startCell + progress) % MAIN_TRACK.size
            val (c, r) = MAIN_TRACK[idx]
            return c.toFloat() to r.toFloat()
        }
        if (progress in LudoToken.HOME_STRETCH_START..55) {
            val step = progress - LudoToken.HOME_STRETCH_START
            return when (color) {
                LudoColor.RED -> 7f to (13f - step)
                LudoColor.GREEN -> (1f + step) to 7f
                LudoColor.YELLOW -> 7f to (1f + step)
                LudoColor.BLUE -> (13f - step) to 7f
            }
        }
        return when (color) {
            LudoColor.RED -> 7f to 8.05f
            LudoColor.GREEN -> 5.95f to 7f
            LudoColor.YELLOW -> 7f to 5.95f
            LudoColor.BLUE -> 8.05f to 7f
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action != MotionEvent.ACTION_UP) return true
        val st = gameState ?: return false
        if (st.phase != TurnPhase.WAITING_MOVE || st.currentSeat.type != SeatType.HUMAN) return false
        if (activeMovePose != null || captureReturnPoses.isNotEmpty()) return false

        val seat = st.currentSeat
        var bestId: Int? = null
        var bestDist = cellSize * 1.25f
        for (id in st.validTokenIds) {
            val token = seat.tokens[id]
            val (c, r) = gridCoordsFor(seat.color, id, token.progress)
            val d = hypot(event.x - cellCenterX(c), event.y - cellCenterY(r))
            if (d < bestDist) {
                bestDist = d
                bestId = id
            }
        }
        if (bestId != null) {
            performClick()
            onTokenTapped?.invoke(bestId)
            return true
        }
        val tappedAny = st.seats.any { s ->
            s.isActive && s.tokens.any { t ->
                val (c, r) = gridCoordsFor(s.color, t.id, t.progress)
                hypot(event.x - cellCenterX(c), event.y - cellCenterY(r)) < cellSize * 0.95f
            }
        }
        if (tappedAny) {
            onInvalidTokenTapped?.invoke()
            return true
        }
        return false
    }

    override fun performClick(): Boolean = super.performClick()

    companion object {
        private val MAIN_TRACK: List<Pair<Int, Int>> = listOf(
            6 to 13, 6 to 12, 6 to 11, 6 to 10, 6 to 9, 5 to 8,
            4 to 8, 3 to 8, 2 to 8, 1 to 8, 0 to 8, 0 to 7, 0 to 6,
            1 to 6, 2 to 6, 3 to 6, 4 to 6, 5 to 6, 6 to 5,
            6 to 4, 6 to 3, 6 to 2, 6 to 1, 6 to 0, 7 to 0, 8 to 0,
            8 to 1, 8 to 2, 8 to 3, 8 to 4, 8 to 5, 9 to 6,
            10 to 6, 11 to 6, 12 to 6, 13 to 6, 14 to 6, 14 to 7, 14 to 8,
            13 to 8, 12 to 8, 11 to 8, 10 to 8, 9 to 8, 8 to 9,
            8 to 10, 8 to 11, 8 to 12, 8 to 13, 8 to 14, 7 to 14, 6 to 14
        )
    }
}

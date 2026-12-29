package com.anas.ai.gaming.ludo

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
import androidx.core.graphics.ColorUtils
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * ক্লাসিক ও প্রিমিয়াম ১৫×১৫ লুডো বোর্ড ভিউ (রিয়ালিস্টিক 3D গুটি ও ধাপে ধাপে হপ অ্যানিমেশনসহ)।
 *
 * - ৫২-ঘরের মূল ট্র্যাক, ৪×৫ হোম-স্ট্রেচ, ৪×৪ ইয়ার্ড, তারকা ও শুরুর নিরাপদ ঘর
 * - `LudoAnimationController` থেকে আসা এক-ঘর-করে হপ পজ ও কাটা-গুটি ইয়ার্ডে ফেরার অ্যানিমেশন
 * - বৈধ গুটির চারপাশে পালসিং হাইলাইট রিং ও নিরাপদ ঘরে সূক্ষ্ম শিল্ড রিং
 * - অবৈধ গুটিতে ট্যাপ করলে `onInvalidTokenTapped` কলব্যাক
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

    // এক-ঘর করে হপ অ্যানিমেশন স্টেট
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

    private var activeMovePose: MovePose? = null
    private var captureReturnPoses: List<ReturnPose> = emptyList()
    private var pendingHoldVictims: List<CapturedTokenRef> = emptyList()

    private var boardLeft = 0f
    private var boardTop = 0f
    private var cellSize = 0f

    private val pulseRunnable = object : Runnable {
        override fun run() {
            pulseScheduled = false
            val st = gameState
            if (isAttachedToWindow && visibility == VISIBLE && st != null &&
                st.phase == TurnPhase.WAITING_MOVE && st.currentSeat.type == SeatType.HUMAN && st.validTokenIds.isNotEmpty()
            ) {
                pulsePhase += 0.16f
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
        arcHeightRatio: Float = 0.48f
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
            postDelayed(pulseRunnable, 45L)
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(pulseRunnable)
        pulseScheduled = false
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

        val pad = width * 0.015f
        val boardSize = min(width, height) - pad * 2f
        boardLeft = (width - boardSize) * 0.5f
        boardTop = (height - boardSize) * 0.5f
        cellSize = boardSize / 15f

        // ক্লাসিক গ্লাস-ফ্রেম বোর্ড ব্যাকগ্রাউন্ড
        rect.set(boardLeft, boardTop, boardLeft + boardSize, boardTop + boardSize)
        paint.style = Paint.Style.FILL
        paint.shader = null
        paint.color = 0xF5FFFFFF.toInt()
        canvas.drawRoundRect(rect, cellSize * 0.65f, cellSize * 0.65f, paint)
        strokePaint.color = 0xCC94A3B8.toInt()
        strokePaint.strokeWidth = 2.5f
        canvas.drawRoundRect(rect, cellSize * 0.65f, cellSize * 0.65f, strokePaint)

        // ১. চারটি ইয়ার্ড (সবুজ উপরে-বামে, হলুদ উপরে-ডানে, লাল নিচে-বামে, নীল নিচে-ডানে)
        drawYard(canvas, 0, 9, LudoColor.RED)
        drawYard(canvas, 0, 0, LudoColor.GREEN)
        drawYard(canvas, 9, 0, LudoColor.YELLOW)
        drawYard(canvas, 9, 9, LudoColor.BLUE)

        // ২. মূল ৫২ ঘরের ট্র্যাক
        for (i in MAIN_TRACK.indices) {
            val (c, r) = MAIN_TRACK[i]
            val fill = when (i) {
                LudoColor.RED.startCell -> LudoColor.RED.softHex
                LudoColor.GREEN.startCell -> LudoColor.GREEN.softHex
                LudoColor.YELLOW.startCell -> LudoColor.YELLOW.softHex
                LudoColor.BLUE.startCell -> LudoColor.BLUE.softHex
                in LudoRulesEngine.STAR_SAFE_CELLS -> 0xFFF3E8FF.toInt()
                else -> 0xFFFFFFFF.toInt()
            }
            drawCell(canvas, c, r, fill)
            if (i in LudoRulesEngine.STAR_SAFE_CELLS) {
                drawStar(canvas, cellCenterX(c.toFloat()), cellCenterY(r.toFloat()), cellSize * 0.30f, 0xFF9333EA.toInt())
            } else if (i in LudoRulesEngine.START_CELLS) {
                val dotColor = LudoColor.entries.first { it.startCell == i }.primaryHex
                drawStar(canvas, cellCenterX(c.toFloat()), cellCenterY(r.toFloat()), cellSize * 0.24f, dotColor)
            }
        }

        // ৩. হোম-স্ট্রেচ রঙিন ঘর
        LudoColor.entries.forEach { color ->
            for (p in LudoToken.HOME_STRETCH_START..55) {
                val (c, r) = gridCoordsFor(color, 0, p)
                drawCell(canvas, c.toInt(), r.toInt(), ColorUtils.setAlphaComponent(color.primaryHex, 128))
            }
        }

        // ৪. কেন্দ্রের বিজয় ত্রিভুজ
        drawCenterHome(canvas)

        // ৫. সব সক্রিয় খেলোয়াড়ের গুটি (হপ অ্যানিমেটিং ও কাটা-ফেরা গুটি উপরে আঁকা হবে)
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
                // ১) চলমান হপ অ্যানিমেশন
                if (mv != null && mv.seatIdx == seatIdx && mv.tokenId == token.id) {
                    val (fc, fr) = gridCoordsFor(seat.color, token.id, mv.fromProgress)
                    val (tc, tr) = gridCoordsFor(seat.color, token.id, mv.toProgress)
                    val gc = fc + (tc - fc) * mv.frac
                    val gr = fr + (tr - fr) * mv.frac
                    val lift = sin(mv.frac * Math.PI).toFloat() * cellSize * mv.arcHeightRatio
                    val scale = 1f + sin(mv.frac * Math.PI).toFloat() * 0.22f
                    val cx = cellCenterX(gc)
                    val cy = cellCenterY(gr)
                    deferredMoveDraw = {
                        drawPawn3D(
                            canvas = canvas,
                            cx = cx,
                            cy = cy,
                            liftPx = lift,
                            scale = scale,
                            color = seat.color,
                            isHighlighted = false,
                            isSafe = false,
                            isFinished = false,
                            isDimmed = false
                        )
                    }
                    return@forEach
                }

                // ২) কাটা পড়ার পর ইয়ার্ডে ফেরার অ্যানিমেশন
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

                // ৩) অ্যাটাকার পৌঁছানো পর্যন্ত ভিকটিম গুটি পুরনো ঘরেই দেখাও (টেলিপোর্ট রোধ)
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
                if (count > 1 && !token.isInYard) {
                    val spread = cellSize * 0.17f
                    val ox = if (idx % 2 == 0) -spread else spread
                    val oy = if (idx < 2) -spread * 0.7f else spread * 0.7f
                    cx += ox
                    cy += oy
                }

                val isHumanTurn = st.phase == TurnPhase.WAITING_MOVE &&
                    seatIdx == st.currentSeatIndex &&
                    seat.type == SeatType.HUMAN
                val isValid = token.id in st.validTokenIds
                val isHighlighted = isHumanTurn && isValid
                val isDimmed = isHumanTurn && !isValid && !token.isHome
                val isSafe = !token.isInYard && !token.isHome && rulesRef.isSafeProgress(seat.color, token.progress)

                drawPawn3D(
                    canvas = canvas,
                    cx = cx,
                    cy = cy,
                    liftPx = 0f,
                    scale = if (count > 1 && !token.isInYard) 0.86f else 1f,
                    color = seat.color,
                    isHighlighted = isHighlighted,
                    isSafe = isSafe,
                    isFinished = token.isHome,
                    isDimmed = isDimmed
                )
            }
        }

        // কাটা-ফেরা গুটিগুলো উপরে আঁকো
        deferredTopTokens.forEach { (seatIdx, _, pos) ->
            drawPawn3D(
                canvas = canvas,
                cx = pos.first,
                cy = pos.second,
                liftPx = 0f,
                scale = 0.92f,
                color = st.seats[seatIdx].color,
                isHighlighted = false,
                isSafe = false,
                isFinished = false,
                isDimmed = false
            )
        }
        // চলমান হপ গুটিটি সবার উপরে আঁকো
        deferredMoveDraw?.invoke()
    }

    private fun drawYard(canvas: Canvas, colStart: Int, rowStart: Int, color: LudoColor) {
        val left = boardLeft + colStart * cellSize
        val top = boardTop + rowStart * cellSize
        val sz = 6f * cellSize
        rect.set(left + 2f, top + 2f, left + sz - 2f, top + sz - 2f)
        paint.style = Paint.Style.FILL
        paint.shader = null
        paint.color = ColorUtils.setAlphaComponent(color.primaryHex, 52)
        canvas.drawRoundRect(rect, cellSize * 0.55f, cellSize * 0.55f, paint)
        strokePaint.color = ColorUtils.setAlphaComponent(color.primaryHex, 190)
        strokePaint.strokeWidth = 2.5f
        canvas.drawRoundRect(rect, cellSize * 0.55f, cellSize * 0.55f, strokePaint)

        rect.inset(cellSize * 0.85f, cellSize * 0.85f)
        paint.color = 0xF5FFFFFF.toInt()
        canvas.drawRoundRect(rect, cellSize * 0.42f, cellSize * 0.42f, paint)

        for (id in 0..3) {
            val (c, r) = gridCoordsFor(color, id, LudoToken.IN_YARD)
            val cx = cellCenterX(c)
            val cy = cellCenterY(r)
            paint.color = color.softHex
            canvas.drawCircle(cx, cy, cellSize * 0.45f, paint)
            strokePaint.color = ColorUtils.setAlphaComponent(color.primaryHex, 165)
            strokePaint.strokeWidth = 2f
            canvas.drawCircle(cx, cy, cellSize * 0.45f, strokePaint)
        }
    }

    private fun drawCell(canvas: Canvas, col: Int, row: Int, fillColor: Int) {
        val l = boardLeft + col * cellSize
        val t = boardTop + row * cellSize
        rect.set(l + 1f, t + 1f, l + cellSize - 1f, t + cellSize - 1f)
        paint.style = Paint.Style.FILL
        paint.shader = null
        paint.color = fillColor
        canvas.drawRoundRect(rect, cellSize * 0.14f, cellSize * 0.14f, paint)
        strokePaint.color = 0x667C8CA8
        strokePaint.strokeWidth = 1f
        canvas.drawRoundRect(rect, cellSize * 0.14f, cellSize * 0.14f, strokePaint)
    }

    private fun drawCenterHome(canvas: Canvas) {
        val l = boardLeft + 6f * cellSize
        val t = boardTop + 6f * cellSize
        val r = l + 3f * cellSize
        val b = t + 3f * cellSize
        val cx = (l + r) * 0.5f
        val cy = (t + b) * 0.5f

        fun tri(x1: Float, y1: Float, x2: Float, y2: Float, col: Int) {
            path.reset()
            path.moveTo(cx, cy)
            path.lineTo(x1, y1)
            path.lineTo(x2, y2)
            path.close()
            paint.style = Paint.Style.FILL
            paint.shader = null
            paint.color = ColorUtils.setAlphaComponent(col, 215)
            canvas.drawPath(path, paint)
        }
        tri(l, t, r, t, LudoColor.YELLOW.primaryHex)
        tri(r, t, r, b, LudoColor.BLUE.primaryHex)
        tri(r, b, l, b, LudoColor.RED.primaryHex)
        tri(l, b, l, t, LudoColor.GREEN.primaryHex)

        drawStar(canvas, cx, cy, cellSize * 0.48f, Color.WHITE)
    }

    /** রিয়ালিস্টিক 3D লুডো পন/গুটি (মাটির ছায়া, ধাতব বেস রিং, গ্রেডিয়েন্ট বডি ও গ্লসি ডোম)। */
    private fun drawPawn3D(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        liftPx: Float,
        scale: Float,
        color: LudoColor,
        isHighlighted: Boolean,
        isSafe: Boolean,
        isFinished: Boolean,
        isDimmed: Boolean
    ) {
        val baseR = cellSize * 0.36f * scale
        val drawY = cy - liftPx
        val alpha = if (isDimmed) 125 else 255

        // পালসিং হাইলাইট রিং (শুধু বৈধ মানুষের গুটি)
        if (isHighlighted) {
            val pr = baseR * (1.34f + 0.20f * sin(pulsePhase))
            paint.style = Paint.Style.FILL
            paint.shader = null
            paint.color = ColorUtils.setAlphaComponent(color.primaryHex, 90)
            canvas.drawCircle(cx, cy, pr, paint)
            strokePaint.color = Color.WHITE
            strokePaint.strokeWidth = 3f
            canvas.drawCircle(cx, cy, pr, strokePaint)
        } else if (isSafe) {
            strokePaint.color = ColorUtils.setAlphaComponent(0xFF0D9488.toInt(), 180)
            strokePaint.strokeWidth = 2.4f
            canvas.drawCircle(cx, drawY, baseR * 1.15f, strokePaint)
        }

        // ১. মাটির ছায়া (হপ করার সময় ছায়া বড় ও হালকা হয়)
        val shadowScale = (1f - (liftPx / (cellSize * 2.2f))).coerceIn(0.65f, 1f)
        paint.style = Paint.Style.FILL
        paint.shader = null
        paint.color = ColorUtils.setAlphaComponent(Color.BLACK, (78 * shadowScale).toInt())
        canvas.drawOval(
            cx - baseR * 0.92f * shadowScale,
            cy + baseR * 0.16f,
            cx + baseR * 0.92f * shadowScale,
            cy + baseR * 0.62f * shadowScale,
            paint
        )

        val dark = ColorUtils.blendARGB(color.primaryHex, Color.BLACK, 0.32f)
        val light = ColorUtils.blendARGB(color.primaryHex, Color.WHITE, 0.38f)

        // ২. পনের বেস ডিস্ক
        paint.color = ColorUtils.setAlphaComponent(dark, alpha)
        canvas.drawCircle(cx, drawY + baseR * 0.10f, baseR * 0.98f, paint)
        strokePaint.color = ColorUtils.setAlphaComponent(Color.WHITE, alpha)
        strokePaint.strokeWidth = 2.2f
        canvas.drawCircle(cx, drawY + baseR * 0.10f, baseR * 0.98f, strokePaint)

        // ৩. 3D গ্রেডিয়েন্ট বডি / ডোম
        paint.shader = LinearGradient(
            cx - baseR * 0.6f, drawY - baseR * 0.85f,
            cx + baseR * 0.6f, drawY + baseR * 0.65f,
            intArrayOf(
                ColorUtils.setAlphaComponent(light, alpha),
                ColorUtils.setAlphaComponent(color.primaryHex, alpha),
                ColorUtils.setAlphaComponent(dark, alpha)
            ),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, drawY - baseR * 0.10f, baseR * 0.84f, paint)
        paint.shader = null

        // ৪. উপরের স্পেকুলার গ্লস
        paint.color = ColorUtils.setAlphaComponent(Color.WHITE, if (isDimmed) 80 else 185)
        canvas.drawCircle(cx - baseR * 0.24f, drawY - baseR * 0.34f, baseR * 0.25f, paint)

        // ৫. ফিনিশড গুটিতে ছোট সোনালি তারা
        if (isFinished) {
            drawStar(canvas, cx, drawY - baseR * 0.08f, baseR * 0.44f, 0xFFFDE047.toInt())
        }
    }

    private fun drawStar(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        path.reset()
        val inner = r * 0.46f
        for (i in 0 until 10) {
            val rad = if (i % 2 == 0) r else inner
            val angle = Math.toRadians((i * 36 - 90).toDouble())
            val x = cx + (cos(angle) * rad).toFloat()
            val y = cy + (sin(angle) * rad).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        paint.style = Paint.Style.FILL
        paint.shader = null
        paint.color = color
        canvas.drawPath(path, paint)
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
        var bestDist = cellSize * 1.15f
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
        // অবৈধ গুটিতে ট্যাপ হলে সফট ফিডব্যাক
        val tappedAny = st.seats.any { s ->
            s.isActive && s.tokens.any { t ->
                val (c, r) = gridCoordsFor(s.color, t.id, t.progress)
                hypot(event.x - cellCenterX(c), event.y - cellCenterY(r)) < cellSize * 0.9f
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

package com.anas.ai.gaming.ludo

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import androidx.core.graphics.ColorUtils
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * আকাশি-গোলাপি গ্লাস স্টাইলের হালকা ও স্মুথ ১৫×১৫ লুডো বোর্ড ভিউ।
 * - ৫২-ঘরের মূল ট্র্যাক, ৪×৫ হোম-স্ট্রেচ, ৪×৪ ইয়ার্ড, তারকা ও শুরুর নিরাপদ ঘর
 * - বৈধ গুটির চারপাশে পালসিং হাইলাইট রিং ও সরাসরি ট্যাপ সিলেকশন
 * - গুটি চলার স্মুথ অ্যানিমেশন ও একই ঘরে একাধিক গুটি হলে সুন্দর অফসেট
 */
class LudoBoardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var onTokenTapped: ((Int) -> Unit)? = null

    private var gameState: LudoGameState? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rect = RectF()
    private val path = Path()

    private var pulsePhase = 0f
    private var pulseScheduled = false

    // গুটি সরানোর অ্যানিমেশন ডেটা
    private var animSeatIdx = -1
    private var animTokenId = -1
    private var animFromX = 0f
    private var animFromY = 0f
    private var animToX = 0f
    private var animToY = 0f
    private var animFrac = 1f
    private var moveAnimator: ValueAnimator? = null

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
                pulsePhase += 0.14f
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

    fun animateTokenMove(seatIdx: Int, tokenId: Int, fromProgress: Int, toProgress: Int) {
        val st = gameState ?: return
        val color = st.seats[seatIdx].color
        val (fc, fr) = gridCoordsFor(color, tokenId, fromProgress)
        val (tc, tr) = gridCoordsFor(color, tokenId, toProgress)
        animSeatIdx = seatIdx
        animTokenId = tokenId
        animFromX = fc
        animFromY = fr
        animToX = tc
        animToY = tr
        moveAnimator?.cancel()
        moveAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 320L
            interpolator = OvershootInterpolator(0.8f)
            addUpdateListener {
                animFrac = it.animatedValue as Float
                invalidate()
            }
            start()
        }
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
        moveAnimator?.cancel()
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

        val pad = width * 0.02f
        val boardSize = min(width, height) - pad * 2f
        boardLeft = (width - boardSize) * 0.5f
        boardTop = (height - boardSize) * 0.5f
        cellSize = boardSize / 15f

        // গ্লাস বোর্ড ব্যাকগ্রাউন্ড
        rect.set(boardLeft, boardTop, boardLeft + boardSize, boardTop + boardSize)
        paint.style = Paint.Style.FILL
        paint.color = 0xE6FFFFFF.toInt()
        canvas.drawRoundRect(rect, cellSize * 0.7f, cellSize * 0.7f, paint)
        strokePaint.color = 0xAAFFFFFF.toInt()
        strokePaint.strokeWidth = 3f
        canvas.drawRoundRect(rect, cellSize * 0.7f, cellSize * 0.7f, strokePaint)

        // ১. চারটি ইয়ার্ড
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
                else -> 0xCCFFFFFF.toInt()
            }
            drawCell(canvas, c, r, fill)
            if (i in LudoRulesEngine.STAR_SAFE_CELLS) {
                drawStar(canvas, cellCenterX(c.toFloat()), cellCenterY(r.toFloat()), cellSize * 0.30f, 0xFF9333EA.toInt())
            } else if (i in LudoRulesEngine.START_CELLS) {
                val dotColor = LudoColor.entries.first { it.startCell == i }.primaryHex
                drawStar(canvas, cellCenterX(c.toFloat()), cellCenterY(r.toFloat()), cellSize * 0.24f, dotColor)
            }
        }

        // ৩. হোম-স্ট্রেচ রঙিন ঘর (প্রতিটি রঙের ৫টি ঘর)
        LudoColor.entries.forEach { color ->
            for (p in LudoToken.HOME_STRETCH_START..55) {
                val (c, r) = gridCoordsFor(color, 0, p)
                drawCell(canvas, c.toInt(), r.toInt(), ColorUtils.setAlphaComponent(color.primaryHex, 115))
            }
        }

        // ৪. কেন্দ্রের বিজয় ত্রিভুজ
        drawCenterHome(canvas)

        // ৫. সব সক্রিয় খেলোয়াড়ের গুটি
        val st = gameState ?: return
        val groups = HashMap<Pair<Int, Int>, MutableList<Pair<Int, LudoToken>>>()
        st.seats.forEachIndexed { seatIdx, seat ->
            if (!seat.isActive) return@forEachIndexed
            seat.tokens.forEach { token ->
                val (c, r) = gridCoordsFor(seat.color, token.id, token.progress)
                val key = (c * 10).toInt() to (r * 10).toInt()
                groups.getOrPut(key) { mutableListOf() }.add(seatIdx to token)
            }
        }

        groups.values.forEach { group ->
            val count = group.size
            group.forEachIndexed { idx, (seatIdx, token) ->
                val seat = st.seats[seatIdx]
                val isAnimating = seatIdx == animSeatIdx && token.id == animTokenId && animFrac < 1f
                val (gc, gr) = if (isAnimating) {
                    (animFromX + (animToX - animFromX) * animFrac) to (animFromY + (animToY - animFromY) * animFrac)
                } else {
                    gridCoordsFor(seat.color, token.id, token.progress)
                }

                var cx = cellCenterX(gc)
                var cy = cellCenterY(gr)
                if (count > 1 && !token.isInYard && !isAnimating) {
                    val spread = cellSize * 0.16f
                    val ox = if (idx % 2 == 0) -spread else spread
                    val oy = if (idx < 2) -spread * 0.7f else spread * 0.7f
                    cx += ox
                    cy += oy
                }
                if (isAnimating) {
                    cy -= sin(animFrac * Math.PI).toFloat() * cellSize * 0.35f
                }

                val isHighlighted = st.phase == TurnPhase.WAITING_MOVE &&
                    seatIdx == st.currentSeatIndex &&
                    token.id in st.validTokenIds &&
                    seat.type == SeatType.HUMAN

                drawToken(canvas, cx, cy, seat.color, isHighlighted)
            }
        }
    }

    private fun drawYard(canvas: Canvas, colStart: Int, rowStart: Int, color: LudoColor) {
        val left = boardLeft + colStart * cellSize
        val top = boardTop + rowStart * cellSize
        val sz = 6f * cellSize
        rect.set(left + 3f, top + 3f, left + sz - 3f, top + sz - 3f)
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(color.primaryHex, 42)
        canvas.drawRoundRect(rect, cellSize * 0.6f, cellSize * 0.6f, paint)
        strokePaint.color = ColorUtils.setAlphaComponent(color.primaryHex, 170)
        strokePaint.strokeWidth = 2.5f
        canvas.drawRoundRect(rect, cellSize * 0.6f, cellSize * 0.6f, strokePaint)

        // ভেতরের সাদা বাক্স
        rect.inset(cellSize * 0.85f, cellSize * 0.85f)
        paint.color = 0xE6FFFFFF.toInt()
        canvas.drawRoundRect(rect, cellSize * 0.45f, cellSize * 0.45f, paint)

        // ৪টি গুটি রাখার স্লট
        for (id in 0..3) {
            val (c, r) = gridCoordsFor(color, id, LudoToken.IN_YARD)
            val cx = cellCenterX(c)
            val cy = cellCenterY(r)
            paint.color = color.softHex
            canvas.drawCircle(cx, cy, cellSize * 0.44f, paint)
            strokePaint.color = ColorUtils.setAlphaComponent(color.primaryHex, 150)
            strokePaint.strokeWidth = 2f
            canvas.drawCircle(cx, cy, cellSize * 0.44f, strokePaint)
        }
    }

    private fun drawCell(canvas: Canvas, col: Int, row: Int, fillColor: Int) {
        val l = boardLeft + col * cellSize
        val t = boardTop + row * cellSize
        rect.set(l + 1f, t + 1f, l + cellSize - 1f, t + cellSize - 1f)
        paint.style = Paint.Style.FILL
        paint.color = fillColor
        canvas.drawRoundRect(rect, cellSize * 0.14f, cellSize * 0.14f, paint)
        strokePaint.color = 0x557C8CA8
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
            paint.color = ColorUtils.setAlphaComponent(col, 200)
            canvas.drawPath(path, paint)
        }
        tri(l, t, r, t, LudoColor.YELLOW.primaryHex)
        tri(r, t, r, b, LudoColor.BLUE.primaryHex)
        tri(r, b, l, b, LudoColor.RED.primaryHex)
        tri(l, b, l, t, LudoColor.GREEN.primaryHex)

        drawStar(canvas, cx, cy, cellSize * 0.48f, Color.WHITE)
    }

    private fun drawToken(canvas: Canvas, cx: Float, cy: Float, color: LudoColor, highlight: Boolean) {
        val r = cellSize * 0.34f
        if (highlight) {
            val pr = r * (1.35f + 0.18f * sin(pulsePhase))
            paint.style = Paint.Style.FILL
            paint.color = ColorUtils.setAlphaComponent(color.primaryHex, 95)
            canvas.drawCircle(cx, cy, pr, paint)
            strokePaint.color = Color.WHITE
            strokePaint.strokeWidth = 3f
            canvas.drawCircle(cx, cy, pr, strokePaint)
        }
        // ছায়া
        paint.style = Paint.Style.FILL
        paint.color = 0x33000000
        canvas.drawCircle(cx, cy + r * 0.18f, r * 0.96f, paint)
        // মূল গুটি
        paint.color = color.primaryHex
        canvas.drawCircle(cx, cy, r, paint)
        // সাদা রিম ও গ্লস
        strokePaint.color = Color.WHITE
        strokePaint.strokeWidth = 2.6f
        canvas.drawCircle(cx, cy, r, strokePaint)
        paint.color = 0x88FFFFFF.toInt()
        canvas.drawCircle(cx - r * 0.25f, cy - r * 0.28f, r * 0.28f, paint)
    }

    private fun drawStar(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        path.reset()
        val inner = r * 0.46f
        for (i in 0 until 10) {
            val rad = if (i % 2 == 0) r else inner
            val angle = Math.toRadians((i * 36 - 90).toDouble())
            val x = cx + (Math.cos(angle) * rad).toFloat()
            val y = cy + (Math.sin(angle) * rad).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        paint.style = Paint.Style.FILL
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
            val step = progress - LudoToken.HOME_STRETCH_START // 0..4
            return when (color) {
                LudoColor.RED -> 7f to (13f - step)
                LudoColor.GREEN -> (1f + step) to 7f
                LudoColor.YELLOW -> 7f to (1f + step)
                LudoColor.BLUE -> (13f - step) to 7f
            }
        }
        // হোম (56)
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
        return false
    }

    override fun performClick(): Boolean = super.performClick()

    companion object {
        // ঘড়ির কাঁটার ক্রমে ৫২ ঘরের মূল ট্র্যাক: 0=RED শুরু, 13=GREEN শুরু, 26=YELLOW শুরু, 39=BLUE শুরু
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

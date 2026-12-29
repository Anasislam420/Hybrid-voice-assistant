package com.anas.ai.gaming.ludo

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import kotlin.math.cos
import kotlin.math.sin

/**
 * ঐতিহ্যবাহী প্লেয়ার-সাইড টোকেন সিলেকশন প্যানেল।
 *
 * - প্রতিটি সক্রিয় খেলোয়াড়ের প্রোফাইলের পাশেই তার ৪টি আলাদাভাবে ট্যাপযোগ্য 3D গুটি দেখায়।
 * - বোর্ডের সাথে হুবহু একই অথরিটেটিভ `LudoGameState` থেকে স্টেট (`HOME`, `ACTIVE`, `SAFE`, `FINISHED`, `DISABLED`) নেয়।
 * - শুধু সক্রিয় মানুষের চালের বৈধ গুটিগুলো পালস/গ্লো করে এবং নির্বাচনযোগ্য থাকে;
 *   প্রতিপক্ষের বা অবৈধ গুটিতে চাপলে `onInvalidTap()` কলব্যাক দেয়।
 */
class LudoPlayerPanelView(
    context: Context,
    val seatColor: LudoColor,
    private val rules: LudoRulesEngine,
    private val onTokenSelected: (seatIdx: Int, tokenId: Int) -> Unit,
    private val onInvalidTap: () -> Unit
) : LinearLayout(context) {

    private val tvName: TextView
    private val tvMeta: TextView
    private val tokenChips: List<TokenChipView>
    private var pulseAnimators = mutableListOf<ObjectAnimator>()

    private var boundSeatIndex: Int = seatColor.seatIndex
    private var canSelectMask = BooleanArray(4)

    init {
        orientation = VERTICAL
        setPadding(dp(8), dp(6), dp(8), dp(6))

        val headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val dot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(seatColor.primaryHex)
                setStroke(dp(1), Color.WHITE)
            }
        }
        tvName = TextView(context).apply {
            setTextColor(0xFF1C2140.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            setPadding(dp(5), 0, dp(4), 0)
        }
        tvMeta = TextView(context).apply {
            setTextColor(0xFF475569.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        headerRow.addView(dot, LayoutParams(dp(10), dp(10)))
        headerRow.addView(tvName, LayoutParams(0, -2, 1f))
        headerRow.addView(tvMeta)
        addView(headerRow, LayoutParams(-1, -2))

        val tokenRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER
        }
        tokenChips = (0..3).map { tokenId ->
            TokenChipView(context, seatColor).apply {
                contentDescription = "${seatColor.labelBn} গুটি ${tokenId + 1}"
                setOnClickListener {
                    if (canSelectMask[tokenId]) {
                        animate().cancel()
                        scaleX = 0.82f
                        scaleY = 0.82f
                        animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
                        onTokenSelected(boundSeatIndex, tokenId)
                    } else {
                        onInvalidTap()
                    }
                }
            }
        }
        tokenChips.forEachIndexed { idx, chip ->
            tokenRow.addView(
                chip,
                LayoutParams(0, dp(36), 1f).apply {
                    marginEnd = if (idx < 3) dp(3) else 0
                }
            )
        }
        addView(tokenRow, LayoutParams(-1, -2).apply { topMargin = dp(4) })
    }

    fun bind(state: LudoGameState, seatIdx: Int, interactionLocked: Boolean) {
        boundSeatIndex = seatIdx
        val seat = state.seats[seatIdx]
        val isCurrent = state.phase != TurnPhase.GAME_OVER && state.currentSeatIndex == seatIdx
        val isHumanTurn = isCurrent && seat.type == SeatType.HUMAN
        val isWaitingMove = state.phase == TurnPhase.WAITING_MOVE && !interactionLocked

        tvName.text = seat.displayName
        val roleIcon = if (seat.type == SeatType.AI) "AI" else "👤"
        val rankTag = seat.finishedRank?.let { " • #$it" } ?: ""
        tvMeta.text = "$roleIcon ${seat.finishedCount}/4$rankTag"
        tvMeta.setTextColor(if (isCurrent) seat.color.primaryHex else 0xFF64748B.toInt())

        background = GradientDrawable().apply {
            setColor(if (isCurrent) ColorUtils.setAlphaComponent(seat.color.softHex, 240) else 0xD9FFFFFF.toInt())
            cornerRadius = dpf(14f)
            setStroke(
                dp(if (isCurrent) 2 else 1),
                if (isCurrent) seat.color.primaryHex else ColorUtils.setAlphaComponent(seat.color.primaryHex, 100)
            )
        }

        stopPulses()
        seat.tokens.forEach { token ->
            val isValid = isHumanTurn && isWaitingMove && token.id in state.validTokenIds
            canSelectMask[token.id] = isValid
            val displayState = LudoTokenAnimator.displayStateOf(
                token = token,
                color = seat.color,
                rules = rules,
                isCurrentTurn = isCurrent,
                isWaitingMove = isWaitingMove,
                isHumanTurn = isHumanTurn,
                isValidToken = isValid
            )
            val chip = tokenChips[token.id]
            chip.updateVisual(displayState, selectable = isValid)
            if (isValid) {
                val anim = ObjectAnimator.ofFloat(chip, View.SCALE_X, 1f, 1.14f).apply {
                    duration = 520L
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    addUpdateListener { chip.scaleY = it.animatedValue as Float }
                    start()
                }
                pulseAnimators.add(anim)
            } else {
                chip.scaleX = 1f
                chip.scaleY = 1f
            }
        }
    }

    private fun stopPulses() {
        pulseAnimators.forEach { it.cancel() }
        pulseAnimators.clear()
    }

    override fun onDetachedFromWindow() {
        stopPulses()
        super.onDetachedFromWindow()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun dpf(v: Float): Float = v * resources.displayMetrics.density

    /** প্রোফাইল প্যানেলের ভেতরের একটি ছোট 3D টোকেন আইকন। */
    private class TokenChipView(
        context: Context,
        private val color: LudoColor
    ) : View(context) {

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val path = Path()
        private var state: LudoTokenDisplayState = LudoTokenDisplayState.HOME
        private var selectable = false

        fun updateVisual(newState: LudoTokenDisplayState, selectable: Boolean) {
            this.state = newState
            this.selectable = selectable
            isEnabled = true // অবৈধ ট্যাপে সফট ফিডব্যাক দেওয়ার জন্য ক্লিক সক্রিয় রাখো
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width * 0.5f
            val cy = height * 0.5f
            val r = (minOf(width, height) * 0.34f).coerceAtLeast(8f)

            if (selectable) {
                paint.style = Paint.Style.FILL
                paint.shader = null
                paint.color = ColorUtils.setAlphaComponent(color.primaryHex, 75)
                canvas.drawCircle(cx, cy, r * 1.38f, paint)
                stroke.color = color.primaryHex
                stroke.strokeWidth = 2.6f
                canvas.drawCircle(cx, cy, r * 1.28f, stroke)
            }

            when (state) {
                LudoTokenDisplayState.HOME -> {
                    paint.style = Paint.Style.FILL
                    paint.shader = null
                    paint.color = color.softHex
                    canvas.drawCircle(cx, cy, r, paint)
                    stroke.color = color.primaryHex
                    stroke.strokeWidth = 2.4f
                    canvas.drawCircle(cx, cy, r, stroke)
                    // ঘরের ভেতর ছোট ডট
                    paint.color = ColorUtils.setAlphaComponent(color.primaryHex, 150)
                    canvas.drawCircle(cx, cy, r * 0.34f, paint)
                }
                LudoTokenDisplayState.ACTIVE -> drawMiniPawn3D(canvas, cx, cy, r, alpha = 255)
                LudoTokenDisplayState.SAFE -> {
                    stroke.color = 0xFF0D9488.toInt()
                    stroke.strokeWidth = 2.8f
                    canvas.drawCircle(cx, cy, r * 1.18f, stroke)
                    drawMiniPawn3D(canvas, cx, cy, r, alpha = 255)
                }
                LudoTokenDisplayState.FINISHED -> {
                    drawMiniPawn3D(canvas, cx, cy, r, alpha = 255)
                    drawStar(canvas, cx, cy, r * 0.55f, 0xFFFDE047.toInt())
                }
                LudoTokenDisplayState.DISABLED -> drawMiniPawn3D(canvas, cx, cy, r, alpha = 105)
            }
        }

        private fun drawMiniPawn3D(canvas: Canvas, cx: Float, cy: Float, r: Float, alpha: Int) {
            val dark = ColorUtils.blendARGB(color.primaryHex, Color.BLACK, 0.30f)
            val light = ColorUtils.blendARGB(color.primaryHex, Color.WHITE, 0.38f)
            paint.style = Paint.Style.FILL
            paint.shader = LinearGradient(
                cx - r * 0.6f, cy - r * 0.8f, cx + r * 0.6f, cy + r * 0.8f,
                intArrayOf(
                    ColorUtils.setAlphaComponent(light, alpha),
                    ColorUtils.setAlphaComponent(color.primaryHex, alpha),
                    ColorUtils.setAlphaComponent(dark, alpha)
                ),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, r, paint)
            paint.shader = null
            stroke.color = ColorUtils.setAlphaComponent(Color.WHITE, alpha)
            stroke.strokeWidth = 2f
            canvas.drawCircle(cx, cy, r, stroke)
            paint.color = ColorUtils.setAlphaComponent(Color.WHITE, if (alpha < 200) 70 else 175)
            canvas.drawCircle(cx - r * 0.28f, cy - r * 0.28f, r * 0.26f, paint)
        }

        private fun drawStar(canvas: Canvas, cx: Float, cy: Float, r: Float, col: Int) {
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
            paint.color = col
            canvas.drawPath(path, paint)
        }
    }
}

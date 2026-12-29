package com.anas.ai.gaming.ludo

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.anas.ai.core.Personality
import com.anas.ai.ui.design.PersonalityAvatarHelper
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * রেফারেন্স ছবি অনুযায়ী কোণার প্লেয়ার প্যানেল (পুরনো ৪টি গোল বিন্দু সরানো হয়েছে)।
 *
 * লেআউট:
 * - বামে: গাঢ় নেভি ও সোনালি বর্ডারের ছক্কার ঘর (শুধু যার দান, তার ঘরেই সাদা 3D ছক্কা দেখাবে; মানুষ ট্যাপ করে চালবে)।
 * - ডানে: আসল ছবি/অ্যাভাটার (AI হলে `PersonalityAvatarHelper`, মানুষ হলে Google ফটো বা রঙিন ইনিশিয়াল)।
 * - নিচে: সাদা বোল্ড নাম।
 * - সক্রিয় দানে পুরো প্যানেলে উজ্জ্বল সোনালি আভা।
 */
class LudoPlayerPanelView(
    context: Context,
    val seatColor: LudoColor,
    private val isPrimaryHuman: Boolean = false,
    private val onDiceTapped: () -> Unit
) : FrameLayout(context) {

    private val glowView: View
    private val cardLayout: LinearLayout
    private val diceSlot: FrameLayout
    val diceView: LudoDiceView
    private val avatarImg: ImageView
    private val avatarInitial: TextView
    private val tvName: TextView
    private var pulseAnim: ObjectAnimator? = null
    private var loadedPhotoUrl: String? = null
    private val imgScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var canRollNow = false

    init {
        clipChildren = false
        clipToPadding = false

        // সক্রিয় চালের সোনালি বাইরের আভা
        glowView = View(context).apply {
            background = GradientDrawable().apply {
                setColor(0x55FFD866)
                cornerRadius = dpf(18f)
            }
            visibility = GONE
        }
        addView(glowView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
            setMargins(dp(0), dp(0), dp(0), dp(0))
        })

        cardLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), dp(7), dp(8), dp(5))
            background = makeCardBg(isActive = false)
        }

        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        // বামে ছক্কার ঘর
        val boxSize = dp(48)
        diceSlot = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                setColor(0xFF051332.toInt())
                cornerRadius = dpf(11f)
                setStroke(dp(2), 0xFFF4C44E.toInt())
            }
            setOnClickListener {
                if (canRollNow) onDiceTapped()
            }
        }
        diceView = LudoDiceView(context).apply {
            visibility = INVISIBLE
            setOnClickListener {
                if (canRollNow) onDiceTapped()
            }
        }
        diceSlot.addView(diceView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
            setMargins(dp(3), dp(3), dp(3), dp(3))
        })

        // ডানে ছবি / অ্যাভাটার
        val avatarBox = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                setColor(classicBgColor(seatColor))
                cornerRadius = dpf(11f)
                setStroke(dp(2), 0xFFF4C44E.toInt())
            }
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dpf(11f))
                }
            }
            clipToOutline = true
        }
        avatarInitial = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        avatarImg = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = GONE
        }
        avatarBox.addView(avatarInitial, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        avatarBox.addView(avatarImg, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        topRow.addView(diceSlot, LinearLayout.LayoutParams(boxSize, boxSize).apply { marginEnd = dp(8) })
        topRow.addView(avatarBox, LinearLayout.LayoutParams(boxSize, boxSize))

        tvName = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
            maxLines = 1
        }

        cardLayout.addView(topRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        cardLayout.addView(tvName, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(4)
        })

        addView(cardLayout, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(4), dp(4), dp(4), dp(4))
        })
    }

    fun bind(state: LudoGameState, seatIdx: Int, interactionLocked: Boolean) {
        val seat = state.seats[seatIdx]
        val isActive = state.phase != TurnPhase.GAME_OVER && state.currentSeatIndex == seatIdx
        val showDice = isActive
        canRollNow = isActive && seat.type == SeatType.HUMAN && state.phase == TurnPhase.WAITING_ROLL && !interactionLocked

        tvName.text = seat.displayName
        avatarInitial.text = seat.displayName.trim().take(2).ifEmpty { seatColor.labelBn.take(2) }
        bindAvatar(seat)

        diceView.visibility = if (showDice) VISIBLE else INVISIBLE
        if (showDice) {
            state.lastDice?.let { if (!interactionLocked) diceView.diceValue = it }
        }
        diceSlot.alpha = if (showDice) 1f else 0.72f
        cardLayout.background = makeCardBg(isActive)
        glowView.visibility = if (isActive) VISIBLE else GONE

        if (canRollNow) {
            startDicePulse()
        } else {
            stopDicePulse()
        }
    }

    private fun bindAvatar(seat: LudoSeat) {
        if (seat.type == SeatType.AI && seat.personalityKey != null) {
            val p = Personality.fromKey(seat.personalityKey)
            val meta = PersonalityAvatarHelper.metaFor(p)
            avatarImg.setImageResource(meta.avatarResId)
            avatarImg.visibility = VISIBLE
            avatarInitial.visibility = GONE
            return
        }
        if (seat.type == SeatType.HUMAN && isPrimaryHuman) {
            val url = runCatching { FirebaseAuth.getInstance().currentUser?.photoUrl?.toString() }.getOrNull()
            if (!url.isNullOrBlank() && url != loadedPhotoUrl) {
                loadedPhotoUrl = url
                imgScope.launch {
                    val bmp = loadBitmapSafely(url)
                    if (bmp != null) {
                        avatarImg.setImageBitmap(bmp)
                        avatarImg.visibility = VISIBLE
                        avatarInitial.visibility = GONE
                    }
                }
            }
            if (loadedPhotoUrl == null) {
                avatarImg.visibility = GONE
                avatarInitial.visibility = VISIBLE
            }
        } else {
            avatarImg.visibility = GONE
            avatarInitial.visibility = VISIBLE
        }
    }

    private suspend fun loadBitmapSafely(urlStr: String): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 4000
                readTimeout = 4000
            }
            conn.inputStream.use { BitmapFactory.decodeStream(it) }
        }.getOrNull()
    }

    private fun startDicePulse() {
        if (pulseAnim?.isRunning == true) return
        pulseAnim = ObjectAnimator.ofFloat(diceView, View.ALPHA, 1f, 0.72f).apply {
            duration = 520L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            start()
        }
    }

    private fun stopDicePulse() {
        pulseAnim?.cancel()
        pulseAnim = null
        diceView.alpha = 1f
    }

    private fun makeCardBg(isActive: Boolean): GradientDrawable = GradientDrawable().apply {
        setColor(0xFF0A1D47.toInt())
        cornerRadius = dpf(14f)
        setStroke(dp(if (isActive) 2 else 1), if (isActive) 0xFFFDE047.toInt() else 0xAA6080C0.toInt())
    }

    private fun classicBgColor(color: LudoColor): Int = when (color) {
        LudoColor.RED -> 0xFFD92323.toInt()
        LudoColor.GREEN -> 0xFF1A963A.toInt()
        LudoColor.YELLOW -> 0xFFE5A900.toInt()
        LudoColor.BLUE -> 0xFF1967D2.toInt()
    }

    override fun onDetachedFromWindow() {
        stopDicePulse()
        imgScope.cancel()
        super.onDetachedFromWindow()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun dpf(v: Float): Float = v * resources.displayMetrics.density
}

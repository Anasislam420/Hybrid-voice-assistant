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
import android.text.TextUtils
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
 * স্থির-উচ্চতার কোণার প্লেয়ার প্যানেল।
 *
 * লেআউট লাফানো স্থায়ীভাবে বন্ধ করার জন্য:
 * - `FrameLayout` + `MATCH_PARENT` `glowView` সম্পূর্ণ সরানো হয়েছে।
 * - সরাসরি `LinearLayout` হিসেবে নির্দিষ্ট উচ্চতায় (`fixedHeightPx`) থাকে।
 * - সক্রিয় ও নিষ্ক্রিয় অবস্থায় বর্ডার প্রস্থ, প্যাডিং, ছক্কার ঘর ও নামের উচ্চতা হুবহু একই থাকে —
 *   শুধু সোনালি আভা/রং বদলায়।
 * - ছক্কার ওপর কোনো কম alpha বা ধূসর overlay কখনো পড়ে না (পালস শুধু হালকা scale-এ)।
 */
class LudoPlayerPanelView(
    context: Context,
    val seatColor: LudoColor,
    private val isPrimaryHuman: Boolean = false,
    private val compact: Boolean = false,
    private val onDiceTapped: () -> Unit
) : LinearLayout(context) {

    private val diceSlot: FrameLayout
    val diceView: LudoDiceView
    private val avatarImg: ImageView
    private val avatarInitial: TextView
    private val tvName: TextView
    private var pulseAnim: ObjectAnimator? = null
    private var loadedPhotoUrl: String? = null
    private val imgScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var canRollNow = false
    val fixedHeightPx: Int = dp(if (compact) 74 else 84)

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(7), dp(if (compact) 5 else 6), dp(7), dp(if (compact) 4 else 5))
        background = makeCardBg(isActive = false)
        minimumHeight = fixedHeightPx

        val topRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER
        }

        val boxSize = dp(if (compact) 42 else 48)
        diceSlot = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                setColor(0xFF051332.toInt())
                cornerRadius = dpf(11f)
                setStroke(dp(2), 0xFFF4C44E.toInt())
            }
            alpha = 1f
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
        diceSlot.addView(diceView, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply {
            setMargins(dp(2), dp(2), dp(2), dp(2))
        })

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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 15f else 17f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        avatarImg = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = GONE
        }
        avatarBox.addView(avatarInitial, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        avatarBox.addView(avatarImg, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        topRow.addView(diceSlot, LayoutParams(boxSize, boxSize).apply { marginEnd = dp(8) })
        topRow.addView(avatarBox, LayoutParams(boxSize, boxSize))

        tvName = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 11f else 12f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }

        addView(topRow, LayoutParams(LayoutParams.WRAP_CONTENT, boxSize))
        addView(tvName, LayoutParams(LayoutParams.MATCH_PARENT, dp(if (compact) 17 else 19)).apply {
            topMargin = dp(3)
        })
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // সব অবস্থায় একই নির্দিষ্ট উচ্চতা (কখনো স্ক্রিন জুড়ে লম্বা হবে না)
        val exactH = MeasureSpec.makeMeasureSpec(fixedHeightPx, MeasureSpec.EXACTLY)
        super.onMeasure(widthMeasureSpec, exactH)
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
        if (showDice && !interactionLocked) {
            state.lastDice?.let { diceView.diceValue = it }
        }
        // কোনো অবস্থায় ছক্কার ওপর কম alpha বা ধূসর টিন্ট নয়
        diceSlot.alpha = 1f
        diceView.alpha = 1f

        background = makeCardBg(isActive)
        elevation = if (isActive) dpf(6f) else dpf(0f)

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
        // alpha নয়, শুধু সূক্ষ্ম scale পালস — ছক্কা সবসময় উজ্জ্বল সাদা থাকবে
        pulseAnim = ObjectAnimator.ofFloat(diceView, View.SCALE_X, 1f, 1.07f).apply {
            duration = 520L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener { diceView.scaleY = it.animatedValue as Float }
            start()
        }
    }

    private fun stopDicePulse() {
        pulseAnim?.cancel()
        pulseAnim = null
        diceView.scaleX = 1f
        diceView.scaleY = 1f
    }

    private fun makeCardBg(isActive: Boolean): GradientDrawable = GradientDrawable().apply {
        setColor(if (isActive) 0xFF102A63.toInt() else 0xFF0A1D47.toInt())
        cornerRadius = dpf(14f)
        // সবসময় সমান ২dp বর্ডার — সক্রিয় হলে উজ্জ্বল সোনালি, নিষ্ক্রিয় হলে নরম নীল
        setStroke(dp(2), if (isActive) 0xFFFFD84D.toInt() else 0x996080C0.toInt())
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

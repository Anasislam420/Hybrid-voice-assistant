package com.anas.ai.ui.design

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.TextView

enum class AnasThemeMode { LIGHT, DARK }

/**
 * সেন্ট্রাল ডিজাইন কালার টোকেন।
 * ডিফল্ট মোড: Light (হালকা আকাশি + হালকা গোলাপি + গাঢ় নেভি টেক্সট)।
 */
data class AnasColorTokens(
    val bgGradientTop: Int,
    val bgGradientMid: Int,
    val bgGradientBottom: Int,
    val ambientSkyGlow: Int,
    val ambientPinkGlow: Int,
    val accentBlue: Int,
    val accentBlueDeep: Int,
    val accentBlueSoft: Int,
    val accentPink: Int,
    val accentPinkSoft: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val textMuted: Int,
    val textOnAccent: Int,
    val glassSurface: Int,
    val glassSurfaceFallback: Int,
    val glassBorder: Int,
    val glassTopHighlightStart: Int,
    val glassTopHighlightEnd: Int,
    val glassShadow: Int,
    val iconBadgeBg: Int,
    val iconTint: Int,
    val danger: Int,
    val success: Int,
)

object AnasDimensionTokens {
    const val CORNER_CARD_LARGE_DP = 28f // 24-32dp spec
    const val CORNER_CARD_MEDIUM_DP = 24f
    const val CORNER_PILL_DP = 999f
    const val BORDER_WIDTH_DP = 1f
    const val CARD_ELEVATION_DP = 10f
    const val NAV_ELEVATION_DP = 14f
}

object AnasTheme {

    val LightTokens = AnasColorTokens(
        bgGradientTop = 0xFFD6ECFD.toInt(),       // হালকা আকাশি (sky blue)
        bgGradientMid = 0xFFECF3FC.toInt(),       // নরম মিস্ট
        bgGradientBottom = 0xFFFBE6F3.toInt(),    // হালকা গোলাপি (soft pink)
        ambientSkyGlow = 0x557CC4FF,
        ambientPinkGlow = 0x4DF9A8D4,
        accentBlue = 0xFF4BA3FF.toInt(),          // হালকা নীল অ্যাকসেন্ট
        accentBlueDeep = 0xFF2A7DE1.toInt(),
        accentBlueSoft = 0xFFDCEEFF.toInt(),
        accentPink = 0xFFF472B6.toInt(),          // হালকা গোলাপি অ্যাকসেন্ট
        accentPinkSoft = 0xFFFCE7F3.toInt(),
        textPrimary = 0xFF13233F.toInt(),         // গাঢ় নেভি (প্রাইমারি)
        textSecondary = 0xFF4B5E7C.toInt(),       // সেকেন্ডারি নেভি
        textMuted = 0xFF7A8CA8.toInt(),
        textOnAccent = 0xFFFFFFFF.toInt(),
        glassSurface = 0xD4FFFFFF.toInt(),        // আধা-স্বচ্ছ সাদা (~83%)
        glassSurfaceFallback = 0xFFEEF6FD.toInt(), // Android < 12 ফলব্যাক
        glassBorder = 0xF2FFFFFF.toInt(),         // 1dp হালকা সাদা বর্ডার
        glassTopHighlightStart = 0x66FFFFFF,
        glassTopHighlightEnd = 0x00FFFFFF,
        glassShadow = 0x28466B9E,
        iconBadgeBg = 0xFFE6F2FF.toInt(),
        iconTint = 0xFF1E6FD9.toInt(),
        danger = 0xFFE11D48.toInt(),
        success = 0xFF059669.toInt(),
    )

    val DarkTokens = AnasColorTokens(
        bgGradientTop = 0xFF0B1324.toInt(),
        bgGradientMid = 0xFF121D36.toInt(),
        bgGradientBottom = 0xFF24142E.toInt(),
        ambientSkyGlow = 0x3338BDF8,
        ambientPinkGlow = 0x2EF472B6,
        accentBlue = 0xFF38BDF8.toInt(),
        accentBlueDeep = 0xFF0284C7.toInt(),
        accentBlueSoft = 0x2438BDF8,
        accentPink = 0xFFF472B6.toInt(),
        accentPinkSoft = 0x29F472B6,
        textPrimary = 0xFFF1F5F9.toInt(),
        textSecondary = 0xFFA5B4CB.toInt(),
        textMuted = 0xFF64748B.toInt(),
        textOnAccent = 0xFFFFFFFF.toInt(),
        glassSurface = 0x9E17233D.toInt(),
        glassSurfaceFallback = 0xE816223A.toInt(),
        glassBorder = 0x36FFFFFF,
        glassTopHighlightStart = 0x24FFFFFF,
        glassTopHighlightEnd = 0x00FFFFFF,
        glassShadow = 0x66000000,
        iconBadgeBg = 0xFF1E2E4E.toInt(),
        iconTint = 0xFF60A5FA.toInt(),
        danger = 0xFFFB7185.toInt(),
        success = 0xFF34D399.toInt(),
    )

    /** ডিফল্ট থিম: হালকা আকাশি-গোলাপি গ্লাস (Light) */
    @Volatile
    var currentMode: AnasThemeMode = AnasThemeMode.LIGHT

    val tokens: AnasColorTokens
        get() = if (currentMode == AnasThemeMode.DARK) DarkTokens else LightTokens

    fun supportsBackgroundBlur(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    /**
     * Android 12+ (API 31+) এ ব্যাকগ্রাউন্ড ব্লার প্রয়োগ করে; পুরনো ভার্সনে নিরাপদভাবে এড়িয়ে যায়।
     */
    fun applyBlurIfSupported(target: View, radiusPx: Float = 24f): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            target.setRenderEffect(
                RenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP)
            )
            return true
        }
        return false
    }

    fun clearBlur(target: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            target.setRenderEffect(null)
        }
    }

    fun dp(context: Context, value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics)

    fun dpInt(context: Context, value: Float): Int = dp(context, value).toInt().coerceAtLeast(1)

    /**
     * বাংলা যুক্তবর্ণ, আ-কার, ই-কার, ও রেফ-ফলা যেন কখনো উপরে/নিচে কেটে না যায় সেজন্য নিরাপদ টাইপোগ্রাফি।
     */
    fun applyBengaliSafeTypography(tv: TextView, extraLineMultiplier: Float = 1.18f) {
        tv.includeFontPadding = true
        tv.setLineSpacing(0f, extraLineMultiplier)
    }

    /**
     * GlassCard ড্রয়েবল তৈরি: আধা-স্বচ্ছ ফিল (বা API < 31 সলিড ফলব্যাক), 1dp সাদা বর্ডার,
     * বড় কর্নার রেডিয়াস (24-32dp) ও উপরে হালকা হাইলাইট গ্র্যাডিয়েন্ট।
     */
    fun buildGlassDrawable(
        context: Context,
        cornerRadiusDp: Float = AnasDimensionTokens.CORNER_CARD_LARGE_DP,
        borderWidthDp: Float = AnasDimensionTokens.BORDER_WIDTH_DP,
        tintedBlue: Boolean = false,
        tintedPink: Boolean = false,
        blurActive: Boolean = supportsBackgroundBlur(),
        t: AnasColorTokens = tokens
    ): Drawable {
        val radiusPx = dp(context, cornerRadiusDp)
        val borderPx = dpInt(context, borderWidthDp)

        val baseColor = when {
            tintedBlue -> t.accentBlueSoft
            tintedPink -> t.accentPinkSoft
            blurActive -> t.glassSurface
            else -> t.glassSurfaceFallback
        }

        val baseLayer = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(baseColor)
            setStroke(borderPx, t.glassBorder)
        }

        val topHighlightLayer = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(t.glassTopHighlightStart, t.glassTopHighlightEnd, Color.TRANSPARENT)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
        }

        return LayerDrawable(arrayOf(baseLayer, topHighlightLayer))
    }

    fun buildPrimaryBluePillDrawable(
        context: Context,
        cornerRadiusDp: Float = AnasDimensionTokens.CORNER_PILL_DP,
        t: AnasColorTokens = tokens
    ): Drawable {
        val radiusPx = dp(context, cornerRadiusDp)
        val fill = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(t.accentBlue, t.accentBlueDeep)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setStroke(dpInt(context, 1f), Color.parseColor("#88FFFFFF"))
        }
        val highlight = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x44FFFFFF, Color.TRANSPARENT)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
        }
        return LayerDrawable(arrayOf(fill, highlight))
    }

    /**
     * সাইডবার সিলেক্টেড আইটেমের জন্য গাঢ় নীল-গোলাপি গ্র্যাডিয়েন্ট হাইলাইট ড্রয়েবল।
     */
    fun buildSelectedBluePinkPillDrawable(
        context: Context,
        cornerRadiusDp: Float = AnasDimensionTokens.CORNER_CARD_MEDIUM_DP,
        t: AnasColorTokens = tokens
    ): Drawable {
        val radiusPx = dp(context, cornerRadiusDp)
        val fill = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(t.accentBlueDeep, t.accentBlue, t.accentPink)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setStroke(dpInt(context, 1f), 0x99FFFFFF.toInt())
        }
        val highlight = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x3DFFFFFF, Color.TRANSPARENT)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
        }
        return LayerDrawable(arrayOf(fill, highlight))
    }

    fun applySystemBars(activity: android.app.Activity, t: AnasColorTokens = tokens) {
        val w = activity.window ?: return
        w.statusBarColor = t.bgGradientTop
        w.navigationBarColor = t.bgGradientBottom
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val ctrl = w.insetsController
            val lightIcons = if (currentMode == AnasThemeMode.LIGHT) {
                android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            } else 0
            ctrl?.setSystemBarsAppearance(
                lightIcons,
                android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            )
        } else {
            @Suppress("DEPRECATION")
            w.decorView.systemUiVisibility = if (currentMode == AnasThemeMode.LIGHT &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            ) {
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            } else 0
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun attachPressScale(view: View, pressedScale: Float = 0.95f) {
        val interpolator = DecelerateInterpolator()
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().scaleX(pressedScale).scaleY(pressedScale)
                        .setDuration(85L).setInterpolator(interpolator).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1f).scaleY(1f)
                        .setDuration(130L).setInterpolator(interpolator).start()
                }
            }
            false
        }
    }
}

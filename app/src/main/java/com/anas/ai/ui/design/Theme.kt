package com.anas.ai.ui.design

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.TextView

enum class AnasThemeMode { LIGHT, DARK }

/**
 * সেন্ট্রাল ডিজাইন ও সফট-নিউমরফিক ৩ডি কালার টোকেন।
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
    // Soft Neumorphic 3D Lighting & Depth Tokens
    val neuSurfaceTop: Int,
    val neuSurfaceBottom: Int,
    val neuHighlightTop: Int,
    val neuShadowBottom: Int,
    val neuPressedTint: Int,
    val neuInsetTop: Int,
    val neuInsetBottom: Int,
    val neuInsetInnerShadow: Int,
)

data class SoftPastelAccent(
    val lightSurfaceTop: Int,
    val lightSurfaceBottom: Int,
    val darkSurfaceTop: Int,
    val darkSurfaceBottom: Int,
    val badgeTop: Int,
    val badgeBottom: Int,
    val iconTint: Int,
    val shadowTint: Int
)

object AnasDimensionTokens {
    const val CORNER_CARD_LARGE_DP = 28f // 24-32dp spec
    const val CORNER_CARD_MEDIUM_DP = 24f
    const val CORNER_PILL_DP = 999f
    const val BORDER_WIDTH_DP = 1f
    const val CARD_ELEVATION_DP = 11f
    const val BUTTON_ELEVATION_DP = 10f
    const val PRESSED_ELEVATION_DP = 3f
    const val SELECTED_PILL_ELEVATION_DP = 13f
    const val NAV_ELEVATION_DP = 16f
    const val MIC_ELEVATION_DP = 18f
    const val PRESS_DURATION_MS = 90L
    const val RELEASE_DURATION_MS = 140L
    const val PRESSED_SCALE = 0.965f
    const val PRESSED_TRANSLATION_Y_DP = 1.5f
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
        glassShadow = 0x385075A8,
        iconBadgeBg = 0xFFE6F2FF.toInt(),
        iconTint = 0xFF1E6FD9.toInt(),
        danger = 0xFFE11D48.toInt(),
        success = 0xFF059669.toInt(),
        neuSurfaceTop = 0xF2FFFFFF.toInt(),
        neuSurfaceBottom = 0xDAE7F3FD.toInt(),
        neuHighlightTop = 0xEBFFFFFF.toInt(),
        neuShadowBottom = 0x366487B4,
        neuPressedTint = 0xE6DCEBFA.toInt(),
        neuInsetTop = 0xCCD8E8F8.toInt(),
        neuInsetBottom = 0xEBF4F9FF.toInt(),
        neuInsetInnerShadow = 0x2E5578A6,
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
        glassShadow = 0x70000000,
        iconBadgeBg = 0xFF1E2E4E.toInt(),
        iconTint = 0xFF60A5FA.toInt(),
        danger = 0xFFFB7185.toInt(),
        success = 0xFF34D399.toInt(),
        neuSurfaceTop = 0xC4203052.toInt(),
        neuSurfaceBottom = 0xD6131E36.toInt(),
        neuHighlightTop = 0x33FFFFFF,
        neuShadowBottom = 0x66040914,
        neuPressedTint = 0xD90E172A.toInt(),
        neuInsetTop = 0xCC0A1120.toInt(),
        neuInsetBottom = 0xC416223C.toInt(),
        neuInsetInnerShadow = 0x55000000,
    )

    /** ডিফল্ট থিম: হালকা আকাশি-গোলাপি গ্লাস (Light) */
    @Volatile
    var currentMode: AnasThemeMode = AnasThemeMode.LIGHT

    val tokens: AnasColorTokens
        get() = if (currentMode == AnasThemeMode.DARK) DarkTokens else LightTokens

    fun supportsBackgroundBlur(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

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
     * সফট-নিউমরফিক ৩ডি রেইজড ড্রয়েবল (Default / Pressed / Disabled স্টেটসহ)।
     * - Default: বহুমুখী অ্যাম্বিয়েন্ট নিচের শ্যাডো রিম + দিকনির্দেশক সারফেস গ্র্যাডিয়েন্ট + উপরের হাইলাইট।
     * - Pressed: বাইরের রিম কমে ভেতরে ইননার-শ্যাডো ও চাপা সারফেস দেখায়।
     * - Disabled: পঠনযোগ্যতা রেখে ফ্ল্যাট নিষ্ক্রিয় ভাব দেয়।
     */
    fun buildGlassDrawable(
        context: Context,
        cornerRadiusDp: Float = AnasDimensionTokens.CORNER_CARD_LARGE_DP,
        borderWidthDp: Float = AnasDimensionTokens.BORDER_WIDTH_DP,
        tintedBlue: Boolean = false,
        tintedPink: Boolean = false,
        blurActive: Boolean = supportsBackgroundBlur(),
        t: AnasColorTokens = tokens
    ): Drawable = buildNeumorphicRaisedDrawable(
        context = context,
        cornerRadiusDp = cornerRadiusDp,
        borderWidthDp = borderWidthDp,
        tintedBlue = tintedBlue,
        tintedPink = tintedPink,
        t = t
    )

    fun buildNeumorphicRaisedDrawable(
        context: Context,
        cornerRadiusDp: Float = AnasDimensionTokens.CORNER_CARD_LARGE_DP,
        borderWidthDp: Float = AnasDimensionTokens.BORDER_WIDTH_DP,
        tintedBlue: Boolean = false,
        tintedPink: Boolean = false,
        t: AnasColorTokens = tokens
    ): Drawable {
        val radiusPx = dp(context, cornerRadiusDp)
        val borderPx = dpInt(context, borderWidthDp)
        val rimOffset = dpInt(context, 1.5f)

        val surfaceTop = when {
            tintedBlue -> Color.argb(242, 232, 244, 255)
            tintedPink -> Color.argb(242, 255, 241, 248)
            else -> t.neuSurfaceTop
        }
        val surfaceBottom = when {
            tintedBlue -> t.accentBlueSoft
            tintedPink -> t.accentPinkSoft
            else -> t.neuSurfaceBottom
        }
        val effectiveTop = if (currentMode == AnasThemeMode.DARK && (tintedBlue || tintedPink)) {
            if (tintedBlue) t.accentBlueSoft else t.accentPinkSoft
        } else surfaceTop

        // ১. ডিফল্ট রেইজড সারফেস
        val outerShadowRim = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(t.neuShadowBottom)
        }
        val body = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(effectiveTop, surfaceBottom)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setStroke(borderPx, t.glassBorder)
        }
        val upperHighlight = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(t.neuHighlightTop, t.glassTopHighlightEnd, Color.TRANSPARENT)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
        }
        val raisedLayer = LayerDrawable(arrayOf(outerShadowRim, body, upperHighlight)).apply {
            setLayerInset(0, rimOffset / 2, rimOffset, 0, 0)
            setLayerInset(1, 0, 0, rimOffset / 2, rimOffset)
            setLayerInset(2, borderPx, borderPx, rimOffset, borderPx * 3)
        }

        // ২. প্রেসড সারফেস (ভেতরের দিকে চাপা ও ইননার শ্যাডো)
        val pressedFill = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(
                when {
                    tintedPink && currentMode == AnasThemeMode.LIGHT -> 0xFFF7D6EA.toInt()
                    tintedBlue && currentMode == AnasThemeMode.LIGHT -> 0xFFD0E6FC.toInt()
                    else -> t.neuPressedTint
                }
            )
            setStroke(borderPx, t.glassBorder)
        }
        val innerShadow = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(t.neuInsetInnerShadow, Color.TRANSPARENT, 0x22FFFFFF)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
        }
        val pressedLayer = LayerDrawable(arrayOf(pressedFill, innerShadow)).apply {
            setLayerInset(0, 0, rimOffset / 2, 0, 0)
            setLayerInset(1, borderPx, rimOffset / 2 + borderPx, borderPx, borderPx)
        }

        // ৩. নিষ্ক্রিয় (Disabled) সারফেস
        val disabledLayer = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(Color.argb(145, Color.red(t.glassSurfaceFallback), Color.green(t.glassSurfaceFallback), Color.blue(t.glassSurfaceFallback)))
            setStroke(borderPx, Color.argb(95, 255, 255, 255))
        }

        return StateListDrawable().apply {
            addState(intArrayOf(-android.R.attr.state_enabled), disabledLayer)
            addState(intArrayOf(android.R.attr.state_pressed), pressedLayer)
            addState(intArrayOf(), raisedLayer)
        }
    }

    /**
     * চ্যাট ইনপুট ও সার্চ বারের জন্য রিসেসড/ইনসেট নিউমরফিক ড্রয়েবল।
     */
    fun buildNeumorphicInsetDrawable(
        context: Context,
        cornerRadiusDp: Float = AnasDimensionTokens.CORNER_PILL_DP,
        t: AnasColorTokens = tokens
    ): Drawable {
        val radiusPx = dp(context, cornerRadiusDp)
        val borderPx = dpInt(context, 1f)
        val inset = dpInt(context, 1.5f)

        val bottomLightRim = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(if (currentMode == AnasThemeMode.LIGHT) 0xCCFFFFFF.toInt() else 0x22FFFFFF)
        }
        val wellBody = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(t.neuInsetTop, t.neuInsetBottom)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setStroke(borderPx, if (currentMode == AnasThemeMode.LIGHT) 0x456284B2 else 0x2EFFFFFF)
        }
        val topInnerShadow = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(t.neuInsetInnerShadow, Color.TRANSPARENT)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
        }
        return LayerDrawable(arrayOf(bottomLightRim, wellBody, topInnerShadow)).apply {
            setLayerInset(0, 0, inset, 0, 0)
            setLayerInset(1, 0, 0, 0, inset)
            setLayerInset(2, borderPx, borderPx, borderPx, inset + borderPx * 2)
        }
    }

    fun buildPrimaryBluePillDrawable(
        context: Context,
        cornerRadiusDp: Float = AnasDimensionTokens.CORNER_PILL_DP,
        t: AnasColorTokens = tokens
    ): Drawable = buildNeumorphicAccentPillDrawable(
        context = context,
        colors = intArrayOf(0xFF66B5FF.toInt(), t.accentBlue, t.accentBlueDeep),
        cornerRadiusDp = cornerRadiusDp,
        t = t
    )

    /**
     * সাইডবার সিলেক্টেড আইটেমের জন্য গাঢ় নীল-গোলাপি ৩ডি গ্র্যাডিয়েন্ট হাইলাইট ড্রয়েবল।
     */
    fun buildSelectedBluePinkPillDrawable(
        context: Context,
        cornerRadiusDp: Float = AnasDimensionTokens.CORNER_CARD_MEDIUM_DP,
        t: AnasColorTokens = tokens
    ): Drawable = buildNeumorphicAccentPillDrawable(
        context = context,
        colors = intArrayOf(t.accentBlueDeep, t.accentBlue, t.accentPink),
        cornerRadiusDp = cornerRadiusDp,
        t = t,
        horizontal = true
    )

    private fun buildNeumorphicAccentPillDrawable(
        context: Context,
        colors: IntArray,
        cornerRadiusDp: Float,
        t: AnasColorTokens,
        horizontal: Boolean = false
    ): Drawable {
        val radiusPx = dp(context, cornerRadiusDp)
        val borderPx = dpInt(context, 1f)
        val rim = dpInt(context, 1.5f)
        val orient = if (horizontal) GradientDrawable.Orientation.LEFT_RIGHT else GradientDrawable.Orientation.TL_BR

        val shadowRim = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(0x4D1E40AF)
        }
        val fill = GradientDrawable(orient, colors).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setStroke(borderPx, 0xA6FFFFFF.toInt())
        }
        val highlight = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x52FFFFFF, Color.TRANSPARENT)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
        }
        val raised = LayerDrawable(arrayOf(shadowRim, fill, highlight)).apply {
            setLayerInset(0, 0, rim, 0, 0)
            setLayerInset(1, 0, 0, 0, rim)
            setLayerInset(2, borderPx, borderPx, borderPx, rim + borderPx * 2)
        }

        val pressedFill = GradientDrawable(orient, colors).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setStroke(borderPx, 0x77FFFFFF)
        }
        val pressedInnerShadow = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x3808142E, Color.TRANSPARENT)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
        }
        val pressed = LayerDrawable(arrayOf(pressedFill, pressedInnerShadow)).apply {
            setLayerInset(0, 0, rim / 2, 0, 0)
            setLayerInset(1, borderPx, rim / 2 + borderPx, borderPx, borderPx)
        }

        val disabled = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(0x6694A3B8)
        }

        return StateListDrawable().apply {
            addState(intArrayOf(-android.R.attr.state_enabled), disabled)
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
            addState(intArrayOf(), raised)
        }
    }

    /**
     * সাইডবার ও পারসোনা তালিকার জন্য সফট প্যাস্টেল-গ্রেডিয়েন্ট ৩ডি গ্লাস কার্ড ড্রয়েবল।
     */
    fun buildSoftPastel3DCardDrawable(
        context: Context,
        cornerRadiusDp: Float = AnasDimensionTokens.CORNER_CARD_MEDIUM_DP,
        accent: SoftPastelAccent,
        t: AnasColorTokens = tokens
    ): Drawable {
        val radiusPx = dp(context, cornerRadiusDp)
        val borderPx = dpInt(context, 1f)
        val rimOffset = dpInt(context, 1.5f)
        val isDark = currentMode == AnasThemeMode.DARK

        val surfTop = if (isDark) accent.darkSurfaceTop else accent.lightSurfaceTop
        val surfBot = if (isDark) accent.darkSurfaceBottom else accent.lightSurfaceBottom
        val borderCol = if (isDark) 0x3DFFFFFF else 0xEBFFFFFF.toInt()

        val outerShadow = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(if (isDark) 0x55040914 else accent.shadowTint)
        }
        val body = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(surfTop, surfBot)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setStroke(borderPx, borderCol)
        }
        val upperSheen = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(t.neuHighlightTop, t.glassTopHighlightEnd, Color.TRANSPARENT)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
        }
        val raised = LayerDrawable(arrayOf(outerShadow, body, upperSheen)).apply {
            setLayerInset(0, rimOffset / 2, rimOffset, 0, 0)
            setLayerInset(1, 0, 0, rimOffset / 2, rimOffset)
            setLayerInset(2, borderPx, borderPx, rimOffset, borderPx * 3)
        }

        val pressedFill = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(surfBot, surfTop)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setStroke(borderPx, borderCol)
        }
        val innerShadow = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(t.neuInsetInnerShadow, Color.TRANSPARENT, 0x22FFFFFF)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
        }
        val pressed = LayerDrawable(arrayOf(pressedFill, innerShadow)).apply {
            setLayerInset(0, 0, rimOffset / 2, 0, 0)
            setLayerInset(1, borderPx, rimOffset / 2 + borderPx, borderPx, borderPx)
        }

        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
            addState(intArrayOf(), raised)
        }
    }

    private val pastelSky = SoftPastelAccent(
        lightSurfaceTop = 0xF2F2F8FF.toInt(), lightSurfaceBottom = 0xE6D8ECFF.toInt(),
        darkSurfaceTop = 0xCC1B2B4A.toInt(), darkSurfaceBottom = 0xD9121F38.toInt(),
        badgeTop = 0xFFE0F2FE.toInt(), badgeBottom = 0xFFBAE6FD.toInt(),
        iconTint = 0xFF0284C7.toInt(), shadowTint = 0x3338BDF8
    )
    private val pastelLavender = SoftPastelAccent(
        lightSurfaceTop = 0xF2F6F3FF.toInt(), lightSurfaceBottom = 0xE6E4DDFF.toInt(),
        darkSurfaceTop = 0xCC242048.toInt(), darkSurfaceBottom = 0xD9181534.toInt(),
        badgeTop = 0xFFEDE9FE.toInt(), badgeBottom = 0xFFDDD6FE.toInt(),
        iconTint = 0xFF6D28D9.toInt(), shadowTint = 0x337C3AED
    )
    private val pastelRose = SoftPastelAccent(
        lightSurfaceTop = 0xF2FFF2F8.toInt(), lightSurfaceBottom = 0xE6FCDCEB.toInt(),
        darkSurfaceTop = 0xCC351C36.toInt(), darkSurfaceBottom = 0xD9241227.toInt(),
        badgeTop = 0xFFFCE7F3.toInt(), badgeBottom = 0xFFFBCFE8.toInt(),
        iconTint = 0xFFDB2777.toInt(), shadowTint = 0x33F472B6
    )
    private val pastelMint = SoftPastelAccent(
        lightSurfaceTop = 0xF2F0FDF8.toInt(), lightSurfaceBottom = 0xE6D1FAE5.toInt(),
        darkSurfaceTop = 0xCC133230.toInt(), darkSurfaceBottom = 0xD90E2324.toInt(),
        badgeTop = 0xFFD1FAE5.toInt(), badgeBottom = 0xFFA7F3D0.toInt(),
        iconTint = 0xFF059669.toInt(), shadowTint = 0x3310B981
    )
    private val pastelPeach = SoftPastelAccent(
        lightSurfaceTop = 0xF2FFF7F0.toInt(), lightSurfaceBottom = 0xE6FFE4CE.toInt(),
        darkSurfaceTop = 0xCC36231C.toInt(), darkSurfaceBottom = 0xD9241714.toInt(),
        badgeTop = 0xFFFFEDD5.toInt(), badgeBottom = 0xFFFED7AA.toInt(),
        iconTint = 0xFFEA580C.toInt(), shadowTint = 0x33FB923C
    )
    private val pastelAqua = SoftPastelAccent(
        lightSurfaceTop = 0xF2EEFCFF.toInt(), lightSurfaceBottom = 0xE6CFF4FC.toInt(),
        darkSurfaceTop = 0xCC142F3D.toInt(), darkSurfaceBottom = 0xD90F212E.toInt(),
        badgeTop = 0xFFCFFAFE.toInt(), badgeBottom = 0xFFA5F3FC.toInt(),
        iconTint = 0xFF0891B2.toInt(), shadowTint = 0x3306B6D4
    )
    private val pastelIndigo = SoftPastelAccent(
        lightSurfaceTop = 0xF2F1F5FF.toInt(), lightSurfaceBottom = 0xE6DCE4FF.toInt(),
        darkSurfaceTop = 0xCC1B2447.toInt(), darkSurfaceBottom = 0xD9121933.toInt(),
        badgeTop = 0xFFE0E7FF.toInt(), badgeBottom = 0xFFC7D2FE.toInt(),
        iconTint = 0xFF4338CA.toInt(), shadowTint = 0x336366F1
    )
    private val pastelGold = SoftPastelAccent(
        lightSurfaceTop = 0xF2FFFBEB.toInt(), lightSurfaceBottom = 0xE6FEF0C7.toInt(),
        darkSurfaceTop = 0xCC332917.toInt(), darkSurfaceBottom = 0xD9231B11.toInt(),
        badgeTop = 0xFFFEF3C7.toInt(), badgeBottom = 0xFFFDE68A.toInt(),
        iconTint = 0xFFD97706.toInt(), shadowTint = 0x33F59E0B
    )

    fun sidebarPastelAccent(entryId: String): SoftPastelAccent = when (entryId) {
        "avatar" -> pastelLavender
        "chat" -> pastelSky
        "vision" -> pastelIndigo
        "memory" -> pastelRose
        "routines" -> pastelMint
        "apps" -> pastelAqua
        "messaging" -> pastelPeach
        "calling" -> pastelMint
        "tools" -> pastelIndigo
        "settings" -> pastelSky
        "voice" -> pastelLavender
        "a11y" -> pastelAqua
        "privacy" -> pastelRose
        "profile" -> pastelSky
        "connectors" -> pastelAqua
        "notif" -> pastelGold
        "about" -> pastelLavender
        else -> pastelSky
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

    /**
     * ৩ডি ফিজিক্স প্রেস অ্যানিমেশন:
     * স্পর্শ করলে বাটন ভেতরের দিকে সরে যায় (scale + translationY + elevation হ্রাস), ছাড়লে মসৃণভাবে উঁচু অবস্থানে ফেরে।
     */
    @SuppressLint("ClickableViewAccessibility")
    fun attachTactilePressPhysics(
        view: View,
        baseElevationDp: Float = AnasDimensionTokens.BUTTON_ELEVATION_DP,
        pressedScale: Float = AnasDimensionTokens.PRESSED_SCALE
    ) {
        val interpolator = DecelerateInterpolator()
        val downY = dp(view.context, AnasDimensionTokens.PRESSED_TRANSLATION_Y_DP)
        val baseElevPx = dp(view.context, baseElevationDp)
        val pressedElevPx = dp(view.context, AnasDimensionTokens.PRESSED_ELEVATION_DP)

        view.setOnTouchListener { v, event ->
            if (!v.isEnabled) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate()
                        .scaleX(pressedScale)
                        .scaleY(pressedScale)
                        .translationY(downY)
                        .setDuration(AnasDimensionTokens.PRESS_DURATION_MS)
                        .setInterpolator(interpolator)
                        .start()
                    v.elevation = pressedElevPx
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .translationY(0f)
                        .setDuration(AnasDimensionTokens.RELEASE_DURATION_MS)
                        .setInterpolator(interpolator)
                        .start()
                    v.elevation = baseElevPx
                }
            }
            false
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun attachPressScale(view: View, pressedScale: Float = AnasDimensionTokens.PRESSED_SCALE) {
        attachTactilePressPhysics(view, AnasDimensionTokens.BUTTON_ELEVATION_DP, pressedScale)
    }
}

package com.anas.ai.ui.design

import android.content.Context
import android.graphics.Outline
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import com.anas.ai.R

/**
 * সেন্ট্রাল গ্লাস কার্ড কম্পোনেন্ট:
 * - আধা-স্বচ্ছ সাদা ফিল (API 31+ ব্লার সাপোর্টসহ, পুরনো Android-এ সলিড ফলব্যাক)
 * - ১ dp হালকা সাদা বর্ডার
 * - বড় কর্নার রেডিয়াস (২৪–৩২ dp, ডিফল্ট ২৮ dp)
 * - নরম শ্যাডো ও উপরে হালকা হাইলাইট গ্র্যাডিয়েন্ট
 */
open class GlassCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    var cornerRadiusDp: Float = AnasDimensionTokens.CORNER_CARD_LARGE_DP
    var borderWidthDp: Float = AnasDimensionTokens.BORDER_WIDTH_DP
    var tintedBlue: Boolean = false
    var tintedPink: Boolean = false
    var enableBlur: Boolean = true

    private var currentTokens: AnasColorTokens = AnasTheme.tokens
    private var backdropBlurTarget: View? = null

    init {
        if (attrs != null) {
            val ta = context.obtainStyledAttributes(attrs, R.styleable.GlassCardView)
            val radiusPx = ta.getDimension(
                R.styleable.GlassCardView_glassCornerRadius,
                AnasTheme.dp(context, AnasDimensionTokens.CORNER_CARD_LARGE_DP)
            )
            cornerRadiusDp = radiusPx / context.resources.displayMetrics.density
            val borderPx = ta.getDimension(
                R.styleable.GlassCardView_glassBorderWidth,
                AnasTheme.dp(context, AnasDimensionTokens.BORDER_WIDTH_DP)
            )
            borderWidthDp = borderPx / context.resources.displayMetrics.density
            tintedBlue = ta.getBoolean(R.styleable.GlassCardView_glassTinted, false)
            tintedPink = ta.getBoolean(R.styleable.GlassCardView_glassTintedPink, false)
            enableBlur = ta.getBoolean(R.styleable.GlassCardView_glassEnableBlur, true)
            ta.recycle()
        }

        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(
                    0, 0, view.width, view.height,
                    AnasTheme.dp(context, cornerRadiusDp)
                )
            }
        }
        applyCardTokens(AnasTheme.tokens)
    }

    /**
     * ব্যাকড্রপ ব্লারের জন্য ঐচ্ছিক সিবলিং ব্যাকগ্রাউন্ড লেয়ার যুক্ত করে (API 31+ এ সক্রিয়, নিচে নিরাপদ ফলব্যাক)।
     */
    fun bindBackdropForBlur(backdropView: View, blurRadiusPx: Float = 24f) {
        backdropBlurTarget = backdropView
        if (enableBlur && AnasTheme.supportsBackgroundBlur()) {
            AnasTheme.applyBlurIfSupported(backdropView, blurRadiusPx)
        } else {
            AnasTheme.clearBlur(backdropView)
        }
        applyTokens(currentTokens)
    }

    open fun applyTokens(tokens: AnasColorTokens = AnasTheme.tokens) {
        applyCardTokens(tokens)
    }

    private fun applyCardTokens(tokens: AnasColorTokens) {
        currentTokens = tokens
        val blurReady = enableBlur && AnasTheme.supportsBackgroundBlur()
        background = AnasTheme.buildGlassDrawable(
            context = context,
            cornerRadiusDp = cornerRadiusDp,
            borderWidthDp = borderWidthDp,
            tintedBlue = tintedBlue,
            tintedPink = tintedPink,
            blurActive = blurReady,
            t = tokens
        )
        elevation = AnasTheme.dp(context, AnasDimensionTokens.CARD_ELEVATION_DP)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            outlineAmbientShadowColor = tokens.glassShadow
            outlineSpotShadowColor = tokens.glassShadow
        }
    }
}

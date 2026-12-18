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
 * সফট-নিউমরফিক ৩ডি গ্লাস কার্ড কম্পোনেন্ট:
 * - Raised মোড: বহুমুখী শ্যাডো, দিকনির্দেশক সারফেস গ্রেডিয়েন্ট, উপরের হালকা হাইলাইট ও ১ dp সাদা বর্ডার
 * - Inset মোড (`app:glassInset="true"`): চ্যাট ইনপুট/সার্চ বারের জন্য রিসেসড নিউমরফিক ওয়েল
 * - ক্লিকেবল কার্ডে স্বয়ংক্রিয় ৩ডি ট্যাকটাইল প্রেস ফিজিক্স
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
    var insetMode: Boolean = false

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
            insetMode = ta.getBoolean(R.styleable.GlassCardView_glassInset, false)
            ta.recycle()
        }

        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val r = minOf(AnasTheme.dp(context, cornerRadiusDp), minOf(view.width, view.height) / 2f)
                outline.setRoundRect(0, 0, view.width, view.height, r)
            }
        }
        if (isClickable && !insetMode) {
            AnasTheme.attachTactilePressPhysics(this, AnasDimensionTokens.CARD_ELEVATION_DP, 0.975f)
        }
        applyCardTokens(AnasTheme.tokens)
    }

    override fun setClickable(clickable: Boolean) {
        super.setClickable(clickable)
        if (clickable && !insetMode) {
            AnasTheme.attachTactilePressPhysics(this, AnasDimensionTokens.CARD_ELEVATION_DP, 0.975f)
        }
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        alpha = if (enabled) 1f else 0.56f
    }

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
        if (insetMode) {
            background = AnasTheme.buildNeumorphicInsetDrawable(context, cornerRadiusDp, tokens)
            elevation = 0f
            return
        }

        background = AnasTheme.buildNeumorphicRaisedDrawable(
            context = context,
            cornerRadiusDp = cornerRadiusDp,
            borderWidthDp = borderWidthDp,
            tintedBlue = tintedBlue,
            tintedPink = tintedPink,
            t = tokens
        )
        elevation = AnasTheme.dp(context, AnasDimensionTokens.CARD_ELEVATION_DP)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val shadowCol = when {
                tintedPink -> 0x42D95F9C
                tintedBlue -> 0x403B82F6
                else -> tokens.glassShadow
            }
            outlineAmbientShadowColor = shadowCol
            outlineSpotShadowColor = shadowCol
        }
    }
}

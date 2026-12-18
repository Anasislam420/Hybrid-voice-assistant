package com.anas.ai.ui.design

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.os.Build
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import com.anas.ai.R

/**
 * পিল বা গোল আকৃতির গ্লাস বোতাম (প্রেসে স্কেল অ্যানিমেশন ও বাংলা-নিরাপদ টেক্সটসহ)।
 */
class GlassButtonView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    enum class Variant { GLASS, PRIMARY_BLUE, ICON_CIRCLE, SOFT_PINK }

    private val ivIcon = ImageView(context)
    private val tvLabel = TextView(context)

    var variant: Variant = Variant.GLASS
        private set
    private var cornerRadiusDp: Float = AnasDimensionTokens.CORNER_PILL_DP
    private var currentTokens: AnasColorTokens = AnasTheme.tokens

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true

        var textVal: String? = null
        var iconRes = 0
        var variantIndex = 0
        if (attrs != null) {
            val ta = context.obtainStyledAttributes(attrs, R.styleable.GlassButtonView)
            textVal = ta.getString(R.styleable.GlassButtonView_gbText)
            iconRes = ta.getResourceId(R.styleable.GlassButtonView_gbIcon, 0)
            variantIndex = ta.getInt(R.styleable.GlassButtonView_gbVariant, 0)
            val radPx = ta.getDimension(
                R.styleable.GlassButtonView_gbCornerRadius,
                AnasTheme.dp(context, AnasDimensionTokens.CORNER_PILL_DP)
            )
            cornerRadiusDp = radPx / context.resources.displayMetrics.density
            ta.recycle()
        }

        variant = Variant.entries.getOrElse(variantIndex) { Variant.GLASS }

        val iconSize = AnasTheme.dpInt(context, 18f)
        ivIcon.layoutParams = LayoutParams(iconSize, iconSize).apply {
            marginEnd = if (textVal.isNullOrEmpty()) 0 else AnasTheme.dpInt(context, 6f)
        }
        ivIcon.scaleType = ImageView.ScaleType.FIT_CENTER

        tvLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        tvLabel.isSingleLine = true
        AnasTheme.applyBengaliSafeTypography(tvLabel, 1.15f)

        addView(ivIcon)
        addView(tvLabel)

        if (iconRes != 0) setIcon(iconRes) else ivIcon.visibility = GONE
        if (!textVal.isNullOrEmpty()) setText(textVal) else tvLabel.visibility = GONE

        val padH = AnasTheme.dpInt(context, if (variant == Variant.ICON_CIRCLE) 10f else 16f)
        val padV = AnasTheme.dpInt(context, 10f)
        setPadding(padH, padV, padH, padV)

        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val r = minOf(AnasTheme.dp(context, cornerRadiusDp), minOf(view.width, view.height) / 2f)
                outline.setRoundRect(0, 0, view.width, view.height, r)
            }
        }

        AnasTheme.attachTactilePressPhysics(this, AnasDimensionTokens.BUTTON_ELEVATION_DP, AnasDimensionTokens.PRESSED_SCALE)
        applyTokens(AnasTheme.tokens)
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        alpha = if (enabled) 1f else 0.54f
        elevation = AnasTheme.dp(
            context,
            if (enabled) AnasDimensionTokens.BUTTON_ELEVATION_DP else 1f
        )
    }

    fun setText(text: CharSequence?) {
        if (text.isNullOrEmpty()) {
            tvLabel.visibility = GONE
        } else {
            tvLabel.visibility = VISIBLE
            tvLabel.text = text
        }
        updateIconSpacing()
    }

    fun setIcon(@DrawableRes resId: Int) {
        if (resId == 0) {
            ivIcon.visibility = GONE
        } else {
            ivIcon.visibility = VISIBLE
            ivIcon.setImageResource(resId)
        }
        updateIconSpacing()
    }

    fun setVariant(newVariant: Variant) {
        variant = newVariant
        applyTokens(currentTokens)
    }

    private fun updateIconSpacing() {
        val lp = ivIcon.layoutParams as LayoutParams
        lp.marginEnd = if (tvLabel.visibility == VISIBLE && ivIcon.visibility == VISIBLE) {
            AnasTheme.dpInt(context, 6f)
        } else 0
        ivIcon.layoutParams = lp
    }

    fun applyTokens(tokens: AnasColorTokens = AnasTheme.tokens) {
        currentTokens = tokens
        val baseElev = AnasTheme.dp(context, AnasDimensionTokens.BUTTON_ELEVATION_DP)
        when (variant) {
            Variant.PRIMARY_BLUE -> {
                background = AnasTheme.buildPrimaryBluePillDrawable(context, cornerRadiusDp, tokens)
                tvLabel.setTextColor(tokens.textOnAccent)
                ivIcon.imageTintList = ColorStateList.valueOf(tokens.textOnAccent)
                elevation = AnasTheme.dp(context, AnasDimensionTokens.SELECTED_PILL_ELEVATION_DP)
            }
            Variant.SOFT_PINK -> {
                background = AnasTheme.buildNeumorphicRaisedDrawable(
                    context, cornerRadiusDp = cornerRadiusDp, tintedPink = true, t = tokens
                )
                tvLabel.setTextColor(tokens.textPrimary)
                ivIcon.imageTintList = ColorStateList.valueOf(tokens.accentPink)
                elevation = baseElev
            }
            Variant.GLASS, Variant.ICON_CIRCLE -> {
                background = AnasTheme.buildNeumorphicRaisedDrawable(
                    context, cornerRadiusDp = cornerRadiusDp, t = tokens
                )
                tvLabel.setTextColor(tokens.textPrimary)
                ivIcon.imageTintList = ColorStateList.valueOf(
                    if (variant == Variant.ICON_CIRCLE) tokens.textPrimary else tokens.iconTint
                )
                elevation = baseElev
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val shadow = when (variant) {
                Variant.PRIMARY_BLUE -> 0x552A7DE1
                Variant.SOFT_PINK -> 0x40D95F9C
                else -> tokens.glassShadow
            }
            outlineAmbientShadowColor = shadow
            outlineSpotShadowColor = shadow
        }
    }
}

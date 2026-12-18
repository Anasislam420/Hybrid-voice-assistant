package com.anas.ai.ui.design

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import com.anas.ai.R

/**
 * গ্লাস টপ বার: বাম সার্কুলার বোতাম + টাইটেল + ডান বেল আইকন (ঐচ্ছিক নোটিফিকেশন ডটসহ)।
 */
class GlassTopBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    private val btnLeft = GlassButtonView(context)
    private val tvTitle = TextView(context)
    private val rightWrapper = FrameLayout(context)
    private val btnRight = GlassButtonView(context)
    private val dotView = View(context)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val padH = AnasTheme.dpInt(context, 4f)
        val padV = AnasTheme.dpInt(context, 4f)
        setPadding(padH, padV, padH, padV)

        var titleText = "ANAS AI"
        var leftIcon = R.drawable.ic_glass_menu
        var rightIcon = R.drawable.ic_glass_bell
        var showDot = false
        if (attrs != null) {
            val ta = context.obtainStyledAttributes(attrs, R.styleable.GlassTopBarView)
            titleText = ta.getString(R.styleable.GlassTopBarView_gtbTitle) ?: titleText
            leftIcon = ta.getResourceId(R.styleable.GlassTopBarView_gtbLeftIcon, leftIcon)
            rightIcon = ta.getResourceId(R.styleable.GlassTopBarView_gtbRightIcon, rightIcon)
            showDot = ta.getBoolean(R.styleable.GlassTopBarView_gtbShowNotificationDot, false)
            ta.recycle()
        }

        val btnSize = AnasTheme.dpInt(context, 46f)
        btnLeft.setVariant(GlassButtonView.Variant.ICON_CIRCLE)
        btnLeft.setIcon(leftIcon)
        btnLeft.layoutParams = LayoutParams(btnSize, btnSize)

        tvTitle.text = titleText
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
        tvTitle.layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = AnasTheme.dpInt(context, 14f)
            marginEnd = AnasTheme.dpInt(context, 10f)
        }
        AnasTheme.applyBengaliSafeTypography(tvTitle, 1.15f)

        btnRight.setVariant(GlassButtonView.Variant.ICON_CIRCLE)
        btnRight.setIcon(rightIcon)
        rightWrapper.layoutParams = LayoutParams(btnSize, btnSize)
        rightWrapper.addView(btnRight, FrameLayout.LayoutParams(btnSize, btnSize))

        val dotSize = AnasTheme.dpInt(context, 9f)
        dotView.layoutParams = FrameLayout.LayoutParams(dotSize, dotSize, Gravity.TOP or Gravity.END).apply {
            topMargin = AnasTheme.dpInt(context, 8f)
            marginEnd = AnasTheme.dpInt(context, 8f)
        }
        dotView.visibility = if (showDot) VISIBLE else GONE
        rightWrapper.addView(dotView)

        addView(btnLeft)
        addView(tvTitle)
        addView(rightWrapper)

        applyTokens(AnasTheme.tokens)
    }

    fun setTitle(title: CharSequence) {
        tvTitle.text = title
    }

    fun setLeftIcon(@DrawableRes iconRes: Int) = btnLeft.setIcon(iconRes)

    fun setRightIcon(@DrawableRes iconRes: Int) = btnRight.setIcon(iconRes)

    fun setShowNotificationDot(show: Boolean) {
        dotView.visibility = if (show) VISIBLE else GONE
    }

    fun setOnLeftClickListener(listener: OnClickListener) = btnLeft.setOnClickListener(listener)

    fun setOnRightClickListener(listener: OnClickListener) = btnRight.setOnClickListener(listener)

    fun applyTokens(tokens: AnasColorTokens = AnasTheme.tokens) {
        btnLeft.applyTokens(tokens)
        btnRight.applyTokens(tokens)
        tvTitle.setTextColor(tokens.textPrimary)
        dotView.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(tokens.accentPink)
            setStroke(AnasTheme.dpInt(context, 1.5f), tokens.glassBorder)
        }
    }
}

package com.anas.ai.ui.design

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import com.anas.ai.R

/**
 * আইকন-ব্যাজ + টাইটেল + সাবটাইটেল + শেভরনসহ গ্লাস লিস্ট আইটেম (ড্রয়ার ও সেটিংস তালিকার জন্য)।
 */
class GlassListItemView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : GlassCardView(context, attrs, defStyleAttr) {

    private val row = LinearLayout(context)
    private val badgeContainer = FrameLayout(context)
    private val ivIcon = ImageView(context)
    private val textColumn = LinearLayout(context)
    private val tvTitle = TextView(context)
    private val tvSubtitle = TextView(context)
    private val ivChevron = ImageView(context)

    var selectedItem: Boolean = false
        private set
    private var showChevron: Boolean = true
    private var useBluePinkHighlight: Boolean = false
    private var pastelAccent: SoftPastelAccent? = null
    private var currentTokens: AnasColorTokens = AnasTheme.tokens

    init {
        cornerRadiusDp = 24f
        isClickable = true
        isFocusable = true

        var titleText: String? = null
        var subtitleText: String? = null
        var iconRes = 0
        if (attrs != null) {
            val ta = context.obtainStyledAttributes(attrs, R.styleable.GlassListItemView)
            titleText = ta.getString(R.styleable.GlassListItemView_gliTitle)
            subtitleText = ta.getString(R.styleable.GlassListItemView_gliSubtitle)
            iconRes = ta.getResourceId(R.styleable.GlassListItemView_gliIcon, 0)
            showChevron = ta.getBoolean(R.styleable.GlassListItemView_gliShowChevron, true)
            selectedItem = ta.getBoolean(R.styleable.GlassListItemView_gliSelected, false)
            ta.recycle()
        }

        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        val padH = AnasTheme.dpInt(context, 14f)
        val padV = AnasTheme.dpInt(context, 12f)
        row.setPadding(padH, padV, padH, padV)

        // Icon badge
        val badgeSize = AnasTheme.dpInt(context, 38f)
        badgeContainer.layoutParams = LinearLayout.LayoutParams(badgeSize, badgeSize).apply {
            marginEnd = AnasTheme.dpInt(context, 12f)
        }
        val iconSize = AnasTheme.dpInt(context, 20f)
        ivIcon.layoutParams = LayoutParams(iconSize, iconSize, Gravity.CENTER)
        ivIcon.scaleType = ImageView.ScaleType.FIT_CENTER
        badgeContainer.addView(ivIcon)

        // Title + Subtitle column (with Bengali safe line spacing)
        textColumn.orientation = LinearLayout.VERTICAL
        textColumn.layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)

        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        AnasTheme.applyBengaliSafeTypography(tvTitle, 1.18f)

        tvSubtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        AnasTheme.applyBengaliSafeTypography(tvSubtitle, 1.16f)

        textColumn.addView(tvTitle)
        textColumn.addView(tvSubtitle)

        // Chevron
        val chevSize = AnasTheme.dpInt(context, 20f)
        ivChevron.layoutParams = LinearLayout.LayoutParams(chevSize, chevSize).apply {
            marginStart = AnasTheme.dpInt(context, 8f)
        }
        ivChevron.setImageResource(R.drawable.ic_glass_chevron)
        ivChevron.visibility = if (showChevron) VISIBLE else GONE

        row.addView(badgeContainer)
        row.addView(textColumn)
        row.addView(ivChevron)
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        if (iconRes != 0) ivIcon.setImageResource(iconRes) else badgeContainer.visibility = GONE
        setTitle(titleText)
        setSubtitle(subtitleText)

        AnasTheme.attachTactilePressPhysics(this, 6f, 0.975f)
        applyTokens(AnasTheme.tokens)
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        alpha = if (enabled) 1f else 0.54f
    }

    fun setTitle(text: CharSequence?) {
        tvTitle.text = text ?: ""
    }

    fun setSubtitle(text: CharSequence?) {
        if (text.isNullOrBlank()) {
            tvSubtitle.visibility = GONE
        } else {
            tvSubtitle.visibility = VISIBLE
            tvSubtitle.text = text
        }
    }

    fun setIcon(@DrawableRes resId: Int) {
        if (resId == 0) {
            badgeContainer.visibility = GONE
        } else {
            badgeContainer.visibility = VISIBLE
            ivIcon.setImageResource(resId)
        }
    }

    fun setSelectedItem(selected: Boolean, bluePinkGradient: Boolean = false) {
        selectedItem = selected
        useBluePinkHighlight = bluePinkGradient
        applyTokens(currentTokens)
    }

    fun setSoftPastelAccent(accent: SoftPastelAccent?) {
        pastelAccent = accent
        applyTokens(currentTokens)
    }

    override fun applyTokens(tokens: AnasColorTokens) {
        currentTokens = tokens
        val accent = pastelAccent
        if (selectedItem) {
            background = if (useBluePinkHighlight) {
                AnasTheme.buildSelectedBluePinkPillDrawable(context, cornerRadiusDp, tokens)
            } else {
                AnasTheme.buildPrimaryBluePillDrawable(context, cornerRadiusDp, tokens)
            }
            badgeContainer.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x33FFFFFF)
            }
            ivIcon.imageTintList = ColorStateList.valueOf(tokens.textOnAccent)
            tvTitle.setTextColor(tokens.textOnAccent)
            tvSubtitle.setTextColor(0xFFE2E8F0.toInt())
            ivChevron.imageTintList = ColorStateList.valueOf(tokens.textOnAccent)
            elevation = AnasTheme.dp(context, AnasDimensionTokens.SELECTED_PILL_ELEVATION_DP)
            translationZ = AnasTheme.dp(context, 2f)
        } else if (accent != null) {
            background = AnasTheme.buildSoftPastel3DCardDrawable(context, cornerRadiusDp, accent, tokens)
            elevation = AnasTheme.dp(context, 7.5f)
            translationZ = AnasTheme.dp(context, 0.5f)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                outlineAmbientShadowColor = accent.shadowTint
                outlineSpotShadowColor = accent.shadowTint
            }
            badgeContainer.background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(accent.badgeTop, accent.badgeBottom)
            ).apply {
                shape = GradientDrawable.OVAL
                setStroke(AnasTheme.dpInt(context, 1f), 0xCCFFFFFF.toInt())
            }
            ivIcon.imageTintList = ColorStateList.valueOf(
                if (AnasTheme.currentMode == AnasThemeMode.DARK) tokens.textOnAccent else accent.iconTint
            )
            tvTitle.setTextColor(tokens.textPrimary)
            tvSubtitle.setTextColor(tokens.textSecondary)
            ivChevron.imageTintList = ColorStateList.valueOf(accent.iconTint)
        } else {
            super.applyTokens(tokens)
            elevation = AnasTheme.dp(context, 6f)
            translationZ = 0f
            badgeContainer.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(tokens.iconBadgeBg)
            }
            ivIcon.imageTintList = ColorStateList.valueOf(tokens.iconTint)
            tvTitle.setTextColor(tokens.textPrimary)
            tvSubtitle.setTextColor(tokens.textSecondary)
            ivChevron.imageTintList = ColorStateList.valueOf(tokens.textSecondary)
        }
    }
}

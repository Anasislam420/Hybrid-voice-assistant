package com.anas.ai.ui.design

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import com.anas.ai.R

/**
 * ভাসমান গোল গ্লাস বটম নেভিগেশন বার, মাঝখানে বড় সার্কুলার মাইক বোতামসহ।
 */
class GlassBottomNavView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    data class NavTab(val id: Int, val label: String, @DrawableRes val iconRes: Int)

    private val barCard = GlassCardView(context)
    private val row = LinearLayout(context)
    private val micHalo = FrameLayout(context)
    private val micInner = FrameLayout(context)
    private val micIcon = ImageView(context)

    private val tabViews = mutableListOf<TabHolder>()
    private var selectedIndex = 0
    private var isMicActive = false
    private var isMicMuted = false
    private var currentTokens = AnasTheme.tokens
    private var onTabSelected: ((Int) -> Unit)? = null

    private data class TabHolder(
        val index: Int,
        val container: LinearLayout,
        val icon: ImageView,
        val label: TextView
    )

    private val defaultTabs = listOf(
        NavTab(0, "হোম", R.drawable.ic_glass_home),
        NavTab(1, "স্ক্যান", R.drawable.ic_glass_scan),
        NavTab(2, "স্মৃতি", R.drawable.ic_glass_memory),
        NavTab(3, "চ্যাট", R.drawable.ic_glass_chat),
    )

    init {
        clipChildren = false
        clipToPadding = false

        // Floating 3D glass dock bar
        barCard.cornerRadiusDp = 32f
        barCard.clipChildren = false
        barCard.clipToPadding = false
        val barHeight = AnasTheme.dpInt(context, 72f)
        val barLp = LayoutParams(LayoutParams.MATCH_PARENT, barHeight, Gravity.BOTTOM).apply {
            topMargin = AnasTheme.dpInt(context, 16f)
        }
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.clipChildren = false
        row.clipToPadding = false
        row.setPadding(
            AnasTheme.dpInt(context, 10f),
            AnasTheme.dpInt(context, 8f),
            AnasTheme.dpInt(context, 10f),
            AnasTheme.dpInt(context, 8f)
        )
        barCard.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(barCard, barLp)

        // 3D structured 4 tab keycaps with generous breathing space around the center mic orb
        val pillGap = AnasTheme.dpInt(context, 3f)
        val spacerW = AnasTheme.dpInt(context, 84f)
        defaultTabs.forEachIndexed { idx, tab ->
            if (idx == 2) {
                val spacer = View(context)
                row.addView(spacer, LinearLayout.LayoutParams(spacerW, LayoutParams.MATCH_PARENT))
            }
            val holder = createTabView(tab)
            tabViews.add(holder)
            val lp = LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                marginStart = pillGap
                marginEnd = pillGap
            }
            row.addView(holder.container, lp)
        }

        // Large circular center mic button with soft glowing ring
        val haloSize = AnasTheme.dpInt(context, 72f)
        val innerSize = AnasTheme.dpInt(context, 54f)
        val micIconSize = AnasTheme.dpInt(context, 26f)

        micHalo.layoutParams = LayoutParams(haloSize, haloSize, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        micHalo.isClickable = true
        micHalo.isFocusable = true
        AnasTheme.attachTactilePressPhysics(micHalo, AnasDimensionTokens.MIC_ELEVATION_DP, 0.92f)

        micInner.layoutParams = LayoutParams(innerSize, innerSize, Gravity.CENTER)
        micIcon.setImageResource(R.drawable.ic_glass_mic)
        micIcon.scaleType = ImageView.ScaleType.FIT_CENTER
        micInner.addView(micIcon, LayoutParams(micIconSize, micIconSize, Gravity.CENTER))

        micHalo.addView(micInner)
        addView(micHalo)

        applyTokens(AnasTheme.tokens)
    }

    private fun createTabView(tab: NavTab): TabHolder {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setPadding(
                AnasTheme.dpInt(context, 4f),
                AnasTheme.dpInt(context, 6f),
                AnasTheme.dpInt(context, 4f),
                AnasTheme.dpInt(context, 6f)
            )
        }
        val iv = ImageView(context).apply {
            val sz = AnasTheme.dpInt(context, 20f)
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            setImageResource(tab.iconRes)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val tv = TextView(context).apply {
            text = tab.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            gravity = Gravity.CENTER
            isSingleLine = true
            AnasTheme.applyBengaliSafeTypography(this, 1.12f)
        }
        box.addView(iv)
        box.addView(tv)
        AnasTheme.attachTactilePressPhysics(box, 4f, 0.94f)
        box.setOnClickListener {
            setSelectedTab(tab.id)
            onTabSelected?.invoke(tab.id)
        }
        return TabHolder(tab.id, box, iv, tv)
    }

    fun setSelectedTab(index: Int) {
        selectedIndex = index.coerceIn(0, tabViews.lastIndex)
        renderSelection()
    }

    fun setOnTabSelectedListener(listener: (Int) -> Unit) {
        onTabSelected = listener
    }

    fun setOnMicClickListener(listener: OnClickListener) {
        micHalo.setOnClickListener(listener)
    }

    fun setOnMicLongClickListener(listener: OnLongClickListener) {
        micHalo.setOnLongClickListener(listener)
    }

    /** ভয়েস সেশন ও মিউট অবস্থা অনুযায়ী সেন্টার মাইক বোতামের রঙ, ৩ডি গ্লো ও আইকন আপডেট করে (অন্য স্ক্রিন থেকে ফিরলেও টিকে থাকে)। */
    fun setMicState(active: Boolean, muted: Boolean = false) {
        isMicActive = active
        isMicMuted = muted
        renderMicAppearance()
    }

    private fun renderMicAppearance() {
        val t = currentTokens
        val active = isMicActive
        val muted = isMicMuted

        val haloTop = when {
            muted -> 0xFFFB7185.toInt()
            active -> 0xFFFF5E99.toInt()
            else -> t.accentBlue
        }
        val haloBottom = when {
            muted -> 0xFFBE123C.toInt()
            active -> 0xFFD946EF.toInt()
            else -> t.accentBlueDeep
        }
        micHalo.background = build3DMicHaloDrawable(
            Color.argb(225, Color.red(haloTop), Color.green(haloTop), Color.blue(haloTop)),
            Color.argb(245, Color.red(haloBottom), Color.green(haloBottom), Color.blue(haloBottom))
        )
        micHalo.elevation = AnasTheme.dp(
            context,
            if (active || muted) AnasDimensionTokens.MIC_ELEVATION_DP + 3f else AnasDimensionTokens.MIC_ELEVATION_DP
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val shadowBase = if (muted) 0xFFBE123C.toInt() else if (active) 0xFFDB2777.toInt() else t.accentBlueDeep
            val glowShadow = Color.argb(if (active || muted) 155 else 125, Color.red(shadowBase), Color.green(shadowBase), Color.blue(shadowBase))
            micHalo.outlineAmbientShadowColor = glowShadow
            micHalo.outlineSpotShadowColor = glowShadow
        }

        val rim = AnasTheme.dpInt(context, 1.8f)
        val innerShadowColor = when {
            muted -> 0x459F1239
            active -> 0x509D174D
            else -> 0x304B6B98
        }
        val innerColors = when {
            muted -> intArrayOf(0xFFFFF1F2.toInt(), 0xFFFFE4E6.toInt())
            active -> intArrayOf(0xFFFF4D8D.toInt(), 0xFFEC4899.toInt())
            else -> intArrayOf(0xFFFFFFFF.toInt(), 0xFFEAF3FE.toInt())
        }
        val innerCircle = LayerDrawable(
            arrayOf(
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(innerShadowColor)
                },
                GradientDrawable(GradientDrawable.Orientation.TL_BR, innerColors).apply {
                    shape = GradientDrawable.OVAL
                    setStroke(AnasTheme.dpInt(context, 1.2f), if (active && !muted) 0xE6FFE4F3.toInt() else 0xFFFFFFFF.toInt())
                }
            )
        ).apply {
            setLayerInset(0, 0, rim, 0, 0)
            setLayerInset(1, 0, 0, 0, rim)
        }
        micInner.background = innerCircle
        micInner.elevation = AnasTheme.dp(context, if (active || muted) 6f else 4f)

        val targetScale = if (active && !muted) 1.06f else 1.0f
        if (micHalo.scaleX != targetScale) {
            micHalo.animate().scaleX(targetScale).scaleY(targetScale).setDuration(180L).start()
        }

        micIcon.setImageResource(if (muted) R.drawable.ic_cockpit_mic_off else R.drawable.ic_glass_mic)
        micIcon.imageTintList = ColorStateList.valueOf(
            when {
                muted -> 0xFFBE123C.toInt()
                active -> 0xFFFFFFFF.toInt()
                else -> t.accentBlueDeep
            }
        )
    }

    fun applyTokens(tokens: AnasColorTokens = AnasTheme.tokens) {
        currentTokens = tokens
        barCard.applyTokens(tokens)
        barCard.elevation = AnasTheme.dp(context, AnasDimensionTokens.NAV_ELEVATION_DP)
        renderMicAppearance()
        renderSelection()
    }

    private fun build3DMicHaloDrawable(c1: Int, c2: Int): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(c1, c2)).apply {
            shape = GradientDrawable.OVAL
            setStroke(AnasTheme.dpInt(context, 2f), 0xCCFFFFFF.toInt())
        }

    private fun renderSelection() {
        val t = currentTokens
        tabViews.forEach { holder ->
            if (holder.index == selectedIndex) {
                holder.container.background = AnasTheme.buildPrimaryBluePillDrawable(context, 20f, t)
                holder.container.elevation = AnasTheme.dp(context, 9f)
                holder.container.translationY = -AnasTheme.dp(context, 2f)
                holder.icon.imageTintList = ColorStateList.valueOf(t.textOnAccent)
                holder.label.setTextColor(t.textOnAccent)
            } else {
                holder.container.background = AnasTheme.buildNeumorphicRaisedDrawable(
                    context, cornerRadiusDp = 18f, borderWidthDp = 1.1f, t = t
                )
                holder.container.elevation = AnasTheme.dp(context, 4.5f)
                holder.container.translationY = 0f
                holder.icon.imageTintList = ColorStateList.valueOf(t.textPrimary)
                holder.label.setTextColor(t.textSecondary)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val shadowColor = if (holder.index == selectedIndex) {
                    Color.argb(120, Color.red(t.accentBlueDeep), Color.green(t.accentBlueDeep), Color.blue(t.accentBlueDeep))
                } else {
                    Color.argb(58, Color.red(t.textPrimary), Color.green(t.textPrimary), Color.blue(t.textPrimary))
                }
                holder.container.outlineAmbientShadowColor = shadowColor
                holder.container.outlineSpotShadowColor = shadowColor
            }
        }
    }
}

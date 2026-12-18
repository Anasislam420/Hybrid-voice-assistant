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

        // Floating glass bar
        barCard.cornerRadiusDp = 30f
        val barHeight = AnasTheme.dpInt(context, 68f)
        val barLp = LayoutParams(LayoutParams.MATCH_PARENT, barHeight, Gravity.BOTTOM).apply {
            topMargin = AnasTheme.dpInt(context, 14f)
        }
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(
            AnasTheme.dpInt(context, 10f),
            AnasTheme.dpInt(context, 6f),
            AnasTheme.dpInt(context, 10f),
            AnasTheme.dpInt(context, 6f)
        )
        barCard.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(barCard, barLp)

        // Build 4 tabs with a center spacer for the protruding mic button
        defaultTabs.forEachIndexed { idx, tab ->
            if (idx == 2) {
                val spacer = View(context)
                val spacerW = AnasTheme.dpInt(context, 78f)
                row.addView(spacer, LinearLayout.LayoutParams(spacerW, LayoutParams.MATCH_PARENT))
            }
            val holder = createTabView(tab)
            tabViews.add(holder)
            row.addView(holder.container, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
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

    /** ভয়েস সেশন ও মিউট অবস্থা অনুযায়ী সেন্টার মাইক বোতামের গ্লো ও আইকন রঙ আপডেট করে। */
    fun setMicState(active: Boolean, muted: Boolean = false) {
        val t = currentTokens
        val c1 = when {
            muted -> t.danger
            active -> t.accentPink
            else -> t.accentBlue
        }
        val c2 = when {
            muted -> 0xFF9F1239.toInt()
            active -> t.accentBlueDeep
            else -> t.accentBlueDeep
        }
        val haloBg = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                Color.argb(215, Color.red(c1), Color.green(c1), Color.blue(c1)),
                Color.argb(240, Color.red(c2), Color.green(c2), Color.blue(c2))
            )
        ).apply {
            shape = GradientDrawable.OVAL
            setStroke(AnasTheme.dpInt(context, 2f), 0xB3FFFFFF.toInt())
        }
        micHalo.background = haloBg
        micIcon.setImageResource(if (muted) R.drawable.ic_cockpit_mic_off else R.drawable.ic_glass_mic)
        micIcon.imageTintList = ColorStateList.valueOf(if (muted) t.danger else if (active) t.accentPink else t.accentBlueDeep)
    }

    fun applyTokens(tokens: AnasColorTokens = AnasTheme.tokens) {
        currentTokens = tokens
        barCard.applyTokens(tokens)
        barCard.elevation = AnasTheme.dp(context, AnasDimensionTokens.NAV_ELEVATION_DP)

        // 3D floating blue outer halo + raised inner white sphere
        micHalo.background = build3DMicHaloDrawable(
            Color.argb(205, Color.red(tokens.accentBlue), Color.green(tokens.accentBlue), Color.blue(tokens.accentBlue)),
            Color.argb(240, Color.red(tokens.accentBlueDeep), Color.green(tokens.accentBlueDeep), Color.blue(tokens.accentBlueDeep))
        )
        micHalo.elevation = AnasTheme.dp(context, AnasDimensionTokens.MIC_ELEVATION_DP)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val glowShadow = Color.argb(125, Color.red(tokens.accentBlueDeep), Color.green(tokens.accentBlueDeep), Color.blue(tokens.accentBlueDeep))
            micHalo.outlineAmbientShadowColor = glowShadow
            micHalo.outlineSpotShadowColor = glowShadow
        }

        val rim = AnasTheme.dpInt(context, 1.5f)
        val innerCircle = LayerDrawable(
            arrayOf(
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0x304B6B98)
                },
                GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(0xFFFFFFFF.toInt(), 0xFFEAF3FE.toInt())
                ).apply {
                    shape = GradientDrawable.OVAL
                    setStroke(AnasTheme.dpInt(context, 1f), 0xFFFFFFFF.toInt())
                }
            )
        ).apply {
            setLayerInset(0, 0, rim, 0, 0)
            setLayerInset(1, 0, 0, 0, rim)
        }
        micInner.background = innerCircle
        micInner.elevation = AnasTheme.dp(context, 4f)
        micIcon.imageTintList = ColorStateList.valueOf(tokens.accentBlueDeep)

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
                holder.container.elevation = AnasTheme.dp(context, 8f)
                holder.container.translationY = -AnasTheme.dp(context, 1.5f)
                holder.icon.imageTintList = ColorStateList.valueOf(t.textOnAccent)
                holder.label.setTextColor(t.textOnAccent)
            } else {
                holder.container.background = AnasTheme.buildNeumorphicRaisedDrawable(
                    context, cornerRadiusDp = 18f, borderWidthDp = 0.8f, t = t
                )
                holder.container.elevation = AnasTheme.dp(context, 2f)
                holder.container.translationY = 0f
                holder.icon.imageTintList = ColorStateList.valueOf(t.textPrimary)
                holder.label.setTextColor(t.textSecondary)
            }
        }
    }
}

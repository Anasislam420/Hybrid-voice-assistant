package com.anas.ai.ui.design

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.appcompat.app.AlertDialog
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.CompositePageTransformer
import androidx.viewpager2.widget.MarginPageTransformer
import androidx.viewpager2.widget.ViewPager2
import com.anas.ai.R
import com.anas.ai.core.Personality
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.shape.CornerFamily
import com.google.android.material.shape.RelativeCornerSize
import com.google.android.material.shape.ShapeAppearanceModel
import kotlin.math.abs

data class PersonalityVisualMeta(
    @DrawableRes val avatarResId: Int,
    val glowColor: Int,
    val borderColor: Int,
    val subtitleBn: String,
    val displayNameBn: String,
    val roleTagBn: String,
    val shortBioBn: String
)

/**
 * সব পার্সোনাল মোডের জন্য গোল প্রোফাইল ছবি (ShapeableImageView 50% + গ্লোয়িং বর্ডার) ও
 * ফটো কার্ড ভিত্তিক ক্যারোসেল সিলেক্টর (Photo Card Picker)।
 * res/drawable/-এ `avatar_mari`, `avatar_alia`, `avatar_liya`, `avatar_beru`, `avatar_jarvis`
 * নামের ছবি রাখলেই স্বয়ংক্রিয়ভাবে গোল অ্যাভাটার ও ফটো কার্ডে ব্যবহৃত হবে।
 */
object PersonalityAvatarHelper {

    /** ফটো কার্ড সিলেক্টরের নির্ধারিত ক্রম (ডিফল্ট: মারিয়া প্রথম)। */
    val photoCardOrder: List<Personality> = listOf(
        Personality.GIRLFRIEND,
        Personality.ASSISTANT,
        Personality.COMIC,
        Personality.BERU,
        Personality.ROOT_PRO
    )

    fun metaFor(personality: Personality): PersonalityVisualMeta = when (personality) {
        Personality.GIRLFRIEND -> PersonalityVisualMeta(
            avatarResId = R.drawable.avatar_mari,
            glowColor = 0xFFF472B6.toInt(),
            borderColor = 0xFFFBCFE8.toInt(),
            subtitleBn = "স্নেহময়ী ও প্রাণবন্ত সঙ্গী • Aoede",
            displayNameBn = "মারিয়া",
            roleTagBn = "রোমান্টিক / গার্লফ্রেন্ড",
            shortBioBn = "আপনার সবচেয়ে কাছের যত্নশীল, প্রাণবন্ত ও আবেগময় সঙ্গী।"
        )
        Personality.ASSISTANT -> PersonalityVisualMeta(
            avatarResId = R.drawable.avatar_alia,
            glowColor = 0xFF4BA3FF.toInt(),
            borderColor = 0xFFBAE6FD.toInt(),
            subtitleBn = "স্মার্ট ও বিনয়ী সহকারী • Kore",
            displayNameBn = "আলিয়া",
            roleTagBn = "সহকারী",
            shortBioBn = "ভদ্র, দ্রুত ও স্মার্ট সহকারী—আপনার দৈনন্দিন সব কাজের জন্য।"
        )
        Personality.COMIC -> PersonalityVisualMeta(
            avatarResId = R.drawable.avatar_liya,
            glowColor = 0xFFF59E0B.toInt(),
            borderColor = 0xFFFDE68A.toInt(),
            subtitleBn = "হাস্যরস ও ধাঁধা সঙ্গী • Aoede",
            displayNameBn = "লিয়া",
            roleTagBn = "হাস্যরস ও ধাঁধা",
            shortBioBn = "চঞ্চল ও প্রাণখোলা কমেডি সঙ্গী—ধাঁধা ও মজার আড্ডায় সেরা।"
        )
        Personality.BERU -> PersonalityVisualMeta(
            avatarResId = R.drawable.avatar_beru,
            glowColor = 0xFF8B5CF6.toInt(),
            borderColor = 0xFFD8B4FE.toInt(),
            subtitleBn = "শ্যাডো মার্শাল ও অ্যান্ট কিং • Fenrir",
            displayNameBn = "বিরু (মিরু)",
            roleTagBn = "শ্যাডো মার্শাল",
            shortBioBn = "গম্ভীর, নির্ভীক শ্যাডো মার্শাল ও জেজু আইল্যান্ডের অ্যান্ট কিং।"
        )
        Personality.ROOT_PRO -> PersonalityVisualMeta(
            avatarResId = R.drawable.avatar_jarvis,
            glowColor = 0xFF38BDF8.toInt(),
            borderColor = 0xFF7DD3FC.toInt(),
            subtitleBn = "কৌশলগত সিস্টেম কমান্ডার • Charon",
            displayNameBn = "জার্ভিস",
            roleTagBn = "রুট ও টুলস",
            shortBioBn = "শান্ত, তীক্ষ্ণ বুদ্ধিমান কৌশলগত কমান্ডার ও সিস্টেম বিশেষজ্ঞ।"
        )
    }

    fun bindCircularAvatar(
        imageView: ShapeableImageView,
        glowContainer: View?,
        personality: Personality,
        strokeWidthDp: Float = 1.6f
    ) {
        val meta = metaFor(personality)
        imageView.scaleType = ImageView.ScaleType.CENTER_CROP
        imageView.shapeAppearanceModel = ShapeAppearanceModel.builder()
            .setAllCornerSizes(RelativeCornerSize(0.5f))
            .build()
        imageView.strokeWidth = AnasTheme.dp(imageView.context, strokeWidthDp)
        imageView.strokeColor = ColorStateList.valueOf(meta.borderColor)
        imageView.setImageResource(meta.avatarResId)

        if (glowContainer != null) {
            glowContainer.background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    Color.argb(115, Color.red(meta.glowColor), Color.green(meta.glowColor), Color.blue(meta.glowColor)),
                    Color.argb(40, Color.red(meta.glowColor), Color.green(meta.glowColor), Color.blue(meta.glowColor))
                )
            ).apply {
                shape = GradientDrawable.OVAL
                setStroke(
                    AnasTheme.dpInt(glowContainer.context, 1.5f),
                    Color.argb(210, Color.red(meta.glowColor), Color.green(meta.glowColor), Color.blue(meta.glowColor))
                )
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                glowContainer.outlineAmbientShadowColor = meta.glowColor
                glowContainer.outlineSpotShadowColor = meta.glowColor
            }
            glowContainer.elevation = AnasTheme.dp(glowContainer.context, 6f)
        }
    }

    class PersonaPhotoCardAdapter(
        private val items: List<Personality> = photoCardOrder,
        initialSelection: Personality = Personality.GIRLFRIEND,
        private val onCardTapped: (Int, Personality) -> Unit
    ) : RecyclerView.Adapter<PersonaPhotoCardAdapter.CardVH>() {

        var selectedPersonality: Personality =
            if (items.contains(initialSelection)) initialSelection else items.first()
            private set

        fun selectAt(position: Int, notify: Boolean = true): Personality {
            val picked = items.getOrNull(position) ?: items.first()
            if (selectedPersonality != picked) {
                selectedPersonality = picked
                if (notify) notifyDataSetChanged()
            }
            return picked
        }

        fun selectPersonality(personality: Personality, notify: Boolean = true): Int {
            val idx = items.indexOf(personality).takeIf { it >= 0 } ?: 0
            selectedPersonality = items[idx]
            if (notify) notifyDataSetChanged()
            return idx
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CardVH {
            val v = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_persona_photo_card, parent, false)
            return CardVH(v)
        }

        override fun onBindViewHolder(holder: CardVH, position: Int) {
            holder.bind(items[position], items[position] == selectedPersonality, position)
        }

        override fun getItemCount(): Int = items.size

        inner class CardVH(itemView: View) : RecyclerView.ViewHolder(itemView) {
            private val shell: FrameLayout = itemView.findViewById(R.id.cardPhotoShell)
            private val ivPhoto: ShapeableImageView = itemView.findViewById(R.id.ivPersonaPhoto)
            private val tvBadge: TextView = itemView.findViewById(R.id.tvSelectedBadge)
            private val tvRole: TextView = itemView.findViewById(R.id.tvPersonaRoleTag)
            private val tvName: TextView = itemView.findViewById(R.id.tvPersonaCardName)
            private val tvBio: TextView = itemView.findViewById(R.id.tvPersonaCardBio)

            fun bind(p: Personality, isSelected: Boolean, position: Int) {
                val ctx = itemView.context
                val meta = metaFor(p)
                val radiusPx = AnasTheme.dp(ctx, 22f)

                ivPhoto.scaleType = ImageView.ScaleType.CENTER_CROP
                ivPhoto.shapeAppearanceModel = ShapeAppearanceModel.builder()
                    .setAllCorners(CornerFamily.ROUNDED, radiusPx)
                    .build()
                ivPhoto.setImageResource(meta.avatarResId)

                tvRole.text = meta.roleTagBn
                tvName.text = meta.displayNameBn
                tvBio.text = meta.shortBioBn
                AnasTheme.applyBengaliSafeTypography(tvRole, 1.12f)
                AnasTheme.applyBengaliSafeTypography(tvName, 1.16f)
                AnasTheme.applyBengaliSafeTypography(tvBio, 1.15f)

                if (isSelected) {
                    ivPhoto.strokeWidth = AnasTheme.dp(ctx, 2.5f)
                    ivPhoto.strokeColor = ColorStateList.valueOf(meta.glowColor)
                    tvBadge.visibility = View.VISIBLE
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        shell.outlineAmbientShadowColor = meta.glowColor
                        shell.outlineSpotShadowColor = meta.glowColor
                    }
                    shell.elevation = AnasTheme.dp(ctx, 16f)
                    shell.animate().scaleX(1.03f).scaleY(1.03f).setDuration(200L).start()
                } else {
                    ivPhoto.strokeWidth = AnasTheme.dp(ctx, 1.2f)
                    ivPhoto.strokeColor = ColorStateList.valueOf(0x47FFFFFF)
                    tvBadge.visibility = View.GONE
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        shell.outlineAmbientShadowColor = 0x55000000
                        shell.outlineSpotShadowColor = 0x66000000
                    }
                    shell.elevation = AnasTheme.dp(ctx, 7f)
                    shell.animate().scaleX(0.95f).scaleY(0.95f).setDuration(200L).start()
                }

                shell.setOnClickListener {
                    performSoftHaptic(shell)
                    onCardTapped(position, p)
                }
            }
        }
    }

    /**
     * `ViewPager2` ফটো কার্ড ক্যারোসেল সেটআপ:
     * - পাশের কার্ডগুলো হালকা উঁকি দেয়, সিলেক্টেড কার্ড `1.03f` স্কেলে গ্লোয়িং বর্ডার ও ব্যাজ দেখায়।
     * - সুইপ বা ট্যাপ করলে হ্যাপটিক ফিডব্যাক ও ডট ইন্ডিকেটর আপডেট হয়।
     */
    fun configurePhotoCarousel(
        viewPager: ViewPager2,
        dotsContainer: LinearLayout,
        initialSelection: Personality = Personality.GIRLFRIEND,
        onSelectionChanged: (Personality) -> Unit
    ): PersonaPhotoCardAdapter {
        val ctx = viewPager.context
        val items = photoCardOrder
        lateinit var adapter: PersonaPhotoCardAdapter

        fun renderDots(selectedIdx: Int) {
            dotsContainer.removeAllViews()
            val dotH = AnasTheme.dpInt(ctx, 7f)
            val margin = AnasTheme.dpInt(ctx, 4f)
            items.forEachIndexed { idx, p ->
                val active = idx == selectedIdx
                val meta = metaFor(p)
                val dot = View(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        if (active) AnasTheme.dpInt(ctx, 20f) else dotH,
                        dotH
                    ).apply {
                        marginStart = margin
                        marginEnd = margin
                    }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dotH / 2f
                        setColor(if (active) meta.glowColor else 0x4D94A3B8)
                    }
                }
                dotsContainer.addView(dot)
            }
        }

        adapter = PersonaPhotoCardAdapter(items, initialSelection) { pos, picked ->
            adapter.selectAt(pos, notify = true)
            viewPager.setCurrentItem(pos, true)
            renderDots(pos)
            onSelectionChanged(picked)
        }

        viewPager.adapter = adapter
        viewPager.offscreenPageLimit = 2
        viewPager.clipToPadding = false
        viewPager.clipChildren = false
        (viewPager.getChildAt(0) as? RecyclerView)?.apply {
            val sidePad = AnasTheme.dpInt(ctx, 42f)
            setPadding(sidePad, 0, sidePad, 0)
            clipToPadding = false
            clipChildren = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }

        val transformer = CompositePageTransformer().apply {
            addTransformer(MarginPageTransformer(AnasTheme.dpInt(ctx, 10f)))
            addTransformer { page, position ->
                val r = 1f - abs(position)
                val scale = 0.90f + r * 0.13f
                page.scaleY = scale
                page.alpha = 0.72f + r * 0.28f
            }
        }
        viewPager.setPageTransformer(transformer)

        val initIdx = adapter.selectPersonality(initialSelection, notify = false)
        viewPager.setCurrentItem(initIdx, false)
        renderDots(initIdx)

        viewPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                val prev = adapter.selectedPersonality
                val picked = adapter.selectAt(position, notify = true)
                renderDots(position)
                if (prev != picked) {
                    performSoftHaptic(viewPager)
                    onSelectionChanged(picked)
                }
            }
        })

        return adapter
    }

    private fun performSoftHaptic(view: View) {
        runCatching {
            val flag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                HapticFeedbackConstants.KEYBOARD_PRESS
            } else {
                HapticFeedbackConstants.KEYBOARD_TAP
            }
            view.performHapticFeedback(flag)
        }
    }

    fun buildModeRowView(
        context: Context,
        personality: Personality,
        selected: Boolean,
        onClick: () -> Unit
    ): GlassCardView {
        val rowCard = LayoutInflater.from(context)
            .inflate(R.layout.item_personality_mode, null, false) as GlassCardView
        styleModeRowCard(rowCard, personality, selected)
        AnasTheme.attachTactilePressPhysics(rowCard, if (selected) 11f else 7f, 0.975f)
        rowCard.setOnClickListener { onClick() }
        return rowCard
    }

    fun styleModeRowCard(rowCard: GlassCardView, personality: Personality, selected: Boolean) {
        val t = AnasTheme.tokens
        val meta = metaFor(personality)
        val glowRing = rowCard.findViewById<FrameLayout>(R.id.avatarGlowRing)
        val ivAvatar = rowCard.findViewById<ShapeableImageView>(R.id.ivModeAvatar)
        val tvTitle = rowCard.findViewById<TextView>(R.id.tvModeTitle)
        val tvSub = rowCard.findViewById<TextView>(R.id.tvModeSub)
        val ivSelected = rowCard.findViewById<ImageView>(R.id.ivModeSelected)

        bindCircularAvatar(ivAvatar, glowRing, personality)
        tvTitle.text = personality.labelBn
        tvSub.text = meta.subtitleBn
        AnasTheme.applyBengaliSafeTypography(tvTitle, 1.18f)
        AnasTheme.applyBengaliSafeTypography(tvSub, 1.14f)

        if (selected) {
            rowCard.background = AnasTheme.buildSelectedBluePinkPillDrawable(
                rowCard.context,
                cornerRadiusDp = 22f,
                t = t
            )
            rowCard.elevation = AnasTheme.dp(rowCard.context, AnasDimensionTokens.SELECTED_PILL_ELEVATION_DP)
            tvTitle.setTextColor(t.textOnAccent)
            tvSub.setTextColor(0xFFE2E8F0.toInt())
            ivSelected.visibility = View.VISIBLE
            ivSelected.imageTintList = ColorStateList.valueOf(t.textOnAccent)
        } else {
            val accent = AnasTheme.sidebarPastelAccent(
                when (personality) {
                    Personality.ASSISTANT -> "chat"
                    Personality.GIRLFRIEND -> "memory"
                    Personality.ROOT_PRO -> "tools"
                    Personality.COMIC -> "notif"
                    Personality.BERU -> "avatar"
                }
            )
            rowCard.background = AnasTheme.buildSoftPastel3DCardDrawable(
                rowCard.context,
                cornerRadiusDp = 22f,
                accent = accent,
                t = t
            )
            rowCard.elevation = AnasTheme.dp(rowCard.context, 7f)
            tvTitle.setTextColor(t.textPrimary)
            tvSub.setTextColor(t.textSecondary)
            ivSelected.visibility = View.GONE
        }
    }

    fun showPersonalityChooserDialog(
        context: Context,
        current: Personality,
        title: String = context.getString(R.string.mode_title),
        onSelected: (Personality) -> Unit
    ) {
        val dp = { v: Float -> AnasTheme.dpInt(context, v) }

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_cosmic_step_card)
            setPadding(dp(16f), dp(18f), dp(16f), dp(16f))
            elevation = AnasTheme.dp(context, 16f)
        }
        val tvHeader = TextView(context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(0xFFF8FAFC.toInt())
            AnasTheme.applyBengaliSafeTypography(this, 1.2f)
        }
        val tvSub = TextView(context).apply {
            text = "সোয়াইপ বা ট্যাপ করে আপনার সঙ্গী নির্বাচন করুন"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(0xFF94A3B8.toInt())
            setPadding(0, dp(2f), 0, dp(12f))
            AnasTheme.applyBengaliSafeTypography(this, 1.15f)
        }
        container.addView(tvHeader)
        container.addView(tvSub)

        val viewPager = ViewPager2(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(276f)
            )
        }
        val dotsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(10f)
                bottomMargin = dp(14f)
            }
        }

        val adapter = configurePhotoCarousel(viewPager, dotsRow, current) {}
        container.addView(viewPager)
        container.addView(dotsRow)

        val btnConfirm = GlassButtonView(context).apply {
            setVariant(GlassButtonView.Variant.PRIMARY_BLUE)
            setText("কথা শুরু করুন")
            setIcon(R.drawable.ic_glass_bolt)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        container.addView(btnConfirm)

        val dialog = AlertDialog.Builder(context)
            .setView(container)
            .create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        btnConfirm.setOnClickListener {
            val chosen = adapter.selectedPersonality
            dialog.dismiss()
            onSelected(chosen)
        }
        dialog.show()
    }
}

package com.anas.ai.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.annotation.DrawableRes
import androidx.appcompat.app.AppCompatActivity
import com.anas.ai.AnasApp
import com.anas.ai.R
import com.anas.ai.databinding.ActivitySettingsBinding
import com.anas.ai.ui.design.AnasTheme
import com.anas.ai.ui.design.GlassCardView
import com.anas.ai.ui.design.GlassNavHelper
import com.anas.ai.ui.design.GlassScreenRouter

/**
 * রেফারেন্স গ্লাস স্টাইলে গ্রুপভিত্তিক সেটিংস স্ক্রিন।
 * সব বিদ্যমান সেটিংস কোনো কিছু না হারিয়ে কাজ অনুযায়ী গ্রুপ করা হয়েছে এবং সার্চসহ সাব-স্ক্রিনে খোলে।
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var b: ActivitySettingsBinding
    private val app by lazy { application as AnasApp }

    private data class SettingsItem(
        val title: String,
        val subtitle: String,
        @DrawableRes val iconRes: Int,
        val keywords: String,
        val onClick: () -> Unit
    )

    private data class SettingsGroup(
        val header: String,
        val items: List<SettingsItem>
    )

    private var currentQuery: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        GlassNavHelper.prepareGlassActivity(this)
        super.onCreate(savedInstanceState)
        b = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(b.root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                GlassNavHelper.finishWithTransition(this@SettingsActivity)
            }
        })

        b.topBar.setOnLeftClickListener { GlassNavHelper.finishWithTransition(this) }
        b.topBar.setOnRightClickListener {
            Toast.makeText(this, "সব সিস্টেম কনফিগারেশন সিঙ্কড আছে", Toast.LENGTH_SHORT).show()
        }

        b.etSearchSettings.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                currentQuery = s?.toString()?.trim().orEmpty()
                renderGroups()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    override fun onResume() {
        super.onResume()
        AnasTheme.applySystemBars(this)
        val t = AnasTheme.tokens
        b.bgGradient.applyTokens(t)
        b.topBar.applyTokens(t)
        b.cardSearch.applyTokens(t)
        b.etSearchSettings.setTextColor(t.textPrimary)
        b.etSearchSettings.setHintTextColor(t.textMuted)
        renderGroups()
    }

    private fun buildGroups(): List<SettingsGroup> {
        val engine = app.engine
        val keyMasked = engine.store.apiKey?.let { com.anas.ai.core.SecureKeyStore.mask(it) } ?: "কী সেট করা নেই"
        val wakeState = if (engine.store.wakeWordEnabled) "চালু" else "বন্ধ"

        return listOf(
            SettingsGroup(
                header = "অ্যাকাউন্ট",
                items = listOf(
                    SettingsItem(
                        title = "ব্যক্তিগত",
                        subtitle = "নাম (${engine.globalMemory.userName}), Gemini API কী ($keyMasked), মডেল ও Google Search",
                        iconRes = R.drawable.ic_glass_user,
                        keywords = "account profile name api key gemini model google search grounding internet ব্যক্তিগত নাম কী সার্চ"
                    ) { openSection(SettingsDetailActivity.SEC_ACCOUNT) }
                )
            ),
            SettingsGroup(
                header = "অ্যাসিস্ট্যান্ট",
                items = listOf(
                    SettingsItem(
                        title = "পারসোনা, ভাষা ও অ্যাভাটার",
                        subtitle = "বর্তমান: ${engine.store.personality.labelBn}",
                        iconRes = R.drawable.ic_glass_heart,
                        keywords = "persona language avatar voice character পারসোনা ভাষা অ্যাভাটার"
                    ) { openSection(SettingsDetailActivity.SEC_PERSONA) },
                    SettingsItem(
                        title = "অর্ব স্টাইল",
                        subtitle = when (engine.store.orbStyle) {
                            com.anas.ai.core.SecureKeyStore.ORB_STYLE_CHARACTER -> "ক্যারেক্টার ছবি"
                            com.anas.ai.core.SecureKeyStore.ORB_STYLE_EARTH -> "প্রসিডিউরাল পৃথিবী"
                            else -> "নীল-বেগুনি ওয়েভ অর্ব (ডিফল্ট)"
                        },
                        iconRes = R.drawable.ic_glass_globe,
                        keywords = "orb style character earth globe lottie wave অর্ব স্টাইল ক্যারেক্টার ছবি পৃথিবী"
                    ) { openSection(SettingsDetailActivity.SEC_ORB_STYLE) },
                    SettingsItem(
                        title = "ভয়েস ইঞ্জিন ও ওয়েক-ওয়ার্ড",
                        subtitle = run {
                            val lockState = when {
                                !com.anas.ai.voiceid.SpeakerModelRunner.OWNER_VOICE_MODEL_ENABLED -> "কণ্ঠ লক সাময়িকভাবে বন্ধ"
                                engine.ownerVoiceStore.ownerVoiceLockEnabled && engine.ownerVoiceStore.hasEnrolledVoiceprint() -> "মালিকের কণ্ঠ লক চালু"
                                engine.ownerVoiceStore.ownerVoiceLockEnabled -> "কণ্ঠ লক (ভয়েস যোগ করুন)"
                                else -> "কণ্ঠ লক বন্ধ"
                            }
                            "Hey Anas ($wakeState), $lockState ও মডেল ইমপোর্ট"
                        },
                        iconRes = R.drawable.ic_glass_mic,
                        keywords = "voice wake word wakeword hey anas mic battery owner speaker lock ভয়েস ওয়েক ওয়ার্ড মালিক কণ্ঠ লক"
                    ) { openSection(SettingsDetailActivity.SEC_VOICE) },
                    SettingsItem(
                        title = "মোড ও পার্সোনাল মেমরি",
                        subtitle = "গার্লফ্রেন্ড মোড (ইনবিল্ট কোড) ও পার্সোনাল মেমরি",
                        iconRes = R.drawable.ic_glass_lock,
                        keywords = "girlfriend secret mode romantic comic মোড গার্লফ্রেন্ড মেমরি"
                    ) { openSection(SettingsDetailActivity.SEC_MODES) },
                    SettingsItem(
                        title = "স্কিল ও সাব-এজেন্ট",
                        subtitle = "অটো-স্কিল, বিনোদন ইঞ্জিন ও ব্যাকগ্রাউন্ড এজেন্ট",
                        iconRes = R.drawable.ic_glass_bolt,
                        keywords = "skill subagent comic agent স্কিল সাব এজেন্ট"
                    ) { openSection(SettingsDetailActivity.SEC_SKILLS) }
                )
            ),
            SettingsGroup(
                header = "অটোমেশন ও এজেন্ট",
                items = listOf(
                    SettingsItem(
                        title = "অ্যাক্সেসিবিলিটি ও ফ্লোটিং ওভারলে",
                        subtitle = "স্ক্রিন পড়া, ট্যাপ অটোমেশন ও ভাসমান অ্যানিমেশন",
                        iconRes = R.drawable.ic_glass_scan,
                        keywords = "accessibility overlay screen automation অ্যাক্সেসিবিলিটি ওভারলে"
                    ) { openSection(SettingsDetailActivity.SEC_A11Y_OVERLAY) },
                    SettingsItem(
                        title = "রুট ও সেফটি কন্ট্রোল",
                        subtitle = "Root অবস্থা: ${engine.rootChecker.status.name}, অটো-অনুমোদন",
                        iconRes = R.drawable.ic_glass_shield,
                        keywords = "root safety permission approval রুট সেফটি"
                    ) { openSection(SettingsDetailActivity.SEC_ROOT) },
                    SettingsItem(
                        title = "রুটিন ও প্রোঅ্যাক্টিভ সঙ্গী",
                        subtitle = "দৈনিক লিমিট, নীরব সময় ও অ্যাপ মনিটরিং",
                        iconRes = R.drawable.ic_glass_routine,
                        keywords = "routine proactive quiet limit রুটিন প্রোঅ্যাক্টিভ"
                    ) { openSection(SettingsDetailActivity.SEC_PROACTIVE) },
                    SettingsItem(
                        title = "AI কলিং এজেন্ট",
                        subtitle = "WhatsApp, Messenger ও IMO কল অটো-অ্যাসিস্ট্যান্ট",
                        iconRes = R.drawable.ic_glass_phone,
                        keywords = "calling agent whatsapp messenger imo call কলিং এজেন্ট"
                    ) { GlassNavHelper.openScreen(this, Intent(this, CallingAgentSettingsActivity::class.java)) }
                )
            ),
            SettingsGroup(
                header = "কাজ ও মেসেজ",
                items = listOf(
                    SettingsItem(
                        title = "ইমেইল, মেসেজ ও সোশ্যাল অটোমেশন",
                        subtitle = "WhatsApp, Messenger, Facebook, Gmail ও ডায়াগনস্টিক লগ",
                        iconRes = R.drawable.ic_glass_mail,
                        keywords = "email message whatsapp messenger facebook gmail logs ইমেইল মেসেজ"
                    ) { openSection(SettingsDetailActivity.SEC_MESSAGING) }
                )
            ),
            SettingsGroup(
                header = "যুক্ত অ্যাকাউন্ট",
                items = listOf(
                    SettingsItem(
                        title = "কানেক্টর (GitHub, Notion, Telegram, AURELIA)",
                        subtitle = "বাহ্যিক ওয়ার্কস্পেস টোকেন ও AURELIA AIDL পেয়ারিং",
                        iconRes = R.drawable.ic_glass_link,
                        keywords = "connector github notion telegram aurelia pair bridge কানেক্টর যুক্ত"
                    ) { openSection(SettingsDetailActivity.SEC_CONNECTORS) }
                )
            ),
            SettingsGroup(
                header = "প্রাইভেসি",
                items = listOf(
                    SettingsItem(
                        title = "App Lock, অ্যানালিটিক্স ও গোপনীয়তা নীতি",
                        subtitle = if (com.anas.ai.core.AppLockManager(this).isLockEnabled) "সুরক্ষা চালু আছে • অ্যানালিটিক্স ও নীতি" else "PIN, ব্যবহার পরিসংখ্যান ও গোপনীয়তা নীতি",
                        iconRes = R.drawable.ic_glass_lock,
                        keywords = "privacy app lock pin fingerprint analytics crashlytics policy প্রাইভেসি লক পিন অ্যানালিটিক্স নীতি"
                    ) { openSection(SettingsDetailActivity.SEC_PRIVACY) }
                )
            ),
            SettingsGroup(
                header = "স্মৃতি ও ডেটা",
                items = listOf(
                    SettingsItem(
                        title = "ব্যাকআপ, স্মৃতি ও চ্যাট হিস্ট্রি",
                        subtitle = "চ্যাট এক্সপোর্ট/ব্যাকআপ ও ইতিহাস ব্যবস্থাপনা",
                        iconRes = R.drawable.ic_glass_memory,
                        keywords = "memory backup data chat history clear স্মৃতি ব্যাকআপ হিস্ট্রি"
                    ) { openSection(SettingsDetailActivity.SEC_DATA) }
                )
            ),
            SettingsGroup(
                header = "সম্পর্কে ও আপগ্রেড",
                items = listOf(
                    SettingsItem(
                        title = "সম্পর্কে, থিম ও আপগ্রেড",
                        subtitle = "ANAS AI v2.0.0 • লাইট/ডার্ক গ্লাস থিম",
                        iconRes = R.drawable.ic_glass_star,
                        keywords = "about upgrade version theme dark light সম্পর্কে আপগ্রেড থিম"
                    ) { openSection(SettingsDetailActivity.SEC_ABOUT) }
                )
            )
        )
    }

    private fun openSection(section: String) {
        GlassScreenRouter.openSettings(this, section)
    }

    private fun renderGroups() {
        val container = b.llSettingsContainer
        container.removeAllViews()
        val t = AnasTheme.tokens
        val d = resources.displayMetrics.density
        val q = currentQuery.lowercase()

        var anyMatch = false
        for (group in buildGroups()) {
            val filtered = if (q.isEmpty()) {
                group.items
            } else {
                group.items.filter {
                    it.title.lowercase().contains(q) ||
                        it.subtitle.lowercase().contains(q) ||
                        it.keywords.lowercase().contains(q) ||
                        group.header.lowercase().contains(q)
                }
            }
            if (filtered.isEmpty()) continue
            anyMatch = true

            val headerTv = TextView(this).apply {
                text = group.header
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTextColor(t.textSecondary)
                AnasTheme.applyBengaliSafeTypography(this, 1.15f)
                setPadding((6 * d).toInt(), (14 * d).toInt(), (6 * d).toInt(), (6 * d).toInt())
            }
            container.addView(headerTv)

            val groupCard = GlassCardView(this).apply {
                cornerRadiusDp = 26f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            val innerCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            }

            filtered.forEachIndexed { idx, item ->
                innerCol.addView(buildRowView(item, t, d))
                if (idx < filtered.lastIndex) {
                    val divider = View(this).apply {
                        setBackgroundColor(if (AnasTheme.currentMode == com.anas.ai.ui.design.AnasThemeMode.DARK) 0x26FFFFFF else 0x1A13233F)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            (1f * d).toInt().coerceAtLeast(1)
                        ).apply {
                            marginStart = (64 * d).toInt()
                            marginEnd = (16 * d).toInt()
                        }
                    }
                    innerCol.addView(divider)
                }
            }

            groupCard.addView(innerCol)
            groupCard.applyTokens(t)
            container.addView(groupCard)
        }

        if (!anyMatch) {
            val emptyTv = TextView(this).apply {
                text = "কোনো সেটিং পাওয়া যায়নি।"
                gravity = Gravity.CENTER
                setTextColor(t.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                AnasTheme.applyBengaliSafeTypography(this)
                setPadding(0, (40 * d).toInt(), 0, (40 * d).toInt())
            }
            container.addView(emptyTv)
        }
    }

    private fun buildRowView(item: SettingsItem, t: com.anas.ai.ui.design.AnasColorTokens, d: Float): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding((14 * d).toInt(), (14 * d).toInt(), (14 * d).toInt(), (14 * d).toInt())
            AnasTheme.attachPressScale(this, 0.98f)
            setOnClickListener { item.onClick() }
        }

        val badgeSize = (40 * d).toInt()
        val badge = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(badgeSize, badgeSize).apply {
                marginEnd = (12 * d).toInt()
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(t.iconBadgeBg)
            }
        }
        val icon = ImageView(this).apply {
            val sz = (20 * d).toInt()
            layoutParams = FrameLayout.LayoutParams(sz, sz, Gravity.CENTER)
            setImageResource(item.iconRes)
            imageTintList = ColorStateList.valueOf(t.iconTint)
        }
        badge.addView(icon)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tvTitle = TextView(this).apply {
            text = item.title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            setTextColor(t.textPrimary)
            AnasTheme.applyBengaliSafeTypography(this, 1.18f)
        }
        val tvSub = TextView(this).apply {
            text = item.subtitle
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(t.textSecondary)
            maxLines = 2
            AnasTheme.applyBengaliSafeTypography(this, 1.15f)
        }
        col.addView(tvTitle)
        col.addView(tvSub)

        val chev = ImageView(this).apply {
            val sz = (18 * d).toInt()
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginStart = (8 * d).toInt() }
            setImageResource(R.drawable.ic_glass_chevron)
            imageTintList = ColorStateList.valueOf(t.textMuted)
        }

        row.addView(badge)
        row.addView(col)
        row.addView(chev)
        return row
    }
}

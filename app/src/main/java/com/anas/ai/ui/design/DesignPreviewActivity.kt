package com.anas.ai.ui.design

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.anas.ai.databinding.ActivityDesignPreviewBinding

/**
 * সেন্ট্রাল ডিজাইন সিস্টেমের সমস্ত টোকেন ও গ্লাস কম্পোনেন্ট প্রিভিউ স্ক্রিন।
 * অন্য কোনো স্ক্রিন বা লজিক পরিবর্তন না করেই এখানে Light (ডিফল্ট) ও Dark থিম দেখা যায়।
 */
class DesignPreviewActivity : AppCompatActivity() {

    private lateinit var b: ActivityDesignPreviewBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityDesignPreviewBinding.inflate(layoutInflater)
        setContentView(b.root)

        applyCurrentTheme()

        b.topBar.setOnLeftClickListener { finish() }
        b.topBar.setOnRightClickListener {
            Toast.makeText(this, "নোটিফিকেশন প্রিভিউ", Toast.LENGTH_SHORT).show()
        }

        b.btnToggleTheme.setOnClickListener {
            AnasTheme.currentMode = if (AnasTheme.currentMode == AnasThemeMode.LIGHT) {
                AnasThemeMode.DARK
            } else {
                AnasThemeMode.LIGHT
            }
            applyCurrentTheme()
        }

        b.listItemSelected.setOnClickListener {
            b.listItemSelected.setSelectedItem(true)
            b.listItemMemory.setSelectedItem(false)
            b.listItemChat.setSelectedItem(false)
        }
        b.listItemMemory.setOnClickListener {
            b.listItemSelected.setSelectedItem(false)
            b.listItemMemory.setSelectedItem(true)
            b.listItemChat.setSelectedItem(false)
        }
        b.listItemChat.setOnClickListener {
            b.listItemSelected.setSelectedItem(false)
            b.listItemMemory.setSelectedItem(false)
            b.listItemChat.setSelectedItem(true)
        }

        b.bottomNav.setOnTabSelectedListener { idx ->
            Toast.makeText(this, "ট্যাব #$idx নির্বাচিত", Toast.LENGTH_SHORT).show()
        }
        b.bottomNav.setOnMicClickListener {
            Toast.makeText(this, "মাইক বাটন প্রিভিউ", Toast.LENGTH_SHORT).show()
        }
    }

    private fun applyCurrentTheme() {
        val t = AnasTheme.tokens
        val isDark = AnasTheme.currentMode == AnasThemeMode.DARK

        b.bgGradient.applyTokens(t)
        b.topBar.applyTokens(t)
        b.cardBanner.applyTokens(t)
        b.btnToggleTheme.applyTokens(t)
        b.btnToggleTheme.setText(if (isDark) "লাইট মোড" else "ডার্ক মোড")
        b.tvBannerTitle.text = if (isDark) {
            "ডিজাইন সিস্টেম প্রিভিউ • ডার্ক গ্লাস টোকেন"
        } else {
            "ডিজাইন সিস্টেম প্রিভিউ • হালকা গ্লাস থিম"
        }

        b.btnEnergyPill.applyTokens(t)
        b.btnChipRoast.applyTokens(t)
        b.btnChipMusic.applyTokens(t)
        b.btnChipHeart.applyTokens(t)

        b.cardWeather.applyTokens(t)
        b.cardToday.applyTokens(t)
        b.cardMood.applyTokens(t)

        b.listItemSelected.applyTokens(t)
        b.listItemMemory.applyTokens(t)
        b.listItemChat.applyTokens(t)
        b.bottomNav.applyTokens(t)

        // Apply Bengali-safe text colors
        listOf(b.tvBannerTitle, b.tvGreeting, b.tvUserName, b.tvCard1Val, b.tvCard2Val, b.tvCard3Val).forEach {
            it.setTextColor(t.textPrimary)
            AnasTheme.applyBengaliSafeTypography(it)
        }
        listOf(b.tvBannerSub, b.tvCard1Label, b.tvCard1Sub, b.tvCard2Label, b.tvCard2Sub, b.tvCard3Label, b.tvCard3Sub, b.tvListSection).forEach {
            it.setTextColor(t.textSecondary)
            AnasTheme.applyBengaliSafeTypography(it)
        }

        window.statusBarColor = t.bgGradientTop
        window.navigationBarColor = t.bgGradientBottom
    }
}

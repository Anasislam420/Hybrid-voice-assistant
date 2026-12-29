package com.anas.ai.gaming.ludo

import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.anas.ai.R
import com.anas.ai.ui.design.AnasTheme
import com.anas.ai.ui.design.GlassNavHelper
import com.anas.ai.ui.design.GlassTopBarView

/**
 * ANAS AI গেমিং জোন হাব (প্রথম ধাপে: লুডো)।
 */
class GamingZoneActivity : AppCompatActivity() {

    private val storage by lazy { LudoStorage(this) }
    private lateinit var resumeBadge: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        GlassNavHelper.prepareGlassActivity(this)
        super.onCreate(savedInstanceState)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                GlassNavHelper.finishWithTransition(this@GamingZoneActivity)
            }
        })

        val dm = resources.displayMetrics
        fun dp(v: Int) = (v * dm.density).toInt()
        fun dpf(v: Float) = v * dm.density

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setBackgroundResource(R.drawable.bg_chat_screen_gradient)
            setPadding(dp(16), dp(10), dp(16), dp(16))
        }

        val topBar = GlassTopBarView(this).apply {
            setTitle("গেমিং জোন")
            setLeftIcon(R.drawable.ic_glass_back)
            setRightIcon(R.drawable.ic_glass_settings)
            setOnLeftClickListener { GlassNavHelper.finishWithTransition(this@GamingZoneActivity) }
            setOnRightClickListener { com.anas.ai.ui.design.GlassScreenRouter.openSettings(this@GamingZoneActivity) }
        }
        root.addView(topBar, LinearLayout.LayoutParams(-1, -2))

        val intro = TextView(this).apply {
            text = "একই ফোনে বন্ধু ও ANAS AI চরিত্রদের সাথে লাইভ আড্ডায় খেলুন!"
            setTextColor(0xFF565C7A.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setPadding(dp(4), dp(10), dp(4), dp(14))
        }
        AnasTheme.applyBengaliSafeTypography(intro, 1.2f)
        root.addView(intro)

        // লুডো কার্ড
        val ludoCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xF0FFFFFF.toInt(), 0xE6EEF5FF.toInt(), 0xE6FCE7F3.toInt())
            ).apply {
                cornerRadius = dpf(24f)
                setStroke(dp(1), 0xCCFFFFFF.toInt())
            }
            elevation = dpf(6f)
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val icon = TextView(this).apply {
            text = "🎲"
            textSize = 30f
            gravity = Gravity.CENTER
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF3656C9.toInt(), 0xFF6A3FB5.toInt())
            ).apply { cornerRadius = dpf(16f) }
        }
        headerRow.addView(icon, LinearLayout.LayoutParams(dp(56), dp(56)))

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, 0, 0)
        }
        val tvTitle = TextView(this).apply {
            text = "লুডো — লাইভ AI আড্ডা"
            setTextColor(0xFF1C2140.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        AnasTheme.applyBengaliSafeTypography(tvTitle, 1.15f)
        val tvSub = TextView(this).apply {
            text = "২–৪ জন খেলোয়াড় • মানুষ + AI চরিত্র • একই ফোনে"
            setTextColor(0xFF565C7A.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        }
        AnasTheme.applyBengaliSafeTypography(tvSub, 1.15f)
        titleCol.addView(tvTitle)
        titleCol.addView(tvSub)
        headerRow.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f))
        ludoCard.addView(headerRow)

        resumeBadge = TextView(this).apply {
            text = "● চলমান একটি খেলা সংরক্ষিত আছে"
            setTextColor(0xFF14613A.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = GradientDrawable().apply {
                setColor(0xFFE3F6EA.toInt())
                cornerRadius = dpf(12f)
            }
        }
        ludoCard.addView(resumeBadge, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(12) })

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val btnPlay = TextView(this).apply {
            text = "লুডো খেলুন"
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setPadding(dp(18), dp(10), dp(18), dp(10))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xFF3656C9.toInt(), 0xFF6A3FB5.toInt())
            ).apply { cornerRadius = dpf(16f) }
            setOnClickListener {
                GlassNavHelper.openScreen(this@GamingZoneActivity, Intent(this@GamingZoneActivity, LudoActivity::class.java))
            }
        }
        btnRow.addView(btnPlay, LinearLayout.LayoutParams(0, -2, 1f))
        ludoCard.addView(btnRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })

        root.addView(ludoCard, LinearLayout.LayoutParams(-1, -2))

        val comingSoon = TextView(this).apply {
            text = "আরও নতুন গেম আসছে পরবর্তী ধাপে..."
            setTextColor(0xFF565C7A.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(22), dp(8), dp(8))
        }
        root.addView(comingSoon)

        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        AnasTheme.applySystemBars(this)
        resumeBadge.visibility = if (storage.hasSavedGame()) android.view.View.VISIBLE else android.view.View.GONE
    }
}

package com.anas.ai.access

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.anas.ai.AnasApp
import com.anas.ai.R
import com.anas.ai.databinding.ActivityBlockedBinding
import com.anas.ai.ui.MainActivity
import com.anas.ai.ui.design.AnasTheme
import com.anas.ai.ui.design.GlassNavHelper
import kotlinx.coroutines.launch

/**
 * অ্যাপ বন্ধ (`AppDisabled`), ইউজার ব্লকড (`UserBlocked`), পুরনো ভার্সন (`UpdateRequired`)
 * অথবা ৭ দিনের অফলাইন ক্যাশ মেয়াদ শেষ (`OfflineVerificationRequired`) হলে পূর্ণ-স্ক্রিন গ্লাস ব্লক পেজ।
 * ব্যাক চাপলে বেরোনো যায় না এবং সব ব্যাকগ্রাউন্ড/ভয়েস/অটোমেশন সার্ভিস বন্ধ থাকে।
 */
class BlockedActivity : AppCompatActivity() {

    private lateinit var b: ActivityBlockedBinding
    private val access by lazy { (application as AnasApp).accessController }
    private var activeUpdateUrl: String = ""
    private var navigating = false

    override fun onCreate(savedInstanceState: Bundle?) {
        GlassNavHelper.prepareGlassActivity(this)
        super.onCreate(savedInstanceState)
        b = ActivityBlockedBinding.inflate(layoutInflater)
        setContentView(b.root)

        // ব্যাক চাপলে কোনোভাবেই ব্লক স্ক্রিন থেকে বেরোনো যাবে না
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                Toast.makeText(this@BlockedActivity, "অ্যাক্সেস যাচাই না হওয়া পর্যন্ত প্রবেশ অনুমোদিত নয়।", Toast.LENGTH_SHORT).show()
            }
        })

        val ac = access
        if (ac == null) {
            finish()
            return
        }
        ac.enforceServiceShutdown()

        b.btnBlockedSignOut.setOnClickListener {
            lifecycleScope.launch {
                ac.signOut()
                openGate()
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                ac.decision.collect { decision ->
                    renderDecision(decision)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        AnasTheme.applySystemBars(this)
        val t = AnasTheme.tokens
        b.bgGradient.applyTokens(t)
        b.cardBlocked.applyTokens(t)
        b.tvBlockedTitle.setTextColor(t.textPrimary)
        b.tvBlockedMessage.setTextColor(t.textSecondary)
        AnasTheme.applyBengaliSafeTypography(b.tvBlockedTitle, 1.15f)
        AnasTheme.applyBengaliSafeTypography(b.tvBlockedMessage, 1.28f)
        access?.enforceServiceShutdown()
        access?.analytics?.logScreenView("blocked")
    }

    private fun renderDecision(decision: AccessDecision) {
        when (decision) {
            is AccessDecision.Allow -> openMain()
            is AccessDecision.RequireSignIn -> openGate()
            is AccessDecision.AppDisabled -> {
                b.ivBlockedIcon.setImageResource(R.drawable.ic_glass_lock)
                b.tvBlockedTitle.text = "অ্যাক্সেস বন্ধ"
                b.tvBlockedMessage.text = decision.message
                b.btnBlockedPrimary.setText("পুনরায় যাচাই করুন")
                b.btnBlockedPrimary.setIcon(R.drawable.ic_glass_bolt)
                b.btnBlockedPrimary.setOnClickListener { reverify() }
                b.btnBlockedSignOut.visibility = View.GONE
            }
            is AccessDecision.UserBlocked -> {
                b.ivBlockedIcon.setImageResource(R.drawable.ic_glass_shield)
                b.tvBlockedTitle.text = "অ্যাক্সেস বন্ধ"
                b.tvBlockedMessage.text = "আপনার অ্যাকাউন্টটি ব্লক করা হয়েছে।\n\nকারণ: ${decision.reason}"
                b.btnBlockedPrimary.setText("অবস্থা পুনরায় দেখুন")
                b.btnBlockedPrimary.setIcon(R.drawable.ic_glass_bolt)
                b.btnBlockedPrimary.setOnClickListener { reverify() }
                b.btnBlockedSignOut.visibility = View.VISIBLE
            }
            is AccessDecision.UpdateRequired -> {
                activeUpdateUrl = decision.updateUrl
                b.ivBlockedIcon.setImageResource(R.drawable.ic_glass_star)
                b.tvBlockedTitle.text = "আপডেট আবশ্যক"
                b.tvBlockedMessage.text = "${decision.message}\n\nন্যূনতম ভার্সন কোড: ${decision.minVersionCode}"
                b.btnBlockedPrimary.setText("আপডেট ডাউনলোড করুন")
                b.btnBlockedPrimary.setIcon(R.drawable.ic_glass_link)
                b.btnBlockedPrimary.setOnClickListener { openUpdateLink() }
                b.btnBlockedSignOut.visibility = View.GONE
            }
            is AccessDecision.OfflineVerificationRequired -> {
                b.ivBlockedIcon.setImageResource(R.drawable.ic_glass_globe)
                b.tvBlockedTitle.text = "যাচাইয়ের জন্য ইন্টারনেট দিন"
                b.tvBlockedMessage.text = if (decision.clockTampered) {
                    "ডিভাইসের সময় পরিবর্তিত হয়েছে বলে শনাক্ত করা হয়েছে। নিরাপদ যাচাইয়ের জন্য সঠিক সময় সেট করে ইন্টারনেট সংযোগ চালু করুন।"
                } else {
                    "অফলাইন যাচাইয়ের মেয়াদ (৭ দিন) শেষ হয়েছে। চালু রাখতে ইন্টারনেট সংযোগ দিয়ে পুনরায় যাচাই করুন।"
                }
                b.btnBlockedPrimary.setText("পুনরায় যাচাই করুন")
                b.btnBlockedPrimary.setIcon(R.drawable.ic_glass_bolt)
                b.btnBlockedPrimary.setOnClickListener { reverify() }
                b.btnBlockedSignOut.visibility = View.VISIBLE
            }
        }
    }

    private fun reverify() {
        val ac = access ?: return
        b.progressBlocked.visibility = View.VISIBLE
        b.btnBlockedPrimary.isEnabled = false
        lifecycleScope.launch {
            ac.verifyNow(updateLastSeenOnServer = true)
            b.progressBlocked.visibility = View.GONE
            b.btnBlockedPrimary.isEnabled = true
        }
    }

    private fun openUpdateLink() {
        val url = activeUpdateUrl.trim()
        if (url.isBlank()) {
            Toast.makeText(this, "আপডেট লিংক পাওয়া যায়নি। রিলিজ পেজ থেকে আপডেট করুন।", Toast.LENGTH_LONG).show()
            return
        }
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            Toast.makeText(this, "ব্রাউজারে লিংক খোলা যায়নি: $url", Toast.LENGTH_LONG).show()
        }
    }

    private fun openMain() {
        if (navigating) return
        navigating = true
        startActivity(Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        })
        finish()
    }

    private fun openGate() {
        if (navigating) return
        navigating = true
        startActivity(Intent(this, AccessGateActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        })
        finish()
    }
}

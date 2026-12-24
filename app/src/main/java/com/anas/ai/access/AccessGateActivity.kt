package com.anas.ai.access

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.anas.ai.AnasApp
import com.anas.ai.R
import com.anas.ai.databinding.ActivityAccessGateBinding
import com.anas.ai.onboarding.OnboardingActivity
import com.anas.ai.ui.MainActivity
import com.anas.ai.ui.design.AnasTheme
import com.anas.ai.ui.design.GlassNavHelper
import kotlinx.coroutines.launch

/**
 * অ্যাপ লঞ্চের একদম শুরুর বাধ্যতামূলক সম্মতি ও Google সাইন-ইন গেট।
 * ১ম ধাপ: বাংলা ডেটা সংগ্রহ সম্মতি স্ক্রিন।
 * ২য় ধাপ: Credential Manager দিয়ে Google সাইন-ইন।
 * বৈধ সেশন থাকলে স্বয়ংক্রিয়ভাবে MainActivity বা BlockedActivity-তে পাঠায়।
 */
class AccessGateActivity : AppCompatActivity() {

    private lateinit var b: ActivityAccessGateBinding
    private val access by lazy { (application as AnasApp).accessController }
    private var stepConsentMode = true
    private var navigatingOut = false

    override fun onCreate(savedInstanceState: Bundle?) {
        GlassNavHelper.prepareGlassActivity(this)
        super.onCreate(savedInstanceState)
        b = ActivityAccessGateBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.flSplashLogo.visibility = View.VISIBLE

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finishAffinity()
            }
        })

        // প্রথমবার ইনস্টলে পুরনো সম্মতি/লগইন স্ক্রিন বাদ দিয়ে সরাসরি সিনেমাটিক অনবোর্ডিং চালু
        if (!OnboardingActivity.isOnboardingCompleted(this)) {
            openCinematicOnboarding(startAtGoogleLogin = false)
            return
        }

        val ac = access
        if (ac == null) {
            openMain()
            return
        }

        ac.onAppOpened()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                ac.decision.collect { decision ->
                    when (decision) {
                        is AccessDecision.Allow -> openMain()
                        is AccessDecision.AppDisabled,
                        is AccessDecision.UserBlocked,
                        is AccessDecision.UpdateRequired,
                        is AccessDecision.OfflineVerificationRequired -> openBlocked()
                        is AccessDecision.RequireSignIn -> {
                            openCinematicOnboarding(startAtGoogleLogin = true)
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        AnasTheme.applySystemBars(this)
        val t = AnasTheme.tokens
        b.bgGradient.applyTokens(t)
        b.cardGate.applyTokens(t)
        b.tvGateTitle.setTextColor(t.textPrimary)
        b.tvGateSubtitle.setTextColor(t.textSecondary)
        b.tvConsentDetails.setTextColor(t.textPrimary)
        AnasTheme.applyBengaliSafeTypography(b.tvGateTitle, 1.15f)
        AnasTheme.applyBengaliSafeTypography(b.tvGateSubtitle, 1.25f)
        AnasTheme.applyBengaliSafeTypography(b.tvConsentDetails, 1.30f)
        access?.analytics?.logScreenView("access_gate")
    }

    private fun renderStepUi() {
        val consented = access?.hasAcceptedConsent() == true
        stepConsentMode = !consented
        if (stepConsentMode) {
            b.ivGateIcon.setImageResource(R.drawable.anas_logo)
            b.tvGateTitle.text = "গোপনীয়তা ও সম্মতি"
            b.tvGateSubtitle.text = "ANAS AI ব্যবহারের আগে ডেটা নীতিমালা দেখে সম্মতি দিন।"
            b.tvConsentDetails.text =
                "• অ্যাকাউন্ট তথ্য: Google ইমেইল ও নাম\n" +
                "• ডিভাইস তথ্য: মডেল, অ্যান্ড্রয়েড ও অ্যাপ ভার্সন, শেষ ব্যবহারের সময় (lastSeen)\n" +
                "• ঐচ্ছিক পরিসংখ্যান: অ্যানালিটিক্স ও ক্র্যাশ রিপোর্ট (সেটিংস থেকে বন্ধ রাখা যায়)\n\n" +
                "🔒 নিশ্চয়তা: আপনার চ্যাট, ভয়েস অডিও, স্ক্রিন লেখা বা কন্টাক্ট কখনোই সার্ভারে আপলোড হয় না।"
            b.btnGatePrimary.setText("সম্মতি দিন ও এগিয়ে যান")
            b.btnGatePrimary.setIcon(R.drawable.ic_glass_shield)
        } else {
            b.ivGateIcon.setImageResource(R.drawable.anas_logo)
            b.tvGateTitle.text = "ANAS AI-তে সাইন-ইন"
            b.tvGateSubtitle.text = "অ্যাকাউন্ট নিরাপত্তা ও অ্যাক্সেস যাচাইয়ের জন্য Google অ্যাকাউন্ট দিয়ে লগইন করুন।"
            b.tvConsentDetails.text =
                "সাইন-ইন ছাড়া ভয়েস, ওয়েক-ওয়ার্ড বা অটোমেশন ফিচার চালু হবে না।\n" +
                "আপনি চাইলে যেকোনো সময় প্রোফাইল থেকে সাইন-আউট বা সব অ্যাকাউন্ট ডেটা স্থায়ীভাবে মুছে ফেলতে পারবেন।"
            b.btnGatePrimary.setText("Google দিয়ে সাইন-ইন করুন")
            b.btnGatePrimary.setIcon(R.drawable.ic_glass_user)
        }
    }

    private fun startGoogleSignIn() {
        val ac = access ?: return
        setLoading(true)
        b.tvGateError.visibility = View.GONE
        lifecycleScope.launch {
            val res = ac.completeGoogleSignIn(this@AccessGateActivity)
            setLoading(false)
            res.onSuccess { decision ->
                when (decision) {
                    is AccessDecision.Allow -> openMain()
                    is AccessDecision.AppDisabled,
                    is AccessDecision.UserBlocked,
                    is AccessDecision.UpdateRequired,
                    is AccessDecision.OfflineVerificationRequired -> openBlocked()
                    is AccessDecision.RequireSignIn -> {
                        showError(decision.reason.ifBlank { "সাইন-ইন সম্পন্ন হয়নি।" })
                    }
                }
            }.onFailure { err ->
                showError(err.message ?: "Google সাইন-ইন ব্যর্থ হয়েছে।")
            }
        }
    }

    private fun triggerVerifyAndProceed() {
        val ac = access ?: return
        setLoading(true)
        lifecycleScope.launch {
            val decision = ac.verifyNow(updateLastSeenOnServer = true)
            setLoading(false)
            when (decision) {
                is AccessDecision.Allow -> openMain()
                is AccessDecision.AppDisabled,
                is AccessDecision.UserBlocked,
                is AccessDecision.UpdateRequired,
                is AccessDecision.OfflineVerificationRequired -> openBlocked()
                is AccessDecision.RequireSignIn -> renderStepUi()
            }
        }
    }

    private fun setLoading(loading: Boolean) {
        b.progressGate.visibility = if (loading) View.VISIBLE else View.GONE
        b.btnGatePrimary.isEnabled = !loading
        b.btnGateSecondary.isEnabled = !loading
    }

    private fun showError(msg: String) {
        b.tvGateError.text = msg
        b.tvGateError.visibility = View.VISIBLE
    }

    private fun showPrivacyPolicyDialog() {
        AlertDialog.Builder(this)
            .setTitle("গোপনীয়তা নীতি / Privacy Policy")
            .setMessage(PRIVACY_POLICY_BILINGUAL)
            .setPositiveButton("বুঝেছি", null)
            .show()
    }

    private fun openCinematicOnboarding(startAtGoogleLogin: Boolean) {
        if (navigatingOut) return
        navigatingOut = true
        val forward = Intent(this, OnboardingActivity::class.java).apply {
            action = intent?.action
            intent?.extras?.let { putExtras(it) }
            if (startAtGoogleLogin) {
                putExtra(OnboardingActivity.EXTRA_START_STEP, OnboardingActivity.START_STEP_GOOGLE_LOGIN)
            }
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(forward)
        finish()
    }

    private fun openMain() {
        if (navigatingOut) return
        navigatingOut = true
        val targetActivity = if (OnboardingActivity.isOnboardingCompleted(this)) {
            MainActivity::class.java
        } else {
            OnboardingActivity::class.java
        }
        val forward = Intent(this, targetActivity).apply {
            action = intent?.action
            intent?.extras?.let { putExtras(it) }
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(forward)
        finish()
    }

    private fun openBlocked() {
        if (navigatingOut) return
        navigatingOut = true
        startActivity(Intent(this, BlockedActivity::class.java))
        finish()
    }

    companion object {
        val PRIVACY_POLICY_BILINGUAL = """
            【বাংলা — গোপনীয়তা নীতি】
            ১. কী কী ডেটা সংগৃহীত হয়:
            • Google অ্যাকাউন্টের ইমেইল ও নাম (displayName)
            • ডিভাইসের মডেল, অ্যান্ড্রয়েড ও অ্যাপ ভার্সন
            • অ্যাপ তৈরি ও শেষ ব্যবহারের সময় (createdAt, lastSeen)
            • ঐচ্ছিক ব্যবহার পরিসংখ্যান (শুধু ইভেন্টের নাম ও ধরন) এবং ক্র্যাশ রিপোর্ট (শুধু UID)
            
            ২. কী সংগৃহীত হয় না:
            • আপনার চ্যাট ইতিহাস, ভয়েস অডিও, স্ক্রিনের লেখা বা কন্টাক্ট কখনোই সার্ভারে পাঠানো হয় না।
            
            ৩. কেন ব্যবহার করা হয়:
            • নিরাপদ সাইন-ইন, অপব্যবহার রোধ, রক্ষণাবেক্ষণ/আপডেট নোটিশ এবং অ্যাপের বাগ ফিক্স।
            
            ৪. কীভাবে ডেটা মুছবেন:
            • প্রোফাইল ও নিরাপত্তা → "আমার ডেটা মুছুন" বাটনে চাপলেই আপনার সার্ভার প্রোফাইল ও Auth অ্যাকাউন্ট স্থায়ীভাবে মুছে যাবে। সেটিংস → প্রাইভেসি থেকে অ্যানালিটিক্স ও ক্র্যাশ রিপোর্ট বন্ধ করা যায়।
            
            【English — Privacy Policy】
            1. Data Collected: Google email, displayName, device model, Android & app version, account creation & lastSeen timestamps, and optional non-PII analytics event types & crash reports (UID only).
            2. Never Collected: Chat messages, voice recordings, screen content, and contacts are never uploaded.
            3. Purpose: Authentication, access control, forced update safety, and stability diagnostics.
            4. Deletion & Opt-Out: Use Profile → "Delete My Data" to delete users/{uid} and your Auth account permanently, or toggle off "Share Usage Statistics" in Settings → Privacy.
        """.trimIndent()
    }
}

package com.anas.ai.ui.design

import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.anas.ai.AnasApp
import com.anas.ai.access.AccessGateActivity
import com.anas.ai.core.AppLockManager
import com.anas.ai.core.SecureKeyStore
import com.anas.ai.databinding.ActivityProfileBinding
import com.anas.ai.ui.SettingsDetailActivity
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import kotlinx.coroutines.launch

class ProfileActivity : AppCompatActivity() {

    private lateinit var b: ActivityProfileBinding
    private val app by lazy { application as AnasApp }
    private val engine by lazy { app.engine }
    private val appLock by lazy { AppLockManager(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        GlassNavHelper.prepareGlassActivity(this)
        super.onCreate(savedInstanceState)
        b = ActivityProfileBinding.inflate(layoutInflater)
        setContentView(b.root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                GlassNavHelper.finishWithTransition(this@ProfileActivity)
            }
        })

        b.topBar.setOnLeftClickListener { GlassNavHelper.finishWithTransition(this) }
        b.topBar.setOnRightClickListener { GlassScreenRouter.openSettings(this) }

        b.swDarkMode.isChecked = AnasTheme.currentMode == AnasThemeMode.DARK
        b.swDarkMode.setOnCheckedChangeListener { _, dark ->
            AnasTheme.currentMode = if (dark) AnasThemeMode.DARK else AnasThemeMode.LIGHT
            applyTheme()
        }

        b.swAppLock.isChecked = appLock.isLockEnabled
        b.swAppLock.setOnCheckedChangeListener { _, enabled ->
            if (enabled && !appLock.hasPin()) {
                showSetPinDialog()
            } else {
                appLock.isLockEnabled = enabled
            }
        }

        b.btnSetPin.setOnClickListener { showSetPinDialog() }
        b.btnOpenAccountSettings.setOnClickListener {
            GlassScreenRouter.openSettings(this, SettingsDetailActivity.SEC_ACCOUNT)
        }
        b.btnSignOut.setOnClickListener { confirmSignOut() }
        b.btnDeleteMyData.setOnClickListener { confirmDeleteMyData() }

        b.bottomNav.setSelectedTab(0)
        b.bottomNav.setOnTabSelectedListener { idx -> GlassScreenRouter.handleBottomTab(this, idx) }
        b.bottomNav.setOnMicClickListener { GlassScreenRouter.handleBottomTab(this, 0) }
    }

    private fun showSetPinDialog() {
        val input = EditText(this).apply {
            hint = "৪ থেকে ৮ সংখ্যার PIN দিন"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setPadding(36, 28, 36, 28)
        }
        AlertDialog.Builder(this)
            .setTitle("App Lock PIN সেট করুন")
            .setView(input)
            .setPositiveButton("সংরক্ষণ") { _, _ ->
                if (appLock.setPin(input.text?.toString().orEmpty())) {
                    b.swAppLock.isChecked = true
                    Toast.makeText(this, "App Lock PIN সক্রিয় হয়েছে", Toast.LENGTH_SHORT).show()
                } else {
                    b.swAppLock.isChecked = appLock.isLockEnabled
                    Toast.makeText(this, "৪-৮ সংখ্যার সঠিক PIN দিন", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("বাতিল") { _, _ ->
                b.swAppLock.isChecked = appLock.isLockEnabled
            }
            .show()
    }

    private fun applyTheme() {
        AnasTheme.applySystemBars(this)
        val t = AnasTheme.tokens
        b.bgGradient.applyTokens(t)
        b.topBar.applyTokens(t)
        b.cardProfile.applyTokens(t)
        b.cardSecurity.applyTokens(t)
        b.cardGoogleAccount.applyTokens(t)
        b.bottomNav.applyTokens(t)
        b.tvProfileName.setTextColor(t.textPrimary)
        b.tvProfileMeta.setTextColor(t.textSecondary)
        b.tvSecHeader.setTextColor(t.textPrimary)
        b.tvGoogleAccHeader.setTextColor(t.textPrimary)
        b.tvGoogleAccEmail.setTextColor(t.textSecondary)
        b.swDarkMode.setTextColor(t.textPrimary)
        b.swAppLock.setTextColor(t.textPrimary)
    }

    override fun onResume() {
        super.onResume()
        applyTheme()
        val user = app.accessController?.authManager?.currentUser
        b.tvProfileName.text = user?.displayName?.takeIf { it.isNotBlank() } ?: engine.globalMemory.userName
        val keyStatus = engine.store.apiKey?.let { SecureKeyStore.mask(it) } ?: "API কী নেই"
        b.tvProfileMeta.text = "মোড: ${engine.store.personality.labelBn}\nAPI: $keyStatus • v2.0.0"
        b.tvGoogleAccEmail.text = if (user != null) {
            "ইমেইল: ${user.email.orEmpty()}\nUID: ${user.uid}"
        } else {
            "সাইন-ইন করা নেই"
        }
        app.accessController?.analytics?.logScreenView("profile")
    }

    private fun confirmSignOut() {
        AlertDialog.Builder(this)
            .setTitle("সাইন-আউট করবেন?")
            .setMessage("সাইন-আউট করলে পুনরায় Google অ্যাকাউন্ট দিয়ে লগইন করতে হবে।")
            .setPositiveButton("সাইন-আউট") { _, _ ->
                lifecycleScope.launch {
                    app.accessController?.signOut()
                    openAccessGate()
                }
            }
            .setNegativeButton("বাতিল", null)
            .show()
    }

    private fun confirmDeleteMyData() {
        AlertDialog.Builder(this)
            .setTitle("আমার ডেটা মুছুন")
            .setMessage("এতে আপনার সার্ভারের প্রোফাইল (users/{uid}) এবং Firebase Auth অ্যাকাউন্ট স্থায়ীভাবে মুছে যাবে। আপনি কি নিশ্চিত?")
            .setPositiveButton("স্থায়ীভাবে মুছুন") { _, _ ->
                b.btnDeleteMyData.isEnabled = false
                lifecycleScope.launch {
                    val res = app.accessController?.deleteMyDataAndAccount()
                    b.btnDeleteMyData.isEnabled = true
                    if (res == null || res.isSuccess) {
                        Toast.makeText(this@ProfileActivity, "আপনার অ্যাকাউন্ট ও সার্ভার ডেটা মুছে ফেলা হয়েছে।", Toast.LENGTH_LONG).show()
                        openAccessGate()
                    } else {
                        val ex = res.exceptionOrNull()
                        if (ex is FirebaseAuthRecentLoginRequiredException) {
                            Toast.makeText(this@ProfileActivity, "নিরাপত্তার জন্য পুনরায় Google সাইন-ইন করে আবার চেষ্টা করুন।", Toast.LENGTH_LONG).show()
                            app.accessController?.signOut()
                            openAccessGate()
                        } else {
                            Toast.makeText(this@ProfileActivity, ex?.message ?: "ডেটা মোছা ব্যর্থ হয়েছে।", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
            .setNegativeButton("বাতিল", null)
            .show()
    }

    private fun openAccessGate() {
        startActivity(Intent(this, AccessGateActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        })
        finish()
    }
}

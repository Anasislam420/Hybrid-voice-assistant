package com.anas.ai.ui.design

import android.app.Activity
import android.content.Intent
import com.anas.ai.R

/**
 * সব স্ক্রিনের মধ্যে মসৃণ ফেড/স্লাইড পেজ ট্রানজিশন ও সিস্টেম বার থিম সিঙ্ক।
 */
object GlassNavHelper {

    fun openScreen(from: Activity, intent: Intent) {
        from.startActivity(intent)
        @Suppress("DEPRECATION")
        from.overridePendingTransition(R.anim.glass_slide_in_right, R.anim.glass_slide_out_left)
    }

    fun finishWithTransition(activity: Activity) {
        activity.finish()
        @Suppress("DEPRECATION")
        activity.overridePendingTransition(R.anim.glass_slide_in_left, R.anim.glass_slide_out_right)
    }

    fun prepareGlassActivity(activity: Activity) {
        activity.setTheme(
            if (AnasTheme.currentMode == AnasThemeMode.DARK) R.style.Theme_AnasGlass_Dark
            else R.style.Theme_AnasGlass_Light
        )
    }
}

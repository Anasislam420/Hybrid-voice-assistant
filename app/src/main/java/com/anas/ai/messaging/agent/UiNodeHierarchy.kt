package com.anas.ai.messaging.agent

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/**
 * স্ক্রিন কোঅর্ডিনেট রিপ্রেজেন্টেশন (Pure Kotlin, Android Rect-এর সমতুল্য কিন্তু স্বাধীন)।
 */
data class RectData(
    var left: Int = 0,
    var top: Int = 0,
    var right: Int = 0,
    var bottom: Int = 0
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val centerX: Int get() = left + (width / 2)
    val centerY: Int get() = top + (height / 2)
}

/**
 * AccessibilityNodeInfo-এর একটি অ্যাবস্ট্রাকশন ইন্টারফেস।
 * উদ্দেশ্য: UI পার্সিং লজিককে Android SDK থেকে আলাদা রাখা যাতে সম্পূর্ণ টেস্টেবল ফেক নোড ট্রি দিয়ে
 * রোবাস্ট ইউনিট টেস্ট চালানো যায়।
 */
interface UiNodeHierarchy {
    val text: CharSequence?
    val contentDescription: CharSequence?
    val className: CharSequence?
    val packageName: CharSequence?
    val viewIdResourceName: String?
    val isVisibleToUser: Boolean
    val isClickable: Boolean
    val isEditable: Boolean
    val isScrollable: Boolean
    val childCount: Int
    fun getChild(index: Int): UiNodeHierarchy?
    fun getBoundsInScreen(outBounds: RectData)
}

/**
 * Android Framework-এর AccessibilityNodeInfo-কে UiNodeHierarchy ইন্টারফেসে র‍্যাপ করার ক্লাস।
 * স্টেল/রিসাইকেল্ড এক্সেপশন নিরাপদভাবে হ্যান্ডেল করে।
 */
class AndroidAccessibilityNodeWrapper(
    private val node: AccessibilityNodeInfo
) : UiNodeHierarchy {

    override val text: CharSequence?
        get() = try { node.text } catch (_: Throwable) { null }

    override val contentDescription: CharSequence?
        get() = try { node.contentDescription } catch (_: Throwable) { null }

    override val className: CharSequence?
        get() = try { node.className } catch (_: Throwable) { null }

    override val packageName: CharSequence?
        get() = try { node.packageName } catch (_: Throwable) { null }

    override val viewIdResourceName: String?
        get() = try { node.viewIdResourceName } catch (_: Throwable) { null }

    override val isVisibleToUser: Boolean
        get() = try { node.isVisibleToUser } catch (_: Throwable) { false }

    override val isClickable: Boolean
        get() = try { node.isClickable } catch (_: Throwable) { false }

    override val isEditable: Boolean
        get() = try { node.isEditable } catch (_: Throwable) { false }

    override val isScrollable: Boolean
        get() = try { node.isScrollable } catch (_: Throwable) { false }

    override val childCount: Int
        get() = try { node.childCount } catch (_: Throwable) { 0 }

    override fun getChild(index: Int): UiNodeHierarchy? {
        return try {
            val child = node.getChild(index)
            if (child != null) AndroidAccessibilityNodeWrapper(child) else null
        } catch (_: Throwable) {
            null
        }
    }

    override fun getBoundsInScreen(outBounds: RectData) {
        try {
            val r = Rect()
            node.getBoundsInScreen(r)
            outBounds.left = r.left
            outBounds.top = r.top
            outBounds.right = r.right
            outBounds.bottom = r.bottom
        } catch (_: Throwable) {
            outBounds.left = 0
            outBounds.top = 0
            outBounds.right = 0
            outBounds.bottom = 0
        }
    }
}

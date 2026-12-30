package com.anas.ai.creative.models

/**
 * ANAS AI Creative Studio-এর পূর্ণাঙ্গ ১৩-ধাপের প্রজেক্ট লাইফসাইকেল স্টেট।
 */
enum class GenerationState(
    val labelBn: String,
    val statusTag: String,
    val isActive: Boolean,
    val isTerminal: Boolean
) {
    IDLE("প্রস্তুত", "IDLE", isActive = false, isTerminal = false),
    UNDERSTANDING_REQUEST("নির্দেশনা বুঝছি…", "ANALYZING", isActive = true, isTerminal = false),
    PLANNING_PROJECT("আর্কিটেকচার ও ডিজাইন প্ল্যান করছি…", "PLANNING", isActive = true, isTerminal = false),
    GENERATING_HTML("HTML স্ট্রাকচার তৈরি হচ্ছে…", "HTML", isActive = true, isTerminal = false),
    GENERATING_CSS("CSS ডিজাইন ও অ্যানিমেশন লিখছি…", "CSS", isActive = true, isTerminal = false),
    GENERATING_JAVASCRIPT("JavaScript লজিক ও ইন্টারঅ্যাক্টিভিটি লিখছি…", "JS", isActive = true, isTerminal = false),
    GENERATING_ASSETS("ভেক্টর/SVG ও অ্যাসেট তৈরি হচ্ছে…", "ASSETS", isActive = true, isTerminal = false),
    VALIDATING_FILES("ফাইল ও কোড যাচাই করছি…", "VALIDATING", isActive = true, isTerminal = false),
    PROJECT_READY("প্রজেক্ট প্রস্তুত!", "READY", isActive = false, isTerminal = false),
    OPENING_BROWSER("ব্রাউজারে ওপেন করছি…", "LAUNCHING", isActive = true, isTerminal = false),
    COMPLETED("সফলভাবে সম্পন্ন হয়েছে", "COMPLETED", isActive = false, isTerminal = true),
    FAILED("ত্রুটি হয়েছে", "FAILED", isActive = false, isTerminal = true),
    CANCELLED("বাতিল করা হয়েছে", "CANCELLED", isActive = false, isTerminal = true);
}

/**
 * জেনারেশন প্রগ্রেস স্ন্যাপশট — প্রতিটি শতাংশ আসল সম্পন্ন ধাপ ও ফাইল থেকে গণনা করা হয় (কোনো ভুয়া সংখ্যা নয়)।
 */
data class StudioProgress(
    val state: GenerationState = GenerationState.IDLE,
    val progressPercent: Int = 0,
    val statusDetail: String = "একটি ওয়েবসাইট, ল্যান্ডিং পেজ বা HTML5 গেমের নির্দেশনা দিন।",
    val isPaused: Boolean = false,
    val errorMessage: String? = null,
    val activeFileName: String? = null,
    val completedSteps: Int = 0,
    val totalSteps: Int = 0,
    val browserLaunchConfirmed: Boolean = false,
    val browserWarning: String? = null
)

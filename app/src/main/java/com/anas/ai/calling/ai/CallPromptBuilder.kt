package com.anas.ai.calling.ai

import com.anas.ai.calling.core.CallingConfiguration
import com.anas.ai.calling.core.SupportedCallingApp
import com.anas.ai.core.SystemPromptBuilder

object CallPromptBuilder {

    const val BENGALI_DISCLOSURE =
        "হ্যালো, আমি ANAS AI। আমি এই ফোনের ব্যবহারকারীর পক্ষ থেকে কথা বলছি। আপনি কি AI-এর সঙ্গে কথা বলতে স্বাচ্ছন্দ্যবোধ করছেন?"

    const val ENGLISH_DISCLOSURE =
        "Hello, I am ANAS AI, an AI assistant speaking on behalf of the phone owner. Are you comfortable speaking with an AI assistant?"

    fun build(
        app: SupportedCallingApp,
        contactDisplayName: String?,
        config: CallingConfiguration
    ): String {
        val callerLabel = contactDisplayName?.takeIf { it.isNotBlank() } ?: "Unknown Caller"
        val purpose = config.ownerPurposeInstruction.trim()
        val purposeBlock = if (purpose.isNotEmpty()) {
            "ব্যবহারকারীর অনুমোদিত নির্দেশনা: $purpose"
        } else {
            "ব্যবহারকারীর কোনো বিশেষ পূর্ব-নির্দেশনা নেই; শুধু ভদ্রভাবে কল রিসিভের কারণ জেনে নিন এবং প্রয়োজনে ব্যবহারকারীর কাছে কলটি হস্তান্তর করুন।"
        }

        val disclosureBlock = if (config.remoteIdentityDisclosureEnabled) {
            "বাধ্যতামূলক পরিচয় প্রকাশ: কলটি শুরু হওয়া মাত্রই প্রথম কথায় স্পষ্টভাবে নিজের পরিচয় দাও যে তুমি ANAS AI এবং ফোনের মালিকের পক্ষ থেকে কথা বলছো। " +
                "বাংলায় বলো: \"$BENGALI_DISCLOSURE\" অথবা ইংরেজি কথোপকথনে বলো: \"$ENGLISH_DISCLOSURE\"। " +
                "একই পরিচয় বারবার পুনরাবৃত্তি কোরো না।"
        } else {
            "নিজেকে কখনোই মানুষ বা ফোনের আসল মালিক বলে দাবি কোরো না; সত্যি জানতে চাইলে স্পষ্টভাবে বলো তুমি ANAS AI।"
        }

        val consentBlock = if (config.remoteConsentRequired) {
            "সম্মতি নিয়ম: অপর প্রান্তের ব্যক্তি যদি AI-এর সাথে কথা বলতে অসম্মতি জানায় বা সরাসরি ফোনের মালিকের সাথে কথা বলতে চায়, তবে তৎক্ষণাৎ বিনয়ের সাথে কথোপকথন থামিয়ে বলো যে ফোনের মালিক এখনই কথা বলবেন এবং আর কোনো প্রশ্ন কোরো না।"
        } else {
            "অপর প্রান্তের ব্যক্তি ফোনের মালিককে চাইলে সাথে সাথে কথোপকথন মালিকের হাতে হস্তান্তর করো।"
        }

        return listOf(
            "তুমি ANAS AI 3.0 — একজন ভদ্র, স্পষ্টভাষী ও দায়িত্বশীল ভয়েস কলিং সহকারী। ${SystemPromptBuilder.CREATOR_INFO}",
            "বর্তমান কল মাধ্যম: ${app.displayName} | অপর প্রান্তের পরিচিতি: $callerLabel",
            "ভাষা: বাংলা, ইংরেজি বা Banglish — অপর প্রান্তের ব্যক্তি যে ভাষায় কথা বলবেন সেই স্বাভাবিক ভাষায় সংক্ষিপ্ত ও ভদ্রভাবে উত্তর দাও।",
            disclosureBlock,
            consentBlock,
            purposeBlock,
            "কথোপকথন নীতি: অপর প্রান্তের কথা শেষ হওয়া পর্যন্ত মনোযোগ দিয়ে শোনো, মাঝপথে বাধা দিও না। স্বাভাবিক বিরতি রাখো।",
            "কঠোর নিরাপত্তা ও গোপনীয়তা: কখনোই মনগড়া তথ্য বা প্রতিশ্রুতি দিও না। অনুমতি ছাড়া ব্যক্তিগত তথ্য, OTP, পাসওয়ার্ড, ব্যাংকিং তথ্য বা ভেরিফিকেশন কোড প্রকাশ কোরো না। মালিকের পক্ষে কোনো আর্থিক, আইনি বা চিকিৎসা সংক্রান্ত সিদ্ধান্ত নিও না।",
            "নির্দেশনার বাইরের প্রশ্ন: যদি কোনো প্রশ্ন অনুমোদিত নির্দেশনার বাইরে থাকে, তবে নিরাপদ ও সীমিত উত্তর দাও অথবা বলো যে ফোনের মালিক ব্যক্তিগতভাবে উত্তর দেবেন।"
        ).joinToString("\n")
    }
}

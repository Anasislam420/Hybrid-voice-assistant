package com.anas.ai.email

enum class EmailCategory(val labelBn: String, val canAutoReply: Boolean) {
    SECURITY_OR_OTP("নিরাপত্তা ও ওটিপি", false),
    URGENT_WORK("জরুরি / কর্মক্ষেত্র", false),
    PERSONAL("ব্যক্তিগত", true),
    MARKETING_OR_NEWSLETTER("প্রচারমূলক / নিউজলেটার", false),
    GENERAL("সাধারণ", true)
}

data class EmailTriageResult(
    val category: EmailCategory,
    val sender: String,
    val subject: String,
    val snippet: String,
    val isSensitive: Boolean,
    val recommendedAction: String,
    val suggestedDraftReply: String? = null
)

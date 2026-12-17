package com.anas.ai.messaging.agent

/**
 * চ্যাট স্ক্রিনের হেডার/টাইটেল দেখে অনুমোদিত টার্গেট কন্টাক্টের পরিচয় নিশ্চিতকারী কম্পোনেন্ট।
 * সম্পূর্ণ Pure Kotlin (Android SDK স্বাধীন)।
 *
 * গুরুত্বপূর্ণ নিরাপত্তা নীতি (Safety Rule):
 * রিপ্লাই পাঠানোর ক্ষেত্রে (Sending a reply) STRICT MATCH বাধ্যতামূলক (ফোন নাম্বার মিল অথবা হুবহু স্বাভাবিক নাম)।
 * আংশিক, টোকেন বা সাবস্ট্রিং মিল (০.৭০ - ০.৮৮) শুধুমাত্র পর্যবেক্ষণ ও ডায়াগনস্টিকের জন্য ব্যবহৃত হতে পারে,
 * মেসেজ সেন্ড করার অনুমোদনে (Send Authorization) কখনোই নয়।
 */
class ChatIdentityResolver(
    val confidenceThreshold: Float = 0.80f
) {

    companion object {
        /**
         * ফোন নাম্বার থেকে সকল স্পেস, হাইফেন, বন্ধনী এবং আন্তর্জাতিক কোড (যেমন +880 / 880) স্বাভাবিক করা।
         */
        fun normalizePhoneNumber(raw: String): String {
            val digits = raw.filter { it.isDigit() }
            return when {
                digits.startsWith("880") -> digits.removePrefix("880")
                digits.startsWith("0") -> digits.removePrefix("0")
                else -> digits
            }
        }

        /**
         * সাধারণ টেক্সট স্বাভাবিক করা (ছোট হাতের অক্ষর ও অতিরিক্ত স্পেস ছাঁটা)।
         */
        fun normalizeText(raw: String): String {
            return raw.trim().lowercase().replace(Regex("\\s+"), " ")
        }
    }

    /**
     * স্ক্রিনে দৃশ্যমান চ্যাট টাইটেলের সাথে ব্যবহারকারীর অনুমোদিত কন্টাক্টের মিল ও কনফিডেন্স স্কোর পরিমাপ করে।
     */
    fun resolve(observedTitle: String, targetContact: String): IdentityResolutionResult {
        val cleanObserved = observedTitle.trim()
        val cleanTarget = targetContact.trim()

        if (cleanObserved.isEmpty() || cleanTarget.isEmpty()) {
            return IdentityResolutionResult(
                isMatch = false,
                confidence = 0.0f,
                matchedContact = "",
                reason = "Chat title or target contact is blank",
                isStrictMatchForSend = false
            )
        }

        // ১. ফোন নাম্বার ভিত্তিক যাচাই (যদি উভয় বা যেকোনো একটি নম্বর হয়) -> STRICT MATCH
        val targetPhoneNorm = normalizePhoneNumber(cleanTarget)
        val observedPhoneNorm = normalizePhoneNumber(cleanObserved)
        if (targetPhoneNorm.length >= 7 && observedPhoneNorm.length >= 7) {
            if (targetPhoneNorm == observedPhoneNorm) {
                return IdentityResolutionResult(
                    isMatch = true,
                    confidence = 1.0f,
                    matchedContact = cleanObserved,
                    reason = "Phone numbers match exactly ($targetPhoneNorm)",
                    isStrictMatchForSend = true
                )
            }
        }

        val normObserved = normalizeText(cleanObserved)
        val normTarget = normalizeText(cleanTarget)

        // ২. হুবহু স্বাভাবিক নাম মিলে যাওয়া -> STRICT MATCH
        if (normObserved == normTarget) {
            return IdentityResolutionResult(
                isMatch = true,
                confidence = 0.95f,
                matchedContact = cleanObserved,
                reason = "Exact match between observed title and target contact",
                isStrictMatchForSend = true
            )
        }

        // ৩. শব্দ ভিত্তিক ম্যাচিং (উদাঃ "Rahim" মিলেছে "Rahim Uddin" বা "Rahim (Work)"-এ)
        // নিরাপত্তা নীতি: আংশিক মিল মেসেজ সেন্ড করার জন্য অনুমোদনযোগ্য নয়!
        val observedWords = normObserved.split(" ").filter { it.isNotBlank() }
        val targetWords = normTarget.split(" ").filter { it.isNotBlank() }

        if (targetWords.isNotEmpty() && observedWords.containsAll(targetWords)) {
            val score = 0.88f
            return IdentityResolutionResult(
                isMatch = score >= confidenceThreshold,
                confidence = score,
                matchedContact = cleanObserved,
                reason = "All target words contained in observed title (Partial token match; disallowed for send authorization)",
                isStrictMatchForSend = false
            )
        }

        if (observedWords.isNotEmpty() && targetWords.containsAll(observedWords)) {
            val score = 0.85f
            return IdentityResolutionResult(
                isMatch = score >= confidenceThreshold,
                confidence = score,
                matchedContact = cleanObserved,
                reason = "Observed title words contained in target (Partial token match; disallowed for send authorization)",
                isStrictMatchForSend = false
            )
        }

        // ৪. সাবস্ট্রিং বা প্রিফিক্স ম্যাচ (শুধুমাত্র ডায়াগনস্টিক, সেন্ডের জন্য নয়)
        if (normObserved.contains(normTarget) || normTarget.contains(normObserved)) {
            val minLen = minOf(normObserved.length, normTarget.length)
            val maxLen = maxOf(normObserved.length, normTarget.length)
            val ratio = minLen.toFloat() / maxLen.toFloat()
            val score = (0.70f + (ratio * 0.15f)).coerceIn(0.70f, 0.85f)
            val passes = score >= confidenceThreshold
            return IdentityResolutionResult(
                isMatch = passes,
                confidence = score,
                matchedContact = cleanObserved,
                reason = if (passes) "Substring match above threshold (Diagnostic only; disallowed for send authorization)" else "Substring match below confidence threshold ($score < $confidenceThreshold)",
                isStrictMatchForSend = false
            )
        }

        return IdentityResolutionResult(
            isMatch = false,
            confidence = 0.0f,
            matchedContact = cleanObserved,
            reason = "No matching identity found between '$cleanObserved' and '$cleanTarget'",
            isStrictMatchForSend = false
        )
    }

    /**
     * মেসেজ পাঠানোর পূর্বে চ্যাটের পরিচয় ১০০% নির্ভরযোগ্য কি না তা নিশ্চিত করে।
     */
    fun isStrictlyAuthorizedForSend(observedTitle: String, targetContact: String): Boolean {
        return resolve(observedTitle, targetContact).isStrictMatchForSend
    }
}

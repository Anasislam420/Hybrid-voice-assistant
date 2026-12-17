package com.anas.ai.girlfriend

/**
 * আবেগ ডিটেকশন ইঞ্জিন।
 * ব্যবহারকারীর টেক্সট থেকে অবস্থানিক আবেগ শনাক্ত করার হিসাব।
 * এটি একটি সিম্পল-এনালাইসিস হিসেবে কাজ করে — সিদ্ধান্ত বাস্তব অর্থে নির্ণয় করে না।
 */
object EmotionDetector {

    /** সনাক্তকৃত আবেগের তালিকা */
    enum class DetectedEmotion {
        NEUTRAL, HAPPY, SAD, FRUSTRATED, EXCITED, ANXIOUS, ANGRY
    }

    private val HAPPY_WORDS = listOf("খুশি", "রুপাইয়ে", "সুখ", "খুশিতে", "আনন্দ", "হাসি", "মুগ্ধ", "আনন্দে", "ফুল", "সুন্দর", "প্রেম", "প্রিয়", "ভালোদেখে", "খুশিসই", "মুগ্ধ")
    private val SAD_WORDS = listOf("দুঃখ", "দুঃখিত", "অফুর", "নেত", "হতাশ", "অভাবনীয়", "অভাব", "শোক", "বেস", "পিছিয়ে", "রাস্তা", "কান্না", "বুঝিনি", "বেদ", "মনে খারাপ")
    private val FRUSTRATED_WORDS = listOf("হতাশ", "সমস্যা", "খারাপ", "জরুরি", "অসুবিধা", "কঠিন", "বিরক্ত", "দুঃখী", "কঠোর", "ব্যথা")
    private val EXCITED_WORDS = listOf("উত্তেজনা", "উত্তেজ", "আত্মবিস্ফোরণ", "আতঙ্ক", "উত্তেজনাজীবন", "আনন্দের", "উত্তেজতা")
    private val ANXIOUS_WORDS = listOf("চিন্তা", "ভয়", "অনিশ্চয়তা", "আশঙ্কা", "ভয়ভীত", "চিন্তায়", "ভাবভীত", "ভয়ে", "অনিশ্চয়")
    private val ANGRY_WORDS = listOf("রাগ", "বিরক্ত", "অসন্তোষ", "ঘৃণা", "দ্বেষ", "গোলম", "বিরোধ", "কঠিন", "অগ্ন", "রক্ষণ")

    /** টেক্সট থেকে আবেগ সনাক্ত করা হবে। */
    fun detect(text: String): DetectedEmotion {
        if (text.isBlank()) return DetectedEmotion.NEUTRAL

        val lower = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFC).lowercase()
        val happyScore = scoreOf(lower, HAPPY_WORDS)
        val sadScore = scoreOf(lower, SAD_WORDS)
        val frustratedScore = scoreOf(lower, FRUSTRATED_WORDS)
        val excitedScore = scoreOf(lower, EXCITED_WORDS)
        val anxiousScore = scoreOf(lower, ANXIOUS_WORDS)
        val angryScore = scoreOf(lower, ANGRY_WORDS)

        return when {
            happyScore > sadScore && happyScore > frustratedScore && happyScore > excitedScore -> {
                if (happyScore >= 2) DetectedEmotion.HAPPY else DetectedEmotion.NEUTRAL
            }
            sadScore > frustratedScore && sadScore > excitedScore && sadScore > angryScore -> {
                if (sadScore >= 2) DetectedEmotion.SAD else DetectedEmotion.NEUTRAL
            }
            frustratedScore > excitedScore && frustratedScore > anxiousScore -> {
                if (frustratedScore >= 2) DetectedEmotion.FRUSTRATED else DetectedEmotion.NEUTRAL
            }
            excitedScore > anxiousScore && excitedScore > angryScore -> {
                if (excitedScore >= 2) DetectedEmotion.EXCITED else DetectedEmotion.NEUTRAL
            }
            anxiousScore > angryScore -> {
                if (anxiousScore >= 2) DetectedEmotion.ANXIOUS else DetectedEmotion.NEUTRAL
            }
            angryScore > 0 -> DetectedEmotion.ANGRY
            else -> DetectedEmotion.NEUTRAL
        }
    }

    private fun scoreOf(lower: String, words: List<String>): Int {
        var count = 0
        for (w in words) {
            if (lower.contains(w)) count++
        }
        return count
    }
}
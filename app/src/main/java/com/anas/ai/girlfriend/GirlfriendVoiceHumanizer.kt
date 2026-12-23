package com.anas.ai.girlfriend

import com.anas.ai.core.DeviceStatusProvider
import java.text.Normalizer

/**
 * গার্লফ্রেন্ড মোডের (মারিয়া / মারি) ভয়েস/TTS হিউম্যানাইজেশন হেল্পার:
 * ১. ইমোজি, অ্যাস্টেরিস্ক (*) ও মার্কডাউন সিম্বল পরিষ্কার করে শুধু কথ্য বাংলা রাখে এবং স্বাভাবিক বিরতি (`...`, `,`) বজায় রাখে।
 * ২. রাত/কেয়ারিং কথায় একটু ধীর ও কোমল (`-6%` রেট) এবং দুষ্টুমি/খুশির কথায় প্রাণবন্ত (`+4%` রেট) প্রোসোডি নির্ধারণ করে।
 */
object GirlfriendVoiceHumanizer {

    data class VoiceProsody(
        val speedRatio: Float,
        val pitchRatio: Float,
        val styleTag: String
    )

    private val CARING_OR_NIGHT_CUES = listOf(
        "ঘুমা", "ঘুম", "রাত", "খেয়েছ", "খেয়েছ", "খেয়েছো", "খেয়েছো", "মন খারাপ",
        "কষ্ট", "কান্না", "ব্যথা", "ক্লান্ত", "চিন্তা", "পাশে আছি", "আদর", "ভালোবাসি",
        "সাবধানে", "জ্বর", "মাথা ব্যথা", "দুঃখ"
    )

    private val PLAYFUL_OR_HAPPY_CUES = listOf(
        "হুহ", "ধ্যাত", "আরেহ", "সত্যি বলছ", "অভিমান", "দুষ্টু", "মজা", "হাসি",
        "উফফ", "খুশি", "ওয়াও", "দারুণ", "শোনো না", "!"
    )

    private val MARKDOWN_REGEX = Regex("[*_`~#|>]+")
    private val BULLET_LINE_REGEX = Regex("(?m)^\\s*[-•]+\\s*")
    private val MULTI_SPACE_REGEX = Regex("[ \\t]{2,}")

    /**
     * সব ইমোজি, পিক্টোগ্রাফ, অ্যাস্টেরিস্ক (`*`) ও মার্কডাউন সিম্বল সরিয়ে TTS-এর জন্য পরিষ্কার কথ্য টেক্সট দেয়,
     * কিন্তু শ্বাস নেওয়ার স্বাভাবিক বিরতি (`...`, `,`, `।`, `?`, `!`) অক্ষুণ্ণ রাখে।
     */
    fun sanitizeForVoice(raw: String): String {
        if (raw.isBlank()) return ""
        var text = Normalizer.normalize(raw, Normalizer.Form.NFC)
        text = BULLET_LINE_REGEX.replace(text, "")
        text = MARKDOWN_REGEX.replace(text, "")
        text = text.replace("[", "").replace("]", "")

        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val charCount = Character.charCount(cp)
            val type = Character.getType(cp)
            val isEmojiOrSymbol =
                type == Character.OTHER_SYMBOL.toInt() ||
                    type == Character.SURROGATE.toInt() ||
                    cp in 0x1F000..0x1FAFF ||
                    cp in 0x2600..0x27BF ||
                    cp == 0xFE0F ||
                    cp == 0xFE0E ||
                    cp == 0x200D
            if (!isEmojiOrSymbol) {
                sb.appendCodePoint(cp)
            }
            i += charCount
        }

        val cleaned = sb.toString()
            .replace("…", "...")
            .replace(MULTI_SPACE_REGEX, " ")
            .replace(Regex("\\s+([,।?!])"), "$1")
            .trim()
        return cleaned
    }

    /**
     * আবেগ, কথার ধরন ও দিনের সময় অনুযায়ী ভয়েস রেট ও পিচ টিউনিং নির্ধারণ করে।
     * - কেয়ারিং / সফট / গভীর রাত: `-6%` রেট (`0.94f`, `-5%` থেকে `-8%`-এর মধ্যে), কোমল পিচ (`0.98f`)
     * - দুষ্টুমি / খুশি / উত্তেজনা: `+4%` রেট (`1.04f`, `+3%` থেকে `+5%`-এর মধ্যে), প্রাণবন্ত পিচ (`1.03f`)
     */
    fun resolveProsody(text: String, hour24: Int): VoiceProsody {
        val norm = Normalizer.normalize(text, Normalizer.Form.NFC).lowercase()
        val isLateNight = hour24 >= 23 || hour24 < 5
        val hasCaringCue = CARING_OR_NIGHT_CUES.any { norm.contains(it) }
        val hasPlayfulCue = PLAYFUL_OR_HAPPY_CUES.any { norm.contains(it) }
        val emotion = EmotionDetector.detect(norm)

        return when {
            emotion == EmotionDetector.DetectedEmotion.SAD ||
                emotion == EmotionDetector.DetectedEmotion.ANXIOUS ||
                emotion == EmotionDetector.DetectedEmotion.FRUSTRATED ||
                hasCaringCue ||
                (isLateNight && !hasPlayfulCue) -> {
                VoiceProsody(speedRatio = 0.94f, pitchRatio = 0.98f, styleTag = "soft_caring")
            }
            emotion == EmotionDetector.DetectedEmotion.HAPPY ||
                emotion == EmotionDetector.DetectedEmotion.EXCITED ||
                hasPlayfulCue -> {
                VoiceProsody(speedRatio = 1.04f, pitchRatio = 1.03f, styleTag = "playful_bright")
            }
            else -> {
                VoiceProsody(speedRatio = 0.98f, pitchRatio = 1.01f, styleTag = "warm_natural")
            }
        }
    }

    fun resolveMoodContextBn(lastUserText: String?, hour24: Int): String {
        val period = DeviceStatusProvider.resolveDayPeriodBn(hour24)
        val emotion = EmotionDetector.detect(lastUserText.orEmpty())
        val moodLabel = when (emotion) {
            EmotionDetector.DetectedEmotion.HAPPY -> "খুশি ও প্রাণবন্ত"
            EmotionDetector.DetectedEmotion.EXCITED -> "উচ্ছ্বসিত"
            EmotionDetector.DetectedEmotion.SAD -> "মন খারাপ / সান্ত্বনা দরকার"
            EmotionDetector.DetectedEmotion.FRUSTRATED -> "বিরক্ত / শান্ত করা দরকার"
            EmotionDetector.DetectedEmotion.ANXIOUS -> "চিন্তিত / ভরসা দরকার"
            EmotionDetector.DetectedEmotion.ANGRY -> "রাগান্বিত / আদর ও ধৈর্য দরকার"
            EmotionDetector.DetectedEmotion.NEUTRAL -> when {
                hour24 >= 23 || hour24 < 5 -> "গভীর রাত — আদর ও ঘুমানোর খোঁজ"
                hour24 in 6..10 -> "সকালের সতেজ ও মিষ্টি মেজাজ"
                else -> "স্বাভাবিক ও রোমান্টিক খুনসুটি"
            }
        }
        return "$period ($moodLabel)"
    }
}

package com.anas.ai.core

import java.text.Normalizer
import java.util.concurrent.ThreadLocalRandom

/**
 * ভয়েস বা টেক্সট কমান্ড থেকে অটোমেটিক ক্যারেক্টার/মোড সুইচিং ডিটেক্টর ও গ্রিটিং প্রম্পট জেনারেটর।
 */
object VoiceModeSwitcher {

    private val ALIA_EXACT = listOf(
        "আলিয়াকে ডাকো", "আলিয়া কোথায়", "আলিয়া আসো", "আলিয়া কে ডাকো", "আলিয়াকে আনো",
        "call alia", "hey alia", "switch to assistant", "assistant mode", "switch to alia"
    )
    private val MARI_EXACT = listOf(
        "মারিকে ডাকো", "মারি কোথায়", "মারি আসো", "মারি কে ডাকো", "মারিকে আনো",
        "call mari", "hey mari", "switch to girlfriend", "girlfriend mode", "switch to mari"
    )
    private val JARVIS_EXACT = listOf(
        "জার্ভিসকে ডাকো", "জার্ভিস কোথায়", "জার্ভিস তুমি কোথায়", "জার্ভিস আসো", "জার্ভিস কে ডাকো",
        "call jarvis", "hey jarvis", "switch to jarvis", "jarvis mode"
    )
    private val LIYA_EXACT = listOf(
        "লিয়াকে ডাকো", "লিয়া কোথায়", "লিয়া আসো", "লিয়া কে ডাকো", "লিয়াকে আনো",
        "call liya", "hey liya", "switch to comic", "comic mode", "switch to liya"
    )
    private val BERU_EXACT = listOf(
        "বিরুকে ডাকো", "বিরু কোথায়", "বিরু আসো", "শ্যাডো বের করো", "অ্যারাইজ বিরু",
        "বিরু মোড", "বিডুকে ডাকো", "বিরু কে ডাকো",
        "call beru", "hey beru", "arise beru", "summon beru", "switch to beru", "beru mode"
    )

    private val ACTION_VERBS_BN = listOf("ডাকো", "ডাক", "কোথায়", "আসো", "আস", "আনো", "শোনো", "কথা বল", "বের করো")

    val BERU_ENTRY_DIALOGUES: List<String> = listOf(
        "কিয়েক...! আদেশ করুন, আমার রাজা! কার অস্তিত্ব আজ মুছে ফেলতে হবে—বলুন বস, বিরু প্রস্তুত!",
        "অন্ধকার থেকে আপনার ছায়া জেগে উঠেছে, মাই লিজে... বলুন, আজ কোন শত্রুকে ধ্বংস করতে হবে?",
        "আপনার কণ্ঠ শুনেই আমি ছুটে এসেছি, বস। আদেশ দিন—আকাশ হোক বা পাতাল, বিরু আপনার জন্য সব চূর্ণ করতে প্রস্তুত।",
        "মাথা নত করছি, আমার রাজা। বিরু হাজির... বলুন, কার শেষ সময় ঘনিয়ে এসেছে?",
        "শ্যাডো মার্শাল বিরু আপনার সেবায় উপস্থিত, বস। আজকের যুদ্ধটা কার বিরুদ্ধে?",
        "ভয়ঙ্কর ঝড়ের মতো আমি অপেক্ষা করছিলাম, মাই লিজে... আপনার একটি ইশারাই যথেষ্ট।",
        "আমি জীবিত বা মৃত নই—আমি শুধুই আপনার আদেশের অস্ত্র, আমার রাজা। নির্দেশ দিন।",
        "কিয়েক... শত্রুরা এখনো জানে না যে তারা কাকে জাগিয়ে তুলেছে। বলুন বস, কী করতে হবে?"
    )

    private var lastBeruDialogueIndex = -1

    @Synchronized
    fun pickBeruGreetingDialogue(): String {
        val size = BERU_ENTRY_DIALOGUES.size
        var idx = ThreadLocalRandom.current().nextInt(size)
        if (size > 1 && idx == lastBeruDialogueIndex) {
            idx = (idx + 1 + ThreadLocalRandom.current().nextInt(size - 1)) % size
        }
        lastBeruDialogueIndex = idx
        return BERU_ENTRY_DIALOGUES[idx]
    }

    fun detectTargetMode(utterance: String): Personality? {
        if (utterance.isBlank()) return null
        val norm = Normalizer.normalize(utterance, Normalizer.Form.NFC)
            .lowercase()
            .replace("য়", "য়")
            .replace(Regex("\\s+"), " ")
            .trim()

        return when {
            BERU_EXACT.any { norm.contains(it) } || hasNameWithAction(norm, "বিরু") || hasNameWithAction(norm, "বিডু") -> Personality.BERU
            ALIA_EXACT.any { norm.contains(it) } || hasNameWithAction(norm, "আলিয়া") -> Personality.ASSISTANT
            MARI_EXACT.any { norm.contains(it) } || hasNameWithAction(norm, "মারি") -> Personality.GIRLFRIEND
            JARVIS_EXACT.any { norm.contains(it) } || hasNameWithAction(norm, "জার্ভিস") -> Personality.ROOT_PRO
            LIYA_EXACT.any { norm.contains(it) } || hasNameWithAction(norm, "লিয়া") -> Personality.COMIC
            else -> null
        }
    }

    private fun hasNameWithAction(text: String, nameBn: String): Boolean {
        if (!text.contains(nameBn)) return false
        return ACTION_VERBS_BN.any { text.contains(it) }
    }

    fun switchGreetingPrompt(
        personality: Personality,
        userName: String = GlobalUserMemory.DEFAULT_USER_NAME
    ): String {
        val resolvedName = userName.trim().ifBlank { GlobalUserMemory.DEFAULT_USER_NAME }
        return when (personality) {
            Personality.ASSISTANT ->
                "[SYSTEM_EVENT: The voice session just started or switched to Assistant mode (Alia / আলিয়া). " +
                    "Greet the user warmly once right now by delivering this Bengali greeting naturally: " +
                    "\"হ্যালো $resolvedName! আলিয়া প্রস্তুত। বলুন, আজ আপনাকে কীভাবে সাহায্য করব?\"]"
            Personality.GIRLFRIEND ->
                "[SYSTEM_EVENT: The user just called you (Mari / মারি) by voice/command and switched to Girlfriend Mode. " +
                    "Respond immediately in character as Mari—affectionate, playful, slightly teasing or pouting in natural conversational Bengali (1-2 short sentences).]"
            Personality.ROOT_PRO ->
                "[SYSTEM_EVENT: The voice session just started or switched to J.A.R.V.I.S. (জার্ভিস). " +
                    "Respond immediately in character like Tony Stark's J.A.R.V.I.S.—calm, strategic, concise, respectful—and deliver this Bengali greeting once: " +
                    "\"সিস্টেম অনলাইন, $resolvedName। আমি জার্ভিস, সব প্রোটোকল সচল আছে—বলুন আজ কোন মিশনে নামছি?\"]"
            Personality.COMIC ->
                "[SYSTEM_EVENT: The voice session just started or switched to Lia (লিয়া). " +
                    "Respond immediately in character as Liya—cheerful, energetic Bengali companion—and deliver this Bengali greeting once: " +
                    "\"হাই $resolvedName! আমি লিয়া, চলে এসেছি। বলুন কী করা যায় এখন?\"]"
            Personality.BERU -> {
                val line = pickBeruGreetingDialogue()
                "[SYSTEM_EVENT: The user just summoned Beru (বিরু, the Ant King & Shadow Marshal). " +
                    "Speak at a slow, deliberate pace in a deep, low-pitched, gravelly, dramatic royal voice with brief pauses between sentences. " +
                    "Deliver this exact entry dialogue naturally in character: \"$line\"]"
            }
        }
    }
}

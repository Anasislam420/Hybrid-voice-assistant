package com.anas.ai.core

import java.text.Normalizer
import java.util.concurrent.ThreadLocalRandom

/**
 * ভয়েস বা টেক্সট কমান্ড থেকে অটোমেটিক ক্যারেক্টার/মোড সুইচিং ডিটেক্টর ও গ্রিটিং প্রম্পট জেনারেটর।
 */
object VoiceModeSwitcher {

    private val ALIA_EXACT = listOf(
        "আলিয়াকে ডাকো", "আলিয়া কোথায়", "আলিয়া আসো", "আলিয়া কে ডাকো", "আলিয়াকে আনো",
        "আলিয়াকে ডাকো", "আলিয়া কোথায়", "আলিয়া আসো", "আলিয়াকে আনো", "আলিয়া মোড",
        "call alia", "hey alia", "switch to assistant", "assistant mode", "switch to alia",
        "talk to alia", "speak to alia", "bring alia", "summon alia"
    )
    private val MARI_EXACT = listOf(
        "মারিকে ডাকো", "মারি কোথায়", "মারি আসো", "মারি কে ডাকো", "মারিকে আনো",
        "মারিয়াকে ডাকো", "মারিয়া কোথায়", "মারিয়া আসো", "মারিয়াকে আনো", "মারি মোড", "মারিয়া মোড",
        "call mari", "hey mari", "call maria", "hey maria", "switch to girlfriend",
        "girlfriend mode", "switch to mari", "switch to maria", "talk to mari", "talk to maria"
    )
    private val JARVIS_EXACT = listOf(
        "জার্ভিসকে ডাকো", "জার্ভিস কোথায়", "জার্ভিস তুমি কোথায়", "জার্ভিস আসো", "জার্ভিস কে ডাকো",
        "জার্ভিসকে আনো", "জার্ভিসকে পাঠাও", "জার্ভিস মোড", "জার্বিসকে ডাকো", "জার্ভিজকে ডাকো",
        "call jarvis", "hey jarvis", "switch to jarvis", "jarvis mode", "talk to jarvis",
        "speak to jarvis", "bring jarvis", "summon jarvis", "switch to root"
    )
    private val LIYA_EXACT = listOf(
        "লিয়াকে ডাকো", "লিয়া কোথায়", "লিয়া আসো", "লিয়া কে ডাকো", "লিয়াকে আনো",
        "লিয়া মোড", "কমিক মোড",
        "call liya", "hey liya", "call lia", "hey lia", "switch to comic", "comic mode",
        "switch to liya", "switch to lia", "talk to liya", "talk to lia"
    )
    private val BERU_EXACT = listOf(
        "বিরুকে ডাকো", "বিরু কোথায়", "বিরু আসো", "শ্যাডো বের করো", "অ্যারাইজ বিরু",
        "বিরু মোড", "বিডুকে ডাকো", "বিরু কে ডাকো", "বিরুকে আনো", "ভিরুকে ডাকো", "মিরুকে ডাকো",
        "call beru", "hey beru", "arise beru", "summon beru", "switch to beru", "beru mode",
        "talk to beru", "speak to beru", "shadow marshal"
    )

    private val ACTION_VERBS = listOf(
        "ডাক", "ডাকো", "ডেক", "ডেকে", "ডাকুন", "কোথায়", "কোথায়", "আসো", "আস", "আসুক",
        "আনো", "আন", "আনুন", "পাঠা", "পাঠাও", "পাঠান", "দাও", "দিন", "শোনো", "কথা বল",
        "সাথে কথা", "হয়ে যাও", "হয়ে যাও", "বের কর", "সুইচ", "চেঞ্জ", "পাল্টা", "বদলা",
        "পরিবর্তন", "চালু", "চালাও", "মোড",
        "call", "hey", "summon", "arise", "bring", "switch", "change", "swap", "talk", "speak",
        "hand over", "pass to", "connect", "mode", "activate"
    )

    private val ALIA_NAMES = listOf("আলিয়া", "আলীয়া", "alia", "aliya")
    private val MARI_NAMES = listOf("মারিয়া", "মারি", "maria", "mari", "girlfriend")
    private val JARVIS_NAMES = listOf("জার্ভিস", "জার্ভিজ", "জার্বিস", "জারভিস", "jarvis")
    private val LIYA_NAMES = listOf("লিয়া", "লীয়া", "লিআ", "liya", "lia", "comic")
    private val BERU_NAMES = listOf("বিরু", "ভিরু", "বিডু", "মিরু", "বিরূ", "beru", "শ্যাডো মার্শাল")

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
            BERU_EXACT.any { norm.contains(it) } || hasAnyNameWithAction(norm, BERU_NAMES) -> Personality.BERU
            ALIA_EXACT.any { norm.contains(it) } || hasAnyNameWithAction(norm, ALIA_NAMES) -> Personality.ASSISTANT
            MARI_EXACT.any { norm.contains(it) } || hasAnyNameWithAction(norm, MARI_NAMES) -> Personality.GIRLFRIEND
            JARVIS_EXACT.any { norm.contains(it) } || hasAnyNameWithAction(norm, JARVIS_NAMES) -> Personality.ROOT_PRO
            LIYA_EXACT.any { norm.contains(it) } || hasLiyaWithoutAlia(norm) -> Personality.COMIC
            else -> null
        }
    }

    /** টুল কল (`switch_persona`) থেকে আসা নাম বা মোড কী-কে সরাসরি `Personality`-তে ম্যাপ করে। */
    fun resolvePersonality(raw: String?): Personality? {
        if (raw.isNullOrBlank()) return null
        val norm = Normalizer.normalize(raw, Normalizer.Form.NFC)
            .lowercase()
            .replace("য়", "য়")
            .trim()
        Personality.entries.firstOrNull { it.key.equals(norm, ignoreCase = true) || it.name.equals(norm, ignoreCase = true) }
            ?.let { return it }

        return when {
            BERU_NAMES.any { norm.contains(it) } || norm.contains("ant king") -> Personality.BERU
            ALIA_NAMES.any { norm.contains(it) } || norm.contains("assistant") -> Personality.ASSISTANT
            MARI_NAMES.any { norm.contains(it) } -> Personality.GIRLFRIEND
            JARVIS_NAMES.any { norm.contains(it) } || norm.contains("root") -> Personality.ROOT_PRO
            LIYA_NAMES.any { containsTokenOrPrefix(norm, it) } -> Personality.COMIC
            else -> null
        }
    }

    /**
     * Gemini-তে কনটেক্সট হিস্ট্রি পাঠানোর আগে অন্য মোডে সুইচ করার পুরনো ইউজার কমান্ডগুলো বাদ দেয়,
     * যাতে আগের মোডে ফিরে এলে AI আবার নিজে থেকে অটো-সুইচ না করে (UI চ্যাট হিস্ট্রি অপরিবর্তিত থাকে)।
     */
    fun filterHistoryForContext(
        messages: List<ChatMessage>,
        currentMode: Personality
    ): List<ChatMessage> = messages.filterNot { msg ->
        if (msg.role != Role.USER) return@filterNot false
        val target = detectTargetMode(msg.text)
        target != null && target != currentMode
    }

    private fun hasAnyNameWithAction(text: String, names: List<String>): Boolean {
        if (names.none { text.contains(it) }) return false
        return ACTION_VERBS.any { text.contains(it) }
    }

    private fun hasLiyaWithoutAlia(text: String): Boolean {
        // "আলিয়া"-র ভেতরে "লিয়া" সাবস্ট্রিং থাকায় আলিয়া বাদ দিয়ে আলাদা লিয়া চেক করা হয়
        val stripped = text.replace("আলিয়া", "").replace("আলীয়া", "").replace("alia", "").replace("aliya", "")
        return hasAnyNameWithAction(stripped, LIYA_NAMES)
    }

    private fun containsTokenOrPrefix(text: String, token: String): Boolean {
        val stripped = text.replace("আলিয়া", "").replace("আলীয়া", "").replace("alia", "").replace("aliya", "")
        return stripped.contains(token)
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

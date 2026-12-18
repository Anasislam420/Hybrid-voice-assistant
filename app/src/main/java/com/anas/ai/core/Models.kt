package com.anas.ai.core

import kotlinx.coroutines.CompletableDeferred

enum class AssistantState { OFFLINE, CONNECTING, LISTENING, THINKING, SPEAKING }

enum class Role { USER, AI, SYSTEM }

data class ChatMessage(
    val id: Long,
    val modeId: String,
    val role: Role,
    val text: String,
    val timestamp: Long,
)

enum class Personality(val key: String, val labelBn: String, val voice: String) {
    ASSISTANT("assistant", "অ্যাসিস্ট্যান্ট (আলিয়া)", "Kore"),
    GIRLFRIEND("girlfriend", "Girlfriend Mode (মারি)", "Aoede"),
    ROOT_PRO("root_pro", "হাই-লেভেল রুট ও টুলস (JARVIS)", "Charon"),
    COMIC("comic", "হাস্যরস ও ধাঁধা (লিয়া)", "Aoede"),
    BERU("beru", "শ্যাডো মার্শাল (বিরু)", "Fenrir");

    val isMaleVoice: Boolean
        get() = voice in listOf("Puck", "Charon", "Fenrir", "Orus")

    companion object {
        fun fromKey(key: String?): Personality = entries.firstOrNull { it.key == key } ?: ASSISTANT
    }
}

enum class RootStatus { UNKNOWN, NOT_AVAILABLE, DENIED, GRANTED }

/** ঝুঁকিপূর্ণ কাজের আগে ব্যবহারকারীর নিশ্চিতকরণ। */
class Confirmation(val message: String) {
    val result = CompletableDeferred<Boolean>()
}

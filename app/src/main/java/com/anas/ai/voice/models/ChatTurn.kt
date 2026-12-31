package com.anas.ai.voice.models

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * JARVIS-Part-7 (`ChatTurn.kt`) থেকে মাইগ্রেট করা চ্যাট টার্ন মডেল।
 */
data class ChatTurn(
    val id: String = UUID.randomUUID().toString(),
    val userTranscript: String,
    val assistantResponse: String,
    val timestamp: Long = System.currentTimeMillis()
) {
    val formattedTime: String
        get() {
            val sdf = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
            return sdf.format(Date(timestamp))
        }
}

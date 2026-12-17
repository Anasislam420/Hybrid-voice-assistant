package com.anas.ai.wakeword

/** ওয়েক-ওয়ার্ড শনাক্ত হলে নির্গত ফলাফল। */
data class WakeWordDetection(
    val modelName: String,
    val score: Float,
    val timestampMs: Long,
)

/**
 * মডেল-অ্যাগনস্টিক ওয়েক-ওয়ার্ড ইঞ্জিন ইন্টারফেস,
 * যাতে ভবিষ্যতে সহজেই যেকোনো কাস্টম বা বিকল্প মডেল যুক্ত করা যায়।
 */
interface WakeWordEngine {
    val isReady: Boolean
    val isRunning: Boolean

    fun start(
        onDetected: (WakeWordDetection) -> Unit,
        onScore: ((Float) -> Unit)? = null
    )

    /**
     * অডিও রিড থ্রেড থেকে কল করা হয় (যেমন ৪০ms / ১২৮০ বাইট চাঙ্ক)।
     * অবশ্যই নন-ব্লকিং ও হট-লুপে জিরো-allocation হতে হবে।
     */
    fun processPcm16(pcm16Le: ByteArray, lengthBytes: Int = pcm16Le.size)

    fun reset()
    fun stop()
    fun close()
}

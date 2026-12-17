package com.anas.ai.wakeword

import android.content.Context
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * ANAS AI-এর কাস্টম `"Hey Anas"` ওয়েক-ওয়ার্ড মডেল লোডার।
 * অগ্রাধিকার ক্রম:
 * 1) অভ্যন্তরীণ স্টোরেজে ব্যবহারকারীর ট্রেইন করা `filesDir/wakeword/hey_anas.tflite`
 * 2) অ্যাপের `assets/wakeword/hey_anas.tflite` (যদি বান্ডল করা থাকে)
 * 3) শুধুমাত্র Debug বিল্ডে fallback: `assets/wakeword/hey_jarvis_v0.1.tflite` (রিলিজে কখনোই নয়)
 */
object WakeWordModelResolver {
    const val CUSTOM_MODEL_FILENAME = "hey_anas.tflite"
    const val CUSTOM_ASSET_PATH = "wakeword/hey_anas.tflite"
    private const val DEBUG_FALLBACK_ASSET_PATH = "wakeword/hey_jarvis_v0.1.tflite"

    data class ResolvedModel(
        val modelName: String,
        val buffer: ByteBuffer,
        val isCustomHeyAnas: Boolean
    )

    fun customModelFile(context: Context): File =
        File(File(context.filesDir, "wakeword"), CUSTOM_MODEL_FILENAME)

    fun resolveClassifier(context: Context): ResolvedModel? {
        // 1) User-imported Colab hey_anas.tflite
        val localFile = customModelFile(context)
        if (localFile.isFile && localFile.length() > 1024L) {
            val bytes = localFile.readBytes()
            return ResolvedModel("hey_anas", toDirectBuffer(bytes), isCustomHeyAnas = true)
        }

        // 2) Bundled hey_anas.tflite in assets
        runCatching {
            context.assets.open(CUSTOM_ASSET_PATH).use { it.readBytes() }
        }.getOrNull()?.let { bytes ->
            return ResolvedModel("hey_anas", toDirectBuffer(bytes), isCustomHeyAnas = true)
        }

        // 3) Debug-only fallback (never present in release APK)
        runCatching {
            context.assets.open(DEBUG_FALLBACK_ASSET_PATH).use { it.readBytes() }
        }.getOrNull()?.let { bytes ->
            return ResolvedModel("hey_jarvis_debug_fallback", toDirectBuffer(bytes), isCustomHeyAnas = false)
        }

        return null
    }

    fun createEngineIfAvailable(
        context: Context,
        config: WakeWordConfig = WakeWordConfig()
    ): OpenWakeWordEngine? {
        val resolved = resolveClassifier(context) ?: return null
        val melBytes = runCatching {
            context.assets.open("wakeword/melspectrogram.tflite").use { it.readBytes() }
        }.getOrNull() ?: return null
        val embBytes = runCatching {
            context.assets.open("wakeword/embedding_model.tflite").use { it.readBytes() }
        }.getOrNull() ?: return null

        val effectiveCfg = config.copy(modelName = resolved.modelName)
        return OpenWakeWordEngine(
            melModelBuffer = toDirectBuffer(melBytes),
            embeddingModelBuffer = toDirectBuffer(embBytes),
            classifierModelBuffer = resolved.buffer,
            config = effectiveCfg
        ).takeIf { it.isReady }
    }

    fun isValidTfliteBytes(bytes: ByteArray): Boolean =
        bytes.size >= 1024 &&
            bytes[4] == 'T'.code.toByte() &&
            bytes[5] == 'F'.code.toByte() &&
            bytes[6] == 'L'.code.toByte() &&
            bytes[7] == '3'.code.toByte()

    private fun toDirectBuffer(bytes: ByteArray): ByteBuffer =
        ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).apply {
            put(bytes)
            rewind()
        }
}

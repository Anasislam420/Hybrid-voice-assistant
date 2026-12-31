package com.anas.ai.voice.speech

import android.content.Context
import android.content.res.AssetManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.vosk.Model
import org.vosk.SpeakerModel
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * JARVIS-Part-7 (`VoskModelManager.kt`) থেকে মাইগ্রেট করা ঐচ্ছিক অফলাইন Vosk ও Speaker মডেল ম্যানেজার।
 *
 * নোট: ৮৩ MB ইংরেজি-ভিত্তিক `model-en-us` ও `model-spk` অ্যাসেটগুলো APK সাইজ ও বাংলা
 * `hey_anas.tflite` ওয়েক-ওয়ার্ড অক্ষুণ্ণ রাখতে ডিফল্টভাবে বান্ডল করা হয়নি। অ্যাসেট অনুপস্থিত
 * থাকলে এটি ক্র্যাশ বা মিথ্যা ready ফ্ল্যাগ ছাড়াই নিরাপদে স্কিপ করে।
 */
object VoskModelManager {
    private const val TAG = "VoskModelManager"
    private const val ASSET_MODEL_DIR = "model-en-us"
    private const val ASSET_SPEAKER_DIR = "model-spk"

    private val _isModelReady = MutableStateFlow(false)
    val isModelReady: StateFlow<Boolean> = _isModelReady.asStateFlow()

    private val _isSpeakerModelReady = MutableStateFlow(false)
    val isSpeakerModelReady: StateFlow<Boolean> = _isSpeakerModelReady.asStateFlow()

    @Volatile
    var model: Model? = null
        private set

    @Volatile
    var speakerModel: SpeakerModel? = null
        private set

    private val isInitializing = AtomicBoolean(false)

    fun hasAssetFolder(assetManager: AssetManager, folderPath: String): Boolean {
        return try {
            !assetManager.list(folderPath).isNullOrEmpty()
        } catch (_: Throwable) {
            false
        }
    }

    fun init(context: Context, scope: CoroutineScope) {
        if (model != null && speakerModel != null) return
        if (!isInitializing.compareAndSet(false, true)) return

        scope.launch(Dispatchers.IO) {
            try {
                val targetDir = File(context.filesDir, "vosk-model")
                val markerFile = File(targetDir, "am/final.mdl")

                if (!markerFile.exists() || markerFile.length() == 0L) {
                    if (!hasAssetFolder(context.assets, ASSET_MODEL_DIR)) {
                        Log.i(TAG, "Optional Vosk asset '$ASSET_MODEL_DIR' not bundled; skipping Vosk init.")
                        isInitializing.set(false)
                        return@launch
                    }
                    Log.i(TAG, "Unpacking Vosk model to: ${targetDir.absolutePath}")
                    targetDir.deleteRecursively()
                    targetDir.mkdirs()
                    copyAssetFolder(context.assets, ASSET_MODEL_DIR, targetDir)
                }

                if (markerFile.exists() && markerFile.length() > 0L) {
                    model = Model(targetDir.absolutePath)
                    _isModelReady.value = true
                    Log.i(TAG, "Vosk Model ready.")
                }

                val spkTargetDir = File(context.filesDir, "vosk-spk-model")
                val spkMarkerFile = File(spkTargetDir, "final.ext.raw")
                if (!spkMarkerFile.exists() || spkMarkerFile.length() == 0L) {
                    if (!hasAssetFolder(context.assets, ASSET_SPEAKER_DIR)) {
                        Log.i(TAG, "Optional Vosk speaker asset '$ASSET_SPEAKER_DIR' not bundled; skipping speaker model.")
                        isInitializing.set(false)
                        return@launch
                    }
                    spkTargetDir.deleteRecursively()
                    spkTargetDir.mkdirs()
                    copyAssetFolder(context.assets, ASSET_SPEAKER_DIR, spkTargetDir)
                }

                if (spkMarkerFile.exists() && spkMarkerFile.length() > 0L) {
                    speakerModel = SpeakerModel(spkTargetDir.absolutePath)
                    _isSpeakerModelReady.value = true
                    Log.i(TAG, "Vosk SpeakerModel ready.")
                }
            } catch (e: Throwable) {
                Log.w(TAG, "Vosk initialization skipped/failed: ${e.message}")
            } finally {
                isInitializing.set(false)
            }
        }
    }

    private fun copyAssetFolder(assetManager: AssetManager, fromAssetPath: String, toDir: File) {
        val list = assetManager.list(fromAssetPath)
        if (list.isNullOrEmpty()) {
            try {
                assetManager.open(fromAssetPath).use { input ->
                    toDir.parentFile?.mkdirs()
                    FileOutputStream(toDir).use { output ->
                        input.copyTo(output)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Could not copy asset $fromAssetPath: ${e.message}")
            }
        } else {
            toDir.mkdirs()
            for (item in list) {
                val childAsset = if (fromAssetPath.isEmpty()) item else "$fromAssetPath/$item"
                copyAssetFolder(assetManager, childAsset, File(toDir, item))
            }
        }
    }
}

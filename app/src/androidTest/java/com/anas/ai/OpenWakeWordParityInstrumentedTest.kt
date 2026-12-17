package com.anas.ai

import android.content.Context
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.anas.ai.wakeword.OpenWakeWordEngine
import com.anas.ai.wakeword.WakeWordConfig
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class OpenWakeWordParityInstrumentedTest {

    @Test
    fun verifyPythonAndAndroidOpenWakeWordScoreParity() {
        val appCtx: Context = InstrumentationRegistry.getInstrumentation().targetContext
        val testCtx: Context = InstrumentationRegistry.getInstrumentation().context

        val melBytes = appCtx.assets.open("wakeword/melspectrogram.tflite").use { it.readBytes() }
        val embBytes = appCtx.assets.open("wakeword/embedding_model.tflite").use { it.readBytes() }
        val clsBytes = testCtx.assets.open("wakeword/hey_jarvis_v0.1.tflite").use { it.readBytes() }

        val refJsonStr = testCtx.assets.open("wakeword_test/python_reference.json")
            .bufferedReader().use { it.readText() }
        val refJson = JSONObject(refJsonStr)
        val clipsObj = refJson.getJSONObject("clips")

        val engine = OpenWakeWordEngine(
            melModelBuffer = OpenWakeWordEngine.fromBytes(melBytes),
            embeddingModelBuffer = OpenWakeWordEngine.fromBytes(embBytes),
            classifierModelBuffer = OpenWakeWordEngine.fromBytes(clsBytes),
            config = WakeWordConfig(modelName = "hey_jarvis_v0.1", threshold = 0.5f)
        )
        assertTrue("OpenWakeWordEngine must initialize on Android", engine.isReady)

        try {
            val clipNames = listOf("silence", "normal_speech", "hey_jarvis")
            var globalMaxDiffAfterWarmup = 0.0f
            var globalMaxDiffClip = ""
            var globalMaxDiffFrame = -1

            for (clip in clipNames) {
                engine.reset()
                val wavBytes = testCtx.assets.open("wakeword_test/$clip.wav").use { it.readBytes() }
                val pcmSamples = parseWavPcm16(wavBytes)
                val pyArr = clipsObj.getJSONArray(clip)

                val frameCount = minOf(pcmSamples.size / 1280, pyArr.length())
                val frameBuf = FloatArray(1280)
                var clipMaxDiffAfterWarmup = 0.0f
                var clipPeakAndroid = 0.0f
                var clipPeakPython = 0.0f

                val tableBuilder = StringBuilder()
                tableBuilder.append("\n=== PARITY TABLE: $clip (frames=$frameCount) ===\n")
                tableBuilder.append("frame | time_ms | python_score | android_score | abs_diff\n")

                for (f in 0 until frameCount) {
                    val base = f * 1280
                    for (i in 0 until 1280) {
                        frameBuf[i] = pcmSamples[base + i].toFloat()
                    }
                    val rawAndroid = engine.runInferenceOnFrame(frameBuf) ?: 0f
                    // Match openWakeWord model.py line 330: zero first 5 frames
                    val androidScore = if (f < 5) 0f else rawAndroid
                    val pythonScore = pyArr.getDouble(f).toFloat()
                    val diff = abs(pythonScore - androidScore)

                    if (androidScore > clipPeakAndroid) clipPeakAndroid = androidScore
                    if (pythonScore > clipPeakPython) clipPeakPython = pythonScore

                    // After 20 frames (1.6s), initial random/zero feature_buffer is 100% replaced by WAV audio
                    if (f >= 20 && diff > clipMaxDiffAfterWarmup) {
                        clipMaxDiffAfterWarmup = diff
                    }
                    if (f >= 20 && diff > globalMaxDiffAfterWarmup) {
                        globalMaxDiffAfterWarmup = diff
                        globalMaxDiffClip = clip
                        globalMaxDiffFrame = f
                    }

                    if (f % 3 == 0 || diff > 0.005f || pythonScore > 0.05f || androidScore > 0.05f) {
                        tableBuilder.append(
                            String.format(
                                "%5d | %7d | %12.6f | %13.6f | %8.6f\n",
                                f, f * 80, pythonScore, androidScore, diff
                            )
                        )
                    }
                }
                tableBuilder.append(
                    String.format(
                        "SUMMARY %s: pyPeak=%.6f, androidPeak=%.6f, maxDiff(f>=20)=%.6f\n",
                        clip, clipPeakPython, clipPeakAndroid, clipMaxDiffAfterWarmup
                    )
                )
                Log.i("OwwParity", tableBuilder.toString())
                println(tableBuilder.toString())

                // Strict parity assertion (no inflating tolerance)
                assertTrue(
                    "$clip max score diff after warmup ($clipMaxDiffAfterWarmup) exceeded 0.01",
                    clipMaxDiffAfterWarmup < 0.01f
                )
                if (clip == "silence") {
                    assertTrue("Silence peak should be < 0.05, got $clipPeakAndroid", clipPeakAndroid < 0.05f)
                }
            }

            Log.i(
                "OwwParity",
                "GLOBAL_MAX_DIFF(f>=20)=$globalMaxDiffAfterWarmup at $globalMaxDiffClip frame $globalMaxDiffFrame"
            )
            println("GLOBAL_MAX_DIFF(f>=20)=$globalMaxDiffAfterWarmup at $globalMaxDiffClip frame $globalMaxDiffFrame")
        } finally {
            engine.close()
        }
    }

    private fun parseWavPcm16(wavBytes: ByteArray): ShortArray {
        var offset = 12
        while (offset + 8 <= wavBytes.size) {
            val chunkId = String(wavBytes, offset, 4, Charsets.US_ASCII)
            val chunkSize = ByteBuffer.wrap(wavBytes, offset + 4, 4)
                .order(ByteOrder.LITTLE_ENDIAN).int
            if (chunkId == "data") {
                val dataStart = offset + 8
                val dataLen = minOf(chunkSize, wavBytes.size - dataStart)
                val samples = ShortArray(dataLen / 2)
                ByteBuffer.wrap(wavBytes, dataStart, dataLen)
                    .order(ByteOrder.LITTLE_ENDIAN)
                    .asShortBuffer()
                    .get(samples)
                return samples
            }
            offset += 8 + chunkSize + (chunkSize and 1)
        }
        error("No data chunk found in WAV")
    }
}

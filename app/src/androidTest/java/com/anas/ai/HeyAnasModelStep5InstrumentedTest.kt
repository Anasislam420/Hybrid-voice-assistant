package com.anas.ai

import android.content.Context
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.anas.ai.wakeword.WakeWordConfig
import com.anas.ai.wakeword.WakeWordModelResolver
import org.json.JSONObject
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class HeyAnasModelStep5InstrumentedTest {

    @Test
    fun verifyBundledHeyAnasModelLoadsAndMatchesPythonScores() {
        val appCtx: Context = InstrumentationRegistry.getInstrumentation().targetContext
        val testCtx: Context = InstrumentationRegistry.getInstrumentation().context

        val engine = WakeWordModelResolver.createEngineIfAvailable(
            appCtx,
            WakeWordConfig(modelName = "hey_anas", threshold = 0.25f, consecutiveFrames = 1)
        )
        assertNotNull("Bundled hey_anas.tflite must resolve and initialize", engine)
        engine!!
        assertTrue(engine.isReady)

        val refJsonStr = testCtx.assets.open("wakeword_test/python_reference.json")
            .bufferedReader().use { it.readText() }
        val clipsObj = JSONObject(refJsonStr).getJSONObject("hey_anas_clips")

        try {
            for (clip in listOf("silence", "normal_speech", "hey_anas")) {
                engine.reset()
                val wavBytes = testCtx.assets.open("wakeword_test/$clip.wav").use { it.readBytes() }
                val pcmSamples = parseWavPcm16(wavBytes)
                val pyArr = clipsObj.getJSONArray(clip)

                val frameCount = minOf(pcmSamples.size / 1280, pyArr.length())
                val frameBuf = FloatArray(1280)
                var maxDiffAfterWarmup = 0f
                var pyPeak = 0f
                var androidPeak = 0f

                for (f in 0 until frameCount) {
                    val base = f * 1280
                    for (i in 0 until 1280) frameBuf[i] = pcmSamples[base + i].toFloat()
                    val raw = engine.runInferenceOnFrame(frameBuf) ?: 0f
                    val androidScore = if (f < 5) 0f else raw
                    val pyScore = pyArr.getDouble(f).toFloat()
                    val diff = abs(pyScore - androidScore)
                    if (pyScore > pyPeak) pyPeak = pyScore
                    if (androidScore > androidPeak) androidPeak = androidScore
                    if (f >= 20 && diff > maxDiffAfterWarmup) maxDiffAfterWarmup = diff
                }

                Log.i(
                    "HeyAnasParity",
                    String.format(
                        "SUMMARY hey_anas/%s: pyPeak=%.6f, androidPeak=%.6f, maxDiff(f>=20)=%.6f",
                        clip, pyPeak, androidPeak, maxDiffAfterWarmup
                    )
                )
                assertTrue(
                    "hey_anas $clip max diff ($maxDiffAfterWarmup) >= 0.01",
                    maxDiffAfterWarmup < 0.01f
                )
                if (clip == "silence") {
                    assertTrue("hey_anas silence peak too high: $androidPeak", androidPeak < 0.1f)
                }
            }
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

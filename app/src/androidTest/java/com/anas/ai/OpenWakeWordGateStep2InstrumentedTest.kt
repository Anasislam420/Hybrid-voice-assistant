package com.anas.ai

import android.content.Context
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.anas.ai.voice.audio.AudioFrame
import com.anas.ai.voice.audio.AudioRecorder
import com.anas.ai.voice.audio.AudioUtils
import com.anas.ai.wakeword.AdaptiveEnergyGate
import com.anas.ai.wakeword.OpenWakeWordEngine
import com.anas.ai.wakeword.WakeWordConfig
import com.anas.ai.wakeword.WakeWordDetection
import com.anas.ai.wakeword.WakeWordHubController
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class OpenWakeWordGateStep2InstrumentedTest {

    @Test
    fun lowVolumeHeyJarvisAfterSilenceDetectsThroughAdaptiveGate() {
        val appCtx: Context = InstrumentationRegistry.getInstrumentation().targetContext
        val testCtx: Context = InstrumentationRegistry.getInstrumentation().context

        val melBytes = appCtx.assets.open("wakeword/melspectrogram.tflite").use { it.readBytes() }
        val embBytes = appCtx.assets.open("wakeword/embedding_model.tflite").use { it.readBytes() }
        val clsBytes = testCtx.assets.open("wakeword/hey_jarvis_v0.1.tflite").use { it.readBytes() }

        val wavBytes = testCtx.assets.open("wakeword_test/hey_jarvis.wav").use { it.readBytes() }
        val rawSamples = parseWavPcm16(wavBytes)

        // Attenuate to 20% volume (low-volume test) after 2s leading silence
        val lowVolBytes = ByteArray(rawSamples.size * 2)
        for (i in rawSamples.indices) {
            val scaled = (rawSamples[i] * 0.20f).toInt().coerceIn(-32768, 32767).toShort()
            lowVolBytes[2 * i] = (scaled.toInt() and 0xFF).toByte()
            lowVolBytes[2 * i + 1] = ((scaled.toInt() shr 8) and 0xFF).toByte()
        }

        val engine = OpenWakeWordEngine(
            melModelBuffer = OpenWakeWordEngine.fromBytes(melBytes),
            embeddingModelBuffer = OpenWakeWordEngine.fromBytes(embBytes),
            classifierModelBuffer = OpenWakeWordEngine.fromBytes(clsBytes),
            config = WakeWordConfig(modelName = "hey_jarvis", threshold = 0.4f, consecutiveFrames = 2)
        )
        assertTrue(engine.isReady)

        val recorder = AudioRecorder()
        val gate = AdaptiveEnergyGate(
            baseThresholdRms = 0.004f,
            adaptiveEnabled = true,
            hangoverMs = 1_200L,
            preRollBytes = 64_000
        )
        val hub = WakeWordHubController(recorder, engine, gate, enableBeepOnDetect = false)

        val latch = CountDownLatch(1)
        var peakScore = 0f
        var detected: WakeWordDetection? = null

        engine.start(
            onDetected = { det ->
                detected = det
                latch.countDown()
            },
            onScore = { s ->
                if (s > peakScore) peakScore = s
            }
        )

        try {
            // Feed in exact 40ms (1280 byte) chunks just like AudioRecorder.startHub
            val chunkBytes = 1280
            var offset = 0
            var simTimeMs = 0L
            while (offset + chunkBytes <= lowVolBytes.size) {
                val chunk = lowVolBytes.copyOfRange(offset, offset + chunkBytes)
                recorder.ringBuffer.write(chunk)
                val rms = AudioRecorder.rawRms(chunk)
                val frame = AudioFrame(
                    data = chunk,
                    visualLevel = AudioUtils.calculateRmsNormalized(chunk, chunk.size),
                    rawRms = rms,
                    isAboveEnergyGate = rms >= gate.currentThreshold()
                )
                hub.handleAudioFrame(frame, simTimeMs)
                offset += chunkBytes
                simTimeMs += 40L
                Thread.sleep(5) // allow inference thread to keep up without dropping
            }

            latch.await(3, TimeUnit.SECONDS)
            Log.i("OwwStep2Gate", "Low-volume (0.20x) hey_jarvis peakScore=$peakScore detected=$detected")
            assertTrue("Expected peakScore > 0.4f on low-volume hey_jarvis through gate, got $peakScore", peakScore > 0.4f)
            assertTrue("Expected wake-word detection through gate on low-volume audio", detected != null)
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

package com.anas.ai.audio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class DualEchoCancellerUpgradeTest {

    private fun pcm16FromFloats(samples: FloatArray): ByteArray {
        val out = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val s = (samples[i].coerceIn(-1f, 1f) * 32767f).toInt().coerceIn(-32768, 32767)
            out[2 * i] = (s and 0xFF).toByte()
            out[2 * i + 1] = ((s shr 8) and 0xFF).toByte()
        }
        return out
    }

    @Test
    fun pureLoudSpeakerEcho_isSuppressedWithoutFalseBargeIn() {
        val aec = DualEchoCanceller()
        val now = 5_000L
        // 24 kHz 120ms playback tone
        val spk24 = FloatArray(2880) { i -> 0.45f * sin(2.0 * PI * 440.0 * i / 24_000.0).toFloat() }
        aec.onPlaybackChunk24k(pcm16FromFloats(spk24), now)

        // 16 kHz mic captures attenuated + delayed echo (~25% of speaker)
        val mic16 = FloatArray(640) { i -> 0.14f * sin(2.0 * PI * 440.0 * i / 16_000.0).toFloat() }
        val res = aec.processMicFrame(pcm16FromFloats(mic16), now + 20L, isSpeakerOutputActive = true, headsetConnected = false)

        assertTrue("Echo should be suppressed (clean=${res.cleanRms}, raw=${res.rawRms})", res.cleanRms < res.rawRms)
        assertFalse("Pure echo must not trigger false barge-in", res.isNearEndDoubleTalk)
    }

    @Test
    fun nearEndSpeechDuringPlayback_triggersDoubleTalkBargeIn() {
        val aec = DualEchoCanceller()
        val now = 5_000L
        val spk24 = FloatArray(2880) { i -> 0.12f * sin(2.0 * PI * 300.0 * i / 24_000.0).toFloat() }
        aec.onPlaybackChunk24k(pcm16FromFloats(spk24), now)

        // Strong near-end user voice at different frequency (uncorrelated with playback)
        val mic16 = FloatArray(640) { i ->
            0.35f * sin(2.0 * PI * 920.0 * i / 16_000.0).toFloat() +
                0.04f * sin(2.0 * PI * 300.0 * i / 16_000.0).toFloat()
        }
        val res = aec.processMicFrame(pcm16FromFloats(mic16), now + 20L, isSpeakerOutputActive = true, headsetConnected = false)

        assertTrue("Near-end double-talk should trigger barge-in", res.isNearEndDoubleTalk)
    }

    @Test
    fun dtlnAecRunner_withoutAssets_staysSafelyDisabled() {
        val runner = DtlnAecRunner(context = null)
        assertFalse(runner.isAvailable)
    }
}

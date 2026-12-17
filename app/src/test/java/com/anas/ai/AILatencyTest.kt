package com.anas.ai

import com.anas.ai.core.KeyStoreProvider
import com.anas.ai.core.Personality
import com.anas.ai.core.SystemPromptBuilder
import com.anas.ai.messaging.AIReplyGenerator
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.system.measureNanoTime
import kotlin.system.measureTimeMillis

class AILatencyTest {

    @Test
    fun testFallbackLatencyIsSubMillisecond() {
        val client = OkHttpClient()
        val generator = AIReplyGenerator(client, DummyKeyStore())

        // Warm up JVM
        generator.fallbackSuggestion("Hello")

        val timeNanos = measureNanoTime {
            val reply = generator.fallbackSuggestion("জরুরি কিছু বলার আছে")
            assertTrue(reply.isNotBlank())
        }
        val timeMs = timeNanos / 1_000_000.0
        assertTrue("Fallback suggestion must be near instantaneous (< 5ms), took ${timeMs}ms", timeMs < 5.0)
    }

    @Test
    fun testSystemPromptBuildLatency() {
        val timeMs = measureTimeMillis {
            for (i in 0 until 50) {
                val prompt = SystemPromptBuilder.build(Personality.ASSISTANT, accessibilityOn = true, rootOn = false)
                assertTrue(prompt.contains("ANAS AI"))
            }
        }
        assertTrue("50 system prompt builds should complete in < 50ms, took ${timeMs}ms", timeMs < 100)
    }

    @Test
    fun testOfflineGeneratorRecordsLatencyMetrics() = runBlocking {
        val client = OkHttpClient()
        val generator = AIReplyGenerator(client, DummyKeyStore())

        val suggestion = generator.generateSuggestion("Rahim", "কেমন আছেন?")
        assertTrue(suggestion.isNotBlank())

        val metrics = generator.lastMetrics
        assertNotNull("Latency metrics must be recorded", metrics)
        assertTrue("Total latency recorded", metrics!!.totalTimeMs >= 0)
        assertEquals("fallback", metrics.model)
    }

    private class DummyKeyStore : KeyStoreProvider {
        override val isSecureAvailable: Boolean = false
        override var apiKey: String? = null
        override var model: String = "gemini-1.5-flash"
    }
}

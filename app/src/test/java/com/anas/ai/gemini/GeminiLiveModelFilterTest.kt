package com.anas.ai.gemini

import com.anas.ai.voice.network.GeminiLiveWebSocket
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiLiveModelFilterTest {

    @Test
    fun parseLiveModelsFromResponse_returnsOnlyBidiGenerateContentSortedNewestFirst() {
        val sampleResponse = """
            {
              "models": [
                {
                  "name": "models/gemini-2.5-flash",
                  "displayName": "Gemini 2.5 Flash",
                  "supportedGenerationMethods": ["generateContent", "countTokens"]
                },
                {
                  "name": "models/text-embedding-004",
                  "displayName": "Text Embedding",
                  "supportedGenerationMethods": ["embedContent"]
                },
                {
                  "name": "models/gemini-2.5-flash-native-audio-preview-12-2025",
                  "displayName": "Gemini 2.5 Flash Native Audio",
                  "supportedGenerationMethods": ["bidiGenerateContent"]
                },
                {
                  "name": "models/gemini-3.1-flash-live-preview",
                  "displayName": "Gemini 3.1 Flash Live Preview",
                  "supportedGenerationMethods": ["bidiGenerateContent"]
                },
                {
                  "name": "models/gemini-3.8-live",
                  "displayName": "Gemini 3.8 Live",
                  "supportedGenerationMethods": ["bidiGenerateContent"]
                }
              ]
            }
        """.trimIndent()

        val live = GeminiKeyValidator.parseLiveModelsFromResponse(sampleResponse)
        assertEquals(3, live.size)
        assertEquals("gemini-3.8-live", live[0].id)
        assertEquals("gemini-3.1-flash-live-preview", live[1].id)
        assertEquals("gemini-2.5-flash-native-audio-preview-12-2025", live[2].id)
        assertTrue(live.all { it.isFromServer })
    }

    @Test
    fun buildSetupPayload_minimalCompatOmitsOptionalFieldsThatCanTrigger1007() {
        val listener = object : GeminiLiveWebSocket.Listener {
            override fun onConnectionStateChanged(status: String) {}
            override fun onAudioDataReceived(pcmData: ByteArray) {}
            override fun onAssistantTextReceived(textChunk: String) {}
            override fun onUserTextReceived(textChunk: String) {}
            override fun onInterrupted() {}
            override fun onTurnCompleted() {}
            override fun onError(message: String, isFatal: Boolean, errorCode: String?) {}
            override fun onToolCall(callId: String, name: String, args: JSONObject) {}
        }
        val ws = GeminiLiveWebSocket(
            apiKey = "test-key",
            model = "gemini-3.8-live",
            voiceName = "Aoede",
            systemPrompt = "Hello",
            listener = listener,
            tools = JSONArray(),
            enableGoogleSearch = true,
            temperature = 0.95
        )
        val setup = ws.buildSetupPayload(minimalCompat = true).getJSONObject("setup")

        assertEquals("models/gemini-3.8-live", setup.getString("model"))
        val genCfg = setup.getJSONObject("generation_config")
        assertFalse(genCfg.has("temperature"))
        assertFalse(genCfg.has("thinking_config"))
        assertFalse(setup.has("tools"))
        assertEquals(
            "Aoede",
            genCfg.getJSONObject("speech_config")
                .getJSONObject("voice_config")
                .getJSONObject("prebuilt_voice_config")
                .getString("voice_name")
        )
    }
}

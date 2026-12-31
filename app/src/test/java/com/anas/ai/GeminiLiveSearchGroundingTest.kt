package com.anas.ai.gemini

import com.anas.ai.automation.ToolDispatcher
import com.anas.ai.voice.network.GeminiLiveWebSocket
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiLiveSearchGroundingTest {

    private val noopListener = object : GeminiLiveWebSocket.Listener {
        override fun onConnectionStateChanged(status: String) {}
        override fun onAudioDataReceived(pcmData: ByteArray) {}
        override fun onAssistantTextReceived(textChunk: String) {}
        override fun onUserTextReceived(textChunk: String) {}
        override fun onInterrupted() {}
        override fun onTurnCompleted() {}
        override fun onError(message: String, isFatal: Boolean, errorCode: String?) {}
        override fun onToolCall(callId: String, name: String, args: JSONObject) {}
    }

    @Test
    fun buildToolsArray_includesGoogleSearchAndFunctionDeclarationsWithoutConflict() {
        val decls = ToolDispatcher.declarations(rootAvailable = false)
        val arr = GeminiLiveWebSocket.buildToolsArray(decls, enableGoogleSearch = true)

        assertEquals(2, arr.length())
        assertTrue(arr.getJSONObject(0).has("googleSearch"))
        assertEquals(0, arr.getJSONObject(0).getJSONObject("googleSearch").length())
        assertTrue(arr.getJSONObject(1).has("functionDeclarations"))
        assertEquals(decls.length(), arr.getJSONObject(1).getJSONArray("functionDeclarations").length())
    }

    @Test
    fun buildToolsArray_omitsGoogleSearchWhenDisabled() {
        val decls = ToolDispatcher.declarations(rootAvailable = false)
        val arr = GeminiLiveWebSocket.buildToolsArray(decls, enableGoogleSearch = false)

        assertEquals(1, arr.length())
        assertFalse(arr.getJSONObject(0).has("googleSearch"))
        assertTrue(arr.getJSONObject(0).has("functionDeclarations"))
    }

    @Test
    fun buildToolsArray_includesGoogleSearchEvenWhenCustomToolsEmpty() {
        val arr = GeminiLiveWebSocket.buildToolsArray(JSONArray(), enableGoogleSearch = true)

        assertEquals(1, arr.length())
        assertTrue(arr.getJSONObject(0).has("googleSearch"))
    }

    @Test
    fun buildSetupPayload_placesToolsAndConfigInsideSetup() {
        val decls = JSONArray().put(JSONObject().put("name", "open_app"))
        val ws = GeminiLiveWebSocket(
            apiKey = "test-key",
            model = "gemini-3.1-flash-live-preview",
            voiceName = "Kore",
            systemPrompt = "test prompt",
            listener = noopListener,
            tools = decls,
            enableGoogleSearch = true,
            temperature = 0.95
        )
        val setup = ws.buildSetupPayload(minimalCompat = false).getJSONObject("setup")
        val genCfg = setup.getJSONObject("generation_config")
        assertEquals(0.95, genCfg.getDouble("temperature"), 0.001)
        assertEquals(0.95, genCfg.getDouble("top_p"), 0.001)
        assertEquals("minimal", genCfg.getJSONObject("thinking_config").getString("thinking_level"))
        assertTrue(setup.has("input_audio_transcription"))
        assertTrue(setup.has("output_audio_transcription"))
        val tools = setup.getJSONArray("tools")
        assertEquals(2, tools.length())
        assertTrue(tools.getJSONObject(0).has("googleSearch"))
        assertTrue(tools.getJSONObject(1).has("functionDeclarations"))
    }
}

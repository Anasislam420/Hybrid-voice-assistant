package com.anas.ai.gemini

import com.anas.ai.automation.ToolDispatcher
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiLiveSearchGroundingTest {

    @Test
    fun buildToolsArray_includesGoogleSearchAndFunctionDeclarationsWithoutConflict() {
        val decls = ToolDispatcher.declarations(rootAvailable = false)
        val arr = GeminiLiveClient.buildToolsArray(decls, enableGoogleSearch = true)

        assertEquals(2, arr.length())
        assertTrue(arr.getJSONObject(0).has("googleSearch"))
        assertEquals(0, arr.getJSONObject(0).getJSONObject("googleSearch").length())
        assertTrue(arr.getJSONObject(1).has("functionDeclarations"))
        assertEquals(decls.length(), arr.getJSONObject(1).getJSONArray("functionDeclarations").length())
    }

    @Test
    fun buildToolsArray_omitsGoogleSearchWhenDisabled() {
        val decls = ToolDispatcher.declarations(rootAvailable = false)
        val arr = GeminiLiveClient.buildToolsArray(decls, enableGoogleSearch = false)

        assertEquals(1, arr.length())
        assertFalse(arr.getJSONObject(0).has("googleSearch"))
        assertTrue(arr.getJSONObject(0).has("functionDeclarations"))
    }

    @Test
    fun buildToolsArray_includesGoogleSearchEvenWhenCustomToolsEmpty() {
        val arr = GeminiLiveClient.buildToolsArray(JSONArray(), enableGoogleSearch = true)

        assertEquals(1, arr.length())
        assertTrue(arr.getJSONObject(0).has("googleSearch"))
    }

    @Test
    fun buildSetup_placesToolsArrayInsideSetupPayload() {
        val client = GeminiLiveClient(OkHttpClient())
        val decls = JSONArray().put(JSONObject().put("name", "open_app"))
        val payload = client.buildSetup(
            model = "gemini-3.1-flash-live-preview",
            systemPrompt = "test prompt",
            tools = decls,
            voiceName = "Kore",
            enableGoogleSearch = true,
            temperature = 0.95
        )

        val setup = payload.getJSONObject("setup")
        val genCfg = setup.getJSONObject("generationConfig")
        assertEquals(0.95, genCfg.getDouble("temperature"), 0.001)
        val tools = setup.getJSONArray("tools")
        assertEquals(2, tools.length())
        assertTrue(tools.getJSONObject(0).has("googleSearch"))
        assertTrue(tools.getJSONObject(1).has("functionDeclarations"))

        val vad = setup.getJSONObject("realtimeInputConfig").getJSONObject("automaticActivityDetection")
        assertFalse(vad.getBoolean("disabled"))
        assertEquals("START_SENSITIVITY_HIGH", vad.getString("startOfSpeechSensitivity"))
        assertEquals("END_SENSITIVITY_HIGH", vad.getString("endOfSpeechSensitivity"))
        assertEquals(GeminiLiveClient.VAD_PREFIX_PADDING_MS, vad.getInt("prefixPaddingMs"))
        assertEquals(GeminiLiveClient.NATURAL_VAD_SILENCE_MS, vad.getInt("silenceDurationMs"))
        assertEquals(
            "minimal",
            setup.getJSONObject("generationConfig")
                .getJSONObject("thinkingConfig")
                .getString("thinkingLevel")
        )
        assertEquals(0.95, setup.getJSONObject("generationConfig").getDouble("topP"), 0.001)
    }
}

package com.anas.ai.vision

import com.anas.ai.voice.network.GeminiLiveWebSocket
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class VisionSystemTest {

    @Test
    fun computeResizeDimensions_keepsSmallerImagesUnchanged() {
        assertEquals(640 to 480, VisionFrameEncoder.computeResizeDimensions(640, 480, 768))
    }

    @Test
    fun computeResizeDimensions_scalesDownLandscapePreservingAspect() {
        val (w, h) = VisionFrameEncoder.computeResizeDimensions(1536, 768, 768)
        assertEquals(768, w)
        assertEquals(384, h)
    }

    @Test
    fun computeResizeDimensions_scalesDownPortraitPreservingAspect() {
        val (w, h) = VisionFrameEncoder.computeResizeDimensions(1080, 1920, 960)
        assertEquals(540, w)
        assertEquals(960, h)
    }

    @Test
    fun buildImageFrameJson_containsRealtimeInputVideoJpeg() {
        val sampleBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
        val b64 = Base64.getEncoder().encodeToString(sampleBytes)
        val obj = JSONObject(GeminiLiveWebSocket.buildImageFrameJson(b64))

        val video = obj.getJSONObject("realtimeInput").getJSONObject("video")
        assertEquals("image/jpeg", video.getString("mimeType"))
        assertEquals(b64, video.getString("data"))
    }

    @Test
    fun buildImageTurnJson_bundlesInlineJpegAndPromptText() {
        val sampleBytes = byteArrayOf(1, 2, 3, 4)
        val b64 = Base64.getEncoder().encodeToString(sampleBytes)
        val obj = JSONObject(GeminiLiveWebSocket.buildImageTurnJson(b64, "এটি কী?"))

        val clientContent = obj.getJSONObject("clientContent")
        assertTrue(clientContent.getBoolean("turnComplete"))
        val parts = clientContent.getJSONArray("turns").getJSONObject(0).getJSONArray("parts")
        assertEquals(2, parts.length())
        assertEquals("image/jpeg", parts.getJSONObject(0).getJSONObject("inlineData").getString("mimeType"))
        assertEquals("এটি কী?", parts.getJSONObject(1).getString("text"))
    }
}

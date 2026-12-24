package com.anas.ai.core

import com.anas.ai.automation.ToolDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SemanticMemoryAndUiAutomationTest {

    @Test
    fun localTextEmbedder_matchesBengaliInflectionsAboveUnrelatedText() {
        val q = LocalTextEmbedder.embed("ঢাকা শহরের প্রিয় খাবার বিরিয়ানি")
        val related = LocalTextEmbedder.embed("ঢাকায় আমি বিরিয়ানি খেতে ভালোবাসি")
        val unrelated = LocalTextEmbedder.embed("আজ সকালে ব্যাটারি চার্জ ৫০ শতাংশ")

        val simRelated = LocalTextEmbedder.cosineSimilarity(q, related)
        val simUnrelated = LocalTextEmbedder.cosineSimilarity(q, unrelated)
        assertTrue("Expected related=$simRelated > unrelated=$simUnrelated", simRelated > simUnrelated)
        assertTrue(simRelated > 0.25f)
    }

    @Test
    fun localTextEmbedder_roundTripsByteArrayExactly() {
        val vec = LocalTextEmbedder.embed("ANAS AI project semantic vector test")
        val restored = LocalTextEmbedder.fromBytes(LocalTextEmbedder.toBytes(vec))
        assertEquals(LocalTextEmbedder.DIM, restored.size)
        val selfSim = LocalTextEmbedder.cosineSimilarity(vec, restored)
        assertTrue(selfSim > 0.999f)
    }

    @Test
    fun toolDispatcher_declaresIndexedTapWaitAndRecallTools() {
        val arr = ToolDispatcher.declarations(rootAvailable = false)
        val names = (0 until arr.length()).map { arr.getJSONObject(it).getString("name") }.toSet()
        assertTrue(names.contains("tap_index"))
        assertTrue(names.contains("wait_for_screen_text"))
        assertTrue(names.contains("recall_memory"))
    }
}

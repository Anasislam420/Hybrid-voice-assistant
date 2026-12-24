package com.anas.ai.automation

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MissionExecutorTest {

    @Test
    fun toolDeclarations_includeRunPhoneMissionAndLookAtScreen() {
        val decls = ToolDispatcher.declarations(rootAvailable = false)
        val names = (0 until decls.length()).map { decls.getJSONObject(it).getString("name") }.toSet()
        assertTrue(names.contains("run_phone_mission"))
        assertTrue(names.contains("look_at_screen"))

        val missionDecls = MissionExecutor.missionToolDeclarations()
        val missionNames = (0 until missionDecls.length()).map { missionDecls.getJSONObject(it).getString("name") }.toSet()
        assertTrue(missionNames.containsAll(listOf("get_screen", "look_at_screen", "tap_index", "wait_for_screen_text", "done")))
    }

    @Test
    fun runMission_rejectsBlankGoalOrMissingApiKeyHonestly() = runBlocking {
        val exec = MissionExecutor(
            http = OkHttpClient(),
            apiKeyProvider = { null },
            executePrimitive = { _, _ -> JSONObject().put("ok", true) }
        )
        val emptyGoal = exec.runMission("")
        assertFalse(emptyGoal.success)
        assertEquals(0, emptyGoal.stepsTaken)

        val missingKey = exec.runMission("WhatsApp-এ মেসেজ পাঠাও", "WhatsApp")
        assertFalse(missingKey.success)
        assertFalse(missingKey.toToolJson().getBoolean("ok"))
    }
}

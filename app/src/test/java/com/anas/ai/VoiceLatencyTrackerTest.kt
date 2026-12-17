package com.anas.ai

import com.anas.ai.core.VoiceLatencyTracker
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class VoiceLatencyTrackerTest {

    private var virtualTimeMs = 1000L

    @Before
    fun setUp() {
        virtualTimeMs = 1000L
        VoiceLatencyTracker.clock = { virtualTimeMs }
        VoiceLatencyTracker.resetForTest()
    }

    @After
    fun tearDown() {
        VoiceLatencyTracker.resetForTest()
    }

    @Test
    fun testVoiceTurnLifecycleAndTimingMath() {
        // Step 1: User speaks at t = 1000ms
        VoiceLatencyTracker.onUserSpeechStart()
        assertEquals(1L, VoiceLatencyTracker.currentTurnId)
        assertTrue(VoiceLatencyTracker.isTurnInProgress)
        assertEquals(1000L, VoiceLatencyTracker.getUserLastVoice())

        // User speaks for 500ms -> t = 1500ms
        virtualTimeMs = 1500L
        VoiceLatencyTracker.onUserVoiceFrame()
        assertEquals(1500L, VoiceLatencyTracker.getUserLastVoice())

        // Step 2: 800ms silence detected at t = 2300ms
        virtualTimeMs = 2300L
        VoiceLatencyTracker.onClientSilenceDetected(800L)

        // Step 3: Server first audio chunk arrives at t = 2700ms (1200ms after last voice)
        virtualTimeMs = 2700L
        VoiceLatencyTracker.onServerFirstAudioReceivedWs(1920)
        assertEquals(2700L, VoiceLatencyTracker.getServerFirstAudioWs())

        // Step 4: AudioTrack write starts at t = 2705ms and finishes at t = 2715ms
        virtualTimeMs = 2705L
        VoiceLatencyTracker.onAudioTrackFirstWriteStart()
        virtualTimeMs = 2715L
        VoiceLatencyTracker.onAudioTrackFirstWriteDone(1920, 0)
        assertEquals(2715L, VoiceLatencyTracker.getAudioTrackWriteDone())

        // Step 5: AudioTrack hardware playback observed at t = 2740ms (headPos = 480)
        virtualTimeMs = 2740L
        VoiceLatencyTracker.onPlaybackObserved(480)
        assertEquals(2740L, VoiceLatencyTracker.getFirstAudioPlaybackObserved())

        // Step 6: Server turn complete at t = 3500ms
        virtualTimeMs = 3500L
        VoiceLatencyTracker.onServerTurnComplete()

        // Step 7: Playback complete at t = 4000ms
        virtualTimeMs = 4000L
        VoiceLatencyTracker.onPlaybackComplete()
        assertFalse("Turn should be marked finished", VoiceLatencyTracker.isTurnInProgress)
    }

    @Test
    fun testTurnIdIncrementsOnMultipleTurns() {
        // Turn 1
        virtualTimeMs = 1000L
        VoiceLatencyTracker.onUserSpeechStart()
        assertEquals(1L, VoiceLatencyTracker.currentTurnId)
        virtualTimeMs = 2000L
        VoiceLatencyTracker.onPlaybackComplete()

        // Turn 2
        virtualTimeMs = 3000L
        VoiceLatencyTracker.onUserSpeechStart()
        assertEquals(2L, VoiceLatencyTracker.currentTurnId)
        virtualTimeMs = 4000L
        VoiceLatencyTracker.onPlaybackComplete()

        // Turn 3
        virtualTimeMs = 5000L
        VoiceLatencyTracker.onUserSpeechStart()
        assertEquals(3L, VoiceLatencyTracker.currentTurnId)
        virtualTimeMs = 5500L
        VoiceLatencyTracker.onTurnInterrupted()
        assertFalse(VoiceLatencyTracker.isTurnInProgress)
    }

    @Test
    fun testInterruptedTurnResetsState() {
        VoiceLatencyTracker.onUserSpeechStart()
        assertTrue(VoiceLatencyTracker.isTurnInProgress)

        VoiceLatencyTracker.onTurnInterrupted()
        assertFalse(VoiceLatencyTracker.isTurnInProgress)

        // Starting another speech starts a new turn cleanly
        VoiceLatencyTracker.onUserSpeechStart()
        assertEquals(2L, VoiceLatencyTracker.currentTurnId)
        assertTrue(VoiceLatencyTracker.isTurnInProgress)
    }
}

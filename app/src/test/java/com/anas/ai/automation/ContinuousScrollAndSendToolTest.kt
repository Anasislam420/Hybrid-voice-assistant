package com.anas.ai.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContinuousScrollAndSendToolTest {

    @Test
    fun parseScrollDirection_handlesBengaliAndEnglish() {
        assertEquals("down", AutomationCoordinator.parseScrollDirection("down"))
        assertEquals("down", AutomationCoordinator.parseScrollDirection("নিচের দিকে"))
        assertEquals("up", AutomationCoordinator.parseScrollDirection("উপরে"))
        assertEquals("left", AutomationCoordinator.parseScrollDirection("বাম দিকে"))
        assertEquals("right", AutomationCoordinator.parseScrollDirection("ডান দিক"))
        assertNull(AutomationCoordinator.parseScrollDirection("diagonal"))
        assertNull(AutomationCoordinator.parseScrollDirection(null))
    }

    @Test
    fun scrollContentToGestureDirection_invertsNaturally() {
        assertEquals("up", AutomationCoordinator.scrollContentToGestureDirection("down"))
        assertEquals("down", AutomationCoordinator.scrollContentToGestureDirection("up"))
        assertEquals("left", AutomationCoordinator.scrollContentToGestureDirection("right"))
        assertEquals("right", AutomationCoordinator.scrollContentToGestureDirection("left"))
    }

    @Test
    fun parseScrollSpeed_andRelativeStepsWork() {
        assertEquals(AutomationCoordinator.ScrollSpeed.SLOW, AutomationCoordinator.parseScrollSpeed("slow"))
        assertEquals(AutomationCoordinator.ScrollSpeed.NORMAL, AutomationCoordinator.parseScrollSpeed("স্বাভাবিক"))
        assertEquals(AutomationCoordinator.ScrollSpeed.FAST, AutomationCoordinator.parseScrollSpeed("দ্রুত"))
        assertEquals(AutomationCoordinator.ScrollSpeed.TURBO, AutomationCoordinator.parseScrollSpeed("turbo"))

        assertEquals(
            AutomationCoordinator.ScrollSpeed.FAST,
            AutomationCoordinator.ScrollSpeed.NORMAL.stepFaster()
        )
        assertEquals(
            AutomationCoordinator.ScrollSpeed.TURBO,
            AutomationCoordinator.ScrollSpeed.TURBO.stepFaster()
        )
        assertEquals(
            AutomationCoordinator.ScrollSpeed.SLOW,
            AutomationCoordinator.ScrollSpeed.NORMAL.stepSlower()
        )
        assertEquals(
            AutomationCoordinator.ScrollSpeed.SLOW,
            AutomationCoordinator.ScrollSpeed.SLOW.stepSlower()
        )
    }

    @Test
    fun isStopScrollCommand_matchesStopWithoutFalsePositives() {
        assertTrue(AutomationCoordinator.isStopScrollCommand("থামো"))
        assertTrue(AutomationCoordinator.isStopScrollCommand("এবার স্ক্রল বন্ধ করো"))
        assertTrue(AutomationCoordinator.isStopScrollCommand("stop scrolling"))
        assertTrue(AutomationCoordinator.isStopScrollCommand("Stop"))
        assertTrue(AutomationCoordinator.isStopScrollCommand("থাম"))

        assertFalse(AutomationCoordinator.isStopScrollCommand("laptop"))
        assertFalse(AutomationCoordinator.isStopScrollCommand("nonstop"))
        assertFalse(AutomationCoordinator.isStopScrollCommand("নিচের দিকে যেতে থাকো"))
    }

    @Test
    fun toolDeclarations_includeContinuousScrollAndTapSendButton() {
        val decls = ToolDispatcher.declarations(rootAvailable = false)
        val names = buildSet {
            for (i in 0 until decls.length()) {
                add(decls.getJSONObject(i).getString("name"))
            }
        }
        assertTrue(names.contains("continuous_scroll"))
        assertTrue(names.contains("tap_send_button"))
    }
}

package com.anas.ai

import com.anas.ai.core.AssistantState
import com.anas.ai.core.SecureKeyStore
import com.anas.ai.ui.design.AnasDimensionTokens
import com.anas.ai.ui.design.AnasTheme
import com.anas.ai.ui.design.AnasThemeMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DesignSystemTest {

    @After
    fun resetThemeMode() {
        AnasTheme.currentMode = AnasThemeMode.LIGHT
    }

    @Test
    fun defaultThemeModeIsLightWithSkyPinkAndDeepNavyTokens() {
        assertEquals(AnasThemeMode.LIGHT, AnasTheme.currentMode)
        val light = AnasTheme.tokens
        assertEquals(0xFFD6ECFD.toInt(), light.bgGradientTop)
        assertEquals(0xFFFBE6F3.toInt(), light.bgGradientBottom)
        assertEquals(0xFF4BA3FF.toInt(), light.accentBlue)
        assertEquals(0xFFF472B6.toInt(), light.accentPink)
        assertEquals(0xFF13233F.toInt(), light.textPrimary)
    }

    @Test
    fun darkThemeTokensAreSeparateFromLightTokens() {
        val light = AnasTheme.LightTokens
        val dark = AnasTheme.DarkTokens
        assertNotEquals(light.bgGradientTop, dark.bgGradientTop)
        assertNotEquals(light.textPrimary, dark.textPrimary)
        assertNotEquals(light.glassSurface, dark.glassSurface)

        AnasTheme.currentMode = AnasThemeMode.DARK
        assertEquals(dark, AnasTheme.tokens)
    }

    @Test
    fun cornerRadiiAndBorderWidthMatchGlassSpec() {
        assertTrue(AnasDimensionTokens.CORNER_CARD_LARGE_DP in 24f..32f)
        assertTrue(AnasDimensionTokens.CORNER_CARD_MEDIUM_DP in 24f..32f)
        assertEquals(1f, AnasDimensionTokens.BORDER_WIDTH_DP, 0.001f)
    }

    @Test
    fun assistantStatesCoverAllReactiveGlobeModes() {
        val states = AssistantState.entries
        assertEquals(5, states.size)
        assertTrue(states.contains(AssistantState.OFFLINE))
        assertTrue(states.contains(AssistantState.LISTENING))
        assertTrue(states.contains(AssistantState.THINKING))
        assertTrue(states.contains(AssistantState.SPEAKING))
    }

    @Test
    fun orbStylesIncludeAllThreeModesWithCleanWaveLottieKey() {
        assertEquals("character", SecureKeyStore.ORB_STYLE_CHARACTER)
        assertEquals("earth", SecureKeyStore.ORB_STYLE_EARTH)
        assertEquals("lottie", SecureKeyStore.ORB_STYLE_LOTTIE)
    }

    @Test
    fun neumorphicElevationAndPhysicsTokensAreConfigured() {
        assertTrue(AnasDimensionTokens.CARD_ELEVATION_DP > AnasDimensionTokens.PRESSED_ELEVATION_DP)
        assertTrue(AnasDimensionTokens.BUTTON_ELEVATION_DP > AnasDimensionTokens.PRESSED_ELEVATION_DP)
        assertTrue(AnasDimensionTokens.MIC_ELEVATION_DP >= AnasDimensionTokens.NAV_ELEVATION_DP)
        assertTrue(AnasDimensionTokens.PRESS_DURATION_MS in 60L..120L)
        assertNotEquals(AnasTheme.LightTokens.neuHighlightTop, AnasTheme.DarkTokens.neuHighlightTop)
        assertNotEquals(AnasTheme.LightTokens.neuShadowBottom, AnasTheme.DarkTokens.neuShadowBottom)
    }
}

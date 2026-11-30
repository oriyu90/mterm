package dev.studiorizi.mterm.full.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM unit tests for phone shutter helper functions.
 * Tests phone form factor classification and drag decision logic.
 */
class PhoneShutterHelperTest {

    @Test
    fun `isPhoneFormFactor phone screens`() {
        // Typical phone smallest widths: 360, 393, 411, 430
        assertTrue(isPhoneFormFactor(360))
        assertTrue(isPhoneFormFactor(393))
        assertTrue(isPhoneFormFactor(411))
        assertTrue(isPhoneFormFactor(430))
        assertTrue(isPhoneFormFactor(599)) // Just under 600
    }

    @Test
    fun `isPhoneFormFactor tablet screens`() {
        // Tablet smallest widths: 600, 720, 800, 840, 900+
        assertFalse(isPhoneFormFactor(600))
        assertFalse(isPhoneFormFactor(720))
        assertFalse(isPhoneFormFactor(800))
        assertFalse(isPhoneFormFactor(840))
        assertFalse(isPhoneFormFactor(1024))
    }

    @Test
    fun `isPhoneFormFactor boundary`() {
        assertTrue(isPhoneFormFactor(599))
        assertFalse(isPhoneFormFactor(600))
    }

    @Test
    fun `shouldToggleShutterFromDrag closed drag down opens`() {
        // Closed shutter: drag down (positive) > threshold should open
        assertTrue(shouldToggleShutterFromDrag(20f, false, 16f))
        assertTrue(shouldToggleShutterFromDrag(100f, false, 16f))
    }

    @Test
    fun `shouldToggleShutterFromDrag closed drag down below threshold stays closed`() {
        assertFalse(shouldToggleShutterFromDrag(10f, false, 16f))
        assertFalse(shouldToggleShutterFromDrag(0f, false, 16f))
        assertFalse(shouldToggleShutterFromDrag(-5f, false, 16f)) // Drag up when closed
    }

    @Test
    fun `shouldToggleShutterFromDrag open drag up closes`() {
        // Open shutter: drag up (negative) < -threshold should close
        assertTrue(shouldToggleShutterFromDrag(-20f, true, 16f))
        assertTrue(shouldToggleShutterFromDrag(-100f, true, 16f))
    }

    @Test
    fun `shouldToggleShutterFromDrag open drag up below threshold stays open`() {
        assertFalse(shouldToggleShutterFromDrag(-10f, true, 16f))
        assertFalse(shouldToggleShutterFromDrag(0f, true, 16f))
        assertFalse(shouldToggleShutterFromDrag(5f, true, 16f)) // Drag down when open
    }

    @Test
    fun `shouldToggleShutterFromDrag threshold boundary`() {
        assertFalse(shouldToggleShutterFromDrag(16f, false, 16f)) // Exactly at threshold = not exceeded
        assertTrue(shouldToggleShutterFromDrag(16.1f, false, 16f))
        assertFalse(shouldToggleShutterFromDrag(-16f, true, 16f))
        assertTrue(shouldToggleShutterFromDrag(-16.1f, true, 16f))
    }

    @Test
    fun `shouldToggleShutterFromDrag zero threshold`() {
        // With zero threshold, any non-zero drag toggles
        assertTrue(shouldToggleShutterFromDrag(1f, false, 0f))
        assertTrue(shouldToggleShutterFromDrag(-1f, true, 0f))
        assertFalse(shouldToggleShutterFromDrag(0f, false, 0f))
        assertFalse(shouldToggleShutterFromDrag(0f, true, 0f))
    }
}
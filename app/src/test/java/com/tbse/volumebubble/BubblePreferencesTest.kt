package com.tbse.volumebubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BubblePreferencesTest {
    @Test
    fun restoreRequiresBothExplicitOptInAndPermission() {
        assertTrue(BubblePreferences.shouldRestore(enabled = true, canDraw = true))
        assertFalse(BubblePreferences.shouldRestore(enabled = false, canDraw = true))
        assertFalse(BubblePreferences.shouldRestore(enabled = true, canDraw = false))
        assertFalse(BubblePreferences.shouldRestore(enabled = false, canDraw = false))
    }

    @Test
    fun opacityStaysBetweenTwentyAndOneHundredPercent() {
        assertEquals(0.2f, BubblePreferences.alpha(0), 0f)
        assertEquals(0.65f, BubblePreferences.alpha(65), 0f)
        assertEquals(1f, BubblePreferences.alpha(110), 0f)
    }

    @Test
    fun sizeRangeKeepsAUsableTouchTarget() {
        assertEquals(32, BubblePreferences.sizeRange.first)
        assertEquals(128, BubblePreferences.sizeRange.last)
        assertTrue(BubblePreferences.DEFAULT_SIZE in BubblePreferences.sizeRange)
        assertTrue(BubblePreferences.DEFAULT_OPACITY in BubblePreferences.opacityRange)
    }

    @Test
    fun levelTextScalesWithBubbleWithinLegibleBounds() {
        assertEquals(11f, BubblePreferences.levelTextSp(BubblePreferences.DEFAULT_SIZE), 0.001f)
        assertEquals(8f, BubblePreferences.levelTextSp(10), 0f)
        assertEquals(16f, BubblePreferences.levelTextSp(500), 0f)
    }

    @Test
    fun volumePercentHandlesEdgeCases() {
        assertEquals(0, BubblePreferences.volumePercent(0, 15))
        assertEquals(100, BubblePreferences.volumePercent(15, 15))
        assertEquals(53, BubblePreferences.volumePercent(8, 15))
        assertEquals(100, BubblePreferences.volumePercent(20, 15))
        assertEquals(0, BubblePreferences.volumePercent(5, 0))
    }

    @Test
    fun savedPositionScalesToNewScreenBounds() {
        val position = BubblePreferences.fraction(300, 400, 0f)
        assertEquals(75, BubblePreferences.offset(position, 100))
        assertEquals(600, BubblePreferences.offset(position, 800))
    }

    @Test
    fun positionRemainsReachableWhenAvailableSpaceShrinks() {
        assertEquals(0, BubblePreferences.offset(-0.5f, 400))
        assertEquals(400, BubblePreferences.offset(1.5f, 400))
        assertEquals(0, BubblePreferences.offset(0.6f, -1))
        assertEquals(0f, BubblePreferences.fraction(-10, 100, 0.5f), 0f)
        assertEquals(1f, BubblePreferences.fraction(150, 100, 0.5f), 0f)
        assertEquals(0.6f, BubblePreferences.fraction(0, 0, 0.6f), 0f)
    }
}

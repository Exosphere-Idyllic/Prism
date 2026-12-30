package com.example.prism.player.floating

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingOverlayServiceTest {

    @Test
    fun calculateInitialMarginY_addsTwelveDpAboveTopInset() {
        assertEquals(108, FloatingOverlayService.calculateInitialMarginY(topInsetPx = 72, density = 3f))
        assertEquals(24, FloatingOverlayService.calculateInitialMarginY(topInsetPx = 0, density = 2f))
        assertEquals(36, FloatingOverlayService.calculateInitialMarginY(topInsetPx = -10, density = 3f))
    }

    @Test
    fun calculateMinY_addsEightDpAboveTopInset() {
        assertEquals(96, FloatingOverlayService.calculateMinY(topInsetPx = 72, density = 3f))
        assertEquals(16, FloatingOverlayService.calculateMinY(topInsetPx = 0, density = 2f))
        assertEquals(24, FloatingOverlayService.calculateMinY(topInsetPx = -5, density = 3f))
    }

    @Test
    fun clampOverlayPosition_preventsOverlapWithStatusBarAndScreenEdges() {
        val (x, y) = FloatingOverlayService.clampOverlayPosition(
            x = -999,
            y = 10,
            screenW = 1080,
            screenH = 2400,
            viewW = 480,
            viewH = 120,
            topInsetPx = 84,
            density = 3f,
        )
        // maxOffsetX = (1080 - 480) / 2 = 300
        assertEquals(-300, x)
        // minY = 84 + 24 = 108
        assertEquals(108, y)
    }

    @Test
    fun clampOverlayPosition_reclampsExpandedOverlayNearBottomRightEdge() {
        val (x, y) = FloatingOverlayService.clampOverlayPosition(
            x = 400,
            y = 2200,
            screenW = 1080,
            screenH = 2400,
            viewW = 924,
            viewH = 540,
            topInsetPx = 84,
            density = 3f,
        )
        // maxOffsetX = (1080 - 924) / 2 = 78
        assertEquals(78, x)
        // minY = 84 + 24 = 108; maxY = 2400 - 540 - 108 = 1752
        assertEquals(1752, y)
    }

    @Test
    fun clampOverlayPosition_handlesOversizedViewGracefully() {
        val (x, y) = FloatingOverlayService.clampOverlayPosition(
            x = 50,
            y = 2000,
            screenW = 600,
            screenH = 800,
            viewW = 700,
            viewH = 900,
            topInsetPx = 48,
            density = 2f,
        )
        assertEquals(0, x)
        // minY = 48 + 16 = 64; maxY coercedAtLeast minY
        assertEquals(64, y)
    }

    @Test
    fun shouldUpdateOverlayLayout_onlyTriggersOnPositiveChangedDimensions() {
        assertFalse(FloatingOverlayService.shouldUpdateOverlayLayout(0, 100, 0, 0))
        assertFalse(FloatingOverlayService.shouldUpdateOverlayLayout(100, 0, 0, 0))
        assertFalse(FloatingOverlayService.shouldUpdateOverlayLayout(400, 120, 400, 120))
        assertTrue(FloatingOverlayService.shouldUpdateOverlayLayout(924, 120, 400, 120))
        assertTrue(FloatingOverlayService.shouldUpdateOverlayLayout(400, 520, 400, 120))
    }
}

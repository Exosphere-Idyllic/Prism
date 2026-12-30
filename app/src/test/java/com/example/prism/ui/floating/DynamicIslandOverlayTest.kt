package com.example.prism.ui.floating

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicIslandOverlayTest {

    @Test
    fun autoCollapseDelay_isFiveSeconds() {
        assertEquals(5_000L, AUTO_COLLAPSE_DELAY_MS)
    }

    @Test
    fun shouldScheduleAutoCollapse_returnsTrueOnlyWhenExpandedEnabledAndIdle() {
        assertTrue(
            shouldScheduleAutoCollapse(
                expanded = true,
                autoCollapseEnabled = true,
                isInteracting = false,
            )
        )
        assertFalse(
            shouldScheduleAutoCollapse(
                expanded = false,
                autoCollapseEnabled = true,
                isInteracting = false,
            )
        )
        assertFalse(
            shouldScheduleAutoCollapse(
                expanded = true,
                autoCollapseEnabled = false,
                isInteracting = false,
            )
        )
        assertFalse(
            shouldScheduleAutoCollapse(
                expanded = true,
                autoCollapseEnabled = true,
                isInteracting = true,
            )
        )
    }
}

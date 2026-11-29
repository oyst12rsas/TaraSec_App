package org.tarasec.app

import org.junit.Assert.assertEquals
import org.junit.Test

class ManagerAiPanelTest {
    @Test
    fun formatsWholeNumberConfidenceAsPercent() {
        assertEquals("70%", formatConfidence(70.0))
    }

    @Test
    fun formatsFractionalConfidenceAsPercentForBackwardCompatibility() {
        assertEquals("70%", formatConfidence(0.70))
    }

    @Test
    fun handlesMissingAndOutOfRangeConfidence() {
        assertEquals("—", formatConfidence(Double.NaN))
        assertEquals("0%", formatConfidence(-5.0))
        assertEquals("100%", formatConfidence(150.0))
    }
}

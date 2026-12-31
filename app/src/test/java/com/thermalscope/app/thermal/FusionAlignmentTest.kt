package com.thermalscope.app.thermal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FusionAlignmentTest {
    @Test
    fun defaultVisibleBoundsPreserveAspectAndCoverThermalFrame() {
        val wide = FusionAlignment().visibleBounds(2f, 1f)
        assertEquals(FusionBounds(-0.5f, 0f, 1.5f, 1f), wide)
        assertEquals(FusionBounds(0f, 0f, 1f, 1f), wide.overlap())

        val tall = FusionAlignment().visibleBounds(0.5f, 1f)
        assertEquals(FusionBounds(0f, -0.5f, 1f, 1.5f), tall)
    }

    @Test
    fun draggingThermalRightMovesVisibleLeftInThermalCoordinates() {
        val alignment = FusionAlignment().moveThermal(0.5f, 0.5f, 0.25f, 0f, 1f)
        assertEquals(FusionBounds(-0.25f, 0f, 0.75f, 1f), alignment.visibleBounds(1f, 1f))
        assertEquals(FusionBounds(0f, 0f, 0.75f, 1f), alignment.visibleBounds(1f, 1f).overlap())
    }

    @Test
    fun zoomKeepsGestureAnchorFixed() {
        val alignment = FusionAlignment().moveThermal(0.25f, 0.75f, 0f, 0f, 2f)
        assertEquals(FusionBounds(0.125f, 0.375f, 0.625f, 0.875f), alignment.visibleBounds(1f, 1f))
    }

    @Test
    fun calibrationZoomKeepsPreviouslyDraggedThermalCenterAtAnchor() {
        val dragged = FusionAlignment().moveThermal(0.5f, 0.5f, 0.25f, 0f, 1f)
        val zoomed = dragged.moveThermal(0.75f, 0.5f, 0f, 0f, 2f)
        assertEquals(FusionBounds(-0.25f, -0.5f, 1.75f, 1.5f), zoomed.thermalCalibrationBounds())
    }

    @Test
    fun fullyDisplacedVisibleImageDoesNotCoverThermalImage() {
        val bounds = FusionAlignment(offsetY = 1f).visibleBounds(1f, 1f)
        assertNull(bounds.overlap())
    }
}

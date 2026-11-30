package org.zoyigui.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScopeGesturesTest {
    @Test fun requiresClearAxisAndMinimumTravel() {
        assertNull(gestureAxis(5.0, 0.0, 10.0))
        assertNull(gestureAxis(40.0, 35.0, 10.0))
        assertEquals(GestureAxis.HORIZONTAL, gestureAxis(-40.0, 12.0, 10.0))
        assertEquals(GestureAxis.VERTICAL, gestureAxis(12.0, -40.0, 10.0))
    }

    @Test fun spreadAndPinchStepInOppositeDirections() {
        assertEquals(-1, scaleDetents(100.0, 125.0))
        assertEquals(1, scaleDetents(125.0, 100.0))
        assertEquals(0, scaleDetents(100.0, 102.0))
        assertEquals(0, scaleDetents(0.0, 100.0))
        assertEquals(0, scaleDetents(100.0, Double.NaN))
    }

    @Test fun convertsDragToMeterUnits() {
        assertEquals(25.0, dragAdjustment(GestureAxis.HORIZONTAL, 0.25), 0.0)
        assertEquals(2.0, dragAdjustment(GestureAxis.VERTICAL, -0.25), 0.0)
        assertEquals(-8.0, dragAdjustment(GestureAxis.VERTICAL, 2.0), 0.0)
    }
}

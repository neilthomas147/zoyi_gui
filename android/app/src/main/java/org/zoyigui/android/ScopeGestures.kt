package org.zoyigui.android

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

internal enum class GestureAxis { HORIZONTAL, VERTICAL }

internal fun gestureAxis(horizontal: Double, vertical: Double, threshold: Double): GestureAxis? {
    val x = abs(horizontal)
    val y = abs(vertical)
    return when {
        x >= threshold && x >= 1.5 * y -> GestureAxis.HORIZONTAL
        y >= threshold && y >= 1.5 * x -> GestureAxis.VERTICAL
        else -> null
    }
}

// Spreading fingers reduces seconds or volts per division.
internal fun scaleDetents(initialSpan: Double, currentSpan: Double): Int {
    if (!initialSpan.isFinite() || !currentSpan.isFinite() || initialSpan <= 0 || currentSpan <= 0) return 0
    return (-ln((currentSpan / initialSpan).coerceIn(0.1, 10.0)) / ln(1.25)).roundToInt()
}

internal fun dragAdjustment(axis: GestureAxis, fraction: Double): Double =
    when (axis) {
        GestureAxis.HORIZONTAL -> (100 * fraction).coerceIn(-100.0, 100.0)
        GestureAxis.VERTICAL -> (-8 * fraction).coerceIn(-8.0, 8.0)
    }

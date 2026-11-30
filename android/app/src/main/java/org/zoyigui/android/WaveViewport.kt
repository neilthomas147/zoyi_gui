package org.zoyigui.android

/** Horizontal display window as fractions of the incoming capture. */
internal class WaveViewport {
    var start = 0.0
        private set
    var span = 1.0
        private set

    fun scale(factor: Double, previousFocus: Double, focus: Double) {
        if (!factor.isFinite() || factor <= 0) return
        val anchor = start + previousFocus * span
        span = (span / factor).coerceIn(1.0 / 32, 1.0)
        start = (anchor - focus * span).coerceIn(0.0, 1.0 - span)
    }

    fun pan(distance: Double) {
        start = (start + distance * span).coerceIn(0.0, 1.0 - span)
    }

    fun reset() {
        start = 0.0
        span = 1.0
    }
}

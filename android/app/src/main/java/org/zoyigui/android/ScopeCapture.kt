package org.zoyigui.android

import java.io.Writer
import java.util.Locale
import kotlin.math.sqrt

internal data class CaptureMeasurements(
    val frequencyHz: Double?,
    val peakToPeak: Double,
    val rms: Double,
    val amplitude: Double?,
) {
    val periodSeconds get() = frequencyHz?.let { 1 / it }
}

internal fun Trace.measure(): CaptureMeasurements {
    val minimum = low.min().toDouble()
    val maximum = (high ?: low).max().toDouble()
    val peakToPeak = maximum - minimum
    var squareSum = 0.0
    for (index in low.indices) {
        val v = low[index].toDouble()
        val upper = high?.get(index)?.toDouble() ?: v
        squareSum += (v * v + upper * upper) / 2
    }

    val midpoint = (maximum + minimum) / 2
    val hysteresis = peakToPeak * 0.1
    var armed = low.first() < midpoint - hysteresis
    var first = 0.0
    var last = 0.0
    var crossings = 0
    if (high == null && peakToPeak >= voltsPerDivision * 0.12) {
        for (index in 1..low.lastIndex) {
            val before = low[index - 1].toDouble()
            val current = low[index].toDouble()
            if (armed && before < midpoint && current >= midpoint) {
                val crossing = index - 1 + (midpoint - before) / (current - before)
                if (crossings == 0) first = crossing
                last = crossing
                crossings++
                armed = false
            }
            if (current < midpoint - hysteresis) armed = true
        }
    }
    val frequency = if (crossings >= 2 && last > first) (crossings - 1) / ((last - first) * stepSeconds) else null
    // Robust top-to-base estimate from the middle 90% of the received samples.
    val amplitude = if (high == null) {
        val sorted = low.sortedArray()
        val tail = sorted.lastIndex / 20
        (sorted[sorted.lastIndex - tail] - sorted[tail]).toDouble()
    } else null
    return CaptureMeasurements(frequency, peakToPeak, sqrt(squareSum / low.size), amplitude)
}

internal fun CaptureMeasurements.display(channel: Int): String {
    val frequency = frequencyHz?.let { String.format(Locale.ROOT, "%.4g Hz", it) } ?: "—"
    val period = periodSeconds?.let { String.format(Locale.ROOT, "%.4g s", it) } ?: "—"
    val amp = amplitude?.let { String.format(Locale.ROOT, "%.3g V", it) } ?: "—"
    return String.format(Locale.ROOT,
        "CH%d capture estimate · %s · Period %s\nAmp %s · %.3g Vpp · %.3g Vrms",
        channel, frequency, period, amp, peakToPeak, rms)
}

internal fun writeCaptureCsv(writer: Writer, frame: List<Trace>) {
    writer.write("channel,time_s,volts,peak_high_volts\n")
    for (trace in frame) {
        for (index in trace.low.indices) {
            val time = trace.startSeconds + index * trace.stepSeconds
            val peak = trace.high?.get(index)?.toString().orEmpty()
            writer.write("${trace.channel},$time,${trace.low[index]},$peak\n")
        }
    }
}

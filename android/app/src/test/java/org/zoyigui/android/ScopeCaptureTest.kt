package org.zoyigui.android

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ScopeCaptureTest {
    @Test fun measuresPeriodAndAmplitudeFromReceivedSamples() {
        val signal = FloatArray(1000) { (2 * sin(2 * PI * it / 100)).toFloat() }
        val trace = Trace(1, 0.0, 0.0001, signal, null, 1.0, 0.0)
        val result = trace.measure()
        assertEquals(100.0, result.frequencyHz!!, 0.01)
        assertEquals(0.01, result.periodSeconds!!, 0.000001)
        assertEquals(3.95, result.amplitude!!, 0.03)
        assertEquals(4.0, result.peakToPeak, 0.001)
        assertEquals(sqrt(2.0), result.rms, 0.001)
        assertNull(trace.copy(low = floatArrayOf(2f, 2f)).measure().periodSeconds)
    }

    @Test fun roundTripsReferenceWithPeakEnvelopeAndScaling() {
        val trace = Trace(2, -0.003, 0.001, floatArrayOf(-1f, 0f), floatArrayOf(1f, 2f), 0.5, 0.2)
        val bytes = ByteArrayOutputStream().also { writeReference(DataOutputStream(it), listOf(trace)) }.toByteArray()
        val saved = readReference(DataInputStream(ByteArrayInputStream(bytes))).single()
        assertEquals(trace.channel, saved.channel)
        assertEquals(trace.startSeconds, saved.startSeconds, 0.0)
        assertEquals(trace.stepSeconds, saved.stepSeconds, 0.0)
        assertEquals(trace.voltsPerDivision, saved.voltsPerDivision, 0.0)
        assertEquals(trace.offsetVolts, saved.offsetVolts, 0.0)
        assertArrayEquals(trace.low, saved.low, 0f)
        assertArrayEquals(trace.high, saved.high, 0f)
        assertThrows(IOException::class.java) {
            readReference(DataInputStream(ByteArrayInputStream(bytes.copyOf(bytes.size - 1))))
        }
    }
}

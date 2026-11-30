package org.zoyigui.android

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

internal data class Trace(
    val channel: Int,
    val startSeconds: Double,
    val stepSeconds: Double,
    val low: FloatArray,
    val high: FloatArray?,
)

private data class ChannelHeader(
    val channel: Int,
    val peak: Boolean,
    val count: Int,
    val start: Double,
    val step: Double,
    val increment: Double,
    val origin: Double,
    val reference: Double,
)

internal class ScpiReader(private val input: InputStream) {
    private fun next(): Int = input.read().also {
        if (it < 0) throw IOException("Meter disconnected")
    }

    fun line(first: Int = next()): String {
        val bytes = ByteArrayOutputStream()
        var byte = first
        while (byte != 10) {
            if (bytes.size() >= 4096) throw IOException("SCPI text reply is too long")
            bytes.write(byte)
            byte = next()
        }
        return bytes.toString("US-ASCII").trim()
    }

    fun frame(): List<Trace>? {
        val first = next()
        if (first != '#'.code) {
            val reply = line(first)
            if (reply == "NAN") return null
            throw IOException("Expected waveform data, received $reply")
        }
        val digits = next() - '0'.code
        if (digits !in 1..9) throw IOException("Invalid waveform block header")
        val lengthText = buildString { repeat(digits) { append(next().toChar()) } }
        val length = lengthText.toIntOrNull()?.takeIf { it in 1..4_000_000 }
            ?: throw IOException("Invalid waveform block length")
        val data = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val count = input.read(data, offset, length - offset)
            if (count <= 0) throw IOException("Incomplete waveform block")
            offset += count
        }
        val terminator = next().let { if (it == 13) next() else it }
        if (terminator != 10) throw IOException("Invalid waveform block terminator")
        return decodeFrame(data)
    }
}

internal fun decodeFrame(data: ByteArray): List<Trace> {
    var offset = 0
    fun headerLine(): List<String> {
        val start = offset
        while (offset < data.size && data[offset] != 10.toByte()) offset++
        if (offset == data.size) throw IOException("Incomplete waveform header")
        return data.decodeToString(start, offset++).trim().split(',')
    }

    val frame = headerLine()
    val count = frame.getOrNull(1)?.toIntOrNull()
    if (frame.firstOrNull()?.toIntOrNull() == null || count == null || count !in 1..2) {
        throw IOException("Invalid waveform frame header")
    }

    val headers = List(count) {
        val fields = headerLine()
        val channel = when (fields.firstOrNull()) {
            "CHAN1" -> 1
            "CHAN2" -> 2
            else -> throw IOException("Unknown waveform channel")
        }
        fun number(index: Int): Double = fields.getOrNull(index)?.toDoubleOrNull()
            ?.takeIf { it.isFinite() } ?: throw IOException("Invalid waveform scaling")
        val points = fields.getOrNull(3)?.toIntOrNull()?.takeIf { it > 0 }
            ?: throw IOException("Invalid waveform sample count")
        val type = fields.getOrNull(2)?.toIntOrNull()?.takeIf { it in 0..1 }
            ?: throw IOException("Unsupported waveform sample format")
        val step = number(5)
        val increment = number(8)
        if (step <= 0 || increment <= 0) throw IOException("Invalid waveform scaling")
        ChannelHeader(channel, type == 1, points, number(6), step, increment, number(9), number(10))
    }
    if (headers.map { it.channel }.distinct().size != count) {
        throw IOException("Duplicate waveform channel")
    }

    return headers.map { header ->
        val stride = if (header.peak) 2 else 1
        if (header.count > (data.size - offset) / stride) {
            throw IOException("Incomplete waveform samples")
        }
        val low = FloatArray(header.count)
        val high = if (header.peak) FloatArray(header.count) else null
        fun volts(): Float {
            val code = data[offset++].toInt() and 255
            return ((code - header.origin - header.reference) * header.increment).toFloat()
        }
        for (index in low.indices) {
            low[index] = volts()
            if (high != null) high[index] = volts()
        }
        Trace(header.channel, header.start, header.step, low, high)
    }
}

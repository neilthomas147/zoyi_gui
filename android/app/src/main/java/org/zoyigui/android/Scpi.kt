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
    val voltsPerDivision: Double,
    val offsetVolts: Double,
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

internal class ScpiFramingException(message: String) : IOException(message)

internal class ScpiReader(private val input: InputStream) {
    private fun next(): Int = input.read().also {
        if (it < 0) throw IOException("Meter disconnected")
    }

    fun line(first: Int = next()): String {
        val bytes = ByteArrayOutputStream()
        var byte = first
        while (byte != 10) {
            if ((byte !in 32..126 && byte != 13 && byte != 9) || (bytes.size() == 0 && byte == '#'.code)) {
                throw ScpiFramingException("Unexpected binary data in a text reply")
            }
            if (bytes.size() >= 512) throw ScpiFramingException("SCPI text reply is too long")
            bytes.write(byte)
            byte = next()
        }
        return bytes.toString("US-ASCII").trim()
    }

    // The first probe reply can follow an unterminated binary fragment.
    fun awaitIdentity(identity: String, expired: () -> Boolean) {
        val marker = identity.toByteArray(Charsets.US_ASCII)
        val tail = ByteArray(marker.size)
        var buffered = 0
        var cursor = 0
        var hits = 0
        repeat(4_010_000) {
            if (expired()) throw IOException("USB stream recovery timed out. Reconnect the meter.")
            when (val byte = next()) {
                10 -> {
                    val matches = buffered == marker.size &&
                        marker.indices.all { tail[(cursor + it) % tail.size] == marker[it] }
                    hits = if (matches) hits + 1 else 0
                    if (hits == 2) return
                    buffered = 0
                    cursor = 0
                }
                13 -> Unit
                else -> {
                    tail[cursor] = byte.toByte()
                    cursor = (cursor + 1) % tail.size
                    buffered = minOf(buffered + 1, tail.size)
                }
            }
        }
        throw IOException("Could not recover the USB stream. Reconnect the meter.")
    }

    fun frame(): List<Trace>? {
        val first = next()
        if (first != '#'.code) {
            val reply = line(first)
            if (reply == "NAN") return null
            throw ScpiFramingException("Expected a waveform block")
        }
        val digits = next() - '0'.code
        if (digits !in 1..9) throw ScpiFramingException("Invalid waveform block header")
        val lengthText = buildString { repeat(digits) { append(next().toChar()) } }
        val length = lengthText.toIntOrNull()?.takeIf { it in 1..4_000_000 }
            ?: throw ScpiFramingException("Invalid waveform block length")
        val data = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val count = input.read(data, offset, length - offset)
            if (count <= 0) throw ScpiFramingException("Incomplete waveform block")
            offset += count
        }
        val terminator = next().let { if (it == 13) next() else it }
        if (terminator != 10) throw ScpiFramingException("Invalid waveform block terminator")
        return try {
            decodeFrame(data)
        } catch (failure: IOException) {
            throw ScpiFramingException(failure.message ?: "Invalid waveform data")
        }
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
        Trace(
            header.channel, header.start, header.step, low, high,
            header.increment * (80.0 / 3.0), header.origin * header.increment,
        )
    }
}

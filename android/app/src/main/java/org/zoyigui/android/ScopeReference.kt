package org.zoyigui.android

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

private const val ReferenceMagic = 0x5A524631 // ZRF1
private const val MaxReferencePoints = 65_536

internal fun writeReference(output: DataOutputStream, traces: List<Trace>) {
    require(traces.size in 1..2 && traces.map { it.channel }.distinct().size == traces.size)
    for (trace in traces) {
        require(trace.channel in 1..2 && trace.low.size in 1..MaxReferencePoints)
        require(trace.high == null || trace.high.size == trace.low.size)
    }
    output.writeInt(ReferenceMagic)
    output.writeByte(traces.size)
    for (trace in traces) {
        output.writeByte(trace.channel)
        output.writeDouble(trace.startSeconds)
        output.writeDouble(trace.stepSeconds)
        output.writeDouble(trace.voltsPerDivision)
        output.writeDouble(trace.offsetVolts)
        output.writeInt(trace.low.size)
        output.writeBoolean(trace.high != null)
        for (sample in trace.low) output.writeFloat(sample)
        trace.high?.forEach(output::writeFloat)
    }
}

internal fun readReference(input: DataInputStream): List<Trace> {
    if (input.readInt() != ReferenceMagic) throw IOException("Unknown reference format")
    val channels = input.readUnsignedByte()
    if (channels !in 1..2) throw IOException("Invalid reference channel count")
    val traces = List(channels) {
        val channel = input.readUnsignedByte()
        val start = input.readDouble()
        val step = input.readDouble()
        val scale = input.readDouble()
        val offset = input.readDouble()
        val count = input.readInt()
        val peak = input.readBoolean()
        if (channel !in 1..2 || count !in 1..MaxReferencePoints || !start.isFinite() ||
            !step.isFinite() || step <= 0 || !scale.isFinite() || scale <= 0 || !offset.isFinite()) {
            throw IOException("Invalid reference metadata")
        }
        fun samples() = FloatArray(count) {
            input.readFloat().also { if (!it.isFinite()) throw IOException("Invalid reference sample") }
        }
        Trace(channel, start, step, samples(), if (peak) samples() else null, scale, offset)
    }
    if (traces.map { it.channel }.distinct().size != channels || input.read() != -1) {
        throw IOException("Invalid reference contents")
    }
    return traces
}

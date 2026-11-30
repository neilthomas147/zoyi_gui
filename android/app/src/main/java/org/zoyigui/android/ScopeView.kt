package org.zoyigui.android

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import java.util.Locale
import kotlin.math.abs

internal class ScopeView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tracePath = Path()
    private var traces = emptyList<Trace>()

    fun show(frame: List<Trace>) {
        traces = frame
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.rgb(15, 22, 29))
        val density = resources.displayMetrics.density
        val left = 10 * density
        val top = 24 * density
        val right = width - left
        val bottom = height - 30 * density
        if (right <= left || bottom <= top) return
        val middle = (top + bottom) / 2f

        paint.color = Color.rgb(55, 67, 78)
        paint.strokeWidth = density
        for (division in 0..10) {
            val x = left + (right - left) * division / 10f
            canvas.drawLine(x, top, x, bottom, paint)
        }
        for (division in 0..8) {
            val y = top + (bottom - top) * division / 8f
            canvas.drawLine(left, y, right, y, paint)
        }

        if (traces.isEmpty()) return
        val first = traces.minOf { it.startSeconds }
        val last = traces.maxOf { it.startSeconds + it.stepSeconds * (it.low.size - 1) }
        val span = (last - first).coerceAtLeast(traces.minOf { it.stepSeconds })
        var peak = 0.001f
        for (trace in traces) {
            for (sample in trace.low) peak = maxOf(peak, abs(sample))
            trace.high?.forEach { peak = maxOf(peak, abs(it)) }
        }
        val scale = (bottom - top) * 0.46f / peak
        paint.textSize = 12 * density

        for (trace in traces) {
            paint.color = if (trace.channel == 1) Color.rgb(255, 211, 82) else Color.rgb(85, 214, 255)
            canvas.drawText("CH${trace.channel}", left + (trace.channel - 1) * 42 * density, 17 * density, paint)
            tracePath.reset()
            for (index in trace.low.indices) {
                val x = left + ((trace.startSeconds + trace.stepSeconds * index - first) / span).toFloat() * (right - left)
                val y = middle - trace.low[index] * scale
                if (index == 0) tracePath.moveTo(x, y) else tracePath.lineTo(x, y)
                val high = trace.high
                if (high != null) canvas.drawLine(x, y, x, middle - high[index] * scale, paint)
                if (trace.low.size == 1) canvas.drawCircle(x, y, 2 * density, paint)
            }
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.5f * density
            canvas.drawPath(tracePath, paint)
            paint.style = Paint.Style.FILL
        }
        paint.color = Color.LTGRAY
        val caption = String.format(Locale.ROOT, "View %.4g s  •  ±%.4g V", span, (bottom - top) / (2 * scale))
        canvas.drawText(caption, left, height - 9 * density, paint)
    }
}

package org.zoyigui.android

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.ceil
import kotlin.math.floor
import java.util.Locale

internal enum class CursorMode { OFF, TIME, VOLTAGE }

internal data class TriggerMarker(val channel: Int, val volts: Double)

internal class ScopeView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tracePath = Path()
    var traces = emptyList<Trace>()
        private set
    var reference = emptyList<Trace>()
        set(value) { field = value; invalidate() }
    var referenceVisible = true
        set(value) { field = value; invalidate() }
    var persistenceEnabled = false
        set(value) { field = value; history.clear(); invalidate() }
    private val history = ArrayDeque<List<Trace>>()

    var selectedChannel = 1
        set(value) { field = value; invalidate() }
    var cursorMode = CursorMode.OFF
        set(value) { field = value; invalidate() }
    var trigger: TriggerMarker? = null
        set(value) { field = value; invalidate() }
    var onTriggerChanged: ((Double) -> Unit)? = null
    var onRangeGesture: ((GestureAxis, Int, Int) -> Unit)? = null
    var onPositionGesture: ((GestureAxis, Int, Double) -> Unit)? = null
    var onMeasurementOptions: (() -> Unit)? = null
    var onAutoSetup: (() -> Unit)? = null
    var adjustWithGestures = false
        set(value) { field = value; invalidate() }
    var doubleTapAutoSetup = false
    var gestureHaptics = true

    private var gestureAxisLocked: GestureAxis? = null
    private var pinchX = 0.0
    private var pinchY = 0.0
    private var pinchSteps = 0
    private var positionDelta = 0.0
    private var gestureChannel = 1
    private var feedback = ""
    private val clearFeedback = Runnable { feedback = ""; invalidate() }

    fun showFeedback(message: String) {
        feedback = message
        removeCallbacks(clearFeedback)
        postDelayed(clearFeedback, 1300)
        invalidate()
    }

    private val cursors = doubleArrayOf(0.3, 0.7)
    private var activeCursor = -1
    private var draggedTrigger: TriggerMarker? = null
    private val density get() = resources.displayMetrics.density
    private val plotTop get() = 24 * density
    private val plotBottom get() = height - 67 * density
    private val overviewTop get() = height - 56 * density
    private val overviewBottom get() = height - 29 * density

    private val viewport = WaveViewport()
    private val inset get() = 10 * resources.displayMetrics.density
    private var multipleFingers = false
    private var previousFocus = 0.0

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            previousFocus = relativeX(detector.focusX)
            if (adjustWithGestures) {
                pinchX = detector.currentSpanX.toDouble()
                pinchY = detector.currentSpanY.toDouble()
            }
            return true
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            if (adjustWithGestures) {
                val x = detector.currentSpanX.toDouble()
                val y = detector.currentSpanY.toDouble()
                val axis = gestureAxisLocked ?: gestureAxis(x - pinchX, y - pinchY, 10.0 * density)
                    ?: return true
                gestureAxisLocked = axis
                val steps = if (axis == GestureAxis.HORIZONTAL) scaleDetents(pinchX, x) else scaleDetents(pinchY, y)
                if (steps != pinchSteps) {
                    pinchSteps = steps
                    val setting = if (axis == GestureAxis.HORIZONTAL) "Timebase" else "CH$gestureChannel V/div"
                    showFeedback("$setting · ${if (steps > 0) "+" else ""}$steps steps")
                }
                return true
            }
            val focus = relativeX(detector.focusX)
            viewport.scale(detector.scaleFactor.toDouble(), previousFocus, focus)
            previousFocus = focus
            invalidate()
            return true
        }
    }).apply { isQuickScaleEnabled = false }

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent): Boolean = true

        override fun onScroll(
            first: MotionEvent?,
            current: MotionEvent,
            distanceX: Float,
            distanceY: Float,
        ): Boolean {
            val plotWidth = width - 2 * inset
            if (multipleFingers || plotWidth <= 0 || first == null) return true
            if (adjustWithGestures) {
                val x = (current.x - first.x).toDouble()
                val y = (current.y - first.y).toDouble()
                val axis = gestureAxisLocked ?: gestureAxis(x, y, 10.0 * density) ?: return true
                gestureAxisLocked = axis
                if (axis == GestureAxis.HORIZONTAL) {
                    positionDelta = dragAdjustment(axis, x / plotWidth)
                    showFeedback(String.format(Locale.ROOT, "Horizontal position %+.0f%%", positionDelta))
                } else if (plotBottom > plotTop) {
                    positionDelta = dragAdjustment(axis, y / (plotBottom - plotTop))
                    showFeedback(String.format(Locale.ROOT, "CH%d position %+.2f div", gestureChannel, positionDelta))
                }
            } else {
                viewport.pan((distanceX / plotWidth).toDouble())
                invalidate()
            }
            return true
        }

        override fun onDoubleTap(event: MotionEvent): Boolean {
            if (doubleTapAutoSetup) {
                onAutoSetup?.invoke()
            } else {
                viewport.reset()
                invalidate()
            }
            return true
        }

        override fun onLongPress(event: MotionEvent) {
            if (!multipleFingers) onMeasurementOptions?.invoke()
        }

        override fun onSingleTapConfirmed(event: MotionEvent): Boolean = performClick()
    })

    private fun relativeX(x: Float): Double =
        ((x - inset) / (width - 2 * inset).coerceAtLeast(1f)).coerceIn(0f, 1f).toDouble()

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            if (traces.isEmpty()) return false
            multipleFingers = false
            gestureAxisLocked = null
            pinchSteps = 0
            positionDelta = 0.0
            gestureChannel = selectedChannel
            pinch.onTouchEvent(event)
        }
        if (event.pointerCount > 1 && !multipleFingers) {
            multipleFingers = true
            gestureAxisLocked = null
            activeCursor = -1
            draggedTrigger = null
        }
        if (!multipleFingers && handleMarkerTouch(event)) return true
        if (event.actionMasked != MotionEvent.ACTION_DOWN) pinch.onTouchEvent(event)
        gestures.onTouchEvent(event)
        if (adjustWithGestures && event.actionMasked == MotionEvent.ACTION_UP) {
            val axis = gestureAxisLocked
            if (axis != null && multipleFingers && pinchSteps != 0) {
                onRangeGesture?.invoke(axis, gestureChannel, pinchSteps)
            } else if (axis != null && !multipleFingers && positionDelta != 0.0) {
                onPositionGesture?.invoke(axis, gestureChannel, positionDelta)
            }
        }
        return true
    }

    private fun handleMarkerTouch(event: MotionEvent): Boolean {
        if (plotBottom <= plotTop) return false
        val fractionY = ((event.y - plotTop) / (plotBottom - plotTop)).coerceIn(0f, 1f)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            if (event.y in overviewTop..overviewBottom) {
                viewport.pan((relativeX(event.x) - viewport.start - viewport.span / 2) / viewport.span)
                invalidate()
                return true
            }
            val marker = trigger
            val trace = traces.firstOrNull { it.channel == marker?.channel }
            if (marker != null && trace != null && onTriggerChanged != null &&
                event.x >= width - 55 * density &&
                kotlin.math.abs(event.y - voltageY(trace, marker.volts).coerceIn(plotTop, plotBottom)) < 24 * density) {
                draggedTrigger = marker
                return true
            }
            if (cursorMode != CursorMode.OFF && event.y in plotTop..plotBottom) {
                val fraction = if (cursorMode == CursorMode.TIME) relativeX(event.x) else fractionY.toDouble()
                val index = cursors.indices.minBy { kotlin.math.abs(cursors[it] - fraction) }
                if (kotlin.math.abs(cursors[index] - fraction) < 0.10) {
                    activeCursor = index
                    return true
                }
            }
        }

        val moving = draggedTrigger
        if (moving != null) {
            val trace = traces.firstOrNull { it.channel == moving.channel }
            if (trace != null && event.actionMasked == MotionEvent.ACTION_MOVE) {
                val level = (0.5 - fractionY) * 8 * trace.voltsPerDivision - trace.offsetVolts
                draggedTrigger = moving.copy(volts = level)
                invalidate()
            }
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                draggedTrigger = null
                if (event.actionMasked == MotionEvent.ACTION_UP && moving != trigger) onTriggerChanged?.invoke(moving.volts)
                invalidate()
            }
            return true
        }

        if (activeCursor >= 0) {
            if (event.actionMasked == MotionEvent.ACTION_MOVE) {
                cursors[activeCursor] = if (cursorMode == CursorMode.TIME) relativeX(event.x) else fractionY.toDouble()
                invalidate()
            }
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) activeCursor = -1
            return true
        }
        return false
    }

    private fun voltageY(trace: Trace, volts: Double): Float {
        val fraction = 0.5 - (volts + trace.offsetVolts) / (trace.voltsPerDivision * 8)
        return plotTop + fraction.toFloat() * (plotBottom - plotTop)
    }

    fun rangeHaptic() {
        if (gestureHaptics) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    fun show(frame: List<Trace>) {
        if (frame.isEmpty()) viewport.reset()
        val sameScale = traces.size == frame.size && traces.zip(frame).all { (old, new) ->
            old.channel == new.channel && old.stepSeconds == new.stepSeconds &&
                old.voltsPerDivision == new.voltsPerDivision && old.offsetVolts == new.offsetVolts
        }
        if (frame.isEmpty() || !sameScale) history.clear()
        if (persistenceEnabled && sameScale && traces.isNotEmpty() && traces.sumOf { it.low.size } <= 4096) {
            if (history.size == 5) history.removeFirst()
            history.addLast(traces)
        }
        traces = frame
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.rgb(15, 22, 29))
        val density = resources.displayMetrics.density
        val left = inset
        val top = plotTop
        val right = width - left
        val bottom = plotBottom
        if (right <= left || bottom <= top) return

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
        val visibleStart = first + span * viewport.start
        val visibleSpan = span * viewport.span
        val visibleEnd = visibleStart + visibleSpan
        paint.textSize = 12 * density

        canvas.save()
        canvas.clipRect(left, top, right, bottom)
        for ((index, previous) in history.withIndex()) {
            for (trace in previous) {
                val color = if (trace.channel == 1) Color.rgb(255, 211, 82) else Color.rgb(85, 214, 255)
                drawTrace(canvas, trace, trace, visibleStart, visibleEnd, color, 28 + index * 14)
            }
        }
        if (referenceVisible) {
            for (trace in reference) {
                val scale = traces.firstOrNull { it.channel == trace.channel } ?: trace
                val color = if (trace.channel == 1) Color.rgb(255, 165, 208) else Color.rgb(178, 154, 255)
                drawTrace(canvas, trace, scale, visibleStart, visibleEnd, color, 210)
            }
        }
        for (trace in traces) {
            val color = if (trace.channel == 1) Color.rgb(255, 211, 82) else Color.rgb(85, 214, 255)
            drawTrace(canvas, trace, trace, visibleStart, visibleEnd, color, 255)
        }
        canvas.restore()

        for (trace in traces) {
            paint.color = if (trace.channel == 1) Color.rgb(255, 211, 82) else Color.rgb(85, 214, 255)
            val label = String.format(Locale.ROOT, "CH%d  %.3g V/div", trace.channel, trace.voltsPerDivision)
            canvas.drawText(label, left + (trace.channel - 1) * (right - left) / 2, 17 * density, paint)
        }
        drawMarkers(canvas, visibleSpan)
        drawOverview(canvas, first, span)
        paint.color = Color.LTGRAY
        val caption = if (viewport.span == 1.0) {
            String.format(Locale.ROOT, "Capture %.4g s", span)
        } else {
            String.format(Locale.ROOT, "View %.4g s (%.2gx)", visibleSpan, 1 / viewport.span)
        }
        val referenceLabel = if (referenceVisible && reference.isNotEmpty()) " · REF" else ""
        val gestureLabel = if (adjustWithGestures) " · ADJUST" else ""
        canvas.drawText(caption + referenceLabel + gestureLabel, left, height - 9 * density, paint)
        if (feedback.isNotEmpty()) {
            val boxWidth = (paint.measureText(feedback) + 16 * density).coerceAtMost(right - left)
            val boxLeft = (width - boxWidth) / 2
            paint.color = Color.rgb(40, 58, 72)
            canvas.drawRoundRect(boxLeft, top + 4 * density, boxLeft + boxWidth, top + 28 * density, 5 * density, 5 * density, paint)
            paint.color = Color.WHITE
            canvas.save()
            canvas.clipRect(boxLeft, top, boxLeft + boxWidth, top + 28 * density)
            canvas.drawText(feedback, boxLeft + 8 * density, top + 20 * density, paint)
            canvas.restore()
        }
    }

    private fun drawTrace(
        canvas: Canvas, trace: Trace, scale: Trace, start: Double, end: Double,
        color: Int, alpha: Int,
    ) {
        val plotWidth = width - 2 * inset
        val span = end - start
        val firstIndex = floor((start - trace.startSeconds) / trace.stepSeconds).toInt().coerceAtLeast(0)
        val lastIndex = ceil((end - trace.startSeconds) / trace.stepSeconds).toInt().coerceAtMost(trace.low.lastIndex)
        paint.color = color
        paint.alpha = alpha
        paint.strokeWidth = 1.5f * density
        tracePath.reset()
        for (index in firstIndex..lastIndex) {
            val seconds = trace.startSeconds + trace.stepSeconds * index
            val x = inset + ((seconds - start) / span).toFloat() * plotWidth
            val y = voltageY(scale, trace.low[index].toDouble())
            if (index == firstIndex) tracePath.moveTo(x, y) else tracePath.lineTo(x, y)
            val high = trace.high
            if (high != null) canvas.drawLine(x, y, x, voltageY(scale, high[index].toDouble()), paint)
            if (trace.low.size == 1) canvas.drawCircle(x, y, 2 * density, paint)
        }
        paint.style = Paint.Style.STROKE
        canvas.drawPath(tracePath, paint)
        paint.style = Paint.Style.FILL
        paint.alpha = 255
    }

    private fun drawMarkers(canvas: Canvas, visibleSpan: Double) {
        val right = width - inset
        val marker = draggedTrigger ?: trigger
        val source = traces.firstOrNull { it.channel == marker?.channel }
        paint.strokeWidth = density
        if (marker != null && source != null) {
            paint.color = Color.rgb(116, 237, 163)
            val y = voltageY(source, marker.volts).coerceIn(plotTop, plotBottom)
            canvas.drawLine(inset, y, right, y, paint)
            canvas.drawText(String.format(Locale.ROOT, "T CH%d %.3g V", marker.channel, marker.volts),
                right - 97 * density, (y - 4 * density).coerceAtLeast(plotTop + 13 * density), paint)
            canvas.drawCircle(right - 5 * density, y, 5 * density, paint)
        }
        val channel = traces.firstOrNull { it.channel == selectedChannel } ?: traces.first()
        paint.color = Color.WHITE
        val delta = kotlin.math.abs(cursors[1] - cursors[0])
        val caption = when (cursorMode) {
            CursorMode.OFF -> return
            CursorMode.TIME -> {
                for ((index, fraction) in cursors.withIndex()) {
                    val x = inset + fraction.toFloat() * (right - inset)
                    canvas.drawLine(x, plotTop, x, plotBottom, paint)
                    canvas.drawText((index + 1).toString(), (x + 3 * density).coerceAtMost(right - 11 * density), plotTop + 14 * density, paint)
                }
                String.format(Locale.ROOT, "Δt %.4g s", delta * visibleSpan)
            }
            CursorMode.VOLTAGE -> {
                for ((index, fraction) in cursors.withIndex()) {
                    val y = plotTop + fraction.toFloat() * (plotBottom - plotTop)
                    canvas.drawLine(inset, y, right, y, paint)
                    canvas.drawText((index + 1).toString(), inset + 4 * density,
                        (y - 3 * density).coerceAtLeast(plotTop + 13 * density), paint)
                }
                String.format(Locale.ROOT, "CH%d ΔV %.4g V", channel.channel, delta * 8 * channel.voltsPerDivision)
            }
        }
        canvas.drawText(caption, inset + 5 * density, plotBottom - 5 * density, paint)
    }

    private fun drawOverview(canvas: Canvas, first: Double, span: Double) {
        val right = width - inset
        paint.color = Color.rgb(31, 45, 57)
        canvas.drawRect(inset, overviewTop, right, overviewBottom, paint)
        canvas.save()
        canvas.clipRect(inset, overviewTop, right, overviewBottom)
        for (trace in traces) {
            paint.color = if (trace.channel == 1) Color.rgb(255, 211, 82) else Color.rgb(85, 214, 255)
            tracePath.reset()
            for (index in trace.low.indices) {
                val fraction = (trace.startSeconds + index * trace.stepSeconds - first) / span
                val x = inset + fraction.toFloat() * (right - inset)
                val yFraction = 0.5 - (trace.low[index] + trace.offsetVolts) / (trace.voltsPerDivision * 8)
                val y = overviewTop + yFraction.toFloat() * (overviewBottom - overviewTop)
                if (index == 0) tracePath.moveTo(x, y) else tracePath.lineTo(x, y)
                val high = trace.high
                if (high != null) {
                    val upper = 0.5 - (high[index] + trace.offsetVolts) / (trace.voltsPerDivision * 8)
                    canvas.drawLine(x, y, x, overviewTop + upper.toFloat() * (overviewBottom - overviewTop), paint)
                }
            }
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = density
            canvas.drawPath(tracePath, paint)
            paint.style = Paint.Style.FILL
        }
        canvas.restore()
        val windowStart = inset + viewport.start.toFloat() * (right - inset)
        val windowEnd = windowStart + viewport.span.toFloat() * (right - inset)
        paint.color = Color.argb(52, 210, 230, 255)
        canvas.drawRect(windowStart, overviewTop, windowEnd, overviewBottom, paint)
        paint.color = Color.LTGRAY
        paint.style = Paint.Style.STROKE
        canvas.drawRect(windowStart, overviewTop, windowEnd, overviewBottom, paint)
        paint.style = Paint.Style.FILL
    }
}

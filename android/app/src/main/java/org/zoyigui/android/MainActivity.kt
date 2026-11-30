package org.zoyigui.android

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.widget.Toast
import java.io.OutputStream
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.AtomicFile
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.TextView
import com.hoho.android.usbserial.driver.CdcAcmSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.Executors
import java.util.concurrent.ArrayBlockingQueue

class MainActivity : Activity() {
    private val permissionAction = "org.zoyigui.android.USB_PERMISSION"
    private val worker = Executors.newSingleThreadExecutor()
    private val referenceWorker = Executors.newSingleThreadExecutor()
    private lateinit var referenceFile: AtomicFile
    private lateinit var fullscreenControls: List<View>
    private lateinit var exitFullscreen: Button
    private var fullscreen = false
    private lateinit var usb: UsbManager
    private lateinit var status: TextView
    private lateinit var button: Button
    private lateinit var plot: ScopeView
    private lateinit var controlStatus: TextView
    private lateinit var measurementStatus: TextView
    private var pendingExport: ((OutputStream) -> Unit)? = null
    private var measurementChannel = 1
    private val controlButtons = mutableListOf<Button>()
    private var controls: ArrayBlockingQueue<ScopeAction>? = null
    private var meterTimebase: Double? = null
    private var activeDevice: String? = null
    private var waitingForPermission = false
    @Volatile private var generation = 0

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!waitingForPermission || intent.action != permissionAction) return
            waitingForPermission = false
            val device = activeDevice?.let { usb.deviceList[it] }
            if (device != null && usb.hasPermission(device)) {
                start(CdcAcmSerialDriver(device))
            } else {
                reset("USB access was denied or the meter was unplugged.")
            }
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        usb = getSystemService(UsbManager::class.java)
        status = TextView(this).apply {
            textSize = 16f
            maxLines = 4
            text = "Plug in the meter and enable USB Remote."
        }
        button = Button(this).apply {
            text = "Connect"
            setOnClickListener { if (activeDevice == null) connect() else reset("Disconnected") }
        }
        plot = ScopeView(this).apply {
            gestureHaptics = getPreferences(MODE_PRIVATE).getBoolean("gestureHaptics", true)
            doubleTapAutoSetup = getPreferences(MODE_PRIVATE).getBoolean("doubleTapAutoSetup", false)
            onMeasurementOptions = { measurementMenu() }
            onAutoSetup = {
                if (controls != null) {
                    showFeedback("Auto Setup…")
                    enqueue("Auto Setup", "AUT", gesture = true)
                }
            }
            onRangeGesture = { axis, channel, steps ->
                if (axis == GestureAxis.HORIZONTAL) {
                    val values = timebaseNanoseconds.map { it / 1e9 }
                    enqueue("Timebase", "TIM:SCAL", ScaleStep(values, steps, "s/div", null), gesture = true)
                } else if (traces.any { it.channel == channel }) {
                    enqueue("CH$channel scale", "CHAN$channel:SCAL",
                        ScaleStep(voltageSteps, steps, "V/div", "CHAN$channel:PROB?"), gesture = true)
                } else showFeedback("Enable CH$channel or choose another channel")
            }
            onPositionGesture = { axis, channel, change ->
                if (axis == GestureAxis.HORIZONTAL) {
                    enqueue("Horizontal position", "TRIG:POS", positionDelta = change, gesture = true)
                } else if (traces.any { it.channel == channel }) {
                    enqueue("CH$channel position", "CHAN$channel:OFFS", positionDelta = change, gesture = true)
                } else showFeedback("Enable CH$channel or choose another channel")
            }
        }
        controlStatus = TextView(this)
        measurementStatus = TextView(this)
        plot.onTriggerChanged = { volts -> enqueue("Trigger level", "TRIG:EDGE:LEV $volts") }
        val acquisition = controlRow(
            "Run" to { enqueue("Run", "RUN") },
            "Stop" to { enqueue("Stop", "STOP") },
            "Single" to { enqueue("Single", "SING") },
            "Force" to { enqueue("Force trigger", "TFOR") },
        )
        val settings = controlRow(
            "Time" to { showTimebasePicker() },
            "Position" to { horizontalPositionMenu() },
            "CH1" to { channelMenu(1) },
            "CH2" to { channelMenu(2) },
            "Trigger" to { triggerMenu() },
        )
        val analysis = controlRow(
            "Measure" to { measurementMenu() },
            "Cursors" to { cursorMenu() },
            "Save" to { exportMenu() },
            "Display" to { displayMenu() },
        )
        exitFullscreen = Button(this).apply {
            text = "Exit fullscreen"
            visibility = View.GONE
            setOnClickListener { setFullscreen(false) }
        }
        fullscreenControls = listOf(status, button, acquisition, settings, analysis, controlStatus, measurementStatus)
        val padding = (16 * resources.displayMetrics.density).toInt()
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
            addView(status, MATCH_PARENT, WRAP_CONTENT)
            addView(button, MATCH_PARENT, WRAP_CONTENT)
            addView(acquisition, MATCH_PARENT, WRAP_CONTENT)
            addView(settings, MATCH_PARENT, WRAP_CONTENT)
            addView(analysis, MATCH_PARENT, WRAP_CONTENT)
            addView(controlStatus, MATCH_PARENT, WRAP_CONTENT)
            addView(plot, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(measurementStatus, MATCH_PARENT, WRAP_CONTENT)
            addView(exitFullscreen, MATCH_PARENT, WRAP_CONTENT)
        })
        referenceFile = AtomicFile(File(filesDir, "scope-reference.zrf"))
        referenceWorker.execute {
            try {
                val saved = referenceFile.openRead().buffered().use { readReference(DataInputStream(it)) }
                runOnUiThread { if (!isDestroyed) plot.reference = saved }
            } catch (_: java.io.FileNotFoundException) {
                // A clean installation has no stored reference.
            } catch (_: IOException) {
                runOnUiThread { if (!isDestroyed) controlStatus.text = "Saved scope reference could not be read" }
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, IntentFilter(permissionAction), RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(receiver, IntentFilter(permissionAction))
        }
    }

    private fun controlRow(vararg items: Pair<String, () -> Unit>) = LinearLayout(this).apply {
        for ((label, action) in items) {
            val control = Button(this@MainActivity).apply {
                text = label
                setAllCaps(false)
                isEnabled = false
                minimumWidth = 0
                minWidth = 0
                setPadding(0, 0, 0, 0)
                setOnClickListener { action() }
            }
            controlButtons += control
            addView(control, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
    }

    private fun enqueue(
        label: String, command: String, scale: ScaleStep? = null,
        positionDelta: Double = 0.0, gesture: Boolean = false,
    ) {
        val queue = controls ?: return
        val queued = queue.offer(ScopeAction(label, command, scale, positionDelta, gesture))
        controlStatus.text = if (queued) "Queued: $label" else "Controls are busy"
        if (!queued && gesture) plot.showFeedback("Controls are busy")
    }

    private fun showTimebasePicker() {
        val current = meterTimebase
        if (current == null) {
            controlStatus.text = "Meter timebase unavailable"
            return
        }
        val steps = timebaseNanoseconds
        val picker = NumberPicker(this).apply {
            minValue = 0
            maxValue = steps.lastIndex
            displayedValues = steps.map(::timebaseLabel).toTypedArray()
            wrapSelectorWheel = false
            descendantFocusability = NumberPicker.FOCUS_BLOCK_DESCENDANTS
            value = steps.indices.minBy { kotlin.math.abs(steps[it] / 1e9 - current) }
            setOnValueChangedListener { _, _, _ -> plot.rangeHaptic() }
        }
        val session = generation
        AlertDialog.Builder(this)
            .setTitle("Timebase per division")
            .setView(picker)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Apply") { _, _ ->
                if (session == generation) enqueue("Timebase", "TIM:SCAL ${steps[picker.value] / 1e9}")
            }.show()
    }

    private fun horizontalPositionMenu() {
        AlertDialog.Builder(this).setTitle("Horizontal trigger position")
            .setItems(arrayOf("Move left 10%", "Centre at 50%", "Move right 10%")) { _, choice ->
                if (choice == 1) enqueue("Horizontal position", "TRIG:POS 50")
                else enqueue("Horizontal position", "TRIG:POS", positionDelta = if (choice == 0) -10.0 else 10.0)
            }.show()
    }

    private fun scaleMenu(label: String, command: String, values: List<Double>, units: String, probe: String? = null) {
        AlertDialog.Builder(this).setTitle(label)
            .setItems(arrayOf("Smaller $units", "Larger $units")) { _, direction ->
                enqueue(label, command, ScaleStep(values, direction * 2 - 1, units, probe))
            }.show()
    }

    private fun channelMenu(channel: Int) {
        val label = "CH$channel"
        val command = "CHAN$channel"
        AlertDialog.Builder(this).setTitle(label)
            .setItems(arrayOf("Enable", "Disable", "Volts per division", "DC coupling", "AC coupling", "Move trace up", "Move trace down", "Probe ratio")) { _, choice ->
                when (choice) {
                    0 -> enqueue("$label enabled", "${command}:DISP ON")
                    1 -> enqueue("$label disabled", "${command}:DISP OFF")
                    2 -> scaleMenu("$label scale", "${command}:SCAL", voltageSteps, "V/div", "${command}:PROB?")
                    3 -> enqueue("$label DC coupling", "${command}:COUP DC")
                    4 -> enqueue("$label AC coupling", "${command}:COUP AC")
                    5, 6 -> enqueue("$label position", "${command}:OFFS", positionDelta = if (choice == 5) 0.5 else -0.5)
                    7 -> probeMenu(channel)
                }
            }.show()
    }

    private fun probeMenu(channel: Int) {
        val ratios = intArrayOf(1, 10, 50, 100, 500, 1000, 10000)
        AlertDialog.Builder(this).setTitle("CH$channel probe ratio")
            .setItems(ratios.map { "$it:1" }.toTypedArray()) { _, index ->
                val ratio = ratios[index]
                enqueue("CH$channel probe $ratio:1", "CHAN$channel:PROB $ratio")
            }.show()
    }

    private fun triggerMenu() {
        val options = listOf(
            "Auto sweep" to "TRIG:SWE AUTO",
            "Normal sweep" to "TRIG:SWE NORM",
            "Auto Setup" to "AUT",
            "Edge trigger mode" to "TRIG:MODE EDGE",
            "Source CH1" to "TRIG:EDGE:SOUR CHAN1",
            "Source CH2" to "TRIG:EDGE:SOUR CHAN2",
            "Rising edge" to "TRIG:EDGE:SLOP POS",
            "Falling edge" to "TRIG:EDGE:SLOP NEG",
        )
        AlertDialog.Builder(this).setTitle("Trigger")
            .setItems((options.map { it.first } + "Adjust level on plot").toTypedArray()) { _, choice ->
                val option = options.getOrNull(choice)
                if (option == null) {
                    controlStatus.text = "In Edge mode, drag the green trigger marker."
                } else {
                    enqueue(option.first, option.second)
                }
            }.show()
    }

    private fun measurementMenu() {
        AlertDialog.Builder(this).setTitle("Measurements and voltage cursor channel")
            .setSingleChoiceItems(arrayOf("CH1", "CH2"), measurementChannel - 1) { dialog, choice ->
                measurementChannel = choice + 1
                plot.selectedChannel = measurementChannel
                showMeasurements(plot.traces)
                dialog.dismiss()
            }.show()
    }

    private fun showMeasurements(frame: List<Trace>) {
        val trace = frame.firstOrNull { it.channel == measurementChannel }
        measurementStatus.text = when {
            frame.isEmpty() -> ""
            trace == null -> "CH$measurementChannel has no capture"
            else -> trace.measure().display(trace.channel)
        }
    }

    private fun cursorMenu() {
        AlertDialog.Builder(this).setTitle("Drag a cursor to measure")
            .setSingleChoiceItems(arrayOf("Off", "Time (Δt)", "Voltage (ΔV)"), plot.cursorMode.ordinal) { dialog, choice ->
                plot.cursorMode = CursorMode.entries[choice]
                dialog.dismiss()
            }.show()
    }

    private fun displayMenu() {
        val options = arrayOf(
            if (plot.persistenceEnabled) "Persistence off" else "Persistence on (last 5 traces)",
            "Store current capture as reference",
            if (plot.referenceVisible) "Hide reference overlay" else "Show reference overlay",
            "Fullscreen waveform",
            "Touch gestures",
        )
        AlertDialog.Builder(this).setTitle("Waveform display")
            .setItems(options) { _, choice ->
                when (choice) {
                    0 -> plot.persistenceEnabled = !plot.persistenceEnabled
                    1 -> storeReference()
                    2 -> {
                        if (plot.reference.isEmpty()) controlStatus.text = "No reference capture stored"
                        else plot.referenceVisible = !plot.referenceVisible
                    }
                    3 -> setFullscreen(true)
                    4 -> gestureMenu()
                }
            }.show()
    }

    private fun gestureMenu() {
        val options = arrayOf("Adjust instrument with pinch and drag", "Double-tap for Auto Setup", "Range haptics")
        val values = booleanArrayOf(plot.adjustWithGestures, plot.doubleTapAutoSetup, plot.gestureHaptics)
        AlertDialog.Builder(this).setTitle("Waveform gestures")
            .setMultiChoiceItems(options, values) { _, index, enabled -> values[index] = enabled }
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Apply") { _, _ ->
                plot.adjustWithGestures = values[0]
                plot.doubleTapAutoSetup = values[1]
                plot.gestureHaptics = values[2]
                getPreferences(MODE_PRIVATE).edit()
                    .putBoolean("doubleTapAutoSetup", values[1])
                    .putBoolean("gestureHaptics", values[2])
                    .apply()
                plot.showFeedback(if (values[0]) "Adjust mode · gestures control the meter" else "Inspect mode · gestures control the view")
            }.show()
    }

    private fun storeReference() {
        val frame = plot.traces
        if (frame.isEmpty()) {
            controlStatus.text = "Capture a waveform before storing a reference"
            return
        }
        referenceWorker.execute {
            val message = try {
                val file = referenceFile.startWrite()
                try {
                    val output = DataOutputStream(file.buffered())
                    writeReference(output, frame)
                    output.flush()
                    referenceFile.finishWrite(file)
                } catch (failure: Exception) {
                    referenceFile.failWrite(file)
                    throw failure
                }
                "Reference stored"
            } catch (_: IOException) {
                "Could not store reference"
            } catch (_: IllegalArgumentException) {
                "Capture is too large to store as a reference"
            }
            runOnUiThread {
                if (!isDestroyed) {
                    if (message == "Reference stored") {
                        plot.reference = frame
                        plot.referenceVisible = true
                    }
                    controlStatus.text = message
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun setFullscreen(enabled: Boolean) {
        fullscreen = enabled
        fullscreenControls.forEach { it.visibility = if (enabled) View.GONE else View.VISIBLE }
        exitFullscreen.visibility = if (enabled) View.VISIBLE else View.GONE
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.apply {
                systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (enabled) hide(WindowInsets.Type.systemBars()) else show(WindowInsets.Type.systemBars())
            }
        } else {
            window.decorView.systemUiVisibility = if (enabled) {
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            } else 0
        }
    }

    @Deprecated("Handles the system back action in waveform fullscreen")
    override fun onBackPressed() {
        if (fullscreen) setFullscreen(false) else super.onBackPressed()
    }

    private fun exportMenu() {
        if (plot.traces.isEmpty()) {
            controlStatus.text = "Capture a waveform before saving"
            return
        }
        AlertDialog.Builder(this).setTitle("Save capture")
            .setItems(arrayOf("Waveform CSV", "Plot screenshot (PNG)")) { _, choice ->
                if (choice == 0) {
                    val frame = plot.traces
                    chooseExport("text/csv", "zoyi-capture.csv") { output ->
                        output.bufferedWriter().use { writeCaptureCsv(it, frame) }
                    }
                } else {
                    val snapshot = Bitmap.createBitmap(plot.width.coerceAtLeast(1), plot.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                    plot.draw(Canvas(snapshot))
                    chooseExport("image/png", "zoyi-scope.png") { output ->
                        if (!snapshot.compress(Bitmap.CompressFormat.PNG, 100, output)) throw IOException("PNG encoding failed")
                    }
                }
            }.show()
    }

    @Suppress("DEPRECATION")
    private fun chooseExport(type: String, name: String, writer: (OutputStream) -> Unit) {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            this.type = type
            putExtra(Intent.EXTRA_TITLE, name)
        }
        pendingExport = writer
        startActivityForResult(intent, 1)
    }

    @Deprecated("Uses the platform document picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 1) return
        val writer = pendingExport
        pendingExport = null
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null || writer == null) return
        Thread {
            val message = try {
                val output = contentResolver.openOutputStream(uri) ?: throw IOException("Cannot open destination")
                output.use(writer)
                "Capture saved"
            } catch (error: IOException) {
                "Could not save capture: ${error.message}"
            } catch (error: SecurityException) {
                "Could not access the save location"
            }
            runOnUiThread { Toast.makeText(this, message, Toast.LENGTH_SHORT).show() }
        }.start()
    }

    private fun connect() {
        val device = usb.deviceList.values.firstOrNull { it.vendorId == 0x0483 && it.productId == 0x572A }
        if (device == null) {
            status.text = "Meter not found. Check USB Remote, the meter clock profile, and the data cable."
            return
        }
        activeDevice = device.deviceName
        button.text = "Disconnect"
        status.text = "Connecting…"
        if (usb.hasPermission(device)) {
            start(CdcAcmSerialDriver(device))
            return
        }
        waitingForPermission = true
        button.isEnabled = false
        val intent = Intent(permissionAction).setPackage(packageName)
        val permission = PendingIntent.getBroadcast(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        usb.requestPermission(device, permission)
    }

    private fun reset(message: String) {
        generation++
        waitingForPermission = false
        activeDevice = null
        controls = null
        meterTimebase = null
        controlButtons.forEach { it.isEnabled = false }
        controlStatus.text = ""
        button.isEnabled = true
        button.text = "Connect"
        status.text = message
        plot.trigger = null
        plot.show(emptyList())
        showMeasurements(emptyList())
    }

    private fun start(driver: CdcAcmSerialDriver) {
        button.isEnabled = true
        val session = ++generation
        val queue = ArrayBlockingQueue<ScopeAction>(8)
        controls = queue
        worker.execute {
            try {
                stream(driver, session, queue)
            } catch (failure: Exception) {
                publish(session) { reset(failure.message ?: "USB connection failed") }
            }
        }
    }

    private fun stream(driver: CdcAcmSerialDriver, session: Int, queue: ArrayBlockingQueue<ScopeAction>) {
        if (generation != session) return
        val port = driver.ports.firstOrNull() ?: throw IOException("Meter has no CDC serial port")
        val connection = usb.openDevice(driver.device) ?: throw IOException("Cannot open USB meter")
        try {
            port.open(connection)
            port.setParameters(115200, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
            port.dtr = true
            Thread.sleep(200)
            val input = SerialInput(port) { generation == session }
            val reader = ScpiReader(input)
            fun send(command: String) = port.write((command + "\n").toByteArray(Charsets.US_ASCII), 1000)

            input.discardPending()
            send("*IDN?")
            val identity = reader.line()
            if (identity.isBlank()) throw IOException("Meter returned an empty identity")
            publish(session) { status.text = identity }
            fun query(command: String): String {
                send(command)
                return reader.line()
            }

            send("*CLS")
            send("WAV:MODE RAW")
            send("WAV:FORM BYTE")
            send("WAV:POIN 1000")
            var resetWindow = false
            fun readTimebase() = query("TIM:SCAL?").toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }
            var timebase = readTimebase() ?: 0.0
            publish(session) {
                meterTimebase = timebase.takeIf { it > 0 }
                controlButtons.forEach { it.isEnabled = true }
            }

            var nextTelemetry = 0L
            var acquisitionStatus = ""
            fun readScopeStatus() {
                acquisitionStatus = when (query("TRIG:STAT?")) {
                    "STOP" -> "Stopped"
                    "WAIT" -> "Waiting"
                    "TD" -> "Triggered"
                    "RUN", "AUTO" -> "Running"
                    else -> "Status unavailable"
                }
                val marker = if (query("TRIG:MODE?") == "EDGE") {
                    val channel = query("TRIG:EDGE:SOUR?").removePrefix("CHAN").toIntOrNull()
                    val level = query("TRIG:EDGE:LEV?").toDoubleOrNull()
                    if (channel != null && channel in 1..2 && level != null && level.isFinite()) TriggerMarker(channel, level) else null
                } else null
                publish(session) { plot.trigger = marker }
                nextTelemetry = SystemClock.elapsedRealtime() + 600
            }

            fun apply(action: ScopeAction) {
                send("*CLS")
                val scale = action.scale
                var previousScale: Double? = null
                if (action.command == "TRIG:POS" && action.positionDelta != 0.0) {
                    val position = query("TRIG:POS?").toDoubleOrNull()
                    if (position == null || !position.isFinite()) {
                        publish(session) { controlStatus.text = "Horizontal position unavailable" }
                        return
                    }
                    send("TRIG:POS ${(position + action.positionDelta).coerceIn(0.0, 100.0)}")
                } else if (action.positionDelta != 0.0) {
                    val current = query("${action.command}?").toDoubleOrNull()
                    val division = query("${action.command.substringBefore(':')}:SCAL?").toDoubleOrNull()
                    if (current == null || division == null || !current.isFinite() || !division.isFinite() || division <= 0) {
                        publish(session) { controlStatus.text = "Channel position unavailable" }
                        return
                    }
                    val position = (current + action.positionDelta * division).coerceIn(-4 * division, 4 * division)
                    send("${action.command} $position")
                } else if (scale == null) {
                    send(action.command)
                } else {
                    val current = query("${action.command}?").toDoubleOrNull()
                    val factor = if (scale.probeQuery == null) 1.0 else query(scale.probeQuery).toDoubleOrNull()
                    if (current == null || !current.isFinite() || current <= 0 ||
                        factor == null || !factor.isFinite() || factor <= 0) {
                        publish(session) { controlStatus.text = "${action.label}: meter scale unavailable" }
                        return
                    }
                    previousScale = current
                    val index = scale.values.indices.minBy { kotlin.math.abs(scale.values[it] * factor - current) }
                    val next = (index + scale.direction).coerceIn(scale.values.indices)
                    if (next != index) send("${action.command} ${scale.values[next] * factor}")
                }
                val error = query("SYST:ERR?")
                nextTelemetry = 0L
                timebase = readTimebase() ?: timebase
                var rangeChanged = false
                val message = if (error.substringBefore(',').trim() != "0") {
                    "${action.label}: $error"
                } else if (scale != null) {
                    val value = if (action.command == "TIM:SCAL") timebase else query("${action.command}?").toDoubleOrNull()
                    rangeChanged = value != null && value.isFinite() && value != previousScale
                    if (value != null && value.isFinite() && action.command == "TIM:SCAL") {
                        "Timebase: ${timebaseLabel(kotlin.math.round(value * 1e9).toLong())}/div"
                    } else if (value != null && value.isFinite()) {
                        "${action.label}: $value ${scale.units}"
                    } else "${action.label}: meter scale unavailable"
                } else if (action.positionDelta != 0.0 && action.command.endsWith(":OFFS")) {
                    "${action.label}: ${query("${action.command}?")} V"
                } else if (action.command.startsWith("TRIG:POS")) {
                    val position = query("TRIG:POS?")
                    "Horizontal position: $position%"
                } else if (action.command.startsWith("TIM:SCAL ") && timebase > 0) {
                    "Timebase: ${timebaseLabel(kotlin.math.round(timebase * 1e9).toLong())}/div"
                } else {
                    action.label
                }
                val confirmedTimebase = timebase.takeIf { it > 0 }
                publish(session) {
                    meterTimebase = confirmedTimebase
                    controlStatus.text = message
                    if (rangeChanged) plot.rangeHaptic()
                    if (action.gesture) plot.showFeedback(message)
                }
            }

            while (generation == session) {
                try {
                    queue.poll()?.let { apply(it) }
                    if (SystemClock.elapsedRealtime() >= nextTelemetry) readScopeStatus()
                    input.timeoutMs = (timebase * 10_000 + 2000).coerceIn(3000.0, 205_000.0).toLong()
                    send("WAV:FRAM?")
                    val frame = reader.frame()
                    input.timeoutMs = 3000
                    val displayedStatus = acquisitionStatus
                    if (frame != null) {
                        publish(session) {
                            plot.show(frame)
                            showMeasurements(frame)
                            status.text = "$identity · $displayedStatus"
                        }
                    } else {
                        val error = query("SYST:ERR?")
                        val code = error.substringBefore(',').trim().toIntOrNull()
                        val message = when (code) {
                            -222 -> {
                                if (!resetWindow) {
                                    // Use the desktop client's known-good capability probe window.
                                    send("WAV:STAR 1")
                                    send("WAV:STOP 100")
                                    send("WAV:POIN 100")
                                    resetWindow = true
                                    "Retrying with a smaller capture window…"
                                } else {
                                    "Meter rejected the waveform range. Reconnect after changing the timebase.\n$error"
                                }
                            }
                            -113 -> "Waveform command unavailable. Use Scope mode and OpenOSC 0.21.9 or newer.\n$error"
                            -230, 0 -> {
                                val trigger = query("TRIG:STAT?")
                                when (trigger.uppercase()) {
                                    "WAIT" -> "Waiting for a trigger. Try Auto trigger on the meter."
                                    "STOP" -> "Scope is stopped. Start acquisition on the meter."
                                    "NAN" -> "Switch the meter to Scope mode and enable USB Remote."
                                    else -> "Waiting for a capture ($trigger). Check that a scope channel is enabled."
                                }
                            }
                            else -> "Meter returned no waveform.\n$error"
                        }
                        publish(session) { status.text = "$identity · $displayedStatus\n$message" }
                        Thread.sleep(350)
                    }
                } catch (failure: ScpiFramingException) {
                    publish(session) {
                        status.text = "$identity\nRecovering the USB waveform stream…"
                        controlStatus.text = ""
                    }
                    input.timeoutMs = 3000
                    repeat(2) { send("*IDN?") }
                    val deadline = SystemClock.elapsedRealtime() + 5000
                    reader.awaitIdentity(identity) { SystemClock.elapsedRealtime() >= deadline }
                    send("*CLS")
                    nextTelemetry = 0L
                    timebase = readTimebase() ?: timebase
                    val recoveredTimebase = timebase.takeIf { it > 0 }
                    publish(session) { meterTimebase = recoveredTimebase }
                }
                Thread.sleep(50)
            }
        } finally {
            if (port.isOpen) runCatching { port.close() } else connection.close()
        }
    }

    private fun publish(session: Int, update: () -> Unit) {
        runOnUiThread { if (generation == session) update() }
    }

    override fun onDestroy() {
        generation++
        unregisterReceiver(receiver)
        worker.shutdownNow()
        referenceWorker.shutdown()
        super.onDestroy()
    }
}

private data class ScopeAction(
    val label: String,
    val command: String,
    val scale: ScaleStep? = null,
    val positionDelta: Double = 0.0,
    val gesture: Boolean = false,
)

private data class ScaleStep(
    val values: List<Double>,
    val direction: Int,
    val units: String,
    val probeQuery: String?,
)

// Matches OpenOSC's Timebases table, in nanoseconds per division.
private val timebaseNanoseconds = longArrayOf(
    10, 25, 50, 100, 250, 500,
    1_000, 2_000, 5_000, 10_000, 20_000, 50_000, 100_000, 200_000, 500_000,
    1_000_000, 2_000_000, 5_000_000, 10_000_000, 20_000_000, 50_000_000,
    100_000_000, 200_000_000, 500_000_000, 1_000_000_000, 2_000_000_000,
    5_000_000_000, 10_000_000_000, 20_000_000_000,
)

private fun timebaseLabel(nanoseconds: Long): String = when {
    nanoseconds >= 1_000_000_000 -> "${nanoseconds / 1_000_000_000} s"
    nanoseconds >= 1_000_000 -> "${nanoseconds / 1_000_000} ms"
    nanoseconds >= 1_000 -> "${nanoseconds / 1_000} µs"
    else -> "$nanoseconds ns"
}

private val voltageSteps = listOf(0.02, 0.04, 0.05, 0.1, 0.2, 0.5, 1.0, 2.0, 2.5, 5.0, 10.0)

private class SerialInput(
    private val port: UsbSerialPort,
    private val active: () -> Boolean,
) : InputStream() {
    private val buffer = ByteArray(16_384)
    private var offset = 0
    private var size = 0
    var timeoutMs = 3000L

    fun discardPending() {
        repeat(8) { if (port.read(buffer, 20) == 0) return }
    }

    private fun refill() {
        if (offset < size) return
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        do {
            if (!active()) throw IOException("Disconnected")
            size = port.read(buffer, 200)
            offset = 0
            if (size > 0) return
        } while (SystemClock.elapsedRealtime() < deadline)
        throw IOException("Meter stopped responding. Check USB Remote and that the scope has a capture.")
    }

    override fun read(): Int {
        refill()
        return buffer[offset++].toInt() and 255
    }

    override fun read(destination: ByteArray, start: Int, length: Int): Int {
        if (length == 0) return 0
        refill()
        val count = minOf(length, size - offset)
        buffer.copyInto(destination, start, offset, offset + count)
        offset += count
        return count
    }
}

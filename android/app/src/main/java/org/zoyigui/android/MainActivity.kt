package org.zoyigui.android

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.hoho.android.usbserial.driver.CdcAcmSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val permissionAction = "org.zoyigui.android.USB_PERMISSION"
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var usb: UsbManager
    private lateinit var status: TextView
    private lateinit var button: Button
    private lateinit var plot: ScopeView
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
            text = "Plug in the meter and enable USB Remote."
        }
        button = Button(this).apply {
            text = "Connect"
            setOnClickListener { if (activeDevice == null) connect() else reset("Disconnected") }
        }
        plot = ScopeView(this)
        val padding = (16 * resources.displayMetrics.density).toInt()
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
            addView(status, MATCH_PARENT, WRAP_CONTENT)
            addView(button, MATCH_PARENT, WRAP_CONTENT)
            addView(plot, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        })
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, IntentFilter(permissionAction), RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(receiver, IntentFilter(permissionAction))
        }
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
        button.isEnabled = true
        button.text = "Connect"
        status.text = message
        plot.show(emptyList())
    }

    private fun start(driver: CdcAcmSerialDriver) {
        button.isEnabled = true
        val session = ++generation
        worker.execute {
            try {
                stream(driver, session)
            } catch (failure: Exception) {
                publish(session) { reset(failure.message ?: "USB connection failed") }
            }
        }
    }

    private fun stream(driver: CdcAcmSerialDriver, session: Int) {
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
            send("WAV:MODE RAW")
            send("WAV:FORM BYTE")
            send("WAV:POIN 1000")

            while (generation == session) {
                send("WAV:FRAM?")
                val frame = reader.frame()
                publish(session) {
                    if (frame != null) plot.show(frame)
                    status.text = if (frame == null) "$identity\nWaiting for a capture…" else identity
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
        super.onDestroy()
    }
}

private class SerialInput(
    private val port: UsbSerialPort,
    private val active: () -> Boolean,
) : InputStream() {
    private val buffer = ByteArray(16_384)
    private var offset = 0
    private var size = 0

    fun discardPending() {
        repeat(8) { if (port.read(buffer, 20) == 0) return }
    }

    private fun refill() {
        if (offset < size) return
        val deadline = SystemClock.elapsedRealtime() + 3000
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

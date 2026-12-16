package app.maxus9.dash

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.maxus9.dash.core.Board
import app.maxus9.dash.core.ClearPermit
import app.maxus9.dash.core.ClearReport
import app.maxus9.dash.core.DemoLink
import app.maxus9.dash.core.DtcClearer
import app.maxus9.dash.core.DtcReader
import app.maxus9.dash.core.DtcScan
import app.maxus9.dash.core.Elm327
import app.maxus9.dash.core.Link
import app.maxus9.dash.core.LiveReader
import app.maxus9.dash.core.Snapshot
import java.io.IOException
import java.util.UUID

enum class Phase { CONNECTING, WAITING, CAR_SILENT, LIVE }

/**
 * Owns the adapter link while the screen is visible. One worker thread per
 * [start]; [stop] closes the socket, so the adapter is free for other devices.
 * Callbacks arrive on the main thread, and never after [stop].
 */
class ObdSession(
    private val onPhase: (Phase, Int) -> Unit,
    private val onSnapshot: (Snapshot) -> Unit,
    private val onScanStep: (String) -> Unit,
    private val onScanDone: (DtcScan?) -> Unit,
    private val onClearDone: (ClearReport?) -> Unit,
    private val log: (String) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var run: Run? = null
    /** What to read. The worker notices a change within 50 ms. */
    @Volatile var board = Board.MAIN
    private var lastThread: Thread? = null      // kept after stop(), so a restart waits for it

    /** [device] null = demo mode, which never touches Bluetooth. */
    fun start(device: BluetoothDevice?) {
        stop()
        run = Run(device, lastThread).also { lastThread = it.thread; it.thread.start() }
    }

    fun stop() {
        run?.cancel()
        run = null
    }

    /** Queues one code scan; live reading pauses meanwhile. False if not connected. */
    fun scan(): Boolean = run?.requestScan() ?: false

    /** Queues one clear. A lost link drops it: it is never sent on a new one. */
    fun clear(permits: List<ClearPermit>): Boolean = run?.requestClear(permits) ?: false

    private inner class Run(private val device: BluetoothDevice?, private val previous: Thread?) {
        @Volatile private var cancelled = false
        @Volatile private var socket: BluetoothSocket? = null
        @Volatile private var ready = false        // adapter initialised on this link
        @Volatile private var scanWanted = false
        @Volatile private var clearWanted: List<ClearPermit>? = null
        val thread = Thread(::loop, "obd")

        fun requestScan(): Boolean {
            if (ready) scanWanted = true
            return ready
        }

        fun requestClear(permits: List<ClearPermit>): Boolean {
            if (ready) clearWanted = permits
            return ready
        }

        fun cancel() {
            cancelled = true
            closeSocket()
            thread.interrupt()
        }

        private fun closeSocket() {
            try { socket?.close() } catch (_: IOException) {}
        }

        private fun post(block: () -> Unit) { main.post { if (!cancelled) block() } }
        private fun phase(p: Phase, seconds: Int = 0) = post { onPhase(p, seconds) }

        private fun loop() {
            try {
                previous?.join(5000)               // the adapter takes one client only
                var failures = 0
                while (!cancelled) {
                    phase(Phase.CONNECTING)
                    try {
                        val link = if (device == null) DemoLink() else connect(device)
                        read(link) { failures = 0 }
                    } catch (e: IOException) {
                        if (!cancelled) log("link: ${e.message}")
                    } catch (e: SecurityException) {
                        log("permission: ${e.message}")
                    } finally {
                        ready = false
                        closeSocket()
                    }
                    if (cancelled) return
                    if (scanWanted) { scanWanted = false; post { onScanDone(null) } }
                    if (clearWanted != null) { clearWanted = null; post { onClearDone(null) } }
                    val pause = BACKOFF[minOf(failures++, BACKOFF.size - 1)]
                    for (left in pause downTo 1) { phase(Phase.WAITING, left); Thread.sleep(1000) }
                }
            } catch (_: InterruptedException) {
                // stop() was called
            } finally {
                closeSocket()
            }
        }

        @SuppressLint("MissingPermission")         // checked by MainActivity before start()
        private fun connect(dev: BluetoothDevice): Link {
            var s = open(dev.createRfcommSocketToServiceRecord(SPP))
            try {
                s.connect()
            } catch (e: IOException) {
                if (cancelled) throw e
                log("secure SPP: ${e.message}; trying insecure")
                closeSocket()
                s = open(dev.createInsecureRfcommSocketToServiceRecord(SPP))
                s.connect()
            }
            log("SPP connected")
            return BtLink(s)
        }

        private fun open(s: BluetoothSocket): BluetoothSocket {
            socket = s
            if (cancelled) { closeSocket(); throw IOException("stopped") }
            return s
        }

        private fun read(link: Link, onLive: () -> Unit) {
            val elm = Elm327(link, log, SystemClock::elapsedRealtime)
            elm.init()
            val live = LiveReader(elm, SystemClock::elapsedRealtime)
            ready = true
            while (!cancelled) {
                if (scanWanted) {
                    val result = DtcReader(elm).scan { step -> post { onScanStep(step) } }
                    scanWanted = false
                    post { onScanDone(result) }
                }
                clearWanted?.let { permits ->
                    val report = DtcClearer(elm).run(permits) { step -> post { onScanStep(step) } }
                    clearWanted = null
                    post { onClearDone(report) }
                }
                val shown = board
                val ok = live.cycle(shown)
                val snap = live.snapshot()
                if (ok > 0) onLive()
                phase(if (ok > 0) Phase.LIVE else Phase.CAR_SILENT)
                post { onSnapshot(snap) }
                // Ask a sleeping car rarely: it may be off with the box still on.
                val pause = if (ok == 0 || shown == Board.IDLE) 5000 else if (device == null) 300 else 50
                val until = SystemClock.elapsedRealtime() + pause
                while (!scanWanted && clearWanted == null && board == shown &&
                    SystemClock.elapsedRealtime() < until) Thread.sleep(50)
            }
        }
    }

    private class BtLink(private val s: BluetoothSocket) : Link {
        private val input = s.inputStream
        private val output = s.outputStream
        private val buf = ByteArray(1024)
        override fun write(s: String) { output.write(s.toByteArray(Charsets.US_ASCII)); output.flush() }
        override fun poll(): String {
            if (input.available() <= 0) return ""
            val n = input.read(buf)
            if (n < 0) throw IOException("closed by adapter")
            return String(buf, 0, n, Charsets.ISO_8859_1)
        }
        override fun close() = s.close()
    }

    companion object {
        private val SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private val BACKOFF = intArrayOf(5, 10, 20, 30)

        @SuppressLint("MissingPermission")
        fun paired(adapter: BluetoothAdapter): List<BluetoothDevice> =
            adapter.bondedDevices.orEmpty().sortedBy { it.name ?: "" }
    }
}

package app.maxus9.dash

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.maxus9.dash.core.BleLink
import app.maxus9.dash.core.Board
import app.maxus9.dash.core.CarCheck
import app.maxus9.dash.core.CarFind
import app.maxus9.dash.core.CarFinder
import app.maxus9.dash.core.CarProfile
import app.maxus9.dash.core.ClearPermit
import app.maxus9.dash.core.ClearReport
import app.maxus9.dash.core.Dtc
import app.maxus9.dash.core.DtcClearer
import app.maxus9.dash.core.DtcReader
import app.maxus9.dash.core.DtcScan
import app.maxus9.dash.core.DriveLog
import app.maxus9.dash.core.Elm327
import app.maxus9.dash.core.Extremes
import app.maxus9.dash.core.FreezeReader
import app.maxus9.dash.core.FreezeReply
import app.maxus9.dash.core.Identity
import app.maxus9.dash.core.KitLog
import app.maxus9.dash.core.Link
import app.maxus9.dash.core.LiveReader
import app.maxus9.dash.core.Retry
import app.maxus9.dash.core.Snapshot
import app.maxus9.dash.core.UnknownAdapterException
import app.maxus9.dash.core.Watcher
import java.io.Closeable
import java.io.IOException
import java.util.UUID

/**
 * [OTHER_CAR]: not the chosen model, so nothing is read. [UNSURE]:
 * reading, but the car did not name its model.
 * [UNKNOWN_ADAPTER], [NOT_ELM]: a BLE device the app cannot talk to, it stops trying.
 */
enum class Phase { CONNECTING, WAITING, UNKNOWN_ADAPTER, NOT_ELM, CAR_SILENT, OTHER_CAR, UNSURE, LIVE, NO_PROFILE }

/** The chosen adapter and how to reach it. */
class Dongle(val device: BluetoothDevice, val ble: Boolean, val name: String? = null)

/**
 * Owns the adapter link while the screen is visible. One worker thread per
 * [start]; [stop] closes the socket, so the adapter is free for other devices.
 * Callbacks arrive on the main thread, and never after [stop].
 */
class ObdSession(
    private val app: Context,
    private val onPhase: (Phase, Int) -> Unit,
    private val onSnapshot: (Snapshot) -> Unit,
    private val onScanStep: (String) -> Unit,
    private val onScanDone: (DtcScan?) -> Unit,
    private val onClearDone: (ClearReport?) -> Unit,
    private val onFreezeDone: (List<FreezeReply>?) -> Unit,
    private val log: (String) -> Unit,
) {
    /** One request from a button. [work] runs on the worker, what it returns on the main thread. */
    private class Job(val work: (Elm327, CarProfile, (String) -> Unit) -> (() -> Unit), val lost: () -> Unit)

    /** Every 12 V reading of the test board goes through here, even between snapshots. */
    val extremes = Extremes()
    private val main = Handler(Looper.getMainLooper())
    private var run: Run? = null
    /** What to read. The worker notices a change within 50 ms. */
    @Volatile var board = Board.MAIN
    /** No screen shows values: read only what the energy history needs (see [LiveReader.recordOnly]). */
    @Volatile var recordOnly = false
    /** The distance per motor turn is still being learned, so the odometer is still read in [recordOnly]. */
    @Volatile var learning = true
    /** The car screen shows the charge, so [recordOnly] also reads it now and then (see [LiveReader.carShown]). */
    @Volatile var carShown = false
    /** Whether the car on this connection is the chosen model. */
    @Volatile var identity = Identity.ASKING; private set
    /** Service numbers of a BLE device the app does not know, for the Link page. */
    @Volatile var unknownServices = emptyList<String>(); private set
    private val seek = BleSeek(app, log)
    /** The chosen BLE adapter was not found, but one with its name was, at another address. */
    val elsewhere get() = ble && seek.elsewhere
    private var ble = false
    /** BLE adapters that answered like an ELM327 since the app was opened. */
    private val proven: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private var lastThread: Thread? = null      // kept after stop(), so a restart waits for it

    fun start(dongle: Dongle, car: CarProfile) {
        stop()
        unknownServices = emptyList()
        ble = dongle.ble
        run = Run(dongle, car, lastThread).also { lastThread = it.thread; it.thread.start() }
    }

    fun stop() {
        run?.cancel()
        run = null
        identity = Identity.ASKING
    }

    /** Queues one code scan; live reading pauses meanwhile. False if not connected. */
    fun scan(): Boolean = submit(Job({ elm, car, step ->
        // Another model would not understand the questions for this one.
        val r = DtcReader(elm, if (identity == Identity.OTHER) emptyList() else car.ecus).scan(step)
        ({ onScanDone(r) })
    }, { onScanDone(null) }))

    /** Queues one clear. A lost link drops it: it is never sent on a new one. */
    fun clear(permits: List<ClearPermit>): Boolean = submit(Job({ elm, car, step ->
        val r = DtcClearer(elm, car).run(permits, step)
        ({ onClearDone(r) })
    }, { onClearDone(null) }))

    /** Asks which model the car is, with each profile's own identify read. False if not connected. */
    fun detect(cars: List<CarProfile>, done: (CarFind?) -> Unit): Boolean = submit(Job({ elm, _, _ ->
        val r = CarFinder(cars).find(elm)
        ({ done(r) })
    }, { done(null) }))

    /** Reads what one ECU stored with one code. */
    fun freeze(ecu: String, dtc: Dtc): Boolean = submit(Job({ elm, _, _ ->
        val r = FreezeReader(elm).read(ecu, dtc)
        ({ onFreezeDone(r) })
    }, { onFreezeDone(null) }))

    /** Gets every command and reply while a field kit file is open. Set it before [field] or [drive]. */
    @Volatile var kit: KitLog? = null
    /** Read beside the live values while a drive is recorded. */
    @Volatile var drive: DriveLog? = null
    /** Read instead of the live values while it is set: [Watch] or [StdWatch]. */
    @Volatile var watch: Watcher? = null

    /** Queues a run of the field kit. [done] gets null when the link was lost. */
    fun <T> field(work: (Elm327, CarProfile, (String) -> Unit) -> T, done: (T?) -> Unit): Boolean = submit(Job({ elm, car, step ->
        val r = work(elm, car, step)
        ({ done(r) })
    }, { done(null) }))

    /** An ELM327 is connected and answers. */
    val ready get() = run?.ready ?: false

    private fun submit(job: Job): Boolean = run?.submit(job) ?: false

    private inner class Run(private val dongle: Dongle, private val car: CarProfile, private val previous: Thread?) {
        @Volatile private var cancelled = false
        @Volatile private var socket: Closeable? = null
        @Volatile var ready = false; private set   // adapter initialised on this link
        @Volatile private var job: Job? = null
        val thread = Thread(::loop, "obd")

        /** One at a time. False if not connected or still busy. */
        fun submit(j: Job): Boolean {
            if (!ready || job != null) return false
            job = j
            return true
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
                val retry = Retry(dongle.ble, dongle.device.address in proven)
                while (!cancelled) {
                    phase(Phase.CONNECTING)
                    var linked = false
                    try {
                        val link = if (dongle.ble) connectBle(dongle) else connect(dongle.device)
                        linked = true
                        read(link, retry)
                    } catch (e: UnknownAdapterException) {
                        log("link: ${e.message}")
                        // An adapter that worked before did not list all its services this time.
                        if (!retry.proven) {
                            if (!cancelled) unknownServices = e.services
                            phase(Phase.UNKNOWN_ADAPTER)
                            return
                        }
                    } catch (e: IOException) {
                        if (!cancelled) log("link: ${e.message}")
                        if (retry.givesUp(linked, ready)) { phase(Phase.NOT_ELM); return }
                    } catch (e: SecurityException) {
                        log("permission: ${e.message}")
                    } finally {
                        ready = false
                        closeSocket()
                    }
                    if (cancelled) return
                    job?.let { job = null; post(it.lost) }
                    for (left in retry.pause() downTo 1) { phase(Phase.WAITING, left); Thread.sleep(1000) }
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

        /** Not found is no reason to give up: some adapters are silent but still take a connection. */
        private fun connectBle(d: Dongle): Link {
            // No search while no screen is shown: the app does not look for the adapter in the
            // background (Android also limits scans then). The known address is tried as it is.
            val seen = if (recordOnly) null else seek.find(d.device.address, d.name)
            if (seen != null) Thread.sleep(SETTLE_MS)
            return open(BleLink(GattRadio(app, seen ?: d.device), log)).open()
        }

        /** Known to [cancel] before it connects, so Stop also ends a connection that hangs. */
        private fun <T : Closeable> open(s: T): T {
            socket = s
            if (cancelled) { closeSocket(); throw IOException("stopped") }
            return s
        }

        private fun read(link: Link, retry: Retry) {
            val elm = Elm327(link, { line -> log(line); kit?.tap(line) }, SystemClock::elapsedRealtime)
            elm.init()
            val live = LiveReader(elm, car, SystemClock::elapsedRealtime, extremes::add)
            val check = CarCheck(elm, car)
            ready = true
            retry.answered()
            if (dongle.ble) proven += dongle.device.address
            while (!cancelled) {
                job?.let { j ->
                    val done = j.work(elm, car) { step -> post { onScanStep(step) } }
                    job = null
                    post(done)
                }
                val shown = board
                val record = recordOnly
                live.recordOnly = record
                live.learning = learning
                live.carShown = carShown
                val begun = SystemClock.elapsedRealtime()
                val watching = watch
                if (watching != null) {
                    val got = watching.round(elm)
                    if (got > 0) retry.live()
                    phase(if (got > 0) Phase.LIVE else Phase.CAR_SILENT)
                    val until = begun + watching.every
                    while (job == null && watch === watching) {
                        val left = until - SystemClock.elapsedRealtime()
                        if (left <= 0) break
                        Thread.sleep(minOf(50L, left))
                    }
                    continue
                }
                if (car.generic) {
                    // No values to read and no model to ask for. A drive log still records what was found.
                    retry.live()
                    identity = Identity.UNKNOWN
                    drive?.round(elm)
                    phase(Phase.NO_PROFILE)
                    val until = begun + 2_000L
                    while (job == null && watch == null) {
                        val left = until - SystemClock.elapsedRealtime()
                        if (left <= 0) break
                        Thread.sleep(minOf(50L, left))
                    }
                    continue
                }
                val who = check.ask()
                if (who == Identity.OTHER) retry.live()
                val ok = if (who == Identity.OTHER) 0 else live.cycle(shown)
                // Another model shows nothing, but its raw answers are worth even more.
                val recording = drive?.takeIf { ok > 0 || who == Identity.OTHER }?.also { it.round(elm) } != null
                val snap = live.snapshot()
                if (ok > 0) { retry.live(); check.answered() }
                if (!cancelled) identity = check.result
                phase(when {
                    who == Identity.OTHER -> Phase.OTHER_CAR
                    ok == 0 -> Phase.CAR_SILENT
                    check.result == Identity.UNKNOWN -> Phase.UNSURE
                    else -> Phase.LIVE
                })
                post { onSnapshot(snap) }
                // Ask a sleeping car rarely: it may be off with the box still on.
                // The test board keeps watching: the adapter's own voltage still works.
                val ended = SystemClock.elapsedRealtime()
                val until = if (ok == 0 && !recording && (shown != Board.TEST || who == Identity.OTHER)) ended + 5000
                    // A drive log keeps the pace it had before the overview slowed down.
                    else maxOf(begun + live.nextRoundMs(shown).let { if (recording) minOf(it, 2_000L) else it }, ended + 50)
                while (job == null && board == shown && recordOnly == record && watch == null) {
                    val left = until - SystemClock.elapsedRealtime()
                    if (left <= 0) break
                    Thread.sleep(minOf(50L, left))
                }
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
        private const val SETTLE_MS = 200L          // between the end of a search and the connection

        @SuppressLint("MissingPermission")
        fun paired(adapter: BluetoothAdapter): List<BluetoothDevice> =
            adapter.bondedDevices.orEmpty().sortedBy { it.name ?: "" }
    }
}

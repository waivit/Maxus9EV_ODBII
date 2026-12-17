package app.maxus9.dash.core

import java.io.Closeable
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** One characteristic of a BLE device, with what it says it can do. [uuid] in capitals. */
class BleChar(val uuid: String, val notifies: Boolean, val writes: Boolean)
class BleService(val uuid: String, val chars: List<BleChar>)

/** Where a BLE adapter takes commands ([tx]) and sends replies ([rx]). They can be the same. */
class BleChannel(val service: String, val rx: String, val tx: String)

/**
 * BLE has no serial port, so every maker builds one from a service of its own. The list
 * comes from other projects and is not confirmed with a real adapter yet
 * (docs/findings/19-ble-adapters.md).
 */
object BleUart {
    private fun short(id: String) = "0000$id-0000-1000-8000-00805F9B34FB"
    private val KNOWN = listOf(short("18F0"), short("FFF0"), short("FFE0"), "E7810A71-73AE-499D-8C15-FAA9AEF0C3F2")

    /**
     * Null when no known service is there. Nothing is ever written to an unknown one: it
     * could be the way to load new firmware. The two directions are told apart by what they
     * can do, not by their number, because some adapters have the numbers the other way round.
     */
    fun pick(services: List<BleService>): BleChannel? {
        for (id in KNOWN) for (s in services.filter { it.uuid == id }) {
            val rx = s.chars.filter { it.notifies }.minByOrNull { it.writes } ?: continue
            val tx = s.chars.filter { it.writes }.minByOrNull { if (it === rx) 2 else if (it.notifies) 1 else 0 } ?: continue
            return BleChannel(s.uuid, rx.uuid, tx.uuid)
        }
        return null
    }

    /** "18F0" for a standard number, the whole UUID otherwise. */
    fun name(uuid: String) = if (uuid == short(uuid.substring(4, 8))) uuid.substring(4, 8) else uuid
}

/** The adapter is connected but has no service the app knows. */
class UnknownAdapterException(val services: List<String>) :
    IOException("no known BLE service: " + services.joinToString(" "))

/**
 * The radio. Each call only starts something, the answer comes to [BleEvents], on any
 * thread. False = it could not even be started.
 */
interface BleRadio {
    fun connect(events: BleEvents): Boolean
    fun requestMtu(size: Int): Boolean
    fun discover(): Boolean
    fun services(): List<BleService>
    fun listen(channel: BleChannel): Boolean
    fun send(channel: BleChannel, part: ByteArray): Boolean
    /** Can be called more than once and from any thread. */
    fun close()
}

interface BleEvents {
    fun connected()
    fun mtu(size: Int)
    fun discovered()
    fun listening()
    fun sent()
    fun received(bytes: ByteArray)
    /** Final: the connection is gone or a step failed. */
    fun lost(why: String)
}

/** Makes a serial link out of a BLE adapter. One worker thread uses it, [close] may come from another. */
class BleLink(private val radio: BleRadio, private val log: (String) -> Unit = {}) : Link, BleEvents, Closeable {
    private enum class Step { CONNECTED, MTU, DISCOVERED, LISTENING, SENT, LOST }

    private val steps = LinkedBlockingQueue<Step>()
    private val inbox = StringBuilder()
    @Volatile private var lost: String? = null
    @Volatile private var part = SMALLEST
    private lateinit var channel: BleChannel

    /** Blocks until commands can be sent. Throws [IOException], after closing the radio. */
    fun open(): BleLink {
        try {
            run("connect", Step.CONNECTED, 15_000) { radio.connect(this) }
            // Only makes it faster, so an adapter may refuse or ignore it.
            if (radio.requestMtu(247)) await(Step.MTU, 3_000)
            run("discover", Step.DISCOVERED, 10_000) { radio.discover() }
            val services = radio.services()
            log("BLE services: " + services.joinToString(" ") { BleUart.name(it.uuid) })
            channel = BleUart.pick(services) ?: throw UnknownAdapterException(services.map { BleUart.name(it.uuid) })
            run("listen", Step.LISTENING, 5_000) { radio.listen(channel) }
            log("BLE connected: ${BleUart.name(channel.service)}, $part bytes at a time")
            return this
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    private fun run(what: String, step: Step, ms: Long, start: () -> Boolean) {
        lost?.let { throw IOException(it) }
        if (!start()) throw IOException("BLE $what could not be started")
        if (!await(step, ms)) throw IOException("BLE $what: no answer")
    }

    /** False when the time is up. Answers to a step that was given up are skipped. */
    private fun await(step: Step, ms: Long): Boolean {
        val end = System.nanoTime() + ms * 1_000_000
        while (true) {
            val got = steps.poll(maxOf(0, end - System.nanoTime()), TimeUnit.NANOSECONDS)
            lost?.let { throw IOException(it) }
            if (got == null) return false
            if (got == step) return true
        }
    }

    /** Each part must have left before the next one, or the radio drops it. Nothing is sent twice. */
    override fun write(s: String) {
        val bytes = s.toByteArray(Charsets.US_ASCII)
        for (i in bytes.indices step part) {
            steps.clear()
            val piece = bytes.copyOfRange(i, minOf(i + part, bytes.size))
            try {
                run("write", Step.SENT, 3_000) { radio.send(channel, piece) }
            } catch (e: IOException) {
                close()                            // half a command may be waiting in the adapter
                throw e
            }
        }
    }

    override fun poll(): String {
        synchronized(inbox) {
            if (inbox.isNotEmpty()) return inbox.toString().also { inbox.setLength(0) }
        }
        lost?.let { throw IOException(it) }
        return ""
    }

    override fun close() { lost("closed"); radio.close() }

    override fun connected() { steps.offer(Step.CONNECTED) }
    override fun mtu(size: Int) { part = (size - 3).coerceIn(SMALLEST, 244); steps.offer(Step.MTU) }
    override fun discovered() { steps.offer(Step.DISCOVERED) }
    override fun listening() { steps.offer(Step.LISTENING) }
    override fun sent() { steps.offer(Step.SENT) }
    override fun received(bytes: ByteArray) { synchronized(inbox) { inbox.append(String(bytes, Charsets.ISO_8859_1)) } }
    override fun lost(why: String) {
        if (lost == null) lost = why
        steps.offer(Step.LOST)
    }

    private companion object { const val SMALLEST = 20 }
}

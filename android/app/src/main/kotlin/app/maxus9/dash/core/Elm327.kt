package app.maxus9.dash.core

import java.io.IOException

/** Byte link to the adapter: Bluetooth in the app, a pretend car in the tests. */
interface Link {
    @Throws(IOException::class) fun write(s: String)
    /** Whatever has arrived, possibly empty. Must not block. */
    @Throws(IOException::class) fun poll(): String
    fun close()
}

class BlockedCommandException(cmd: String) : IllegalArgumentException("BLOCKED: $cmd")

/**
 * The only path to the car. Single-threaded: one command at a time, and each
 * one must pass [SafetyGate] before it is written. The single exception is
 * [clear], which needs a one-time [ClearPermit].
 */
class Elm327(
    private val link: Link,
    private val log: (String) -> Unit = {},
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
) {
    private var header = ""
    private var silent = 0

    /** Reply text with CR turned into spaces, or null if no prompt arrived. */
    fun command(cmd: String, timeoutMs: Long = 2000): String? {
        if (!SafetyGate.allowed(cmd)) {
            log("BLOCKED $cmd")
            throw BlockedCommandException(cmd)
        }
        return exchange(cmd, timeoutMs)
    }

    /** Writes without checking. Only [command] and [clear] may call it. */
    private fun exchange(cmd: String, timeoutMs: Long): String? {
        link.poll()                                  // drop any late reply
        link.write(cmd + "\r")
        val sb = StringBuilder()
        val end = clock() + timeoutMs
        while (clock() < end) {
            val got = link.poll()
            if (got.isEmpty()) { sleep(5); continue }
            sb.append(got)
            if ('>' in got) {
                silent = 0
                val text = sb.filter { it != '>' }
                    .map { if (it in ' '..'~') it else ' ' }.joinToString("").trim()
                log("$cmd -> ${SafetyGate.scrubFrames(text)}")
                return text
            }
            if (sb.length > 16384) break              // not an ELM327 reply
        }
        log("$cmd -> [timeout]")
        // A dropped Bluetooth link does not always raise an error by itself.
        if (++silent >= 3) throw IOException("ELM327 stopped answering")
        return null
    }

    internal fun now() = clock()
    internal fun pause(ms: Long) = sleep(ms)

    fun init() {
        command("ATZ", 5000)
        for (c in listOf("ATE0", "ATL0", "ATS0", "ATH1", "ATAT2", "ATST96", "ATSP6")) {
            if (command(c)?.contains("OK") != true) throw IOException("ELM327 init failed at $c")
        }
        header = ""
    }

    /** Sends [cmd] to one ECU and returns the reply text, or null. */
    fun request(hdr: String, cmd: String, timeoutMs: Long = 2000): String? {
        if (hdr != header && !address(hdr)) return null
        return command(cmd, timeoutMs)
    }

    /** Never send a request while the adapter may hold another header. */
    private fun address(hdr: String): Boolean {
        header = ""
        if (command("ATSH $hdr")?.contains("OK") != true) return false
        header = hdr
        return true
    }

    /**
     * Runs [block] with the longest fixed wait. The normal adaptive timing is
     * tuned for short live reads and can give up before a slow ECU answers.
     */
    fun <T> patiently(block: () -> T): T {
        command("ATAT0"); command("ATST FF")
        val r = block()
        command("ATAT2"); command("ATST 96")
        return r
    }

    /** Clears trouble codes: the only write in the app. Sent once, never retried. */
    fun clear(permit: ClearPermit): ClearStep {
        // Always set the header again: an adapter that reset itself would
        // otherwise send this to every ECU.
        if (!address(permit.ecu)) return DtcClearer.notSent(permit, "the ELM327 did not accept the address of this system")
        if (!permit.take(this)) {
            log("BLOCKED ${permit.request}")
            return DtcClearer.notSent(permit, "the confirmation expired, or the app reconnected after the scan · scan again")
        }
        return DtcClearer.judge(permit, exchange(permit.request, 8000))
    }

    /** Supply voltage the adapter measures at the OBD plug. Nothing goes to the car. */
    fun supplyVolts(): Double? = command("ATRV")?.let { VOLTS.find(it)?.groupValues?.get(1)?.toDoubleOrNull() }
        ?.takeIf { it in 5.0..20.0 }

    /** Service 22 read. Null unless the ECU answered this exact DID. */
    fun read22(hdr: String, did: String): IntArray? {
        val text = request(hdr, "22 ${did.take(2)} ${did.drop(2)}") ?: return null
        val r = Uds.parse22(text) ?: return null
        if (r.did != did) return null
        SafetyGate.scrubVin(r.data)
        return r.data
    }

    private companion object { val VOLTS = Regex("(\\d{1,2}\\.\\d)") }
}

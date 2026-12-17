package app.maxus9.dash.core

import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * The right to send one clear command, once, to one ECU. [SafetyGate] keeps
 * refusing `14`; [Elm327.clear] accepts nothing but this. A permit only comes
 * from a recent, complete scan on the same connection.
 */
class ClearPermit private constructor(
    val ecu: String, val request: String, private val elm: Elm327, private val expires: Long,
) {
    private val used = AtomicBoolean(false)

    /** True once, and only for the connection that made the scan. */
    internal fun take(by: Elm327): Boolean =
        by === elm && by.now() <= expires && used.compareAndSet(false, true)

    companion object {
        const val SCAN_AGE = 300_000L
        const val LIFE = 30_000L

        /** [dtc] null = every code in [ecu]. Null when the scan does not justify it. */
        fun issue(scan: DtcScan, ecu: String, dtc: Dtc?): ClearPermit? {
            val now = scan.elm.now()
            if (now - scan.at > SCAN_AGE) return null
            val found = scan.clearable.singleOrNull { it.ecu == ecu } ?: return null
            if (dtc != null && found.codes.none { it === dtc && it.isProblem }) return null
            val group = if (dtc == null) "FF FF FF" else dtc.bytes ?: return null
            val request = "14 $group"
            if (!SHAPE.matches(request)) return null
            return ClearPermit(ecu, request, scan.elm, now + LIFE)
        }

        private val SHAPE = Regex("14( [0-9A-F]{2}){3}")
    }
}

enum class ClearResult { ACCEPTED, REFUSED, UNKNOWN, NOT_SENT }

/** What happened to one clear command. [raw] is the reply, or why it was not sent. */
class ClearStep(val ecu: String, val request: String, val result: ClearResult, val nrc: Int?, val raw: String)

enum class Fate { GONE, STILL, UNKNOWN, NOT_SENT }

/** [after] is the scan made after clearing, null when nothing was sent. */
class ClearReport(val steps: List<ClearStep>, val after: DtcScan?) {
    /** Judged by reading the codes again, not by the ECU's reply alone. */
    fun fate(ecu: String, dtc: Dtc): Fate {
        val step = steps.firstOrNull { it.ecu == ecu }
        if (step == null || step.result == ClearResult.NOT_SENT) return Fate.NOT_SENT
        val reply = after?.replies?.firstOrNull { it.ecu == ecu && it.answer == Answer.OK } ?: return Fate.UNKNOWN
        return when {
            reply.codes.any { it.code == dtc.code && it.isProblem } -> Fate.STILL
            step.result == ClearResult.REFUSED -> Fate.UNKNOWN
            else -> Fate.GONE
        }
    }
}

/** Sends each permit at most once, stops at the first failure, then scans again. */
class DtcClearer(private val elm: Elm327, private val car: CarProfile, private val sleep: (Long) -> Unit = { Thread.sleep(it) }) {
    fun run(permits: List<ClearPermit>, progress: (String) -> Unit = {}): ClearReport {
        otherCar()?.let { return ClearReport(listOf(notSent(permits.first(), it)), null) }
        val steps = mutableListOf<ClearStep>()
        for (p in permits) {
            progress("Clearing ${p.ecu}…")
            val step = one(p)
            steps += step
            if (step.result != ClearResult.ACCEPTED) break
        }
        if (steps.all { it.result == ClearResult.NOT_SENT }) return ClearReport(steps, null)
        progress("Giving the car time to store it, then reading again…")
        sleep(SETTLE)
        return ClearReport(steps, DtcReader(elm, car.ecus).scan { progress("Reading again: $it…") })
    }

    /**
     * Why this car must not be cleared, or null for a MAXUS 9. Fixed here and not read
     * from the profile, which cannot allow anything. The app is public, and
     * on another model the same request could erase something nobody has tested. The
     * motor controller names its software in the standard DID F194 ("MIFAMCU520").
     */
    private fun otherCar(): String? {
        if (!allowed(car)) return "clearing was never tested on this model"
        val id = elm.read22("7E3", "F194") ?: return "the car did not say which model it is"
        val name = id.map { it.toChar() }.joinToString("")
        return if ("MIFA" in name) null else "this is not a MAXUS 9 / MIFA 9, and clearing was only made for that car"
    }

    private fun one(p: ClearPermit): ClearStep {
        // Gear and road speed do not answer on this car, so motor speed is the check.
        val rpm = car[Pid.MOTOR_RPM]?.let { at -> elm.read22(at.ecu, at.did)?.let(at::decode) }
        if (rpm == null) return notSent(p, "the motor speed could not be read, so nothing proves the car is parked")
        if (abs(rpm) > STANDSTILL_RPM) return notSent(p, "the motor is turning, park the car first")
        return elm.patiently { elm.clear(p) }
    }

    companion object {
        private const val SETTLE = 3_000L
        /** The parked car was seen reading -1 rpm on 2026-12-16. */
        private const val STANDSTILL_RPM = 5.0

        /** Ids of the cars whose codes may be cleared. */
        private val CARS = setOf("maxus9")
        fun allowed(car: CarProfile) = car.id in CARS

        fun notSent(p: ClearPermit, why: String) = ClearStep(p.ecu, p.request, ClearResult.NOT_SENT, null, why)

        fun judge(p: ClearPermit, text: String?): ClearStep {
            val rx = Uds.replyId(p.ecu)
            val d = Uds.collect(text.orEmpty()).filter { it.id == rx }.map { it.data }
                .firstOrNull { it[0] == 0x54 || (it.size >= 3 && it[0] == 0x7F && it[1] == 0x14) }
            val (result, nrc) = when {
                d == null -> ClearResult.UNKNOWN to null      // includes "still working" (7F 14 78)
                d[0] == 0x54 -> ClearResult.ACCEPTED to null
                else -> ClearResult.REFUSED to d[2]
            }
            return ClearStep(p.ecu, p.request, result, nrc, text ?: "[timeout]")
        }

        fun explain(nrc: Int?): String = when (nrc) {
            0x11 -> "this system cannot clear codes this way"
            0x12, 0x13 -> "this system does not accept the request in this form"
            0x22 -> "the car does not allow it in its current state"
            0x31 -> "this system does not accept this code, it may not clear single codes"
            0x33 -> "needs to be unlocked with a workshop tool"
            0x7F -> "needs a workshop session"
            else -> "reason unknown"
        } + " (NRC %02X)".format(nrc ?: 0)
    }
}

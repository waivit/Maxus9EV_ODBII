package app.maxus9.dash.core

/**
 * Live values. Formulas match the confirmed table in firmware/poc6_report and
 * src/pids.py. Gear (B900) and vehicle speed (BA00, 000D) are left out on
 * purpose: they return nothing on this car (docs/findings/00-hypotheses.md).
 */
enum class Pid(
    val ecu: String, val did: String, val bytes: Int,
    val scale: Double, val offset: Double, val min: Double, val max: Double,
) {
    CURRENT("7E5", "B043", 2, 0.025, -1000.0, -1000.0, 1000.0),   // + = discharging (H5)
    PACK_V("7E5", "B042", 2, 0.25, 0.0, 100.0, 600.0),
    SOC("7E5", "B046", 2, 0.1, 0.0, 0.0, 100.0),
    SOH("7E5", "B061", 2, 0.01, 0.0, 0.0, 110.0),
    CELL_MAX("7E5", "B058", 2, 0.001, 0.0, 1.0, 5.0),
    CELL_MIN("7E5", "B059", 2, 0.001, 0.0, 1.0, 5.0),
    TEMP_HI("7E5", "B056", 1, 0.5, -40.0, -39.5, 87.0),
    TEMP_LO("7E5", "B057", 1, 0.5, -40.0, -39.5, 87.0),
    MOTOR_RPM("7E3", "B402", 2, 1.0, -32767.0, -25000.0, 25000.0),
    AUX_12V("7E3", "0112", 1, 1.0, 0.0, 1.0, 20.0);

    /** Null when the reply is short or outside the physical range. */
    fun decode(d: IntArray): Double? {
        if (d.size < bytes) return null
        var raw = 0
        for (i in 0 until bytes) raw = (raw shl 8) or d[i]
        return (raw * scale + offset).takeIf { it in min..max }
    }
}

/**
 * Copy of the latest values. Age is checked when a value is read, not when the
 * copy was made, so a stalled adapter cannot leave old numbers on the screen.
 */
class Snapshot(private val values: Map<Pid, Pair<Double, Long>>, private val clock: () -> Long) {
    private fun fresh(p: Pid, maxAge: Long) =
        values[p]?.takeIf { clock() - it.second <= maxAge }

    operator fun get(p: Pid): Double? = fresh(p, if (p in FAST) FAST_AGE else SLOW_AGE)?.first

    /** Pairs are only combined when they were read back to back. */
    private fun pair(a: Pid, b: Pid): Pair<Double, Double>? {
        val maxAge = if (a in FAST) FAST_AGE else SLOW_AGE
        val x = fresh(a, maxAge) ?: return null
        val y = fresh(b, maxAge) ?: return null
        return if (kotlin.math.abs(x.second - y.second) <= PAIR_GAP) x.first to y.first else null
    }

    /** + = the pack is supplying power, - = charging / regen. */
    val powerKw get() = pair(Pid.PACK_V, Pid.CURRENT)?.let { it.first * it.second / 1000 }
    val spreadMv get() = pair(Pid.CELL_MAX, Pid.CELL_MIN)
        ?.let { (it.first - it.second) * 1000 }?.takeIf { it >= -0.5 }
    val temps get() = pair(Pid.TEMP_LO, Pid.TEMP_HI)

    companion object {
        val FAST = setOf(Pid.CURRENT, Pid.PACK_V, Pid.MOTOR_RPM)
        const val FAST_AGE = 5_000L
        const val SLOW_AGE = 30_000L
        const val PAIR_GAP = 1_000L
    }
}

/** Reads fast values every cycle and one slow group per cycle, in rotation. */
class LiveReader(private val elm: Elm327, private val clock: () -> Long) {
    private val values = HashMap<Pid, Pair<Double, Long>>()
    private var turn = 0

    /** Returns how many values were read. 0 = the car answers nothing. */
    fun cycle(): Int {
        val slow = SLOW[turn++ % SLOW.size]
        // One header switch per ECU per cycle: all BMS reads, then the IMCU.
        val plan = listOf(Pid.CURRENT, Pid.PACK_V) + slow.filter { it.ecu == "7E5" } +
            Pid.MOTOR_RPM + slow.filter { it.ecu == "7E3" }
        var ok = 0
        for (p in plan) {
            val v = elm.read22(p.ecu, p.did)?.let(p::decode) ?: continue
            values[p] = v to clock()
            ok++
        }
        return ok
    }

    fun snapshot() = Snapshot(HashMap(values), clock)

    companion object {
        val SLOW = listOf(
            listOf(Pid.SOC, Pid.AUX_12V),
            listOf(Pid.CELL_MAX, Pid.CELL_MIN),
            listOf(Pid.TEMP_LO, Pid.TEMP_HI),
            listOf(Pid.SOH),
        )
    }
}

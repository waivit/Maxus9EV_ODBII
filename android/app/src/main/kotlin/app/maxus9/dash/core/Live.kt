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
    AUX_12V("7E3", "0112", 1, 1.0, 0.0, 1.0, 20.0),
    TORQUE("7E3", "B401", 2, 1.0, -32767.0, -5000.0, 5000.0),     // unit unknown
    MOTOR_TEMP("7E3", "B405", 1, 1.0, -40.0, -39.0, 200.0),
    REGEN("7E3", "B480", 1, 1.0, 0.0, 0.0, 2.0),                  // 0 Low, 1 Medium, 2 High (H3)
    ODOMETER("7E3", "E101", 3, 1.0, 0.0, 0.0, 2_000_000.0);

    /** Null when the reply is short or outside the physical range. */
    fun decode(d: IntArray): Double? {
        if (d.size < bytes) return null
        var raw = 0
        for (i in 0 until bytes) raw = (raw shl 8) or d[i]
        return (raw * scale + offset).takeIf { it in min..max }
    }
}

/**
 * One of the 12 battery modules: two voltages and two temperatures. The layout
 * and formulas come from the MG reference and are NOT confirmed on this car (H7).
 */
class Module(val v1: Double, val v2: Double, val t1: Double, val t2: Double) {
    companion object {
        val DIDS = listOf("B001", "B009", "B011", "B019", "B021", "B029",
            "B0A3", "B0AB", "B0B3", "B0BB", "B0C3", "B0CB")

        fun decode(d: IntArray): Module? {
            if (d.size < 6) return null
            fun volt(i: Int) = ((d[i] shl 8) or d[i + 1]) / 2000.0 + 1.0
            fun temp(i: Int) = d[i] * 0.5 - 40
            val m = Module(volt(0), volt(2), temp(4), temp(5))
            return m.takeIf { it.v1 in 1.5..5.0 && it.v2 in 1.5..5.0 && it.t1 in -39.5..87.0 && it.t2 in -39.5..87.0 }
        }
    }
}

/** What the screen shows, so only that is read. [IDLE] just proves the link is alive. */
enum class Board { MAIN, BATTERY, DRIVE, IDLE }

/** [extra] is the byte after the value: the cell number for CELL_MAX / CELL_MIN. */
class Reading(val value: Double, val at: Long, val extra: Int?)

/**
 * Copy of the latest values. Age is checked when a value is read, not when the
 * copy was made, so a stalled adapter cannot leave old numbers on the screen.
 */
class Snapshot(
    private val values: Map<Pid, Reading>,
    private val modules: Map<Int, Pair<Module, Long>>,
    private val clock: () -> Long,
) {
    private fun fresh(p: Pid, maxAge: Long) = values[p]?.takeIf { clock() - it.at <= maxAge }

    operator fun get(p: Pid): Double? = fresh(p, if (p in FAST) FAST_AGE else SLOW_AGE)?.value

    fun cellNumber(p: Pid): Int? = fresh(p, SLOW_AGE)?.extra

    /** [i] counts from 0 in the order of [Module.DIDS]. */
    fun module(i: Int): Module? = modules[i]?.takeIf { clock() - it.second <= SLOW_AGE }?.first

    /** Pairs are only combined when they were read back to back. */
    private fun pair(a: Pid, b: Pid): Pair<Double, Double>? {
        val maxAge = if (a in FAST) FAST_AGE else SLOW_AGE
        val x = fresh(a, maxAge) ?: return null
        val y = fresh(b, maxAge) ?: return null
        return if (kotlin.math.abs(x.at - y.at) <= PAIR_GAP) x.value to y.value else null
    }

    /** + = the pack is supplying power, - = charging / regen. */
    val powerKw get() = pair(Pid.PACK_V, Pid.CURRENT)?.let { it.first * it.second / 1000 }
    val spreadMv get() = pair(Pid.CELL_MAX, Pid.CELL_MIN)
        ?.let { (it.first - it.second) * 1000 }?.takeIf { it >= -0.5 }
    val temps get() = pair(Pid.TEMP_LO, Pid.TEMP_HI)

    companion object {
        val FAST = setOf(Pid.CURRENT, Pid.PACK_V, Pid.MOTOR_RPM, Pid.TORQUE)
        const val FAST_AGE = 5_000L
        const val SLOW_AGE = 30_000L
        const val PAIR_GAP = 1_000L
    }
}

/** Reads the fast values of one board every cycle and its slow ones in rotation. */
class LiveReader(private val elm: Elm327, private val clock: () -> Long) {
    private val values = HashMap<Pid, Reading>()
    private val modules = HashMap<Int, Pair<Module, Long>>()
    private var turn = 0
    private var nextModule = 0

    /** Returns how many values were read. 0 = the car answers nothing. */
    fun cycle(board: Board = Board.MAIN): Int {
        val slow = SLOW[board]?.let { it[turn++ % it.size] }.orEmpty()
        // One header switch per ECU per cycle: all BMS reads, then the IMCU.
        val plan = (ALWAYS.getValue(board) + slow).sortedByDescending { it.ecu }
        var ok = 0
        for (p in plan) {
            val d = elm.read22(p.ecu, p.did) ?: continue
            values[p] = Reading(p.decode(d) ?: continue, clock(), d.getOrNull(p.bytes))
            ok++
        }
        if (board == Board.BATTERY) repeat(MODULES_PER_CYCLE) {
            val i = nextModule++ % Module.DIDS.size
            elm.read22("7E5", Module.DIDS[i])?.let(Module::decode)?.let { modules[i] = it to clock(); ok++ }
        }
        return ok
    }

    fun snapshot() = Snapshot(HashMap(values), HashMap(modules), clock)

    companion object {
        private const val MODULES_PER_CYCLE = 3
        private val ALWAYS = mapOf(
            Board.MAIN to listOf(Pid.CURRENT, Pid.PACK_V, Pid.MOTOR_RPM),
            Board.BATTERY to listOf(Pid.CELL_MAX, Pid.CELL_MIN),
            Board.DRIVE to listOf(Pid.CURRENT, Pid.PACK_V, Pid.MOTOR_RPM, Pid.TORQUE),
            Board.IDLE to listOf(Pid.PACK_V),
        )
        val SLOW = mapOf(
            Board.MAIN to listOf(
                listOf(Pid.SOC, Pid.AUX_12V),
                listOf(Pid.CELL_MAX, Pid.CELL_MIN),
                listOf(Pid.TEMP_LO, Pid.TEMP_HI),
                listOf(Pid.SOH),
            ),
            Board.DRIVE to listOf(listOf(Pid.REGEN), listOf(Pid.MOTOR_TEMP), listOf(Pid.ODOMETER)),
        )
    }
}

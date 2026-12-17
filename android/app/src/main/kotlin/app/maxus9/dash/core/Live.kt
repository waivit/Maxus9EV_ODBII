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
    ODOMETER("7E3", "E101", 3, 1.0, 0.0, 0.0, 2_000_000.0),

    // Test board. From SAIC's MG4 live-data list, unconfirmed here (H13-H15, note 18).
    DCDC_V("7E4", "B021", 2, 0.125, 0.0, 0.0, 31.875),
    DCDC_A("7E4", "B022", 2, 1.0, 0.0, 0.0, 255.0),
    DCDC_W("7E4", "B023", 2, 1.0, 0.0, 0.0, 4095.0),
    DCDC_LOAD("7E4", "B025", 2, 0.25, 0.0, 0.0, 127.75),
    DCDC_TEMP("7E4", "B026", 2, 1.0, -40.0, -40.0, 213.0),
    DCDC_FLAGS("7E4", "B019", 4, 1.0, 0.0, 0.0, 4294967295.0),
    IMCU_12V("7E3", "B024", 1, 0.1, 0.0, 5.0, 20.0),
    INSULATION("7E5", "B045", 2, 0.5, 0.0, 0.0, 8191.5),
    /** Measured by the adapter itself (ATRV), not read from an ECU. */
    OBD_12V("", "", 0, 1.0, 0.0, 5.0, 20.0);

    /** Null when the reply is short or outside the physical range. */
    fun decode(d: IntArray): Double? {
        if (d.size < bytes) return null
        var raw = 0L
        for (i in 0 until bytes) raw = (raw shl 8) or d[i].toLong()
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

/** What the screen shows. Besides that only the values of the trip are read. [IDLE] shows no values. */
enum class Board { MAIN, BATTERY, DRIVE, TRIP, TEST, IDLE }

/** Lowest and highest of every 12 V reading, with clock times. Thread-safe. */
class Extremes(private val wall: () -> Long = System::currentTimeMillis) {
    class Range(val low: Double, val lowAt: Long, val high: Double, val highAt: Long)
    private val ranges = HashMap<Pid, Range>()

    @Synchronized fun add(p: Pid, v: Double) {
        if (p !in WATCHED) return
        val t = wall()
        val r = ranges[p] ?: Range(v, t, v, t)
        ranges[p] = Range(minOf(v, r.low), if (v < r.low) t else r.lowAt, maxOf(v, r.high), if (v > r.high) t else r.highAt)
    }

    @Synchronized operator fun get(p: Pid): Range? = ranges[p]
    @Synchronized fun reset() = ranges.clear()

    companion object { val WATCHED = listOf(Pid.DCDC_V, Pid.IMCU_12V, Pid.OBD_12V) }
}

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

    fun readAt(p: Pid): Long? = values[p]?.at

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

    val dashSoc get() = this[Pid.SOC]?.let(::DashSoc)
    /** + = the pack is supplying power, - = charging / regen. */
    val powerKw get() = pair(Pid.PACK_V, Pid.CURRENT)?.let { it.first * it.second / 1000 }
    val spreadMv get() = pair(Pid.CELL_MAX, Pid.CELL_MIN)
        ?.let { (it.first - it.second) * 1000 }?.takeIf { it >= -0.5 }
    val temps get() = pair(Pid.TEMP_LO, Pid.TEMP_HI)

    /** 12 V lost between the DC/DC and the IMCU: wiring and terminals. */
    val wiringDrop get() = pair(Pid.DCDC_V, Pid.IMCU_12V)?.let { it.first - it.second }

    /** False when volts x amps does not give the reported watts: then H13 is wrong. */
    val dcdcAddsUp: Boolean? get() {
        val (v, a) = pair(Pid.DCDC_V, Pid.DCDC_A) ?: return null
        val w = pair(Pid.DCDC_W, Pid.DCDC_V)?.first ?: return null
        return kotlin.math.abs(v * a - w) <= maxOf(60.0, 0.15 * w)
    }

    companion object {
        val FAST = setOf(Pid.CURRENT, Pid.PACK_V, Pid.MOTOR_RPM, Pid.TORQUE,
            Pid.DCDC_V, Pid.DCDC_A, Pid.DCDC_W, Pid.IMCU_12V, Pid.OBD_12V)
        const val FAST_AGE = 5_000L
        const val SLOW_AGE = 30_000L
        const val PAIR_GAP = 1_000L
    }
}

/** Reads the fast values of one board every cycle and its slow ones in rotation. */
class LiveReader(
    private val elm: Elm327, private val clock: () -> Long,
    private val sink: (Pid, Double) -> Unit = { _, _ -> },
) {
    private val values = HashMap<Pid, Reading>()
    private val modules = HashMap<Int, Pair<Module, Long>>()
    private var turn = 0
    private val asked = HashMap<Any, Long>()

    // Retain the last successful, back-to-back pair, never two partial attempts.
    private var mainPairAt: Long? = null
    private var skipped = 0
    private var packReadMs = 0L

    // Keep freed BMS slots as quiet time rather than starting the next poll sooner.
    // PACK_V has the same reply length and follows CURRENT on the same header.
    val quietMs get() = skipped * packReadMs

    /** True at most once per [every] ms. */
    private fun due(what: Any, every: Long): Boolean {
        val t = clock()
        if (asked[what]?.let { t - it < every } == true) return false
        asked[what] = t
        return true
    }

    /** Returns how many values were read. 0 = the car answers nothing. */
    fun cycle(board: Board = Board.MAIN): Int {
        skipped = 0
        val slow = SLOW[board]?.let { it[turn++ % it.size] }.orEmpty()
        // One header switch per ECU per cycle: all BMS reads, then the IMCU.
        val trip = if (board != Board.TEST || due("trip", TEST_TRIP_MS)) TRIP else emptyList()
        // Read last: it is compared with the motor turns counted so far.
        val odometer = if (due(Pid.ODOMETER, ODOMETER_MS)) listOf(Pid.ODOMETER) else emptyList()
        val plan = (slow + ALWAYS[board].orEmpty() + trip + odometer).sortedByDescending { it.ecu }
        var ok = 0
        var ecu = ""
        fun read(p: Pid): Boolean {
            val start = if (p == Pid.PACK_V) clock() else 0L
            val d = elm.read22(p.ecu, p.did) ?: return false
            store(p, p.decode(d) ?: return false, d.getOrNull(p.bytes))
            if (p == Pid.PACK_V) packReadMs = (clock() - start).coerceIn(0L, 100L)
            ok++
            return true
        }
        var highAt: Long? = null
        for (p in plan) {
            // Often, because a short 12 V dip is what the test board is for, and
            // this one works while the car is silent.
            if (board == Board.TEST && p.ecu != ecu) readSupply()
            ecu = p.ecu
            when (p) {
                Pid.SOH -> {
                    // Only thin existing SOH slots. A failed refresh leaves the old
                    // timestamp intact, so the very next SOH slot retries.
                    val last = values[p]
                    if (last != null && clock() - last.at < SOH_MS) skipped++ else read(p)
                }
                Pid.CELL_MAX -> {
                    mainPairAt = null
                    if (read(p)) highAt = values[p]?.at
                }
                Pid.CELL_MIN -> if (read(p) && highAt != null) {
                    val low = values.getValue(p)
                    if (low.at - highAt <= Snapshot.PAIR_GAP &&
                        values.getValue(Pid.CELL_MAX).value >= low.value) mainPairAt = highAt
                }
                else -> read(p)
            }
        }
        if (board == Board.TEST) readSupply()
        // Cells change slowly: a few per cycle, each again after some seconds. -1 = highest and lowest.
        if (board == Board.BATTERY) (-1 until Module.DIDS.size).sortedBy { asked[it] ?: Long.MIN_VALUE }
            .take(CELLS_PER_CYCLE).filter { due(it, CELLS_MS) }.forEach { i ->
                if (i < 0) {
                    // Reuse only on entry to Battery. Main always samples at full rate.
                    // Keep this slot occupied so the other 12 DIDs never advance.
                    val at = mainPairAt
                    mainPairAt = null
                    if (at != null && clock() - at in 0L..Snapshot.PAIR_GAP) {
                        asked[i] = at // next read is due from acquisition, not reuse
                        skipped += 2
                    } else {
                        read(Pid.CELL_MAX)
                        read(Pid.CELL_MIN)
                    }
                }
                else elm.read22("7E5", Module.DIDS[i])?.let(Module::decode)?.let { modules[i] = it to clock(); ok++ }
            }
        return ok
    }

    private fun readSupply() { elm.supplyVolts()?.let { store(Pid.OBD_12V, it, null) } }

    private fun store(p: Pid, v: Double, extra: Int?) {
        values[p] = Reading(v, clock(), extra)
        sink(p, v)
    }

    fun snapshot() = Snapshot(HashMap(values), HashMap(modules), clock)

    companion object {
        private const val SOH_MS = 15_000L
        private const val CELLS_PER_CYCLE = 4
        private const val CELLS_MS = 4_000L         // about 5 s with the time of a cycle
        private const val ODOMETER_MS = 3_000L      // often enough to see when a km is full
        private const val TEST_TRIP_MS = 2_000L     // the 12 V values come first there
        /** Needed on every board, so the trip has no holes. */
        private val TRIP = listOf(Pid.CURRENT, Pid.PACK_V, Pid.MOTOR_RPM)
        private val ALWAYS = mapOf(
            Board.DRIVE to listOf(Pid.TORQUE),
            // Volts last on the CCU, then the IMCU: the two that are compared.
            Board.TEST to listOf(Pid.DCDC_A, Pid.DCDC_W, Pid.DCDC_V, Pid.IMCU_12V),
        )
        val SLOW = mapOf(
            Board.MAIN to listOf(
                listOf(Pid.SOC, Pid.AUX_12V),
                listOf(Pid.CELL_MAX, Pid.CELL_MIN),
                listOf(Pid.TEMP_LO, Pid.TEMP_HI),
                listOf(Pid.SOH),
            ),
            Board.TEST to listOf(listOf(Pid.DCDC_LOAD, Pid.DCDC_TEMP), listOf(Pid.DCDC_FLAGS), listOf(Pid.INSULATION)),
            Board.DRIVE to listOf(listOf(Pid.REGEN), listOf(Pid.MOTOR_TEMP)),
        )
    }
}

/**
 * The charge as the dash shows it, estimated from the raw value of the BMS. Fitted
 * to four pairs read on one car: docs/findings/08-soc-b046-live.md.
 */
class DashSoc(val raw: Double) {
    val percent = Math.round(1.033 * raw + 2.0).toInt().coerceIn(0, 100)
    /** False outside the range that was compared with a dash. */
    val compared = raw in 45.0..76.0
}

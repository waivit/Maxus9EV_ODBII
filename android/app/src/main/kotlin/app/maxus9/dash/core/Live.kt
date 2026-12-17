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
    /** Both come in one reply, so the load on the pack moves them together and this stays steady. */
    val spreadMv get() = kotlin.math.abs(v2 - v1) * 1000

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
    fun module(i: Int): Module? = modules[i]?.takeIf { clock() - it.second <= MODULE_AGE }?.first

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
        const val MODULE_AGE = 75_000L              // read every 30 s
        const val PAIR_GAP = 1_000L
    }
}

/**
 * Reads the values of one board, each no more often than it needs. Every round
 * reads what the trip counts; [SLOW] says how often the rest is due. When a value
 * was last asked for is kept per value, so changing boards repeats nothing.
 */
class LiveReader(
    private val elm: Elm327, private val clock: () -> Long,
    private val sink: (Pid, Double) -> Unit = { _, _ -> },
) {
    private val values = HashMap<Pid, Reading>()
    private val modules = HashMap<Int, Pair<Module, Long>>()
    private var turn = 0
    /** Start of the round that last asked, by [Pid], module number or "trip". */
    private val asked = HashMap<Any, Long>()

    private fun due(what: Any, every: Long, at: Long) = asked[what]?.let { at - it >= every } ?: true

    private fun read(p: Pid): Boolean {
        val d = elm.read22(p.ecu, p.did) ?: return false
        store(p, p.decode(d) ?: return false, d.getOrNull(p.bytes))
        return true
    }

    /** Returns how many values were read. 0 = the car answers nothing. */
    fun cycle(board: Board = Board.MAIN): Int {
        if (board == Board.TEST) return testCycle()
        // Times count from the start of a round, so the time it takes does not add up.
        val start = clock()
        var ok = TRIP.count(::read)
        if (ok == 0) return 0                       // a sleeping car is not asked for the rest
        fun done(what: Any, every: Long, complete: Boolean) {
            asked[what] = if (complete) start else start - every + minOf(every, RETRY_MS)
        }
        for ((pids, every) in SLOW.getValue(board)) if (due(pids[0], every, start)) {
            val got = pids.count(::read)
            ok += got
            done(pids[0], every, got == pids.size)
        }
        if (board == Board.BATTERY) Module.DIDS.indices.filter { due(it, MODULE_MS, start) }
            .sortedBy { asked[it] ?: Long.MIN_VALUE }.take(MODULES_PER_ROUND).forEach { i ->
                val got = readModule(i)
                if (got) ok++
                done(i, MODULE_MS, got)
            }
        return ok
    }

    private fun readModule(i: Int): Boolean {
        val m = elm.read22("7E5", Module.DIDS[i])?.let(Module::decode) ?: return false
        modules[i] = m to clock()
        return true
    }

    /** The 12 V board reads without a pause: a short dip is what it is for. */
    private fun testCycle(): Int {
        fun now(what: Any, every: Long): Boolean {
            val t = clock()
            return due(what, every, t).also { if (it) asked[what] = t }
        }
        val slow = TEST_SLOW[turn++ % TEST_SLOW.size]
        val trip = if (now("trip", TEST_TRIP_MS)) TRIP else emptyList()
        val odometer = if (now(Pid.ODOMETER, TEST_ODOMETER_MS)) listOf(Pid.ODOMETER) else emptyList()
        var ok = 0
        var ecu = ""
        for (p in (slow + TEST_ALWAYS + trip + odometer).sortedByDescending { it.ecu }) {
            // Often, and this one works while the car is silent.
            if (p.ecu != ecu) readSupply()
            ecu = p.ecu
            if (read(p)) ok++
        }
        readSupply()
        return ok
    }

    private fun readSupply() { elm.supplyVolts()?.let { store(Pid.OBD_12V, it, null) } }

    private fun store(p: Pid, v: Double, extra: Int?) {
        values[p] = Reading(v, clock(), extra)
        sink(p, v)
    }

    fun snapshot() = Snapshot(HashMap(values), HashMap(modules), clock)

    companion object {
        private const val RETRY_MS = 3_000L         // a value that was missed does not wait its full time
        private const val MODULE_MS = 30_000L
        private const val MODULES_PER_ROUND = 6
        private const val TEST_TRIP_MS = 2_000L     // the 12 V values come first there
        private const val TEST_ODOMETER_MS = 3_000L

        /** Time from the start of one round to the next. The 12 V board only takes a breath. */
        fun roundMs(board: Board) = when (board) {
            Board.TEST -> 0L
            Board.DRIVE -> 1_000L
            else -> 2_000L
        }

        /** Needed on every board, so the trip has no holes. Read first and close together. */
        private val TRIP = listOf(Pid.CURRENT, Pid.PACK_V, Pid.MOTOR_RPM)

        // Often enough to see when a km is full.
        private val ODOMETER = listOf(Pid.ODOMETER) to 4_000L

        /**
         * How often the other values of a board are read, in ms. Values in one list are
         * read together. The IMCU comes first: the ELM327 is already set to it.
         */
        private val SLOW = mapOf(
            Board.MAIN to listOf(
                ODOMETER,
                listOf(Pid.AUX_12V) to 20_000L,
                listOf(Pid.SOC) to 20_000L,
                listOf(Pid.SOH) to 20_000L,
                listOf(Pid.CELL_MAX, Pid.CELL_MIN) to 16_000L,
                listOf(Pid.TEMP_LO, Pid.TEMP_HI) to 20_000L,
            ),
            Board.BATTERY to listOf(ODOMETER, listOf(Pid.CELL_MAX, Pid.CELL_MIN) to 6_000L),
            Board.TRIP to listOf(ODOMETER),
            Board.IDLE to listOf(ODOMETER),
            Board.DRIVE to listOf(
                listOf(Pid.ODOMETER) to 3_000L,
                listOf(Pid.TORQUE) to 0L,
                listOf(Pid.REGEN) to 2_000L,
                listOf(Pid.MOTOR_TEMP) to 10_000L,
            ),
        )

        // Volts last on the CCU, then the IMCU: the two that are compared.
        private val TEST_ALWAYS = listOf(Pid.DCDC_A, Pid.DCDC_W, Pid.DCDC_V, Pid.IMCU_12V)
        private val TEST_SLOW = listOf(listOf(Pid.DCDC_LOAD, Pid.DCDC_TEMP), listOf(Pid.DCDC_FLAGS), listOf(Pid.INSULATION))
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

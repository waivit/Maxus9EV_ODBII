package app.maxus9.dash.core

/**
 * The values the app can show, for any car. Where a car keeps them is in its
 * [CarProfile]. The MAXUS 9 returns nothing for gear and road speed
 * (docs/findings/00-hypotheses.md).
 */
enum class Pid {
    CURRENT,        // + = the pack is supplying power
    PACK_V, SOC, SOH, CELL_MAX, CELL_MIN, TEMP_HI, TEMP_LO,
    MOTOR_RPM, AUX_12V, TORQUE, MOTOR_TEMP, REGEN, ODOMETER,
    SPEED,          // km/h. The trip uses it where there is one

    // The 12 V board.
    DCDC_V, DCDC_A, DCDC_W, DCDC_LOAD, DCDC_TEMP, DCDC_FLAGS, IMCU_12V, INSULATION,
    /** Measured by the adapter itself (ATRV), not read from an ECU. */
    OBD_12V,
}

/** Lowest and highest cell voltage and two temperatures of one battery module. */
class Module(val v1: Double, val v2: Double, val t1: Double, val t2: Double) {
    /** Both come in one reply, so the load on the pack moves them together and this stays steady. */
    val spreadMv get() = kotlin.math.abs(v2 - v1) * 1000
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

/** [extra] is the cell number of CELL_MAX / CELL_MIN, if the car gives it. */
class Reading(val value: Double, val at: Long, val extra: Int?)

/**
 * Copy of the latest values. Age is checked when a value is read, not when the
 * copy was made, so a stalled adapter cannot leave old numbers on the screen.
 */
class Snapshot(
    private val values: Map<Pid, Reading>,
    private val modules: Map<Int, Pair<Module, Long>>,
    private val clock: () -> Long,
    private val fit: DashFit? = null,
) {
    private fun fresh(p: Pid, maxAge: Long) = values[p]?.takeIf { clock() - it.at <= maxAge }

    fun readAt(p: Pid): Long? = values[p]?.at

    operator fun get(p: Pid): Double? = fresh(p, if (p in FAST) FAST_AGE else SLOW_AGE)?.value

    fun cellNumber(p: Pid): Int? = fresh(p, SLOW_AGE)?.extra

    /** [i] counts from 0 in the order of [Modules.dids]. */
    fun module(i: Int): Module? = modules[i]?.takeIf { clock() - it.second <= MODULE_AGE }?.first

    /** Pairs are only combined when they were read back to back. */
    private fun pair(a: Pid, b: Pid): Pair<Double, Double>? {
        val maxAge = if (a in FAST) FAST_AGE else SLOW_AGE
        val x = fresh(a, maxAge) ?: return null
        val y = fresh(b, maxAge) ?: return null
        return if (kotlin.math.abs(x.at - y.at) <= PAIR_GAP) x.value to y.value else null
    }

    val dashSoc get() = this[Pid.SOC]?.let { DashSoc(it, fit) }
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
        val FAST = setOf(Pid.CURRENT, Pid.PACK_V, Pid.MOTOR_RPM, Pid.SPEED, Pid.TORQUE,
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
    private val elm: Elm327, private val car: CarProfile, private val clock: () -> Long,
    private val sink: (Pid, Double) -> Unit = { _, _ -> },
) {
    private val values = HashMap<Pid, Reading>()
    private val modules = HashMap<Int, Pair<Module, Long>>()
    private var turn = 0
    /** Start of the round that last asked, by [Pid], module number or "trip". */
    private val asked = HashMap<Any, Long>()

    // Only what this car has.
    private val always = TRIP.filter { car.has(it) }
    private val slow = SLOW.mapValues { (_, l) -> l.map { (pids, every) -> pids.filter { car.has(it) } to every }.filter { it.first.isNotEmpty() } }
    private val modulesOfCar = car.modules?.dids?.indices ?: IntRange.EMPTY

    private fun due(what: Any, every: Long, at: Long) = asked[what]?.let { at - it >= every } ?: true

    private fun read(p: Pid): Boolean {
        val at = car[p] ?: return false
        val d = elm.read22(at.ecu, at.did) ?: return false
        store(p, at.decode(d) ?: return false, at.cell(d))
        return true
    }

    /** Returns how many values were read. 0 = the car answers nothing. */
    fun cycle(board: Board = Board.MAIN): Int {
        if (board == Board.TEST) return testCycle()
        // Times count from the start of a round, so the time it takes does not add up.
        val start = clock()
        var ok = always.count(::read)
        if (ok == 0) return 0                       // a sleeping car is not asked for the rest
        fun done(what: Any, every: Long, complete: Boolean) {
            asked[what] = if (complete) start else start - every + minOf(every, RETRY_MS)
        }
        for ((pids, every) in slow.getValue(board)) if (due(pids[0], every, start)) {
            val got = pids.count(::read)
            ok += got
            done(pids[0], every, got == pids.size)
        }
        if (board == Board.BATTERY) modulesOfCar.filter { due(it, MODULE_MS, start) }
            .sortedBy { asked[it] ?: Long.MIN_VALUE }.take(MODULES_PER_ROUND).forEach { i ->
                val got = readModule(i)
                if (got) ok++
                done(i, MODULE_MS, got)
            }
        return ok
    }

    private fun readModule(i: Int): Boolean {
        val all = car.modules ?: return false
        val m = elm.read22(all.ecu, all.dids[i])?.let(all::decode) ?: return false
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
        val trip = if (now("trip", TEST_TRIP_MS)) always else emptyList()
        val odometer = if (now(Pid.ODOMETER, TEST_ODOMETER_MS)) listOf(Pid.ODOMETER) else emptyList()
        var ok = 0
        var ecu = ""
        for ((p, at) in (slow + TEST_ALWAYS + trip + odometer).mapNotNull { p -> car[p]?.let { p to it } }.sortedByDescending { it.second.ecu }) {
            // Often, and this one works while the car is silent.
            if (at.ecu != ecu) readSupply()
            ecu = at.ecu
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

    fun snapshot() = Snapshot(HashMap(values), HashMap(modules), clock, car.dashFit)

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
        private val TRIP = listOf(Pid.CURRENT, Pid.PACK_V, Pid.MOTOR_RPM, Pid.SPEED)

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
 * The charge as the dash shows it, estimated from the raw value of the BMS with the
 * [fit] of this car. Without one the raw value is taken as it is.
 */
class DashSoc(val raw: Double, fit: DashFit?) {
    val percent = Math.round(if (fit == null) raw else fit.scale * raw + fit.offset).toInt().coerceIn(0, 100)
    /** False outside the range that was compared with a dash. */
    val compared = fit == null || raw in fit.from..fit.to
}

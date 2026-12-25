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
    /** How old each value may be before it counts as missing. Others use [FAST_AGE] or [SLOW_AGE]. */
    private val ages: Map<Pid, Long> = emptyMap(),
) {
    private fun fresh(p: Pid, maxAge: Long) = values[p]?.takeIf { clock() - it.at <= maxAge }
    private fun age(p: Pid) = ages[p] ?: if (p in FAST) FAST_AGE else SLOW_AGE

    fun readAt(p: Pid): Long? = values[p]?.at

    operator fun get(p: Pid): Double? = fresh(p, age(p))?.value

    fun cellNumber(p: Pid): Int? = fresh(p, age(p))?.extra

    /** [i] counts from 0 in the order of [Modules.dids]. */
    fun module(i: Int): Module? = modules[i]?.takeIf { clock() - it.second <= MODULE_AGE }?.first

    /** Pairs are only combined when they were read back to back. */
    private fun pair(a: Pid, b: Pid): Pair<Double, Double>? {
        val maxAge = age(a)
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

/** Values read together, every [every] ms, or every [turning] ms while the motor turns. */
class Slot(val pids: List<Pid>, val every: Long, val turning: Long = every)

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
    /** The ECU this reader asked last, so the adapter is most likely still set to it. */
    private var ecu = ""
    /** True while the motor turns or the car moves: then the overview reads faster. */
    var turning = false; private set

    // Only what this car has.
    private val always = TRIP.filter { car.has(it) }
    private val slow = SLOW.mapValues { (_, l) -> l.map { s -> Slot(s.pids.filter { car.has(it) }, s.every, s.turning) }.filter { it.pids.isNotEmpty() } }
    private val modulesOfCar = car.modules?.dids?.indices ?: IntRange.EMPTY

    private fun due(what: Any, every: Long, at: Long) = asked[what]?.let { at - it >= every } ?: true
    private fun every(s: Slot) = if (turning) s.turning else s.every
    private fun ecuOf(p: Pid) = car[p]?.ecu ?: ""

    private fun read(p: Pid): Boolean {
        val at = car[p] ?: return false
        ecu = at.ecu
        val d = elm.read22(at.ecu, at.did) ?: return false
        store(p, at.decode(d) ?: return false, at.cell(d))
        return true
    }

    /** Time from the start of this round to the next one. */
    fun nextRoundMs(board: Board) = if (recordOnly) RECORD_MS else roundMs(board, turning)

    /**
     * While no screen shows values, only what the energy history needs is read (the owner's
     * rule, 0.25.0): current, pack voltage and one motion source; the odometer only while the
     * distance per motor turn is still being learned. Set by the recording service.
     */
    @Volatile var recordOnly = false
    /** Turns per km not known yet: the odometer is still needed in [recordOnly]. */
    @Volatile var learning = true
    /** The car screen (Android Auto) shows the charge: in [recordOnly] it is read every 30 s (owner, 0.26.0). */
    @Volatile var carShown = false

    /** The values [recordOnly] reads, in this order. Road speed replaces motor turns where the car has it. */
    val recordSet: List<Pid> = listOf(Pid.CURRENT, Pid.PACK_V, if (car.has(Pid.SPEED)) Pid.SPEED else Pid.MOTOR_RPM)
        .filter { car.has(it) }

    /** Returns how many values were read. 0 = the car answers nothing. */
    fun cycle(board: Board = Board.MAIN): Int {
        if (recordOnly) return recordCycle()
        if (board == Board.TEST) return testCycle()
        // Times count from the start of a round, so the time it takes does not add up.
        val start = clock()
        val due = slow.getValue(board).filter { due(it.pids[0], every(it), start) }
        val got = IntArray(due.size)
        var ok = 0
        // One ECU after the other, starting with the one the adapter is set to. ECUs
        // without trip values go in the middle, so the round ends where the next begins.
        val withTrip = always.map(::ecuOf).distinct()
        val first = listOfNotNull(if (ecu in withTrip) ecu else withTrip.firstOrNull())
        val others = due.flatMap { it.pids }.map(::ecuOf).distinct() - withTrip.toSet()
        val order = first + others + (withTrip - first.toSet())
        for (e in order) {
            ok += always.filter { ecuOf(it) == e }.count(::read)
            if (ok == 0) continue                   // a sleeping car is not asked for the rest
            for ((i, s) in due.withIndex()) got[i] += s.pids.filter { ecuOf(it) == e }.count(::read)
        }
        if (ok == 0) return 0
        for ((i, s) in due.withIndex()) {
            ok += got[i]
            val every = every(s)
            asked[s.pids[0]] = if (got[i] == s.pids.size) start else start - every + minOf(every, RETRY_MS)
        }
        if (board == Board.BATTERY) modulesOfCar.filter { due(it, MODULE_MS, start) }
            .sortedBy { asked[it] ?: Long.MIN_VALUE }.take(MODULES_PER_ROUND).forEach { i ->
                val read = readModule(i)
                if (read) ok++
                asked[i] = if (read) start else start - MODULE_MS + RETRY_MS
            }
        return ok
    }

    /** One round of [recordOnly]: the ECU the adapter is set to first, nothing else asked. */
    private fun recordCycle(): Int {
        val start = clock()
        val odometer = learning && !car.has(Pid.SPEED) && car.has(Pid.ODOMETER) && due(Pid.ODOMETER, ODOMETER.every, start)
        val ecus = recordSet.map(::ecuOf).distinct().sortedBy { if (it == ecu) 0 else 1 }
        var ok = 0
        for (e in ecus) ok += recordSet.filter { ecuOf(it) == e }.count(::read)
        if (ok == 0) return 0                       // a sleeping car is not asked for the rest
        if (odometer) {
            val read = read(Pid.ODOMETER)
            if (read) ok++
            asked[Pid.ODOMETER] = if (read) start else start - ODOMETER.every + minOf(ODOMETER.every, RETRY_MS)
        }
        if (carShown && car.has(Pid.SOC) && due(Pid.SOC, CAR_SOC_MS, start)) {
            val read = read(Pid.SOC)
            if (read) ok++
            asked[Pid.SOC] = if (read) start else start - CAR_SOC_MS + minOf(CAR_SOC_MS, RETRY_MS)
        }
        return ok
    }

    private fun readModule(i: Int): Boolean {
        val all = car.modules ?: return false
        ecu = all.ecu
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
        when {
            p == Pid.MOTOR_RPM -> turning = kotlin.math.abs(v) > STILL_RPM
            p == Pid.SPEED && !car.has(Pid.MOTOR_RPM) -> turning = v > STILL_KMH
        }
        sink(p, v)
    }

    fun snapshot() = Snapshot(HashMap(values), HashMap(modules), clock, car.dashFit, AGES)

    companion object {
        private const val RETRY_MS = 3_000L         // a value that was missed does not wait its full time
        private const val MODULE_MS = 30_000L
        private const val MODULES_PER_ROUND = 6
        private const val TEST_TRIP_MS = 2_000L     // the 12 V values come first there
        private const val TEST_ODOMETER_MS = 3_000L
        private const val STILL_RPM = 5.0           // a parked motor was seen at -1
        private const val STILL_KMH = 0.5
        private const val PARKED_MS = 5_000L
        /** One round of the history-only reads. */
        const val RECORD_MS = 2_000L
        /** How often the charge is read for the car screen in [recordOnly]. */
        const val CAR_SOC_MS = 30_000L

        /**
         * Time from the start of one round to the next. The overview is for a parked car,
         * so it waits longer until the motor turns. The 12 V board only takes a breath.
         */
        fun roundMs(board: Board, turning: Boolean = false) = when (board) {
            Board.TEST -> 0L
            Board.DRIVE -> 1_000L
            Board.MAIN -> if (turning) 2_000L else PARKED_MS
            else -> 2_000L
        }

        /** Needed on every board, so the trip has no holes. Read first and close together. */
        private val TRIP = listOf(Pid.CURRENT, Pid.PACK_V, Pid.MOTOR_RPM, Pid.SPEED)

        // Often enough to see when a km is full.
        private val ODOMETER = Slot(listOf(Pid.ODOMETER), 4_000L)

        /**
         * How often the other values of a board are read, in ms, as fast as each one
         * really changes. Values in one slot are read together.
         */
        private val SLOW = mapOf(
            Board.MAIN to listOf(
                Slot(listOf(Pid.ODOMETER), 60_000L, 4_000L),
                Slot(listOf(Pid.DCDC_W), 5_000L),
                Slot(listOf(Pid.SOC), 30_000L),
                Slot(listOf(Pid.CELL_MAX, Pid.CELL_MIN), 30_000L),
                Slot(listOf(Pid.TEMP_LO, Pid.TEMP_HI), 30_000L),
                Slot(listOf(Pid.AUX_12V), 30_000L),
                Slot(listOf(Pid.INSULATION), 60_000L),
                Slot(listOf(Pid.SOH), 300_000L),
            ),
            Board.BATTERY to listOf(ODOMETER, Slot(listOf(Pid.CELL_MAX, Pid.CELL_MIN), 6_000L)),
            Board.TRIP to listOf(ODOMETER),
            Board.IDLE to listOf(ODOMETER),
            Board.DRIVE to listOf(
                Slot(listOf(Pid.ODOMETER), 3_000L),
                Slot(listOf(Pid.REGEN), 2_000L),
                Slot(listOf(Pid.DCDC_W), 5_000L),
                Slot(listOf(Pid.MOTOR_TEMP), 10_000L),
                Slot(listOf(Pid.SOC), 30_000L),
                Slot(listOf(Pid.TEMP_LO, Pid.TEMP_HI), 30_000L),
            ),
        )

        /** A value counts as missing once 2.5 reads in a row did not come. */
        private val AGES: Map<Pid, Long> = HashMap<Pid, Long>().apply {
            fun keep(p: Pid, every: Long) { put(p, maxOf(get(p) ?: 0L, every * 5 / 2)) }
            for (p in TRIP) keep(p, PARKED_MS)
            for (slot in SLOW.values.flatten()) for (p in slot.pids) keep(p, slot.every)
            for ((p, age) in toList()) put(p, maxOf(age, if (p in Snapshot.FAST) Snapshot.FAST_AGE else Snapshot.SLOW_AGE))
        }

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

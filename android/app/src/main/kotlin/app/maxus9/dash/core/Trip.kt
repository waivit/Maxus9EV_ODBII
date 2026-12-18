package app.maxus9.dash.core

import kotlin.math.abs

/**
 * Motor turns per km. The odometer counts whole km, too coarse for 5 minutes, so
 * distance comes from the motor and the odometer only teaches the scale. A km
 * counts when both of its ends were seen in one unbroken run of readings.
 */
class TurnsPerKm(km: Double = 0.0, turns: Double = 0.0, private val save: (km: Double, turns: Double) -> Unit = { _, _ -> }) {
    var learnedKm = km; private set
    private var learnedTurns = turns
    private var total = 0.0
    private var shown: Double? = null           // latest odometer reading
    private var corner: Double? = null          // [total] when the odometer last moved on

    /** Null until enough km were seen. */
    val value get() = if (learnedKm >= NEEDED_KM) learnedTurns / learnedKm else null

    fun turned(turns: Double) { total += turns }

    /** Readings were missed: what the odometer does next says nothing. */
    fun interrupted() { shown = null; corner = null }

    fun odometer(km: Double) {
        val before = shown
        shown = km
        if (before == null || km == before) return
        val from = corner
        corner = if (km == before + 1) total else null
        if (from == null || corner == null || total - from !in PLAUSIBLE) return
        learnedKm += 1
        learnedTurns += total - from
        // Forget slowly, so new tyres or another car are learned in time.
        if (learnedKm >= 100) { learnedKm /= 2; learnedTurns /= 2 }
        save(learnedKm, learnedTurns)
    }

    companion object {
        const val NEEDED_KM = 5
        /** Wide on purpose: the gear ratio of this car is not documented. */
        private val PLAUSIBLE = 1_500.0..15_000.0
    }
}

/**
 * Energy and distance since the app was opened, in slices of 5 minutes. With [bySpeed]
 * the distance comes from the road speed: then metres take the place of motor turns,
 * and [scale] is [metres].
 */
class Trip(private val scale: TurnsPerKm, private val bySpeed: Boolean = false) {
    class Slice(val index: Int) {
        var kwh = 0.0; internal set
        var turns = 0.0; internal set
        var millis = 0L; internal set
        internal fun add(kwh: Double, turns: Double, millis: Long) { this.kwh += kwh; this.turns += turns; this.millis += millis }
    }
    private class Sample(val at: Long, val kw: Double, val rpm: Double)

    val total = Slice(0)
    private val slices = HashMap<Int, Slice>()
    private var start = 0L
    private var last: Sample? = null

    /** Takes each set of readings once. A gap is left out, not guessed. */
    fun add(s: Snapshot) {
        val at = s.readAt(Pid.CURRENT) ?: return
        val kw = s.powerKw ?: return
        val by = if (bySpeed) Pid.SPEED else Pid.MOTOR_RPM
        val moving = s[by]?.takeIf { abs(s.readAt(by)!! - at) <= SAME_ROUND } ?: return
        add(at, kw, if (bySpeed) moving * 1000 / 60 else moving)
        if (bySpeed) return
        s[Pid.ODOMETER]?.takeIf { abs(s.readAt(Pid.ODOMETER)!! - at) <= SAME_ROUND }?.let(scale::odometer)
    }

    fun add(at: Long, kw: Double, rpm: Double) {
        val before = last
        if (before != null && at <= before.at) return
        val turning = if (abs(rpm) > STILL_RPM) abs(rpm) else 0.0
        // Power into a standing car is charging, not driving.
        val now = Sample(at, if (kw < 0 && turning == 0.0) 0.0 else kw, turning)
        last = now
        if (before == null) { start = at; return }
        val ms = at - before.at
        if (ms > MAX_GAP) { scale.interrupted(); return }
        val kwh = (before.kw + now.kw) / 2 * ms / 3_600_000
        val turns = (before.rpm + now.rpm) / 2 * ms / 60_000
        scale.turned(turns)
        total.add(kwh, turns, ms)
        val i = index(at)
        slices.getOrPut(i) { Slice(i) }.add(kwh, turns, ms)
    }

    private fun index(at: Long) = ((at - start) / SLICE_MS).toInt()

    /** The newest [SHOWN] slices, oldest first. One without readings has 0 ms. */
    fun recent(): List<Slice> {
        val newest = last?.let { index(it.at) } ?: 0
        return (maxOf(0, newest - SHOWN + 1)..newest).map { slices[it] ?: Slice(it) }
    }

    /** Null while the scale is still being learned. */
    fun km(s: Slice) = scale.value?.let { s.turns / it }

    /** kWh per 100 km. Null when the car hardly moved: dividing by that says nothing. */
    fun per100(s: Slice) = km(s)?.takeIf { it >= MIN_KM }?.let { s.kwh / it * 100 }

    companion object {
        /** 1000 metres are a km, nothing to learn. */
        fun metres() = TurnsPerKm(TurnsPerKm.NEEDED_KM.toDouble(), TurnsPerKm.NEEDED_KM * 1000.0)
        const val SHOWN = 8
        const val SLICE_MIN = 5
        private const val SLICE_MS = SLICE_MIN * 60_000L
        private const val MAX_GAP = 12_000L      // the overview of a parked car reads every 5 s
        private const val SAME_ROUND = 2_000L
        private const val STILL_RPM = 5             // a parked motor was seen at -1
        private const val MIN_KM = 0.3
    }
}

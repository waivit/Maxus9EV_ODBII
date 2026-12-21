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
 * Energy and distance of one trip, kept per minute and shown in bars of [STEPS] minutes.
 * The time axis counts only time with readings: a break with the app closed leaves no hole.
 * With [bySpeed] the distance comes from the road speed: then metres take the place of
 * motor turns, and [scale] is [metres].
 */
class Trip(private val scale: TurnsPerKm, private val bySpeed: Boolean = false) {
    class Slice(val index: Int) {
        var kwh = 0.0; internal set
        var turns = 0.0; internal set
        var millis = 0L; internal set
        internal fun add(kwh: Double, turns: Double, millis: Long) { this.kwh += kwh; this.turns += turns; this.millis += millis }
        internal fun add(s: Slice) = add(s.kwh, s.turns, s.millis)
    }
    private class Sample(val at: Long, val kw: Double, val rpm: Double)

    val total = Slice(0)
    /** By minute. Older ones than [KEPT] are only part of [total]. */
    private val minutes = HashMap<Int, Slice>()
    private var last: Sample? = null

    /** Whole minutes with readings so far. */
    val fullMinutes get() = (total.millis / MINUTE_MS).toInt()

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
        if (before == null) return
        val ms = at - before.at
        if (ms > MAX_GAP) { scale.interrupted(); return }
        val kwh = (before.kw + now.kw) / 2 * ms / 3_600_000
        val turns = (before.rpm + now.rpm) / 2 * ms / 60_000
        scale.turned(turns)
        val i = fullMinutes                         // the minute this piece begins in
        total.add(kwh, turns, ms)
        if (i !in minutes) minutes.remove(i - KEPT)
        minutes.getOrPut(i) { Slice(i) }.add(kwh, turns, ms)
    }

    /**
     * The newest [most] bars of [step] minutes, oldest first. Only full ones: a bar that is
     * still being filled moves up and down and says nothing.
     */
    fun finished(step: Int, most: Int): List<Slice> {
        val full = fullMinutes / step
        return (maxOf(0, full - most) until full).map { i ->
            Slice(i).also { bar -> for (m in i * step until (i + 1) * step) minutes[m]?.let(bar::add) }
        }
    }

    /** Null while the scale is still being learned. */
    fun km(s: Slice) = scale.value?.let { s.turns / it }

    /** kWh per 100 km. Null when the car hardly moved: dividing by that says nothing. */
    fun per100(s: Slice) = km(s)?.takeIf { it >= MIN_KM }?.let { s.kwh / it * 100 }

    /** For [restore]. The first line says what the turns are, the second is the total. */
    fun save(): String = buildString {
        fun line(s: Slice) = appendLine("${s.index} ${s.kwh} ${s.turns} ${s.millis}")
        appendLine(kind(bySpeed))
        line(total)
        minutes.values.sortedBy { it.index }.forEach(::line)
    }

    companion object {
        /** 1000 metres are a km, nothing to learn. */
        fun metres() = TurnsPerKm(TurnsPerKm.NEEDED_KM.toDouble(), TurnsPerKm.NEEDED_KM * 1000.0)
        /** Minutes per bar the user can choose. */
        val STEPS = listOf(1, 5, 10)
        private const val KEPT = 24 * 60
        private const val MINUTE_MS = 60_000L
        private const val MAX_GAP = 12_000L      // the overview of a parked car reads every 5 s
        private const val SAME_ROUND = 2_000L
        private const val STILL_RPM = 5             // a parked motor was seen at -1
        private const val MIN_KM = 0.3

        private fun kind(bySpeed: Boolean) = "trip 1 " + if (bySpeed) "metres" else "turns"

        /** An empty trip when [text] is missing, damaged or counts something else. */
        fun restore(text: String?, scale: TurnsPerKm, bySpeed: Boolean = false): Trip {
            val lines = text?.trim()?.lines().orEmpty()
            val read = lines.drop(1).map { l ->
                val f = l.split(' ')
                val n = f.getOrNull(1)?.toDoubleOrNull()?.takeIf { it.isFinite() }
                val turns = f.getOrNull(2)?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
                val ms = f.getOrNull(3)?.toLongOrNull()?.takeIf { it >= 0 }
                val i = f[0].toIntOrNull()?.takeIf { it >= 0 }
                if (f.size != 4 || i == null || n == null || turns == null || ms == null) return Trip(scale, bySpeed)
                Slice(i).apply { add(n, turns, ms) }
            }
            if (lines.firstOrNull() != kind(bySpeed) || read.isEmpty()) return Trip(scale, bySpeed)
            return Trip(scale, bySpeed).apply { total.add(read[0]); for (s in read.drop(1)) minutes[s.index] = s }
        }
    }
}

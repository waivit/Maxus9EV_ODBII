package app.maxus9.dash.core

import kotlin.math.abs

/**
 * One trip of the energy history. Energy is split into what left the pack and what came back
 * while moving (regen). [km] is null while the distance per motor turn is still being learned;
 * [turns] stays so it can be worked out later. Charge, temperatures and health are only what a
 * screen happened to show at the time (never asked for in the background): null otherwise.
 */
data class TripRecord(
    val id: Long, val car: String, val start: Long, val end: Long,
    val kwhOut: Double, val kwhBack: Double, val turns: Double, val km: Double?,
    val socStart: Double?, val socEnd: Double?, val tempMin: Double?, val tempMax: Double?,
    val soh: Double?, val sohAt: Long?,
    /** When [socEnd] was read: the last time a screen showed the charge in this trip. */
    val socEndAt: Long? = null,
) {
    val kwhNet get() = kwhOut - kwhBack

    /** km, also when it was not known while driving but [perKmTurns] is known now. */
    fun km(perKmTurns: Double?) = km ?: perKmTurns?.takeIf { it > 0 && turns > 0 }?.let { turns / it }

    /** kWh/100 km of the net energy. Null for trips too short to say anything. */
    fun per100(perKmTurns: Double?) = km(perKmTurns)?.takeIf { it >= MIN_KM }?.let { kwhNet / it * 100 }

    companion object {
        const val MIN_KM = 0.3

        /** kWh/100 km over several trips, weighted by distance; short or unknown trips left out. */
        fun average(trips: List<TripRecord>, perKmTurns: Double?): Double? {
            val counted = trips.filter { it.per100(perKmTurns) != null }
            val km = counted.sumOf { it.km(perKmTurns)!! }
            return if (km <= 0) null else counted.sumOf { it.kwhNet } / km * 100
        }
    }
}

/**
 * Builds [TripRecord]s from the readings the app gets anyway. It asks the car for nothing.
 * Same rules as [Trip]: voltage and current read within 1 s of each other, a motion value from
 * the same round, no guessing across a gap of more than 12 s, and power into a standing car
 * is charging, not part of a trip. A break of 30 minutes starts a new trip.
 */
class EnergyLog(private val car: String, private val bySpeed: Boolean, private val wall: () -> Long) {
    private class Sample(val at: Long, val kw: Double, val motion: Double)

    private var last: Sample? = null
    private var lastWall = 0L
    private var open: Builder? = null

    private inner class Builder(val start: Long) {
        var end = start
        var out = 0.0
        var back = 0.0
        var turns = 0.0
        var km = 0.0
        var socStart: Double? = null
        var socEnd: Double? = null
        var tempMin: Double? = null
        var tempMax: Double? = null
        var soh: Double? = null
        var sohAt: Long? = null
        var socEndAt: Long? = null
        var first = true

        fun record(perKmTurns: Double?) = TripRecord(start, car, start, end, out, back, turns,
            if (bySpeed) km else perKmTurns?.takeIf { it > 0 }?.let { turns / it },
            socStart, socEnd, tempMin, tempMax, soh, sohAt, socEndAt)
    }

    /** The id of a trip [close] dropped as too short: a saved in-between copy of it must go too. */
    var dropped: Long? = null

    /**
     * Takes one snapshot. Returns a finished trip when a 30-minute break ended the one before.
     * [perKmTurns] is the learned motor turns per km, or null while it is still learned.
     */
    fun add(s: Snapshot, perKmTurns: Double?, seen: Boolean = true): TripRecord? {
        val at = s.readAt(Pid.CURRENT) ?: return null
        val kw = s.powerKw ?: return null
        val by = if (bySpeed) Pid.SPEED else Pid.MOTOR_RPM
        val raw = s[by]?.takeIf { abs(s.readAt(by)!! - at) <= SAME_ROUND } ?: return null
        // A snapshot whose current was taken already adds nothing (the same rule as Trip).
        last?.let { if (at <= it.at) return null }
        val now = wall()
        var closed: TripRecord? = null
        if (open != null && now - lastWall > BREAK_MS) { closed = close(perKmTurns) }
        lastWall = now
        val b = open ?: Builder(now).also { open = it }
        // Charge, temperatures and health only from what a screen shows now: in the background
        // they are not read, and a value kept from before must not look measured later.
        if (seen) observe(b, s, now, at) else b.first = false
        // As in Trip: metres per minute for road speed, motor rpm otherwise, each sample on its
        // own: below 5 it stands still, and the direction does not count (review D5).
        val units = if (bySpeed) raw * 1000 / 60 else raw
        val motion = if (abs(units) > STILL) abs(units) else 0.0
        val sample = Sample(at, if (kw < 0 && motion == 0.0) 0.0 else kw, motion)
        val before = last
        last = sample
        b.end = now
        if (before == null) return closed
        val ms = sample.at - before.at
        if (ms > MAX_GAP) return closed
        val (plus, minus) = split(before.kw, sample.kw, ms)
        b.out += plus
        b.back += minus
        val mean = (before.motion + sample.motion) / 2
        if (bySpeed) b.km += mean * ms / 60_000 / 1000 else b.turns += mean * ms / 60_000
        return closed
    }

    /** The trip so far, to save now and then, or null before the first reading. */
    fun current(perKmTurns: Double?): TripRecord? = open?.record(perKmTurns)

    /** Ends the trip (Stop, car off). Returns it, or null when nothing worth keeping was recorded. */
    fun close(perKmTurns: Double?): TripRecord? {
        val b = open ?: return null
        open = null
        last = null
        val r = b.record(perKmTurns)
        val keep = r.end - r.start >= MIN_MS || r.kwhOut + r.kwhBack >= MIN_KWH
        if (!keep) dropped = r.id
        return r.takeIf { keep }
    }

    /**
     * What a screen showed, with the time each value was really read (review D4): the reader
     * keeps a value between reads, so the time of this snapshot would make it look newer.
     * [now] is the wall clock of the current reading taken at [at] (the snapshot's clock).
     */
    private fun observe(b: Builder, s: Snapshot, now: Long, at: Long) {
        fun wallOf(p: Pid) = s.readAt(p)?.let { now - (at - it) }
        val soc = s.dashSoc?.percent?.toDouble()
        if (b.first) { b.socStart = soc; b.first = false }
        if (soc != null) { b.socEnd = soc; b.socEndAt = wallOf(Pid.SOC) ?: now }
        s.temps?.let { (lo, hi) ->
            b.tempMin = minOf(b.tempMin ?: lo, lo)
            b.tempMax = maxOf(b.tempMax ?: hi, hi)
        }
        s[Pid.SOH]?.let { b.soh = it; b.sohAt = wallOf(Pid.SOH) ?: now }
    }

    companion object {
        const val BREAK_MS = 30 * 60_000L
        private const val MAX_GAP = 12_000L
        private const val SAME_ROUND = 2_000L
        /** rpm, or metres per minute for road speed: the same threshold as Trip. */
        private const val STILL = 5.0
        /** A trip is kept from this long, or from this much energy: shorter ones are not trips. */
        const val MIN_MS = 60_000L
        const val MIN_KWH = 0.01

        /**
         * kWh out and back between two samples, power taken as a straight line between them.
         * Where it crosses zero the two parts are counted apart, so regen is not netted away.
         */
        fun split(a: Double, b: Double, ms: Long): Pair<Double, Double> {
            val h = ms / 3_600_000.0
            if (a >= 0 && b >= 0) return (a + b) / 2 * h to 0.0
            if (a <= 0 && b <= 0) return 0.0 to -(a + b) / 2 * h
            val t0 = a / (a - b)                    // share of the time before the crossing
            val first = a / 2 * h * t0
            val second = b / 2 * h * (1 - t0)
            return if (a > 0) first to -second else second to -first
        }
    }
}

package app.maxus9.dash

import app.maxus9.dash.core.*
import org.junit.Assert.*
import org.junit.Test

/** 0.25.0: the energy history, and the reads while no screen shows values (owner's rule A3). */
class EnergyLogTest {
    private var wall = 1_000_000L

    /** One snapshot as the reader makes it: all values read at [at]. */
    private fun snap(at: Long, volts: Double, amps: Double, rpm: Double? = null, kmh: Double? = null, soc: Double? = null) =
        Snapshot(buildMap {
            put(Pid.PACK_V, Reading(volts, at, null)); put(Pid.CURRENT, Reading(amps, at, null))
            rpm?.let { put(Pid.MOTOR_RPM, Reading(it, at, null)) }
            kmh?.let { put(Pid.SPEED, Reading(it, at, null)) }
            soc?.let { put(Pid.SOC, Reading(it, at, null)) }
        }, emptyMap(), { at })

    /** A snapshot made at [clock], each value read at its own time (slow values are handed on). */
    private fun snapOf(clock: Long, vararg v: Pair<Pid, Pair<Double, Long>>) =
        Snapshot(v.associate { (p, r) -> p to Reading(r.first, r.second, null) }, emptyMap(), { clock })

    @Test fun energyOutAndBackAreKeptApart() {
        val log = EnergyLog("aion", true) { wall }
        // 1 h at 60 km/h: 30 min drawing 20 kW, 30 min giving back 10 kW while moving.
        for (s in 0..3600) {
            wall = 1_000_000L + s * 1000L
            log.add(snap(s * 1000L, 400.0, if (s < 1800) 50.0 else -25.0, kmh = 60.0), null)
        }
        val r = log.close(null)!!
        assertEquals(10.0, r.kwhOut, 0.05)
        assertEquals(5.0, r.kwhBack, 0.05)
        assertEquals(5.0, r.kwhNet, 0.1)
        assertEquals(60.0, r.km!!, 0.1)
        assertEquals(8.33, r.per100(null)!!, 0.1)
    }

    @Test fun aZeroCrossingIsSplitNotNetted() {
        val (out, back) = EnergyLog.split(10.0, -10.0, 3_600_000L)
        assertEquals(2.5, out, 1e-9); assertEquals(2.5, back, 1e-9)
    }

    @Test fun chargingWhileStandingIsNotATrip() {
        val log = EnergyLog("aion", true) { wall }
        for (s in 0..600) { wall += 1000; log.add(snap(s * 1000L, 400.0, -100.0, kmh = 0.0), null) }
        val r = log.close(null)!!
        assertEquals(0.0, r.kwhBack, 1e-9); assertEquals(0.0, r.kwhOut, 1e-9)
    }

    @Test fun turnsWaitForTheLearnedScale() {
        val log = EnergyLog("maxus9", false) { wall }
        for (s in 0..600) { wall += 1000; log.add(snap(s * 1000L, 400.0, 30.0, rpm = 4200.0), null) }
        val r = log.close(null)!!
        assertNull("still learning: no km yet", r.km)
        assertNull(r.per100(null))
        assertEquals(42_000.0, r.turns, 50.0)
        assertEquals("filled in once the scale is known", 10.0, r.km(4200.0)!!, 0.02)
    }

    @Test fun aGapIsNotGuessedAndABreakStartsANewTrip() {
        val log = EnergyLog("aion", true) { wall }
        log.add(snap(0, 400.0, 50.0, kmh = 60.0), null)
        wall += 20_000
        log.add(snap(20_000, 400.0, 50.0, kmh = 60.0), null)       // 20 s gap: not counted
        assertEquals(0.0, log.current(null)!!.kwhOut, 1e-9)
        for (s in 21..140) { wall += 1000; log.add(snap(s * 1000L, 400.0, 50.0, kmh = 60.0), null) }   // 2 minutes more
        wall += EnergyLog.BREAK_MS + 1
        val first = log.add(snap(EnergyLog.BREAK_MS + 200_000, 400.0, 50.0, kmh = 60.0), null)
        assertNotNull("the break closed the first trip", first)
        assertNotEquals(first!!.id, log.current(null)!!.id)
    }

    @Test fun chargeIsOnlyWhatAScreenSawAtTheTime() {
        val log = EnergyLog("aion", true) { wall }
        var lastSeen = 0L
        for (s in 0..120) {
            wall += 1000
            if (s < 60) lastSeen = wall
            log.add(snap(s * 1000L, 400.0, 30.0, kmh = 50.0, soc = if (s < 60) 80.0 else null), null)
        }
        val r = log.close(null)!!
        assertEquals(80.0, r.socStart!!, 1e-9)
        assertEquals("the last charge seen, never a later one", 80.0, r.socEnd!!, 1e-9)
        assertEquals("with the time it was seen, not the end of the trip", lastSeen, r.socEndAt)
        assertTrue(r.socEndAt!! < r.end)
    }

    @Test fun batteryValuesOnlyFromAScreenNow() {
        val log = EnergyLog("aion", true) { wall }
        for (s in 0..60) { wall += 1000; log.add(snap(s * 1000L, 400.0, 30.0, kmh = 50.0, soc = 80.0), null, seen = true) }
        val seenAt = wall
        // Hidden now: the snapshot still holds the charge for a while, it must not be taken.
        for (s in 61..120) { wall += 1000; log.add(snap(s * 1000L, 400.0, 30.0, kmh = 50.0, soc = 79.0), null, seen = false) }
        val r = log.close(null)!!
        assertEquals(80.0, r.socEnd!!, 1e-9)
        assertEquals("with the time it was really seen", seenAt, r.socEndAt)
        val hidden = EnergyLog("aion", true) { wall }
        for (s in 0..90) { wall += 1000; hidden.add(snap(s * 1000L, 400.0, 30.0, kmh = 50.0, soc = 70.0), null, seen = false) }
        val h = hidden.close(null)!!
        assertNull(h.socStart); assertNull(h.socEnd)
    }

    @Test fun aDroppedTripIsNamed() {
        val log = EnergyLog("aion", true) { wall }
        log.add(snap(0, 400.0, 0.0, kmh = 0.0), null)
        val id = log.current(null)!!.id
        assertNull("too short to keep", log.close(null))
        assertEquals("so its saved in-between copy can be removed", id, log.dropped)
    }

    @Test fun onlyNewReadingsAreReplies() {
        val r = Replies(300_000L)
        r.start(0)
        assertFalse(r.everAnswered)
        assertTrue(r.snapshot(readAt = 1_000, now = 1_000))
        // Silent rounds: the snapshot keeps the reading of 1 000, that is no new answer.
        for (t in 2_000L..400_000L step 2_000) assertFalse(r.snapshot(readAt = 1_000, now = t))
        assertTrue("silent for more than 5 minutes", r.quiet(400_000))
        assertFalse(r.answering(400_000))
        assertTrue(r.snapshot(readAt = 401_000, now = 401_000))
        assertFalse(r.quiet(401_000))
        val never = Replies(300_000L).apply { start(0) }
        assertFalse(never.quiet(299_000)); assertTrue("nothing ever answered", never.quiet(301_000))
    }

    @Test fun distanceAndEnergyFollowTheTripRules() {
        // Forwards, reverse, a parked motor at -1 rpm, regen while moving and while standing,
        // and now and then a reading handed on twice: the history counts exactly as Trip (review D5).
        val rpm = listOf(0.0, 800.0, 1500.0, -300.0, -600.0, -1.0, 3.0, 2000.0, 2400.0, 4.0, 0.0)
        val amps = listOf(5.0, 60.0, 90.0, 20.0, -15.0, -40.0, -80.0, -30.0, 70.0, -10.0, 2.0)
        for (bySpeed in listOf(false, true)) {
            val trip = if (bySpeed) Trip(Trip.metres(), bySpeed = true) else Trip(TurnsPerKm())
            val log = EnergyLog("car", bySpeed) { wall }
            var n = 0
            for (round in 0 until 300) {
                if (round % 7 != 3) n++
                val at = n * 1000L
                val i = n % rpm.size
                wall += 1000
                val s = if (bySpeed) snap(at, 400.0, amps[i], kmh = rpm[i] / 20) else snap(at, 400.0, amps[i], rpm = rpm[i])
                trip.add(s); log.add(s, null)
            }
            val r = log.current(null)!!
            val distance = if (bySpeed) r.km!! * 1000 else r.turns
            assertEquals("distance as in Trip (by speed: $bySpeed)", trip.total.turns, distance, 1e-6)
            assertEquals("net energy as in Trip (by speed: $bySpeed)", trip.total.kwh, r.kwhNet, 1e-9)
            assertTrue("regen while moving is counted", r.kwhBack > 0)
        }
    }

    @Test fun aReadingHandedOnAgainAddsNothing() {
        val log = EnergyLog("aion", true) { wall }
        for (s in 0..120) { wall += 1000; log.add(snap(s * 1000L, 400.0, 30.0, kmh = 50.0), null) }
        val before = log.current(null)!!
        // The current could not be read again: the next snapshots still hold the one of 120 s.
        for (k in 1..4) {
            wall += 1000
            val held = snapOf(120_000L + k * 1000, Pid.PACK_V to (400.0 to 120_000L), Pid.CURRENT to (30.0 to 120_000L),
                Pid.SPEED to (50.0 to 120_000L))
            assertNull(log.add(held, null))
        }
        val after = log.current(null)!!
        assertEquals("the trip does not grow by it", before.end, after.end)
        assertEquals(before.kwhOut, after.kwhOut, 0.0)
        assertEquals(before.km!!, after.km!!, 0.0)
    }

    @Test fun chargeAndHealthKeepTheTimeTheyWereRead() {
        val log = EnergyLog("aion", true) { wall }
        val wallAt = HashMap<Long, Long>()
        for (s in 0..95) {
            wall += 1000
            val at = s * 1000L
            wallAt[at] = wall
            // Charge read every 10 s, health once at the start (fresh for 30 s), handed on between.
            log.add(snapOf(at, Pid.PACK_V to (400.0 to at), Pid.CURRENT to (30.0 to at), Pid.SPEED to (50.0 to at),
                Pid.SOC to (80.0 to at / 10_000 * 10_000), Pid.SOH to (97.0 to 0L)), null)
        }
        val r = log.close(null)!!
        assertEquals("the charge with the time it was read, not when it was handed on (review D4)", wallAt[90_000L], r.socEndAt)
        assertEquals(97.0, r.soh!!, 1e-9)
        assertEquals("health read once, at the start", wallAt[0L], r.sohAt)
    }

    @Test fun shortTripsAreLeftOutOfAverages() {
        fun t(km: Double, kwh: Double) = TripRecord(0, "aion", 0, 1, kwh, 0.0, 0.0, km, null, null, null, null, null, null)
        val avg = TripRecord.average(listOf(t(10.0, 2.0), t(30.0, 6.0), t(0.1, 5.0)), null)!!
        assertEquals("weighted by distance, the 0.1 km trip ignored", 20.0, avg, 1e-9)
    }

    private class Rig(link: DemoLink, car: CarProfile) {
        var now = 0L
        val link = link
        val elm = Elm327(link, {}, { now }, { now += it }).also { it.init() }
        val live = LiveReader(elm, car, { now })
    }

    private fun did(car: CarProfile, p: Pid) = car[p]!!.did.let { "22 ${it.take(2)} ${it.drop(2)}" }

    @Test fun inTheBackgroundOnlyTheHistoryValuesAreAsked() {
        val maxus = Rig(DemoLink(), MAXUS9)
        maxus.live.recordOnly = true
        maxus.live.learning = true
        maxus.live.cycle(Board.MAIN)
        val learning = maxus.link.sent.filter { it.startsWith("22") }.toSet()
        assertEquals(setOf(did(MAXUS9, Pid.CURRENT), did(MAXUS9, Pid.PACK_V), did(MAXUS9, Pid.MOTOR_RPM), did(MAXUS9, Pid.ODOMETER)), learning)
        assertEquals(LiveReader.RECORD_MS, maxus.live.nextRoundMs(Board.MAIN))

        maxus.link.sent.clear()
        maxus.live.learning = false
        maxus.now += 10_000
        maxus.live.cycle(Board.DRIVE)
        assertEquals("learned: no odometer", setOf(did(MAXUS9, Pid.CURRENT), did(MAXUS9, Pid.PACK_V), did(MAXUS9, Pid.MOTOR_RPM)),
            maxus.link.sent.filter { it.startsWith("22") }.toSet())

        // A car with road speed: no motor turns, no odometer, nothing else.
        assertEquals(listOf(Pid.CURRENT, Pid.PACK_V, Pid.SPEED), LiveReader(Rig(DemoLink(), AIONV).elm, AIONV, { 0L }).recordSet)
        val aion = Rig(DemoLink(), AIONV)
        aion.live.recordOnly = true
        aion.live.cycle(Board.MAIN)
        val asked = aion.link.sent.filter { it.startsWith("22") }.toSet()
        assertTrue(asked.all { it in setOf(did(AIONV, Pid.CURRENT), did(AIONV, Pid.PACK_V), did(AIONV, Pid.SPEED)) })
        if (AIONV.has(Pid.MOTOR_RPM)) assertFalse(did(AIONV, Pid.MOTOR_RPM) in asked)

        // The car screen (Android Auto, 0.26.0) adds the charge, at most every 30 s, nothing else.
        val car = Rig(DemoLink(), MAXUS9)
        car.live.recordOnly = true
        car.live.learning = false
        car.live.carShown = true
        fun round(after: Long): Set<String> {
            car.link.sent.clear(); car.now += after; car.live.cycle(Board.MAIN)
            return car.link.sent.filter { it.startsWith("22") }.toSet()
        }
        val base = setOf(did(MAXUS9, Pid.CURRENT), did(MAXUS9, Pid.PACK_V), did(MAXUS9, Pid.MOTOR_RPM))
        assertEquals(base + did(MAXUS9, Pid.SOC), round(0))
        assertEquals("not again within 30 s", base, round(10_000))
        assertEquals(base, round(10_000))
        assertEquals("again after 30 s", base + did(MAXUS9, Pid.SOC), round(11_000))
        car.live.carShown = false
        assertEquals("car screen closed: the history set only", base, round(60_000))

        // With a screen the boards read as before.
        maxus.live.recordOnly = false
        maxus.link.sent.clear()
        maxus.now += 60_000
        maxus.live.cycle(Board.MAIN)
        assertTrue(did(MAXUS9, Pid.SOC) in maxus.link.sent)
    }
}

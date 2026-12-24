package app.maxus9.dash

import app.maxus9.dash.core.*
import org.junit.Assert.*
import org.junit.Test

/** The demo (0.23.0): made-up values that look like a car, inside every range, on a loop. */
class DemoTest {
    private val demo = Demo(MAXUS9)

    @Test fun everyValueIsInsideItsProfileRange() {
        var s = 0.0
        while (s < Demo.LOOP_S) {
            val v = demo.values(s)
            for ((p, x) in v) {
                assertTrue("$p at $s s", MAXUS9.has(p))
                MAXUS9[p]?.let { assertTrue("$p = $x at $s s", x in it.min..it.max) }
            }
            s += 5.0
        }
        assertFalse("the MAXUS 9 has no road speed", Pid.SPEED in demo.values(100.0))
    }

    @Test fun itParksDrivesAndRegens() {
        assertEquals(0.0, demo.speed(10.0), 1e-9)
        assertTrue("city", (40..280).any { demo.speed(it.toDouble()) > 30 })
        assertTrue("stops in the city", (60..280).any { demo.speed(it.toDouble()) == 0.0 })
        assertEquals(100.0, demo.speed(390.0), 6.0)
        assertTrue("regen while slowing down", demo.powerKw(500.0) < 0)
        assertTrue("power on the highway", demo.powerKw(400.0) in 15.0..40.0)
        assertEquals(0.0, demo.speed(570.0), 1e-9)
        assertEquals("the loop repeats", demo.speed(130.0), demo.speed(130.0 + Demo.LOOP_S), 1e-9)
        assertTrue("about 6 km per loop", demo.km(Demo.LOOP_S - 1) in 4.0..9.0)
    }

    @Test fun aSnapshotLooksLikeOneFromTheCar() {
        var now = 1_000_000L
        val s = demo.snapshot(now + 400_000, now, { now + 400_000 })
        assertNotNull(s.powerKw); assertNotNull(s.spreadMv); assertNotNull(s.dashSoc)
        assertEquals(MAXUS9.modules!!.dids.size, (0 until 48).count { s.module(it) != null })
        assertTrue(Flow.moving(s) == true)
        now += 100_000                                    // read late: values go stale like real ones
        assertNull(demo.snapshot(1_000_000L, 1_000_000L, { now + 400_000 })[Pid.CURRENT])
    }

    @Test fun theTripCountsDistanceAtOnce() {
        val scale = TurnsPerKm(TurnsPerKm.NEEDED_KM.toDouble(), TurnsPerKm.NEEDED_KM * Demo.TURNS_PER_KM)
        val trip = Trip.restore(null, scale)
        val start = 0L
        for (t in 300L..480L) trip.add(demo.snapshot(t * 1000, start, { t * 1000 }))
        assertTrue(trip.toString(), trip.fullMinutes >= 2)
    }

    @Test fun anotherCarGetsOnlyItsOwnValues() {
        val v = Demo(AIONV).values(400.0)
        assertTrue(v.keys.all { AIONV.has(it) })
        assertTrue(Demo(OTHER).values(400.0).keys.all { it == Pid.OBD_12V })
    }
}

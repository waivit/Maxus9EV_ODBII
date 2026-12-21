package app.maxus9.dash

import app.maxus9.dash.core.*
import app.maxus9.dash.core.Flow.Kind
import org.junit.Assert.*
import org.junit.Test

/** The energy picture and the rules for connecting again. */
class FlowTest {
    private fun flow(vararg v: Pair<Pid, Double>) = Flow.of(Snapshot(v.associate { (p, x) -> p to Reading(x, 0, null) }, emptyMap(), { 0L }))
    private val volts = Pid.PACK_V to 400.0

    @Test fun theDirectionComesFromPowerAndMotor() {
        assertEquals(Kind.DRIVING, flow(volts, Pid.CURRENT to 50.0, Pid.MOTOR_RPM to 4000.0).kind)
        assertEquals("backwards is driving too", Kind.DRIVING, flow(volts, Pid.CURRENT to 5.0, Pid.MOTOR_RPM to -400.0).kind)
        assertEquals(Kind.STANDING, flow(volts, Pid.CURRENT to 5.0, Pid.MOTOR_RPM to -1.0).kind)
        assertEquals(Kind.REGEN, flow(volts, Pid.CURRENT to -50.0, Pid.MOTOR_RPM to 4000.0).kind)
        assertEquals(Kind.CHARGING, flow(volts, Pid.CURRENT to -15.0, Pid.MOTOR_RPM to 0.0).kind)
        assertEquals("a car without motor speed", Kind.REGEN, flow(volts, Pid.CURRENT to -50.0, Pid.SPEED to 60.0).kind)
        assertEquals(Kind.IDLE, flow(volts, Pid.CURRENT to 0.1, Pid.MOTOR_RPM to 0.0).kind)
    }

    @Test fun nothingIsGuessed() {
        assertEquals(Kind.UNKNOWN, Flow.of(null).kind); assertNull(Flow.of(null).battery)
        assertEquals(Kind.UNKNOWN, flow(volts, Pid.MOTOR_RPM to 4000.0).kind)
        assertEquals("moving or not is not known", Kind.INCOMING, flow(volts, Pid.CURRENT to -50.0).kind)
        assertNull("without the 12 V value there is no rest", flow(volts, Pid.CURRENT to 50.0, Pid.MOTOR_RPM to 4000.0).rest)
        assertNull("nor while power comes in", flow(volts, Pid.CURRENT to -50.0, Pid.DCDC_W to 400.0, Pid.MOTOR_RPM to 4000.0).rest)
    }

    @Test fun thePartsAddUp() {
        val f = flow(volts, Pid.CURRENT to 50.0, Pid.DCDC_W to 400.0, Pid.MOTOR_RPM to 4000.0)
        assertEquals(20.0, f.battery!!, 1e-9); assertEquals(0.4, f.aux!!, 1e-9); assertEquals(19.6, f.rest!!, 1e-9)
        assertEquals("read at another moment", 0.0, Flow.of(0.3, 0.4, false).rest!!, 0.0)
        assertEquals("what reaches the pack", 6.0, Flow.of(-6.0, 0.4, false).battery!!, 0.0)
    }

    // ---- connecting again ----
    @Test fun aStrangeBleDeviceIsLeftAlone() {
        val r = Retry(true)
        assertFalse(r.givesUp(true, false)); assertFalse(r.givesUp(true, false)); assertTrue(r.givesUp(true, false))
        val broken = Retry(true)
        broken.givesUp(true, false); broken.givesUp(true, false)
        assertFalse("no connection at all says nothing about the device", broken.givesUp(false, false))
        assertFalse(broken.givesUp(true, false))
    }

    @Test fun anAdapterThatWorkedIsTriedForever() {
        val r = Retry(true).also { it.answered() }
        repeat(50) { assertFalse(r.givesUp(it % 2 == 0, false)) }
        repeat(50) { assertFalse("proven on the connection before", Retry(true, proven = true).givesUp(true, false)) }
        repeat(50) { assertFalse("Classic is paired, so it is the right one", Retry(false).givesUp(true, false)) }
    }

    @Test fun bleWaitsLessBetweenTries() {
        fun waits(r: Retry) = List(5) { r.pause() }
        assertEquals(listOf(5, 10, 10, 10, 10), waits(Retry(true)))
        assertEquals(listOf(5, 10, 20, 30, 30), waits(Retry(false)))
        val r = Retry(false); waits(r); r.live(); assertEquals(5, r.pause())
    }
}

package app.maxus9.dash

import app.maxus9.dash.core.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** How many requests reach the car, and that asking less often loses nothing that is shown. */
class LiveBudgetTest {
    private open class Rig(val latency: Long = 0, parked: Boolean = false) {
        var now = 0L
        var fail = ""
        val writes = mutableListOf<String>()
        val link = object : DemoLink() {
            override fun reply(cmd: String): String {
                now += latency
                writes += cmd
                return if (cmd == fail || fail == "all" && cmd.startsWith("22")) "NO DATA" else super.reply(cmd)
            }
        }.also { it.parked = parked }
        val elm = Elm327(link, {}, { now }, { now += it }).also { it.init(); writes.clear() }
        val live = LiveReader(elm, MAXUS9, { now })

        /** One round and the pause after it, as in ObdSession. */
        fun round(board: Board): Snapshot {
            val begun = now
            live.cycle(board)
            return live.snapshot().also { now = maxOf(begun + live.nextRoundMs(board), now + 50) }
        }
        fun perMinute(board: Board, minutes: Int): Double {
            round(board); writes.clear()
            val from = now
            run(board, minutes * 60_000L)
            return writes.count { it.startsWith("22") } * 60_000.0 / (now - from)
        }
        fun run(board: Board, ms: Long) { val end = now + ms; while (now < end) round(board) }
        fun count(did: String) = writes.count { it == "22 $did" }
    }

    @Test fun requestsPerSecond() {
        val most = mapOf(Board.MAIN to 2.5, Board.BATTERY to 3.0, Board.DRIVE to 4.5, Board.TRIP to 2.0, Board.IDLE to 2.0)
        for (latency in listOf(5L, 20L, 50L)) for ((board, limit) in most) {
            val r = Rig(latency); val from = r.now
            r.run(board, 120_000)
            val rate = r.writes.count { it.startsWith("22") } * 1000.0 / (r.now - from)
            assertTrue("$board at $latency ms: $rate", rate <= limit)
        }
    }

    @Test fun nothingShownGoesStale() {
        val shown = mapOf(
            Board.MAIN to listOf(Pid.SOC, Pid.SOH, Pid.AUX_12V, Pid.CELL_MAX, Pid.CELL_MIN, Pid.TEMP_LO, Pid.TEMP_HI,
                Pid.ODOMETER, Pid.INSULATION, Pid.DCDC_W),
            Board.BATTERY to listOf(Pid.CELL_MAX, Pid.CELL_MIN),
            Board.DRIVE to listOf(Pid.REGEN, Pid.MOTOR_TEMP, Pid.SOC, Pid.TEMP_LO, Pid.TEMP_HI, Pid.DCDC_W))
        for (parked in listOf(false, true)) for (latency in listOf(5L, 50L, 150L)) for ((board, pids) in shown) {
            val r = Rig(latency, parked)
            r.round(board); r.round(board)
            // SOH is read every 5 minutes, so this covers two of its reads.
            repeat(if (board == Board.MAIN) 150 else 100) {
                val s = r.round(board)
                assertNotNull("$board $latency", s.powerKw); assertNotNull(s[Pid.MOTOR_RPM])
                for (p in pids) assertNotNull("$board $p", s[p])
                if (board != Board.DRIVE) assertNotNull(s.spreadMv)
                if (board == Board.BATTERY) assertTrue(MAXUS9.modules!!.dids.indices.all { s.module(it) != null })
            }
        }
    }

    @Test fun aMissedValueIsAskedAgainSoonAndThenDisappears() {
        val r = Rig()                                // the motor turns: rounds every 2 s
        r.round(Board.MAIN)
        assertEquals(1, r.count("01 12"))
        r.fail = "22 01 12"
        r.run(Board.MAIN, 28_000)                    // rounds at 2 to 28 s
        assertEquals("not due yet", 1, r.count("01 12"))
        r.run(Board.MAIN, 8_000)                     // asked at 30 s, then again after 3 s or more
        assertTrue("${r.count("01 12")}", r.count("01 12") in 3..4)
        r.run(Board.MAIN, 80_000)
        assertNull(r.live.snapshot()[Pid.AUX_12V])
        r.fail = ""
        r.run(Board.MAIN, 6_000)
        assertNotNull(r.live.snapshot()[Pid.AUX_12V])
    }

    @Test fun changingBoardsAsksNothingTwice() {
        val r = Rig()
        r.round(Board.MAIN); r.round(Board.BATTERY)
        assertEquals("the cells are 2 s old", 1, r.count("B0 58"))
        r.round(Board.BATTERY)
        repeat(3) { r.round(Board.MAIN); r.round(Board.BATTERY) }
        for (did in MAXUS9.modules!!.dids) assertEquals(did, 1, r.count("${did.take(2)} ${did.drop(2)}"))
        assertEquals(1, r.count("B0 61"))
    }

    @Test fun aSleepingCarIsAskedOnlyTheMinimum() {
        val r = Rig(); r.fail = "all"
        for (b in listOf(Board.MAIN, Board.BATTERY, Board.DRIVE)) {
            r.writes.clear()
            assertEquals(0, r.live.cycle(b))
            assertEquals(listOf("22 B0 42", "22 B0 43", "22 B4 02"), r.writes.filter { it.startsWith("22") }.sorted())
        }
    }

    /** The 12 V board must keep its order: volts of the CCU, then of the IMCU. */
    @Test fun testBoardIsUnchanged() {
        val r = Rig()
        r.round(Board.TEST)
        assertEquals(listOf("ATRV", "ATSH 7E5", "22 B0 43", "22 B0 42",
            "ATRV", "ATSH 7E4", "22 B0 25", "22 B0 26", "22 B0 22", "22 B0 23", "22 B0 21",
            "ATRV", "ATSH 7E3", "22 B0 24", "22 B4 02", "22 E1 01", "ATRV"), r.writes)
    }

    @Test fun tripStaysRightWithFewerReadings() {
        // Hard driving: power and speed go up and down every few seconds for 20 minutes.
        fun kw(t: Long) = 20 + 35 * sin(2 * PI * t / 23_000) + 25 * sin(2 * PI * t / 8_300)
        fun rpm(t: Long) = 4500 + 2500 * sin(2 * PI * t / 41_000) + 800 * sin(2 * PI * t / 9_100)
        fun drive(step: Long) = Trip(TurnsPerKm(50.0, 225_000.0)).also { trip ->
            // Rounds are never exactly even.
            var t = 0L; var n = 0
            while (t <= 1_200_000) { trip.add(t, kw(t), rpm(t)); t += step + 37L * (n++ % 4) }
        }.total
        val fine = drive(100)
        for (step in listOf(1_000L, 2_000L, 5_000L)) {
            val coarse = drive(step)
            // 5 s is the overview of a parked car: it only has to keep every round.
            val most = if (step == 5_000L) 0.06 else 0.02
            assertTrue("$step: ${coarse.kwh} and ${fine.kwh}", abs(coarse.kwh / fine.kwh - 1) < most)
            assertTrue("$step: ${coarse.turns} and ${fine.turns}", abs(coarse.turns / fine.turns - 1) < most)
        }
    }

    @Test fun theOverviewOfAParkedCarAsksLittle() {
        val parked = Rig(parked = true).perMinute(Board.MAIN, 20)
        assertTrue("$parked", parked <= 65)
        val r = Rig(parked = true)
        r.run(Board.MAIN, 20 * 60_000L)
        assertTrue("SOH every 5 minutes: ${r.count("B0 61")}", r.count("B0 61") in 4..5)
        assertTrue("odometer every minute: ${r.count("E1 01")}", r.count("E1 01") in 20..21)
        assertTrue("insulation every minute: ${r.count("B0 45")}", r.count("B0 45") in 20..21)
        assertTrue("power every 5 s: ${r.count("B0 43")}", r.count("B0 43") in 235..241)
        val driving = Rig().perMinute(Board.MAIN, 5)
        assertTrue("faster when the motor turns: $driving", driving > parked * 1.5)
    }

    @Test fun driveAsksNoTorqueAndStaysAtOneSecond() {
        val r = Rig()
        val rate = r.perMinute(Board.DRIVE, 5)
        assertEquals(0, r.count("B4 01"))
        assertTrue("$rate", rate in 240.0..265.0)
        assertEquals("trip values every second", 300, r.count("B0 43"))
    }

    /** Each ECU is asked once per round, starting with the one the adapter is set to. */
    @Test fun aRoundSwitchesTheAdapterAsLittleAsItCan() {
        val r = Rig(parked = true)
        r.round(Board.MAIN); r.writes.clear()
        repeat(120) { r.round(Board.MAIN) }
        val switches = r.writes.count { it.startsWith("ATSH") }
        assertTrue("$switches for 120 rounds", switches <= 2 * 120)
        // Current and pack voltage stay side by side, so power is right.
        val reads = r.writes.filter { it.startsWith("22") }
        for ((i, cmd) in reads.withIndex()) if (cmd == "22 B0 43") assertEquals("22 B0 42", reads[i + 1])
    }

    @Test fun aGapInTheTripIsLeftOut() {
        val trip = Trip(TurnsPerKm(50.0, 225_000.0))
        trip.add(0, 10.0, 0.0); trip.add(5_000, 10.0, 0.0)
        assertEquals(10.0 * 5 / 3600, trip.total.kwh, 1e-9)
        trip.add(18_000, 10.0, 0.0)
        assertEquals("13 s without a reading counts nothing", 10.0 * 5 / 3600, trip.total.kwh, 1e-9)
    }

    @Test fun loadDoesNotMoveTheModuleBar() {
        val rest = Module(3.721, 3.723, 29.0, 29.0)
        val load = Module(3.686, 3.688, 29.0, 29.0)
        assertEquals(2.0, rest.spreadMv, 1e-6)
        assertEquals(rest.spreadMv, load.spreadMv, 1e-6)
    }
}

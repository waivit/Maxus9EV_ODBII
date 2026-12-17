package app.maxus9.dash

import app.maxus9.dash.core.*
import org.junit.Assert.*
import org.junit.Test

class LiveBudgetTest {
    private class Rig {
        var now = 0L
        var fail = ""
        val writes = mutableListOf<String>()
        val link = object : DemoLink() {
            override fun reply(cmd: String): String {
                writes += cmd
                return if (cmd == fail) "NO DATA" else super.reply(cmd)
            }
        }
        val elm = Elm327(link, {}, { now }, { now += it }).also { it.init() }
        val live = LiveReader(elm, { now })
        fun run(board: Board, n: Int) = repeat(n) { now += 250; live.cycle(board) }
        fun count(did: String) = writes.count { it == "22 $did" }
    }

    @Test fun onlySuccessfulSohReadsAreThrottled() {
        val r = Rig()
        r.fail = "22 B0 61"
        r.run(Board.MAIN, 4)
        assertNull(r.live.snapshot()[Pid.SOH])
        r.fail = ""
        r.run(Board.MAIN, 60)
        assertEquals(2, r.count("B0 61"))
        assertEquals(2000L, r.live.snapshot().readAt(Pid.SOH))
        assertEquals(64, r.count("B0 43"))
        assertEquals(16, r.count("B0 58"))
        r.fail = "22 B0 61"
        r.run(Board.MAIN, 4)
        assertEquals(3, r.count("B0 61"))
        r.fail = ""
        r.run(Board.MAIN, 4)
        assertEquals(4, r.count("B0 61"))
        assertEquals(r.now, r.live.snapshot().readAt(Pid.SOH))
        r.now += Snapshot.SLOW_AGE + 1
        assertNull(r.live.snapshot()[Pid.SOH])
    }

    @Test fun aSwitchReusesOnlyAnIntactRecentPairAndNeverRenewsItsAge() {
        for (failure in listOf("", "22 B0 58", "22 B0 59")) {
            val r = Rig()
            r.run(Board.MAIN, 4)
            r.fail = failure
            r.run(Board.MAIN, 2)
            r.fail = ""
            val at = r.now
            r.run(Board.BATTERY, 1)
            val expected = if (failure.isEmpty()) 2 else 3
            assertEquals(expected, r.count("B0 58"))
            assertEquals(expected, r.count("B0 59"))
            val s = r.live.snapshot()
            assertEquals(if (failure.isEmpty()) at else r.now, s.readAt(Pid.CELL_MIN))
            assertNotNull(s.spreadMv)
            r.run(Board.BATTERY, 16)
            assertTrue(r.count("B0 58") > expected)
        }
        val r = Rig()
        r.run(Board.MAIN, 2)
        r.now += Snapshot.PAIR_GAP
        r.run(Board.BATTERY, 1)
        assertEquals(2, r.count("B0 58"))
        r.run(Board.MAIN, 4)
        assertEquals(3, r.count("B0 58"))
    }
}


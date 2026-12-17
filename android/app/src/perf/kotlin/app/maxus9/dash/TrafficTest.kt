package app.maxus9.dash

import app.maxus9.dash.core.*
import org.junit.Test
import java.io.File

/** Compare a fixed amount of simulated elapsed time, not just equal cycle counts. */
class TrafficTest {
    private val dir = File(checkNotNull(System.getProperty("review.dir"))).apply { mkdirs() }
    private class Run(val old: Boolean, val latency: Long) {
        var now = 0L
        var ecu = ""
        val writes = mutableListOf<String>()
        val link = object : DemoLink() {
            override fun reply(cmd: String): String {
                now += latency
                if (cmd.startsWith("ATSH ")) ecu = cmd.drop(5)
                writes += if (cmd.startsWith("AT")) cmd else "$ecu $cmd"
                return super.reply(cmd)
            }
        }
        val elm = Elm327(link, {}, { now }, { now += it }).also { it.init() }
        val lows = Extremes { now }
        val legacy = BaselineLiveReader(elm, { now }, lows::add)
        val live = LiveReader(elm, { now }, lows::add)
        val trip = Trip(TurnsPerKm(50.0, 225000.0))

        private var begun = 0L

        fun cycle(board: Board): Snapshot {
            writes.clear()
            begun = now
            if (old) legacy.cycle(board) else live.cycle(board)
            val snap = if (old) legacy.snapshot() else live.snapshot()
            trip.add(snap)
            return snap
        }
        fun pause(board: Board) {
            now = if (old) now + if (board == Board.IDLE) 2000 else 50
                else maxOf(begun + LiveReader.roundMs(board), now + 50)
        }
    }

    @Test fun steadyAndSwitches() {
        val report = File(dir, "traffic.csv")
        report.writeText("latency,mode,version,ms,cycles,bms,imcu,ccu,atrv,atsh,soh,pair,age_current,age_v,age_rpm,age_cells,age_soh,trip_kwh,turns,trip_ms\n")
        for (latency in listOf(5L, 20L, 50L)) {
            for (mode in Board.values().map { it.name } + "SWITCH") {
                for (old in listOf(true, false)) {
                    val run = Run(old, latency)
                    val start = run.now
                    var frame = 0
                    val counts = mutableMapOf<String, Int>()
                    val ages = linkedMapOf(Pid.CURRENT to 0L, Pid.PACK_V to 0L, Pid.MOTOR_RPM to 0L,
                        Pid.CELL_MAX to 0L, Pid.SOH to 0L)
                    while (run.now - start < 120000) {
                        val board = if (mode == "SWITCH") {
                            if (frame % 22 < 6) Board.MAIN else Board.BATTERY
                        } else Board.valueOf(mode)
                        val snap = run.cycle(board)
                        for (cmd in run.writes) counts[cmd] = (counts[cmd] ?: 0) + 1
                        for (pid in ages.keys) {
                            if (pid == Pid.SOH && board != Board.MAIN) continue
                            snap.readAt(pid)?.let { ages[pid] = maxOf(ages.getValue(pid), run.now - it) }
                        }
                        run.pause(board)
                        frame++
                    }
                    val cmds = listOf("7E5", "7E3", "7E4", "ATRV", "ATSH", "7E5 22 B0 61", "7E5 22 B0 58")
                    val data = cmds.map { k -> counts.filterKeys { it.startsWith(k) }.values.sum() }
                    val total = run.trip.total
                    val tag = if (old) "before" else "after"
                    report.appendText("$latency,$mode,$tag,${run.now-start},$frame," +
                        (data + ages.values + listOf(total.kwh,total.turns,total.millis)).joinToString(",") + "\n")
                }
            }
        }
        for ((a,b) in report.readLines().drop(1).chunked(2)) {
            val before = a.split(",")
            val after = b.split(",")
            // Idle pages paused 2 s after a round, now 2 s after its start: a little more when the ELM327 is slow.
            val most = if (before[1] == "IDLE") 1.15 else 1.0
            for (i in 5..7) check(after[i].toInt() <= before[i].toInt() * most) { "$a -> $b" }
            if (before[1] == "TEST") check(before.drop(3) == after.drop(3)) { "$a -> $b" }
        }
    }
}


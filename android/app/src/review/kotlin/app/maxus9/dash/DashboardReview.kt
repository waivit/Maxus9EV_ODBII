package app.maxus9.dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import app.maxus9.dash.core.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Offline replay. Never start the activity's Bluetooth or update lifecycle. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DashboardReview {
    @Test @Config(qualifiers = "w1280dp-h480dp-land-hdpi")
    fun box() = replay("box", 1920, 720)
    @Test @Config(qualifiers = "w411dp-h820dp-port-xhdpi")
    fun phone() = replay("phone", 822, 1640)

    private fun replay(device: String, w: Int, h: Int) {
        val dir = File(checkNotNull(System.getProperty("review.dir"))).apply { mkdirs() }
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val a = controller.get()
        val cls = a.javaClass
        fun field(key: String) = cls.getDeclaredField(key).apply { isAccessible = true }
        fun put(key: String, v: Any?) = field(key).set(a, v)
        fun page(i: Int) = put("page", checkNotNull(field("page").type.enumConstants)[i])
        val build = cls.getDeclaredMethod("build").apply { isAccessible = true }
        val bind = cls.getDeclaredMethod("onSnapshot", Snapshot::class.java).apply { isAccessible = true }
        val session = field("session").get(a) as ObdSession
        val car = field("car").get(a) as CarProfile
        // Deterministic low timestamps for pixel comparisons.
        Extremes::class.java.getDeclaredField("wall").apply { isAccessible = true }
            .set(session.extremes, { 1700000000000L })
        val image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        fun exact(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
        fun root() = a.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        fun render(view: View) {
            view.measure(exact(w), exact(h))
            view.layout(0, 0, w, h)
            view.draw(canvas)
        }
        fun save(n: Int) {
            render(root())
            File(dir, "$device-$n.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        var now = 0L
        val trace = StringBuilder()
        val link = object : DemoLink() {
            override fun write(s: String) { trace.appendLine(s.trim()); super.write(s) }
        }
        val elm = Elm327(link, {}, { now }, { now += it })
        elm.init()
        val live = LiveReader(elm, car, { now }, session.extremes::add)
        put("statusText", "Reading from the car")
        put("statusColor", 0xff5de6bc.toInt())
        val report = StringBuilder("board,median_us,p95_us,bind_median_us,layout_passes\n")
        for ((i, board) in Board.values().withIndex()) {
            // The 12 V board is a page behind a button on the overview, not a tab.
            when (board) {
                Board.IDLE -> page(1)
                Board.TEST -> { page(4); put("board", 0) }
                else -> put("board", i)
            }
            build.invoke(a)
            check(session.board == board)
            val view = root()
            val frames = mutableListOf<Pair<Long, Snapshot>>()
            val times = mutableListOf<Long>()
            val binds = mutableListOf<Long>()
            var layouts = 0
            trace.appendLine("# $board")
            repeat(60) { frame ->
                now += if (board == Board.IDLE) 2000 else 250
                live.cycle(session.board)
                val snap = live.snapshot()
                if (board == Board.MAIN || board == Board.DRIVE) frames.add(now to snap)
                val start = System.nanoTime()
                bind.invoke(a, snap)
                val bound = System.nanoTime()
                if (frame >= 20 && view.isLayoutRequested) layouts++
                render(view)
                if (frame >= 20) {
                    times.add((System.nanoTime() - start) / 1000)
                    binds.add((bound - start) / 1000)
                }
            }
            report.appendLine("$board,${times.sorted()[19]},${times.sorted()[37]},${binds.sorted()[19]},$layouts")
            save(i + 3)
            if (frames.isNotEmpty()) {
                val samples = StringBuilder("frame_us,bind_us,layout\n")
                repeat(6) { pass ->
                    for ((at, snap) in frames) {
                        now = at
                        val start = System.nanoTime()
                        bind.invoke(a, snap)
                        val bound = System.nanoTime()
                        val layout = view.isLayoutRequested
                        render(view)
                        val elapsed = System.nanoTime() - start
                        if (pass > 0) samples.appendLine("${elapsed / 1000},${(bound - start) / 1000},$layout")
                    }
                }
                File(dir, "$device-$board.csv").writeText(samples.toString())
            }
            if (i == 0) {
                for ((j, amps) in listOf(106.0, -70.0, -17.2).withIndex()) {
                    val samples = Pid.values().mapNotNull { p -> live.snapshot()[p]?.let { p to Reading(it, now, null) } }.toMap().toMutableMap()
                    samples[Pid.CURRENT] = Reading(amps, now, null)
                    samples[Pid.MOTOR_RPM] = Reading(listOf(4210.0, 3620.0, 0.0)[j], now, null)
                    samples[Pid.PACK_V] = Reading(listOf(400.5, 404.0, 407.5)[j], now, null)
                    samples[Pid.SOC] = Reading(if (j == 2) 75.2 else 68.2, now, null)
                    bind.invoke(a, Snapshot(samples, emptyMap(), { now }, car.dashFit))
                    save(j + 1)
                    // Driving, regen, charging: the pack feeds the 12 V side for sure only in the first.
                    val flow = checkNotNull(field("flow").get(a)) as EnergyFlow
                    val arrow = flow.javaClass.getDeclaredField("auxFlows").apply { isAccessible = true }.getBoolean(flow)
                    check(arrow == (j == 0)) { "12 V arrow in state $j" }
                    check(Regex("12 V \\* 0\\.\\d kW").containsMatchIn(flow.contentDescription)) { flow.contentDescription }
                }
            }
        }
        File(dir, "$device.csv").writeText(report.toString())
        // Also verify a calibrated trip. This is outside the timed replay.
        val history = Trip(TurnsPerKm(50.0, 225_000.0))
        for (second in 0..2220) {
            val kw = listOf(28.0, 22.0, 32.0, 1.2, 19.0, -7.0, 19.0, 19.0)[second / 300]
            history.add(second * 1000L, kw, if (second / 300 == 3) 0.0 else 7500.0)
        }
        put("trip", history)
        page(0)
        put("board", 3)
        // One bar width after the other, then the empty chart.
        for ((name, minutes) in listOf("1m" to 1, "10m" to 10)) {
            put("barMinutes", minutes); build.invoke(a); render(root())
            File(dir, "$device-energy-$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        put("barMinutes", 5)
        // A long trip: more bars than fit, with long labels.
        val long = Trip(TurnsPerKm(50.0, 225_000.0))
        for (second in 0..9100) long.add(second * 1000L, 14.0 + second / 700, 5500.0)
        put("trip", long); build.invoke(a)
        fun boxes(v: View): List<android.widget.CheckBox> = if (v is ViewGroup) (0 until v.childCount).flatMap { boxes(v.getChildAt(it)) } else listOfNotNull(v as? android.widget.CheckBox)
        check(boxes(root()).single().isChecked) { "auto reset is on unless the user turns it off" }
        boxes(root()).single().jumpDrawablesToCurrentState()
        render(root())
        File(dir, "$device-energy-long.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        put("trip", Trip(TurnsPerKm(50.0, 225_000.0))); build.invoke(a); render(root())
        File(dir, "$device-energy-empty.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        put("trip", history)
        build.invoke(a)
        save(6)
        page(1)
        val scan = DtcReader(elm, car.ecus).scan()
        put("scan", scan)
        build.invoke(a)
        save(9)
        val complete = DtcScan(scan.replies.map {
            if (it.ecu == "7E4") it else DtcReply(it.name,it.ecu,it.request,Answer.OK,emptyList(),null,it.raw)
        }, elm, now)
        put("scan", complete)
        build.invoke(a)
        save(10)
        val selected = complete.rows().first()
        put("picked", selected)
        put("frozen", selected.dtc to FreezeReader(elm).read(selected.reply.ecu, selected.dtc))
        build.invoke(a)
        save(11)
        put("details", true)
        put("toDetails", true)
        build.invoke(a)
        save(12)
        put("details", false)
        val target = field("target").type.declaredConstructors.first { it.parameterCount == 2 }
            .apply { isAccessible = true }.newInstance(listOf(selected.reply to selected.dtc), false)
        put("target", target)
        build.invoke(a)
        save(13)
        put("target", null)
        put("picked", null)
        put("frozen", null)
        put("cleared", target to ClearReport(listOf(ClearStep("7E4", "", ClearResult.NOT_SENT, null, "motor turning")), null))
        build.invoke(a)
        save(14)
        val permit = checkNotNull(ClearPermit.issue(complete, selected.reply.ecu, selected.dtc))
        val result = DtcClearer(elm, car) { now += it }.run(listOf(permit))
        put("cleared", target to result)
        put("scan", result.after)
        build.invoke(a)
        save(15)
        for (cmd in link.sent.takeLast(10)) {
            cls.getDeclaredMethod("addLog", String::class.java).apply { isAccessible = true }.invoke(a, cmd)
        }
        put("statusText", "Bluetooth is not allowed yet · open Settings")
        page(2)
        build.invoke(a)
        save(16)
        // Exercise actual click listeners, including switching back to the same live board.
        fun tab(index: Int) {
            val root = root() as ViewGroup
            val tabs = root.getChildAt(root.childCount - 1) as ViewGroup
            check(tabs.getChildAt(index).performClick())
            check(session.board == (if (index < 4) Board.values()[index] else Board.IDLE))
        }
        fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
        for (index in listOf(3, 0, 1, 2, 3, 4, 5, 4, 0)) tab(index)
        check(views(root()).first { it is android.widget.Button && it.text == "12 V details ›" }.performClick())
        check(session.board == Board.TEST)
        tab(0)
        check(views(root()).first { it is android.widget.Button && it.text == "12 V details ›" }.performClick())
        check(views(root()).first { it is android.widget.Button && it.text == "‹ Overview" }.performClick())
        check(session.board == Board.MAIN)
        File(dir, "$device.trace").writeText(trace.toString())
        val baseline = File(dir.parentFile, "before/$device.trace")
        val reference = System.getProperty("review.reference")
        if (reference != null) {
            val original = File(reference, "$device.trace")
            check(original.readText() == trace.toString()) { "ECU traffic changed on $device" }
        } else if (dir.name != "before" && baseline.exists()) {
            // Battery's shared pair remains due from the actual acquisition time,
            // so later pairs may move across module groups. Compare every other
            // command in order, and limit each allowed BMS DID separately.
            fun signature(commands: List<String>): Pair<List<String>, Map<String, Int>> {
                var ecu = ""
                var board = ""
                val counts = mutableMapOf<String, Int>()
                val fixed = commands.filter { cmd ->
                    if (cmd.startsWith("ATSH ")) ecu = cmd.drop(5)
                    if (cmd.startsWith("#")) board = cmd
                    val movable = ecu == "7E5" && ((board == "# MAIN" && cmd == "22 B0 61") ||
                        (board == "# BATTERY" && (cmd == "22 B0 58" || cmd == "22 B0 59")))
                    if (movable) counts[cmd] = (counts[cmd] ?: 0) + 1
                    !movable
                }
                return fixed to counts
            }
            val (fixed, oldCounts) = signature(baseline.readText().lines())
            val (actual, counts) = signature(trace.lines())
            check(fixed == actual) { "Unexpected request order change on $device" }
            check(counts.keys == oldCounts.keys && counts.all { (cmd, n) -> n <= oldCounts.getValue(cmd) })
        }
        controller.destroy()
    }
}

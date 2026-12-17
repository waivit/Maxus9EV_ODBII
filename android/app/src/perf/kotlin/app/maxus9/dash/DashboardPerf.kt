package app.maxus9.dash

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.maxus9.dash.core.*
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Test-only paired replay. See android/prepare-review.cjs. No Bluetooth, network or vehicle. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DashboardPerf {
    private val dir = File(checkNotNull(System.getProperty("review.dir"))).apply { mkdirs() }
    private val rounds = Integer.getInteger("dash.rounds", 5)
    private val warm = if (rounds == 1) 3 else 100
    private val samples = if (rounds == 1) 10 else 500
    // The Android compile classpath excludes JVM management APIs.
    private val factory = Class.forName("java.lang.management.ManagementFactory")
    private val thread = factory.getMethod("getThreadMXBean").invoke(null)
    private val allocated = Class.forName("com.sun.management.ThreadMXBean").getMethod("getCurrentThreadAllocatedBytes")
    private val gc = factory.getMethod("getGarbageCollectorMXBeans").invoke(null) as List<*>
    private val collector = Class.forName("java.lang.management.GarbageCollectorMXBean")
    private val count = collector.getMethod("getCollectionCount")
    private val elapsed = collector.getMethod("getCollectionTime")
    private fun bytesUsed() = allocated.invoke(thread) as Long

    @Test @Config(qualifiers = "w1280dp-h480dp-land-hdpi")
    fun box() = replay("box", 1920, 720)
    @Test @Config(qualifiers = "w411dp-h820dp-port-xhdpi")
    fun phone() = replay("phone", 822, 1640)

    private class Harness(val a: Activity) {
        val cls = a.javaClass
        fun field(key: String) = cls.getDeclaredField(key).apply { isAccessible = true }
        fun put(key: String, v: Any?) = field(key).set(a, v)
        fun page(i: Int) = put("page", checkNotNull(field("page").type.enumConstants)[i])
        val build = cls.getDeclaredMethod("build").apply { isAccessible = true }
        val bind = cls.getDeclaredMethod("onSnapshot", Snapshot::class.java).apply { isAccessible = true }
        val log = cls.getDeclaredMethod("addLog", String::class.java).apply { isAccessible = true }
        val flush = runCatching { field("refreshLog").get(a) as Runnable }.getOrNull()
        val session = field("session").get(a) as ObdSession
        val recorder = field("recorder").get(a) as Recorder
        fun root() = a.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        init {
            put("statusText", "Reading from the car")
            put("statusColor", 0xff5de6bc.toInt())
        }
    }

    // Detached views have no hardware invalidation pipeline. Track visible leaf changes
    // and replay those leaves separately as a CPU proxy, outside the full draw timer.
    private class Leaf(val v: View) {
        val fields = when (v.javaClass.simpleName) {
            "Gauge" -> listOf("value")
            "CellRange" -> listOf("start", "end")
            "Bars", "BaselineBars" -> listOf("bars", "average")
            else -> emptyList()
        }.map { v.javaClass.getDeclaredField(it).apply { isAccessible = true } }
        private var previous: Any? = null
        private var color = 0
        private var second: Any? = null
        fun changed(): Boolean {
            val first = if (v is TextView) v.text else fields.firstOrNull()?.get(v) ?: v.contentDescription
            val other = fields.getOrNull(1)?.get(v)
            val tint = if (v is TextView) v.currentTextColor else 0
            val changed = previous != first || color != tint || other != second
            previous = first
            color = tint
            second = other
            return changed
        }
    }
    private fun collect(view: View, leaves: MutableList<Leaf>) {
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) collect(view.getChildAt(i), leaves)
        } else leaves.add(Leaf(view))
    }

    private fun replay(device: String, w: Int, h: Int) {
        val old = Robolectric.buildActivity(BaselineMainActivity::class.java).create()
        val current = Robolectric.buildActivity(MainActivity::class.java).create()
        val both = listOf(Harness(old.get()), Harness(current.get()))
        val canvas = Canvas(Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888))
        val width = View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY)
        val height = View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
        val raw = File(dir, "$device-samples.csv")
        raw.writeText("mode,round,version,frame,bind_ns,full_ns,partial_ns,alloc_bytes,dirty\n")
        val counters = File(dir, "$device-counters.csv")
        counters.writeText("mode,round,version,gc_count,gc_ms,trip_kwh,turns,trip_ms,rows,min_dc,min_imcu,min_obd\n")
        val modes = listOf("MAIN", "BATTERY", "DRIVE", "TRIP", "TEST", "CSV", "IDLE", "LOG", "SELECT")
        for (round in 1..rounds) for ((index, mode) in modes.withIndex()) {
            val board = when (mode) {
                "CSV" -> Board.TEST
                "LOG", "SELECT" -> Board.IDLE
                else -> Board.valueOf(mode)
            }
            val order = if ((round + index) % 2 == 1) listOf(0, 1) else listOf(1, 0)
            val signatures = mutableListOf<String>()
            for (id in order) {
                val app = both[id]
                val tag = if (id == 0) "before" else "after"
                val prefix = "$mode,$round,$tag"
                val trip = Trip(TurnsPerKm(50.0, 225000.0))
                val start = 2100000L
                if (board == Board.TRIP) {
                    for (ms in 0L until start step 1000L) trip.add(ms, 10.0 + (ms / 300000) * 2, 4500.0)
                }
                app.put("trip", trip)
                app.put("snapshot", null)
                app.put("picked", null)
                app.put("scan", null)
                app.session.extremes.reset()
                app.page(if (mode == "LOG") 2 else if (board == Board.IDLE) 1 else 0)
                if (board != Board.IDLE) app.put("board", board.ordinal)
                var now = start
                val link = DemoLink()
                val elm = Elm327(link, {}, { now }, { now += it })
                elm.init()
                val scan = if (mode == "SELECT") DtcReader(elm).scan() else null
                app.put("scan", scan)
                val codes = scan?.rows().orEmpty()
                val pick = if (scan == null) null else app.cls.declaredMethods.single { it.name == "pick" }.apply { isAccessible = true }
                val csv = File(dir, "$device-$round-$tag.csv.tmp")
                if (mode == "CSV") {
                    Recorder::class.java.getDeclaredField("out").apply { isAccessible = true }.set(app.recorder, csv.bufferedWriter())
                    Recorder::class.java.getDeclaredField("rows").apply { isAccessible = true }.set(app.recorder, 0)
                }
                app.build.invoke(app.a)
                check(app.session.board == board)
                val view = app.root()
                val leaves = mutableListOf<Leaf>()
                collect(view, leaves)
                val dirty = ArrayList<View>(leaves.size)
                // Identical UI stimulus in both versions. Test polling separately.
                val live = BaselineLiveReader(elm, { now }, app.session.extremes::add)
                val data = Array(samples) { LongArray(5) }
                var gcStart = 0L
                var gcTime = 0L
                val log = List(10) { "22 B0 43 -> 7ED0562B043ACD$it" }
                repeat(warm + samples) { frame ->
                    now += if (board == Board.IDLE) 2000 else 250
                    live.cycle(board)
                    val snapshot = live.snapshot()
                    if (frame == warm) {
                        gcStart = gc.sumOf { count.invoke(it) as Long }
                        gcTime = gc.sumOf { elapsed.invoke(it) as Long }
                    }
                    val startBytes = bytesUsed()
                    val begin = System.nanoTime()
                    app.bind.invoke(app.a, snapshot)
                    if (mode == "LOG") {
                        for (cmd in log) app.log.invoke(app.a, cmd)
                        app.flush?.run() // one batch, detached from the UI looper
                    }
                    if (pick != null) {
                        val code = codes[frame % codes.size]
                        if (id == 0) pick.invoke(app.a, code)
                        else {
                            val text = leaves.first { ((it.v as? TextView)?.text ?: "").contains(code.dtc.code) }.v
                            val row = if (device == "phone") (text.parent as View).parent as View else text.parent as View
                            pick.invoke(app.a, code, row)
                        }
                    }
                    val bound = System.nanoTime()
                    val root = if (pick != null) app.root() else view
                    root.measure(width, height)
                    root.layout(0, 0, w, h)
                    root.draw(canvas)
                    val end = System.nanoTime()
                    val bytes = bytesUsed() - startBytes
                    dirty.clear()
                    if (pick == null) for (leaf in leaves) if (leaf.changed()) dirty.add(leaf.v)
                    val subStart = System.nanoTime()
                    for (v in dirty) v.draw(canvas)
                    val subEnd = System.nanoTime()
                    if (frame >= warm) {
                        val d = data[frame - warm]
                        d[0] = bound - begin
                        d[1] = end - begin
                        d[2] = if (pick == null) d[0] + subEnd - subStart else -1L
                        d[3] = bytes
                        d[4] = dirty.size.toLong()
                    }
                }
                val collections = gc.sumOf { count.invoke(it) as Long } - gcStart
                val duration = gc.sumOf { elapsed.invoke(it) as Long } - gcTime
                val rows = if (mode == "CSV") app.recorder.rows else 0
                if (mode == "CSV") {
                    app.recorder.stop()
                    check(rows == warm + samples && csv.readLines().size == rows)
                    if (signatures.isNotEmpty()) {
                        val other = File(dir, "$device-$round-" + (if (id == 0) "after" else "before") + ".csv.tmp")
                        check(csv.readLines().map { it.substringAfter(',') } == other.readLines().map { it.substringAfter(',') })
                    }
                }
                val lows = Extremes.WATCHED.joinToString(",") { app.session.extremes[it]?.low.toString() }
                val signature = "${trip.total.kwh},${trip.total.turns},${trip.total.millis},$rows,$lows"
                signatures.add(signature)
                counters.appendText("$prefix,$collections,$duration,$signature\n")
                raw.appendText(buildString { data.forEachIndexed { i, d -> appendLine("$prefix,$i," + d.joinToString(",")) } })
            }
            check(signatures[0] == signatures[1])
        }
        current.destroy()
        old.destroy()
    }
}


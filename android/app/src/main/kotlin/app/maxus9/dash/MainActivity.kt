package app.maxus9.dash

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.maxus9.dash.core.Answer
import app.maxus9.dash.core.Board
import app.maxus9.dash.core.ClearPermit
import app.maxus9.dash.core.ClearReport
import app.maxus9.dash.core.ClearResult
import app.maxus9.dash.core.ClearStep
import app.maxus9.dash.core.Dtc
import app.maxus9.dash.core.DtcClearer
import app.maxus9.dash.core.DtcInfo
import app.maxus9.dash.core.DtcReply
import app.maxus9.dash.core.DtcRow
import app.maxus9.dash.core.DtcScan
import app.maxus9.dash.core.Exist
import app.maxus9.dash.core.Extremes
import app.maxus9.dash.core.Fate
import app.maxus9.dash.core.FreezeReply
import app.maxus9.dash.core.Group
import app.maxus9.dash.core.Module
import app.maxus9.dash.core.Pid
import app.maxus9.dash.core.Snapshot
import app.maxus9.dash.core.Trip
import app.maxus9.dash.core.TurnsPerKm
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

class MainActivity : Activity() {
    private enum class Page { LIVE, DIAG, INFO }
    /** What the user asked to clear. [all] = every code in each listed ECU. */
    private class Target(val codes: List<Pair<DtcReply, Dtc>>, val all: Boolean) {
        val ecus get() = codes.map { it.first }.distinctBy { it.ecu }
    }
    private class Tile(val name: TextView, val value: TextView)

    private lateinit var session: ObdSession
    private lateinit var updater: Updater
    private lateinit var status: TextView
    private var updateLine: TextView? = null
    private var updateShown = Update.IDLE
    private val tiles = LinkedHashMap<String, Tile>()
    private lateinit var scale: TurnsPerKm
    private lateinit var trip: Trip            // starts with the app, see [onCreate]
    private var tripLine: TextView? = null
    private var tripBars: Bars? = null
    private var powerBar: Gauge? = null
    private var socBar: Gauge? = null
    private val moduleViews = mutableListOf<TextView>()
    private var logView: TextView? = null

    private var reading = true                 // the user's start/stop choice, kept between runs
    private var board = 0                      // index into BOARDS
    private var page = Page.LIVE
    private var scan: DtcScan? = null
    private var scanNote = ""
    private var scanning = false
    private var details = false                // the part below the code table
    private var toDetails = false              // scroll there once
    private var picked: DtcRow? = null         // always a line of [scan]
    private var diagScroll: ScrollView? = null
    private var scrollY = 0                    // build() makes a new list: keep its place
    private var scanStep: TextView? = null
    private var target: Target? = null          // set while the confirmation is shown
    private var clearing: Target? = null
    private var clearFile: File? = null
    private var cleared: Pair<Target, ClearReport>? = null
    private var freezing: Pair<DtcReply, Dtc>? = null
    private var frozen: Pair<Dtc, List<FreezeReply>>? = null
    private lateinit var recorder: Recorder
    private lateinit var checkIn: CheckIn
    private var recordLine: TextView? = null
    private var recordNote = ""
    private val busy get() = scanning || clearing != null || freezing != null
    private var snapshot: Snapshot? = null
    private var statusText = ""
    private var statusColor = MUTED
    private val logLines = ArrayDeque<String>()

    private val prefs by lazy { getSharedPreferences("dash", MODE_PRIVATE) }
    private val adapter: BluetoothAdapter?
        get() = (getSystemService(BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    /** Redraws once a second so values that went stale turn into "--". */
    private val ticker = object : Runnable {
        override fun run() { showValues(); window.decorView.postDelayed(this, 1000) }
    }

    private val btState = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                BluetoothAdapter.STATE_ON, BluetoothAdapter.STATE_OFF -> { connect(); build() }
            }
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        reading = prefs.getBoolean("reading", true)
        board = prefs.getInt("board", 0).coerceIn(BOARDS.indices)
        scale = TurnsPerKm(prefs.getFloat("learnedKm", 0f).toDouble(), prefs.getFloat("learnedTurns", 0f).toDouble()) { km, turns ->
            prefs.edit().putFloat("learnedKm", km.toFloat()).putFloat("learnedTurns", turns.toFloat()).apply()
        }
        trip = Trip(scale)
        session = ObdSession(::onPhase, ::onSnapshot, ::onScanStep, ::onScanDone, ::onClearDone, ::onFreezeDone) { line ->
            runOnUiThread { addLog(line) }
        }
        updater = Updater(applicationContext, ::addLog, ::onUpdate)
        recorder = Recorder(applicationContext, ::addLog)
        checkIn = CheckIn(prefs) { line -> runOnUiThread { addLog(line) } }
        build()
        if (!hasPermission()) requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 1)
    }

    // Reading runs only while the screen is visible.
    override fun onStart() {
        super.onStart()
        registerReceiver(btState, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
        connect()
        window.decorView.postDelayed(ticker, 1000)
        updater.checkIfDue()
        checkIn.runIfDue()
    }

    override fun onResume() { super.onResume(); updater.onResume() }

    override fun onDestroy() { updater.close(); super.onDestroy() }

    override fun onStop() {
        window.decorView.removeCallbacks(ticker)
        session.stop()
        unregisterReceiver(btState)
        stopRecording()
        abandonScan()
        snapshot = null
        showValues()
        super.onStop()
    }

    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); build() }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) { connect(); build() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (target != null) { target = null; build() }
        else if (page != Page.LIVE) { page = Page.LIVE; build() } else @Suppress("DEPRECATION") super.onBackPressed()
    }

    private fun hasPermission() = Build.VERSION.SDK_INT < 31 ||
        checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    // ---------------------------- connection ----------------------------

    private fun connect() {
        session.stop()
        snapshot = null
        showValues()
        abandonScan()
        // Let the screen sleep as usual while nothing is being read.
        val keepOn = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (reading) window.addFlags(keepOn) else window.clearFlags(keepOn)
        if (!reading) { setStatus("Stopped · the ELM327 is free for other apps", MUTED); return }
        val bt = adapter
        when {
            bt == null -> setStatus("This device has no Bluetooth the app can use", RED)
            !hasPermission() -> setStatus("Bluetooth is not allowed yet · open Connection", RED)
            !bt.isEnabled -> setStatus("Bluetooth is off · turn it on in the system settings", RED)
            else -> chosenDevice(bt)?.let(session::start)
                ?: setStatus("No ELM327 chosen · open Connection", RED)
        }
    }

    private fun setReading(on: Boolean) {
        if (busy) return
        reading = on
        prefs.edit().putBoolean("reading", on).apply()
        connect()
        build()
    }

    /** The saved adapter, else the only paired device that looks like one. */
    @SuppressLint("MissingPermission")
    private fun chosenDevice(bt: BluetoothAdapter): BluetoothDevice? {
        val paired = ObdSession.paired(bt)
        val saved = prefs.getString("device", null)
        return paired.firstOrNull { it.address == saved }
            ?: paired.filter { d -> HINTS.any { (d.name ?: "").uppercase(Locale.ROOT).contains(it) } }.singleOrNull()
    }

    private fun onPhase(p: Phase, seconds: Int) = when (p) {
        Phase.LIVE -> setStatus("Reading from the car", GREEN)
        Phase.CONNECTING -> setStatus("Connecting to the ELM327…", AMBER)
        Phase.WAITING -> setStatus("Cannot connect · trying again in $seconds s", RED)
        Phase.CAR_SILENT -> setStatus("ELM327 connected, but the car is silent · switch the car to READY", AMBER)
    }.also { if (p == Phase.WAITING) { snapshot = null; showValues() } }

    private fun onSnapshot(s: Snapshot) { snapshot = s; trip.add(s); record(s); showValues() }

    // ---------------------------- app update ----------------------------

    private fun onUpdate() {
        updateLine?.text = updateText()
        if (updater.state == updateShown && updater.problem.isEmpty()) return
        updateShown = updater.state
        if (target == null) build()                // never disturb the clear confirmation
    }

    private fun updateText() = when (updater.state) {
        Update.IDLE -> updater.problem
        Update.CHECKING -> "Checking for updates…"
        Update.CURRENT -> "This is the latest version"
        Update.AVAILABLE -> "Version ${updater.release?.version} is available" +
            updater.problem.let { if (it.isEmpty()) "" else " · $it" }
        Update.DOWNLOADING -> "Downloading ${updater.percent}%"
        Update.INSTALLING -> "Installing · the app closes by itself, then open it again"
    }

    private fun startUpdate() {
        if (busy) return
        if (packageManager.canRequestPackageInstalls()) { updater.install(); return }
        val uri = Uri.parse("package:$packageName")
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, uri))
        } catch (e: ActivityNotFoundException) {
            addLog("update: no settings page for install permission")
            updater.install()                      // the system installer asks instead
        }
    }

    // ---------------------------- trouble codes ----------------------------

    private fun startScan() {
        if (busy || updater.busy) return
        scan = null
        cleared = null
        forgetLines()
        scanning = session.scan()
        scanNote = if (scanning) "Starting the scan…"
            else if (!reading) "Stopped · press Read before scanning"
            else "Cannot scan: the ELM327 is not connected"
        build()
    }

    /** The lines on the screen belong to one scan. */
    private fun forgetLines() { picked = null; frozen = null; details = false; scrollY = 0; diagScroll = null }

    private fun abandonScan() {
        if (!busy && target == null) return
        target = null
        if (freezing != null) { onFreezeDone(null); return }
        if (clearing != null) { onClearDone(null); return }
        if (scanning) scanNote = "Scan cancelled · scan again"
        scanning = false
        if (page == Page.DIAG) build()
    }

    private fun onScanStep(name: String) {
        scanNote = "Reading $name…"
        scanStep?.text = scanNote
    }

    private fun onScanDone(result: DtcScan?) {
        if (!scanning) return
        scanning = false
        scan = result
        val now = Date()
        scanNote = when {
            result == null -> "The connection dropped during the scan · scan again"
            else -> "Scanned at " + stamp("HH:mm:ss", now) +
                if (save(result, now)) " · saved on this device" else " · could not be saved"
        }
        if (page == Page.DIAG) build()
    }

    /** Keeps the raw answers of the last 50 scans in the app's private storage. */
    private fun save(s: DtcScan, at: Date): Boolean = try {
        val dir = File(filesDir, "dtc").apply { mkdirs() }
        File(dir, stamp("yyyyMMdd-HHmmss", at) + ".json")
            .writeText(JSONObject().put("time", at.time).put("replies", json(s)).toString(1))
        dir.listFiles().orEmpty().sortedByDescending { it.name }.drop(50).forEach { it.delete() }
        true
    } catch (e: IOException) {
        addLog("save: ${e.message}")
        false
    }

    private fun json(s: DtcScan) = JSONArray().apply {
        for (r in s.replies) put(JSONObject().put("ecu", r.ecu).put("request", r.request)
            .put("answer", r.answer.name).put("nrc", r.nrc ?: JSONObject.NULL).put("raw", r.raw))
    }

    // ---------------------------- clearing codes ----------------------------

    /** Runs when the confirm button has been held long enough. */
    private fun startClear(t: Target) {
        val s = scan
        if (target !== t || s == null || busy || updater.busy) return
        target = null
        cleared = null
        val permits = if (t.all) t.ecus.map { ClearPermit.issue(s, it.ecu, null) }
            else t.codes.map { (r, c) -> ClearPermit.issue(s, r.ecu, c) }
        val ready = permits.filterNotNull()
        scanNote = when {
            ready.isEmpty() || ready.size != permits.size -> "Not cleared · the scan is older than 5 minutes, scan again"
            !saveBeforeClear(s, ready) -> "Not cleared · the old codes could not be saved first"
            !session.clear(ready) -> "Not cleared · the ELM327 is not connected"
            else -> { clearing = t; "Checking that this is a parked MAXUS 9…" }
        }
        build()
    }

    /** The codes must be on disk before anything is erased. These files are never pruned. */
    private fun saveBeforeClear(s: DtcScan, permits: List<ClearPermit>): Boolean = try {
        val now = Date()
        val sends = JSONArray()
        for (p in permits) sends.put(JSONObject().put("ecu", p.ecu).put("request", p.request))
        val dir = File(filesDir, "clear").apply { mkdirs() }
        clearFile = File(dir, stamp("yyyyMMdd-HHmmss", now) + ".json").apply {
            writeText(JSONObject().put("time", now.time).put("before", json(s)).put("clear", sends).toString(1))
        }
        true
    } catch (e: IOException) {
        addLog("save: ${e.message}")
        false
    }

    private fun saveAfterClear(r: ClearReport): Boolean {
        val f = clearFile ?: return false
        return try {
            val steps = JSONArray()
            for (x in r.steps) steps.put(JSONObject().put("ecu", x.ecu).put("request", x.request)
                .put("result", x.result.name).put("nrc", x.nrc ?: JSONObject.NULL).put("raw", x.raw))
            // A separate file, so a failed write cannot damage the record made before.
            File(f.parentFile, f.nameWithoutExtension + "-result.json").writeText(JSONObject()
                .put("steps", steps).put("after", r.after?.let(::json) ?: JSONObject.NULL).toString(1))
            true
        } catch (e: IOException) {
            addLog("save: ${e.message}")
            false
        }
    }

    /** [r] null = the link was lost, so the command may or may not have been sent. */
    private fun onClearDone(r: ClearReport?) {
        val t = clearing ?: return
        clearing = null
        forgetLines()
        if (r == null) {
            scan = null
            scanNote = "Clearing was interrupted · result unknown, scan again"
        } else {
            cleared = t to r
            scanNote = when {
                saveAfterClear(r) -> "The codes before clearing and the result are saved on this device"
                else -> "The codes before clearing are saved · the result could not be saved"
            }
            r.after?.let { scan = it }
        }
        clearFile = null
        if (page == Page.DIAG) build()
    }

    // ---------------------------- stored records ----------------------------

    private fun startFreeze(r: DtcReply, c: Dtc) {
        if (busy || updater.busy) return
        frozen = null
        scanNote = if (session.freeze(r.ecu, c)) { freezing = r to c; "Reading the stored data of ${c.code}…" }
            else "Cannot read: the ELM327 is not connected"
        build()
    }

    /** [l] null = the link was lost. */
    private fun onFreezeDone(l: List<FreezeReply>?) {
        val (r, c) = freezing ?: return
        freezing = null
        frozen = l?.let { c to it }
        scanNote = when {
            l == null -> "The connection dropped · try again"
            saveFreeze(r, c, l) -> "${c.code} read · saved on this device"
            else -> "${c.code} read · could not be saved"
        }
        if (page == Page.DIAG) build()
    }

    private fun saveFreeze(r: DtcReply, c: Dtc, l: List<FreezeReply>): Boolean = try {
        val now = Date()
        val replies = JSONArray()
        for (f in l) replies.put(JSONObject().put("request", f.request).put("answer", f.answer.name)
            .put("nrc", f.nrc ?: JSONObject.NULL).put("raw", f.raw))
        File(File(filesDir, "freeze").apply { mkdirs() }, stamp("yyyyMMdd-HHmmss", now) + ".json")
            .writeText(JSONObject().put("time", now.time).put("ecu", r.ecu).put("code", c.code)
                .put("status", c.status).put("replies", replies).toString(1))
        true
    } catch (e: IOException) {
        addLog("save: ${e.message}")
        false
    }

    // ---------------------------- recording ----------------------------

    private fun toggleRecording() {
        if (recorder.active) {
            stopRecording()
        } else {
            val name = "12v-" + stamp("yyyyMMdd-HHmmss", Date()) + ".csv"
            val header = (listOf("time") + CSV.map { it.name } + "OBD_12V_lowest").joinToString(",")
            recordNote = if (recorder.start(name, header)) "" else "This device does not let the app create the file"
        }
        build()
    }

    private fun stopRecording() {
        if (!recorder.active) return
        recorder.stop()
        recordNote = "${recorder.rows} rows saved to ${recorder.place}"
    }

    private fun record(s: Snapshot) {
        if (!recorder.active) return
        val cells = CSV.map { p -> s[p]?.let { "%.3f".fmt(it) } ?: "" }
        val low = session.extremes[Pid.OBD_12V]?.low?.let { "%.1f".fmt(it) } ?: ""
        recorder.row((listOf(stamp("yyyy-MM-dd HH:mm:ss.SSS", Date())) + cells + low).joinToString(","))
        if (!recorder.active) { recordNote = "Recording stopped: the file could not be written"; build() }
    }

    private fun stamp(pattern: String, at: Date) = SimpleDateFormat(pattern, Locale.US).format(at)

    private fun setStatus(text: String, color: Int) {
        statusText = text; statusColor = color
        status.text = "●  $text"; status.setTextColor(color)
    }

    private fun addLog(line: String) {
        logLines.addLast(line.take(200))
        while (logLines.size > 80) logLines.removeFirst()
        logView?.text = logLines.reversed().joinToString("\n")
    }

    // ------------------------------ screen ------------------------------

    private fun build() {
        diagScroll?.let { scrollY = it.scrollY }
        diagScroll = null
        logView = null
        scanStep = null
        updateLine = null
        tripLine = null
        tripBars = null
        powerBar = null
        socBar = null
        tiles.clear()
        moduleViews.clear()
        recordLine = null
        session.board = if (page == Page.LIVE) BOARDS[board].first else Board.IDLE
        if (session.board != Board.TEST) stopRecording()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            fitsSystemWindows = true
        }
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        status = TextView(this).apply { textSize = 17f; maxLines = 2 }
        // On a phone held upright the buttons leave no room for the status.
        if (phone()) root.addView(status, LinearLayout.LayoutParams(-1, -2))
        else bar.addView(status, LinearLayout.LayoutParams(0, -2, 1f))
        for ((p, label) in listOf(Page.LIVE to "Live", Page.DIAG to "Diag",
            Page.INFO to if (updater.state != Update.AVAILABLE) "Connection" else if (phone()) "Update" else "Connection · update"))
            bar.addView(button(label) { page = p; target = null; build() }.apply { isEnabled = p != page })
        // Kept apart from the page buttons, so it is not hit by mistake.
        bar.addView(button(if (reading) "Stop" else "Read") { setReading(!reading) }.apply { isEnabled = !busy },
            LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(14) })
        root.addView(bar, LinearLayout.LayoutParams(-1, -2))
        val body = when (page) {
            Page.LIVE -> liveView()
            Page.DIAG -> diagView()
            Page.INFO -> infoView()
        }
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        setStatus(statusText, statusColor)
        showValues()
    }

    /** The current board, with tabs. Swiping left or right changes it too. */
    private fun liveView(): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val body = when (BOARDS[board].first) {
            Board.BATTERY -> batteryView()
            Board.DRIVE -> grid(DRIVE_TILES)
            Board.TRIP -> tripView()
            Board.TEST -> testView()
            else -> mainView()
        }
        col.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        val tabs = LinearLayout(this).apply { gravity = Gravity.CENTER }
        for ((i, b) in BOARDS.withIndex()) tabs.addView(TextView(this).apply {
            text = (if (i == board) "●  " else "○  ") + b.second
            textSize = if (phone()) 13f else 16f
            gravity = Gravity.CENTER
            minHeight = dp(34)
            (if (phone()) dp(5) else dp(18)).let { setPadding(it, 0, it, 0) }
            setTextColor(if (i == board) Color.WHITE else MUTED)
            setOnClickListener { showBoard(i) }
        })
        col.addView(tabs, LinearLayout.LayoutParams(-1, -2))
        return SwipeFrame(this) { step -> showBoard(board + step) }.apply { addView(col) }
    }

    private fun showBoard(i: Int) {
        if (i == board || i !in BOARDS.indices) return
        board = i
        prefs.edit().putInt("board", i).apply()
        build()
    }

    private fun phone() = resources.configuration.screenWidthDp < 600

    private fun wide() = resources.configuration.let { it.screenWidthDp >= it.screenHeightDp }

    private fun grid(keys: List<String>): LinearLayout {
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (row in keys.chunked(if (wide()) 3 else 2)) {
            val line = LinearLayout(this)
            for (key in row) line.addView(tile(key), LinearLayout.LayoutParams(0, -1, 1f).margin())
            grid.addView(line, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        return grid
    }

    /** Power and charge large with a bar each, the other values small below. */
    private fun mainView(): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val power = Gauge(this, listOf(-60, 0, 60, 120, 180), AMBER, GREEN).also { powerBar = it }
        val soc = Gauge(this, listOf(0, 50, 100), GREEN, GREEN).also { socBar = it }
        val big = LinearLayout(this)
        for ((key, gauge, weight) in listOf(Triple(T_POWER, power, 1.5f), Triple(T_SOC, soc, 1f))) {
            val t = tile(key, 96).apply { addView(gauge, LinearLayout.LayoutParams(-1, -2)) }
            big.addView(t, LinearLayout.LayoutParams(0, -1, weight).margin())
        }
        col.addView(big, LinearLayout.LayoutParams(-1, 0, 1.5f))
        if (wide()) {
            val line = LinearLayout(this)
            for ((key, label) in SMALL) line.addView(tile(key, 32, label), LinearLayout.LayoutParams(0, -1, 1f).margin())
            col.addView(line, LinearLayout.LayoutParams(-1, 0, 1f))
        } else {
            col.addView(grid(SMALL.map { it.first }), LinearLayout.LayoutParams(-1, 0, 4f))
        }
        return col
    }

    private fun batteryView(): View {
        val columns = if (wide()) 4 else 2
        val rows = Module.DIDS.indices.chunked(columns)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val top = LinearLayout(this)
        for (key in listOf(T_CELL_MAX, T_CELL_MIN, T_SPREAD))
            top.addView(tile(key), LinearLayout.LayoutParams(0, -1, 1f).margin())
        col.addView(top, LinearLayout.LayoutParams(-1, 0, 1.6f))
        col.line("Lowest / highest cell per module · formula not confirmed on the MAXUS 9 yet", AMBER, 14f)
        for (row in rows) {
            val line = LinearLayout(this)
            for (i in row) line.addView(TextView(this).apply {
                textSize = 15f
                maxLines = 2
                gravity = Gravity.CENTER
                background = panel()
                moduleViews += this
            }, LinearLayout.LayoutParams(0, -1, 1f).margin())
            col.addView(line, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        return col
    }

    private fun tripView(): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        tripLine = TextView(this).apply { textSize = if (phone()) 16f else 20f; setTextColor(Color.WHITE) }
        top.addView(tripLine, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(button("Reset trip") { trip = Trip(scale); showValues() })
        col.addView(top, LinearLayout.LayoutParams(-1, -2))
        tripBars = Bars(this, Trip.SHOWN).also { col.addView(it, LinearLayout.LayoutParams(-1, 0, 1f)) }
        col.line("kWh/100 km per ${Trip.SLICE_MIN} minutes · estimated from motor turns and the odometer · " +
            "counts only while this app is on the screen", MUTED, 13f)
        return col
    }

    private fun showTrip() {
        val chart = tripBars ?: return
        val all = trip.total
        val average = trip.per100(all)
        tripLine?.text = listOfNotNull(
            average?.let { "This trip: %.1f kWh/100 km".fmt(it) } ?: "This trip",
            trip.km(all)?.let { "%.1f km".fmt(it) }
                ?: "learning distance: ${scale.learnedKm.toInt()} of ${TurnsPerKm.NEEDED_KM} km",
            "%.1f kWh".fmt(all.kwh).replace('-', '−'),
            "${all.millis / 60_000} min").joinToString(" · ")
        val slices = trip.recent()
        chart.show(slices.map { s ->
            val v = trip.per100(s)
            val from = s.index * Trip.SLICE_MIN
            Bars.Bar(if (s === slices.last()) "now" else "$from–${from + Trip.SLICE_MIN}", when {
                s.millis == 0L -> "–"
                v != null -> "%.0f".fmt(v).replace('-', '−')
                else -> (if (trip.km(s) == null) "" else "P ") + "%.1f kWh".fmt(s.kwh).replace('-', '−')
            }, v)
        }, average)
    }

    /** Live check of the 12 V findings: docs/findings/18-ccu-dcdc-and-other-ecus.md. */
    private fun testView(): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(grid(TEST_TILES), LinearLayout.LayoutParams(-1, 0, 1f))
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        recordLine = TextView(this).apply { textSize = 14f; maxLines = 2; setTextColor(MUTED) }
        row.addView(recordLine, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(button("Reset lows") { session.extremes.reset(); recordNote = ""; showValues() })
        row.addView(button(if (recorder.active) "Stop recording" else "Record CSV") { toggleRecording() }
            .apply { isEnabled = recorder.active || reading })
        col.addView(row, LinearLayout.LayoutParams(-1, -2))
        return col
    }

    private fun showTest(s: Snapshot?) {
        val line = recordLine ?: return
        for ((key, pid) in listOf(T_DCDC_V to Pid.DCDC_V, T_IMCU_V to Pid.IMCU_12V, T_OBD_V to Pid.OBD_12V)) {
            val v = s?.get(pid)
            set(key, v?.let { "%.1f V".fmt(it) }, if (v == null) MUTED else voltColor(v))
            val low = session.extremes[pid]?.low
            tiles[key]?.name?.run {
                text = key + (low?.let { " · lowest %.1f".fmt(it) } ?: "")
                setTextColor(if (low != null && low < LOW_V) RED else MUTED)
            }
        }
        val wrong = s?.dcdcAddsUp == false
        set(T_DCDC_A, s?.get(Pid.DCDC_A)?.let { "%.0f A".fmt(it) })
        set(T_DCDC_W, s?.get(Pid.DCDC_W)?.let { "%,.0f W".fmt(it) }, if (wrong) AMBER else Color.WHITE)
        tiles[T_DCDC_W]?.name?.text = T_DCDC_W + if (wrong) " · does not match V×A" else ""
        set(T_DROP, s?.wiringDrop?.let { "%.1f V".fmt(it) })
        val load = s?.get(Pid.DCDC_LOAD)
        val temp = s?.get(Pid.DCDC_TEMP)
        set(T_LOAD, if (load == null || temp == null) null else "%.0f %% · %.0f °C".fmt(load, temp))
        val flags = s?.get(Pid.DCDC_FLAGS)?.toLong()
        set(T_FLAGS, flags?.let { if (it == 0L) "none" else "%08X".fmt(it) }, if (flags == 0L) Color.WHITE else RED)
        set(T_INSULATION, s?.get(Pid.INSULATION)?.let { "%,.0f kΩ".fmt(it) })
        line.text = when {
            recorder.active -> "Recording ${recorder.rows} rows · ${recorder.place}"
            recordNote.isNotEmpty() -> recordNote
            else -> "Unconfirmed values · time of each low: " + Extremes.WATCHED.zip(listOf("DC-DC", "IMCU", "OBD"))
                .joinToString(" · ") { (p, n) ->
                    n + " " + (session.extremes[p]?.let { stamp("HH:mm:ss", Date(it.lowAt)) } ?: "--")
                }
        }
    }

    /** Limits from SAIC's MG4 manuals: fault below 9 V or above 16 V, normal from 12 V. */
    private fun voltColor(v: Double) = if (v < LOW_V || v > 16) RED else if (v < 12) AMBER else Color.WHITE

    private fun panel() = GradientDrawable().apply { setColor(PANEL); cornerRadius = dp(10).toFloat() }

    private fun tile(key: String, most: Int = 72, label: String = key): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = panel()
        }
        val name = TextView(this).apply { text = label; textSize = 16f; setTextColor(MUTED); maxLines = 1 }
        val value = TextView(this).apply {
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            maxLines = 1
            setAutoSizeTextTypeUniformWithConfiguration(14, most, 2, TypedValue.COMPLEX_UNIT_SP)
        }
        box.addView(name, LinearLayout.LayoutParams(-1, -2))
        box.addView(value, LinearLayout.LayoutParams(-1, 0, 1f))
        tiles[key] = Tile(name, value)
        return box
    }

    private fun showValues() {
        showTrip()
        if (tiles.isEmpty()) return
        val s = snapshot
        val kw = s?.powerKw
        val turning = abs(s?.get(Pid.MOTOR_RPM) ?: 0.0) > 5      // a parked motor can read -1
        set(T_POWER, kw?.let { when {
            abs(it) < 0.05 -> unit("0.0", "kW")
            it > 0 -> unit("%.1f".fmt(it), "kW out")
            else -> unit("−%.1f".fmt(-it), if (turning) "kW regen" else "kW charging")
        } }, if ((kw ?: 0.0) < -0.05) GREEN else Color.WHITE)
        powerBar?.value = kw
        val soc = s?.dashSoc
        set(T_SOC, soc?.let { unit((if (it.compared) "" else "~") + it.percent, "%") })
        tiles[T_SOC]?.name?.text = T_SOC + (if (phone()) "" else " · as on the dash, estimated") +
            (soc?.let { " · raw %.1f %%".fmt(it.raw) } ?: "")
        socBar?.value = soc?.percent?.toDouble()
        set(T_RPM, s?.get(Pid.MOTOR_RPM)?.let { "%,.0f rpm".fmt(it) })
        set(T_AMP, s?.get(Pid.CURRENT)?.let { "%.1f A".fmt(it) })
        set(T_VOLT, s?.get(Pid.PACK_V)?.let { "%.1f V".fmt(it) })
        set(T_TEMP, s?.temps?.let { (lo, hi) -> "%.1f–%.1f °C".fmt(lo, hi) })
        set(T_SPREAD, s?.spreadMv?.let { "%.0f mV".fmt(abs(it)) })
        set(T_SOH, s?.get(Pid.SOH)?.let { "%.1f %%".fmt(it) })
        set(T_AUX, s?.get(Pid.AUX_12V)?.let { "%.0f V".fmt(it) })
        for ((key, pid) in listOf(T_CELL_MAX to Pid.CELL_MAX, T_CELL_MIN to Pid.CELL_MIN)) {
            set(key, s?.get(pid)?.let { "%.3f V".fmt(it) })
            tiles[key]?.name?.text = key + (s?.cellNumber(pid)?.let { " · cell #$it" } ?: "")
        }
        set(T_TORQUE, s?.get(Pid.TORQUE)?.let { "%.0f".fmt(it) })
        set(T_MOTOR_TEMP, s?.get(Pid.MOTOR_TEMP)?.let { "%.0f °C".fmt(it) })
        set(T_REGEN, s?.get(Pid.REGEN)?.let { listOf("Low", "Medium", "High")[it.toInt()] })
        set(T_ODO, s?.get(Pid.ODOMETER)?.let { "%,.0f km".fmt(it) })
        showTest(s)
        for ((i, v) in moduleViews.withIndex()) {
            val m = s?.module(i)
            v.text = "Module ${i + 1}  " + (m?.let {
                "%.3f / %.3f V\n%.1f / %.1f °C".fmt(it.v1, it.v2, it.t1, it.t2) } ?: "--")
            v.setTextColor(if (m == null) MUTED else Color.WHITE)
        }
    }

    /** "42.5" large, its unit smaller and grey. */
    private fun unit(number: String, unit: String) = SpannableString("$number $unit").apply {
        setSpan(RelativeSizeSpan(0.45f), number.length, length, 0)
        setSpan(ForegroundColorSpan(MUTED), number.length, length, 0)
    }

    private fun set(key: String, text: CharSequence?, color: Int = Color.WHITE) {
        val t = tiles[key] ?: return
        t.value.text = text ?: "--"
        t.value.setTextColor(if (text == null) MUTED else color)
    }

    private fun LinearLayout.line(t: String, color: Int = Color.WHITE, size: Float = 16f) =
        TextView(context).apply { text = t; textSize = size; setTextColor(color); setPadding(0, dp(4), 0, dp(4)) }
            .also { addView(it) }

    /** Title, buttons and column names stay put, the lines scroll. A narrow screen has the buttons at the bottom. */
    private fun diagView(): View {
        val inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        target?.let { confirmView(inner, it); return ScrollView(this).apply { addView(inner) } }

        val s = scan
        val rows = s?.rows().orEmpty()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(button("Scan codes") { startScan() }.apply { isEnabled = !busy && !updater.busy })
        val roomy = resources.configuration.screenWidthDp >= 1000
        val text = LinearLayout(this).apply {
            orientation = if (roomy) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), 0, dp(6), 0)
        }
        if (s != null) summary(text, s)
        scanStep = text.line(if (s == null && scanNote.isEmpty()) INTRO else scanNote, MUTED, 14f)
            .apply { if (roomy && s != null) setPadding(dp(12), dp(4), 0, dp(4)) }
        top.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
        if (s != null && roomy) top.addView(actions(s))
        col.addView(top, LinearLayout.LayoutParams(-1, -2))
        if (s != null && s.answered && s.unread.isNotEmpty())
            col.line("Could not read: " + s.unread.joinToString(", ") { it.name } +
                " · so nothing can be said about these systems", AMBER)
        if (rows.isNotEmpty())
            col.addView(cells(listOf("No.", "Code", "ECU", "Description", "Exist", "Mileage"), Color.WHITE, 15f)
                .apply { setBackgroundColor(PANEL) }, LinearLayout.LayoutParams(-1, -2))

        cleared?.let { (asked, r) -> showCleared(inner, asked, r) }
        showRows(inner, rows)
        val end = inner.childCount
        if (s != null && details) showDetails(inner, s, rows)
        val scroll = ScrollView(this).apply { addView(inner) }
        col.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        if (s != null && !roomy) col.addView(actions(s), LinearLayout.LayoutParams(-1, -2))

        val jump = toDetails
        val y = scrollY
        toDetails = false
        // Only once the list has its size: before that, scrolling is cut back to 0.
        scroll.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                scroll.removeOnLayoutChangeListener(this)
                diagScroll = scroll
                scroll.scrollTo(0, if (jump) inner.getChildAt(end)?.top ?: y else y)
            }
        })
        return col
    }

    @SuppressLint("ClickableViewAccessibility")     // holding is the point: a tap must not clear
    private fun confirmView(col: LinearLayout, t: Target) {
        col.line(if (t.all) "Clear all codes" else "Clear this code", Color.WHITE, 24f)
        for ((r, c) in t.codes) {
            col.line(row(r, c), AMBER, 18f)
            DtcInfo.meaning(r.ecu, c.code)?.let { col.line(it, MUTED) }
        }
        if (t.all) col.line("This erases every code in " + t.ecus.joinToString(", ") { it.name } +
            ", including codes not tested yet", AMBER)
        col.line("Clearing is not a repair. If the fault is still there, the code comes back.\n" +
            "It can erase data a workshop needs and cannot be undone. Photograph the codes first.")
        val hold = button(HOLD) {}.apply { isEnabled = false; minHeight = dp(52) }
        val fire = Runnable { if (hold.isAttachedToWindow) startClear(t) }
        fun release() { hold.removeCallbacks(fire); hold.text = HOLD }
        hold.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.parent.requestDisallowInterceptTouchEvent(true)
                    hold.text = "Keep holding…"
                    v.postDelayed(fire, 2000)
                }
                MotionEvent.ACTION_MOVE ->
                    if (e.x < 0 || e.y < 0 || e.x > v.width || e.y > v.height) release()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> release()
            }
            true
        }
        col.addView(CheckBox(this).apply {
            text = "The car is parked, gear P"; textSize = 20f; setTextColor(Color.WHITE); minHeight = dp(52)
            setOnCheckedChangeListener { _, on -> release(); hold.isEnabled = on }
        }, LinearLayout.LayoutParams(-2, -2))
        val row = LinearLayout(this)
        row.addView(hold, LinearLayout.LayoutParams(-2, -2))
        row.addView(button("Cancel") { target = null; build() }, LinearLayout.LayoutParams(-2, -2))
        col.addView(row)
    }

    private fun showCleared(col: LinearLayout, t: Target, r: ClearReport) {
        col.line("Result of clearing", Color.WHITE, 22f)
        for ((reply, c) in t.codes) {
            val (text, color) = when (r.fate(reply.ecu, c)) {
                Fate.GONE -> "gone" to GREEN
                Fate.STILL -> "still there" to AMBER
                Fate.UNKNOWN -> "result unknown" to AMBER
                Fate.NOT_SENT -> "not cleared" to MUTED
            }
            col.line("${c.code}   $text · ${reply.name}", color, 18f)
        }
        for (s in r.steps) col.line("${s.ecu}: ${told(s)}", MUTED)
        if (r.steps.size < t.ecus.size) col.line("Stopped before the remaining systems, because the previous one did not succeed", AMBER)
        if (details) for (s in r.steps)
            col.line("${s.ecu} ${s.request} -> ${s.raw}", MUTED, 13f).typeface = Typeface.MONOSPACE
    }

    private fun told(s: ClearStep) = when (s.result) {
        ClearResult.ACCEPTED -> "accepted the request"
        ClearResult.REFUSED -> "refused · ${DtcClearer.explain(s.nrc)}"
        ClearResult.UNKNOWN -> "sent, but no clear answer came back"
        ClearResult.NOT_SENT -> "nothing was sent · ${s.raw}"
    }

    private fun ask(t: Target) { target = t; build() }

    /** The totals, above the table. */
    private fun summary(col: LinearLayout, s: DtcScan) {
        if (!s.answered) {
            col.line("No system answered · switch the car to READY and scan again", RED, 20f)
            return
        }
        val found = s.replies.flatMap { it.codes }.filter { it.isProblem }
        val recent = found.count { it.isRecent }
        col.line((if (found.isEmpty()) "No fault codes in the systems that answered"
            else "Recent: $recent · History: ${found.size - recent}") +
            (if (s.untested > 0) " · not tested yet: ${s.untested}" else ""),
            if (s.problems > 0) AMBER else Color.WHITE, 20f)
    }

    /** One table line. A narrow screen has no room for the mileage, which is never known so far. */
    private fun cells(texts: List<String>, color: Int, size: Float) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        val roomy = resources.configuration.screenWidthDp >= 700
        val widths = if (roomy) listOf(44, 108, 68, 0, 96, 84) else listOf(30, 86, 52, 0, 76)
        for ((w, t) in widths.zip(texts)) addView(TextView(context).apply {
            text = t
            textSize = if (roomy) size else size - 3
            setTextColor(color)
            setPadding(dp(4), dp(2), dp(4), dp(2))
        }, if (w == 0) LinearLayout.LayoutParams(0, -2, 1f) else LinearLayout.LayoutParams(dp(w), -2))
    }

    private fun showRows(col: LinearLayout, rows: List<DtcRow>) {
        var group: Group? = null
        for (r in rows) {
            if (r.group != group) divider(col, r.group.title)
            group = r.group
            val c = r.dtc
            val color = when {
                c.exist == Exist.YES -> RED
                r.group == Group.RECENT -> AMBER
                r.group == Group.HISTORY -> Color.WHITE
                else -> MUTED
            }
            val text = DtcInfo.meaning(r.reply.ecu, c.code) ?: "No checked meaning yet, ask a workshop"
            val line = cells(listOf("${r.no}", c.code, r.ecu, text, c.exist.text, "–"), color, 17f)
            line.minimumHeight = dp(38)
            if (c === picked?.dtc) line.setBackgroundColor(PICKED)
            line.setOnClickListener { pick(r) }
            col.addView(line, LinearLayout.LayoutParams(-1, -2))
            frozen?.let { (of, replies) -> if (of === c) showFreeze(col, replies) }
        }
    }

    /** The group name with a thin line behind it. */
    private fun divider(col: LinearLayout, title: String) {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(TextView(this).apply { text = title; textSize = 13f; setTextColor(MUTED); setPadding(dp(4), 0, dp(10), 0) })
        row.addView(View(this).apply { setBackgroundColor(LINE) }, LinearLayout.LayoutParams(0, dp(1), 1f))
        col.addView(row, LinearLayout.LayoutParams(-1, -2))
    }

    private fun pick(r: DtcRow) {
        if (busy || r.dtc === picked?.dtc) return
        picked = r
        frozen = null
        build()
    }

    /** The table's buttons act on the picked line. */
    private fun actions(s: DtcScan): View {
        val bar = LinearLayout(this)
        val all = s.clearable.flatMap { r -> r.codes.filter { it.isProblem }.map { r to it } }
        if (s.problems > 0) {
            val p = picked?.takeIf { it.dtc.isProblem && it.dtc.bytes != null }
            bar.addView(button("Stored data") { p?.let { startFreeze(it.reply, it.dtc) } }
                .apply { isEnabled = p != null && !busy && !updater.busy })
            bar.addView(button("Clear this code") { p?.let { ask(Target(listOf(it.reply to it.dtc), false)) } }
                .apply { isEnabled = p != null && !busy && s.clearable.any { it === p.reply } })
            bar.addView(button("Clear all codes") { ask(Target(all, true)) }.apply { isEnabled = all.isNotEmpty() && !busy })
        }
        bar.addView(button(if (details) "Hide details" else "Details") {
            details = !details
            if (details) toDetails = true
            build()
        })
        if (!phone()) return bar
        val views = List(bar.childCount) { bar.getChildAt(it) }
        bar.removeAllViews()
        bar.orientation = LinearLayout.VERTICAL
        for (two in views.chunked(2)) bar.addView(LinearLayout(this).apply {
            for (v in two) addView(v, LinearLayout.LayoutParams(0, -2, 1f))
        })
        return bar
    }

    private fun showDetails(col: LinearLayout, s: DtcScan, rows: List<DtcRow>) {
        col.line("Details", Color.WHITE, 20f)
        if (s.problems > 0) {
            col.line("Recent: found now or recently, have it checked · does not say how serious it is", MUTED)
            col.line("History: found in the past, not recently · does not mean it was repaired", MUTED)
            col.line("Exist = is the fault there now? Yes: the latest test failed · No: the latest test passed · " +
                "Unknown: not tested since the car was started", MUTED)
            col.line("Mileage: the scan does not give the mileage of a code. The car may keep it in the stored data, " +
                "whose layout is not known yet", MUTED)
            col.line(DtcInfo.SOURCE, MUTED)
        }
        if (s.untested > 0) col.line("Not tested yet: not a fault", MUTED)
        if (rows.isNotEmpty()) col.line("Status bytes: " +
            rows.joinToString(" · ") { r -> "${r.no} = " + (r.dtc.status?.let { "%02X".fmt(it) } ?: "none") }, MUTED)
        col.line("Systems asked", Color.WHITE, 18f)
        for (r in s.replies) col.line("${r.name} (${r.ecu}): ${outcome(r)}", MUTED)
        col.line("Raw replies", Color.WHITE, 18f)
        for (r in s.replies)
            col.line("${r.ecu} ${r.request} -> ${r.raw}", MUTED, 13f).typeface = Typeface.MONOSPACE
    }

    /** "P1D65-01   Exist: No   CCU (2E)" */
    private fun row(r: DtcReply, c: Dtc) = "${c.code}   Exist: ${c.exist.text}   " +
        r.name.substringAfter('(').substringBefore(')') + (c.status?.let { " (%02X)".fmt(it) } ?: "")

    /** The layout is undocumented, so the bytes are shown as they are. */
    private fun showFreeze(col: LinearLayout, l: List<FreezeReply>) {
        for (f in l) {
            val what = if (f.request.startsWith("19 04")) "Snapshot" else "Extended data"
            col.line("$what: " + when (f.answer) {
                Answer.OK -> if (f.data.isEmpty()) "the car stored nothing" else "${f.data.size} bytes, not decoded yet"
                Answer.REFUSED -> "not supported or refused (NRC %02X)".fmt(f.nrc ?: 0)
                Answer.INCOMPLETE -> "incomplete reply"
                Answer.TOO_LONG -> "longer than the ELM327 can hold"
                Answer.NONE -> "the car does not answer this kind of request"
            }, AMBER)
            val bytes = if (f.answer == Answer.OK) f.data.joinToString(" ") { "%02X".fmt(it) } else f.raw
            col.line("${f.request} -> $bytes", MUTED, 13f).typeface = Typeface.MONOSPACE
        }
    }

    private fun outcome(r: DtcReply) = when (r.answer) {
        Answer.OK -> if (r.codes.isEmpty()) "answered · no fault codes" else "answered · ${r.codes.size} codes"
        Answer.REFUSED -> "not supported or refused (NRC %02X)".fmt(r.nrc ?: 0)
        Answer.INCOMPLETE -> "incomplete reply${count(r)} · scan again"
        Answer.TOO_LONG -> "the list is longer than the ELM327 can hold${count(r)}"
        Answer.NONE -> if (r.ecu == DtcScan.FUNCTIONAL) "the car does not answer this kind of request" else "no answer"
    }

    private fun count(r: DtcReply) = r.announced?.let { " (the car announced $it codes)" }.orEmpty()

    @SuppressLint("MissingPermission")
    private fun infoView(): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun line(t: String, color: Int = Color.WHITE, size: Float = 16f) = col.line(t, color, size)

        val m = resources.displayMetrics
        val c = resources.configuration
        line("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}")
        line("Screen ${m.widthPixels}×${m.heightPixels} px · ${c.screenWidthDp}×${c.screenHeightDp} dp")
        line("App ${packageManager.getPackageInfo(packageName, 0).versionName} · read-only, except for clearing codes you confirm yourself")

        updateLine = line(updateText(), if (updater.state == Update.AVAILABLE) AMBER else MUTED)
        val found = updater.state == Update.AVAILABLE
        col.addView(button(if (found) "Update to ${updater.release?.version}" else "Check for updates") {
            if (found) startUpdate() else updater.check()
        }.apply { isEnabled = !updater.busy && updater.state != Update.CHECKING && !busy },
            LinearLayout.LayoutParams(-2, -2))

        col.addView(CheckBox(this).apply {
            text = "Count this device once a day · anonymous: no ID and no car data is sent"
            textSize = 16f; setTextColor(MUTED); minHeight = dp(48)
            isChecked = checkIn.enabled
            setOnCheckedChangeListener { _, on -> checkIn.enabled = on; if (on) checkIn.runIfDue() }
        }, LinearLayout.LayoutParams(-2, -2))

        val bt = adapter
        if (!hasPermission()) {
            line("The app is not allowed to use Bluetooth yet", RED)
            col.addView(button("Allow Bluetooth") {
                requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 1)
            }, LinearLayout.LayoutParams(-2, -2))
        } else if (bt != null && bt.isEnabled) {
            line("Choose the ELM327 from the paired devices (it accepts one connection at a time, so close other OBD apps)", MUTED)
            val chosen = chosenDevice(bt)?.address
            val paired = ObdSession.paired(bt)
            if (paired.isEmpty()) line("No paired devices · pair the ELM327 in the system settings (the PIN is often 1234)", RED)
            for (d in paired) {
                val mark = if (d.address == chosen) "✓ " else ""
                col.addView(button(mark + (d.name ?: "unnamed")) {
                    prefs.edit().putString("device", d.address).apply()
                    setReading(true)
                }, LinearLayout.LayoutParams(-2, -2))
            }
        }
        line("Latest commands (newest first)", MUTED)
        logView = line(logLines.reversed().joinToString("\n"), MUTED, 13f).apply { typeface = Typeface.MONOSPACE }
        return ScrollView(this).apply { addView(col) }
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; textSize = 16f; isAllCaps = false
        minHeight = dp(46); minimumHeight = dp(46)      // Android draws it about 8 dp smaller
        setOnClickListener { onClick() }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun LinearLayout.LayoutParams.margin() = apply { dp(4).let { setMargins(it, it, it, it) } }
    private fun String.fmt(vararg a: Any) = String.format(Locale.US, this, *a)

    private companion object {
        val HINTS = listOf("OBD", "ELM", "VLINK", "V-LINK")
        const val HOLD = "Hold for 2 seconds to clear"
        const val INTRO = "Trouble codes are read only when you press Scan · use it while parked · " +
            "nothing is cleared without your confirmation"
        const val T_POWER = "Power"
        const val T_SOC = "Charge"
        const val T_RPM = "Motor speed"
        const val T_AMP = "Current (+ = out)"
        const val T_VOLT = "Pack voltage"
        const val T_TEMP = "Battery temperature"
        const val T_SPREAD = "Cell voltage spread"
        const val T_SOH = "Battery health (SOH)"
        const val T_AUX = "12 V battery"
        /** The small tiles of the main board, with names short enough for seven in a row. */
        val SMALL = listOf(T_RPM to "Motor speed", T_AMP to "Current (+ out)", T_VOLT to "Pack voltage",
            T_TEMP to "Battery temp.", T_SPREAD to "Cell spread", T_SOH to "SOH", T_AUX to "12 V battery")
        const val T_CELL_MAX = "Highest cell"
        const val T_CELL_MIN = "Lowest cell"
        const val T_TORQUE = "Torque (raw)"
        const val T_MOTOR_TEMP = "Motor temperature"
        const val T_REGEN = "Regen level"
        const val T_ODO = "Odometer"
        val DRIVE_TILES = listOf(T_POWER, T_RPM, T_TORQUE, T_MOTOR_TEMP, T_REGEN, T_ODO)
        const val T_DCDC_V = "DC-DC output"
        const val T_DCDC_A = "DC-DC current"
        const val T_DCDC_W = "DC-DC power"
        const val T_IMCU_V = "12 V at the IMCU"
        const val T_OBD_V = "12 V at the OBD plug"
        const val T_DROP = "Drop DC-DC − IMCU"
        const val T_LOAD = "DC-DC load · temperature"
        const val T_FLAGS = "DC-DC fault flags"
        const val T_INSULATION = "HV insulation"
        val TEST_TILES = listOf(T_DCDC_V, T_IMCU_V, T_OBD_V, T_DCDC_A, T_DCDC_W, T_DROP, T_LOAD, T_FLAGS, T_INSULATION)
        val CSV = listOf(Pid.DCDC_V, Pid.IMCU_12V, Pid.OBD_12V, Pid.DCDC_A, Pid.DCDC_W, Pid.DCDC_LOAD,
            Pid.DCDC_TEMP, Pid.DCDC_FLAGS, Pid.INSULATION)
        const val LOW_V = 9.0
        val BOARDS = listOf(Board.MAIN to "Main", Board.BATTERY to "Battery", Board.DRIVE to "Drive",
            Board.TRIP to "Consumption",
            Board.TEST to "12 V test")
        val PANEL = Color.rgb(0x18, 0x1B, 0x20)
        val LINE = Color.rgb(0x3A, 0x3F, 0x47)
        val PICKED = Color.rgb(0x2A, 0x3B, 0x55)
        val MUTED = Color.rgb(0x9A, 0xA3, 0xAE)
        val GREEN = Color.rgb(0x6F, 0xDC, 0x5A)
        val AMBER = Color.rgb(0xFF, 0xC1, 0x45)
        val RED = Color.rgb(0xFF, 0x6B, 0x5E)
    }
}

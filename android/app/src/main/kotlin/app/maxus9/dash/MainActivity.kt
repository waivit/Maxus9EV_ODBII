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
import app.maxus9.dash.core.DtcReply
import app.maxus9.dash.core.DtcScan
import app.maxus9.dash.core.Exist
import app.maxus9.dash.core.Fate
import app.maxus9.dash.core.Module
import app.maxus9.dash.core.Pid
import app.maxus9.dash.core.Snapshot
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
    private val moduleViews = mutableListOf<TextView>()
    private var logView: TextView? = null

    private var demo = false
    private var reading = true                 // the user's start/stop choice, kept between runs
    private var board = 0                      // index into BOARDS
    private var page = Page.LIVE
    private var scan: DtcScan? = null
    private var scanNote = ""
    private var scanning = false
    private var showRaw = false
    private var scanStep: TextView? = null
    private var target: Target? = null          // set while the confirmation is shown
    private var clearing: Target? = null
    private var clearFile: File? = null
    private var cleared: Pair<Target, ClearReport>? = null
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
        session = ObdSession(::onPhase, ::onSnapshot, ::onScanStep, ::onScanDone, ::onClearDone) { line ->
            runOnUiThread { addLog(line) }
        }
        updater = Updater(applicationContext, ::addLog, ::onUpdate)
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
    }

    override fun onResume() { super.onResume(); updater.onResume() }

    override fun onDestroy() { updater.close(); super.onDestroy() }

    override fun onStop() {
        window.decorView.removeCallbacks(ticker)
        session.stop()
        unregisterReceiver(btState)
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
        if (demo || reading) window.addFlags(keepOn) else window.clearFlags(keepOn)
        if (demo) { session.start(null); return }
        if (!reading) { setStatus("หยุดอ่านอยู่ · ELM327 ว่างให้ app อื่นใช้ได้", MUTED); return }
        val bt = adapter
        when {
            bt == null -> setStatus("กล่องนี้ไม่มี Bluetooth ให้ app ใช้", RED)
            !hasPermission() -> setStatus("ยังไม่ได้อนุญาต Bluetooth · เปิดหน้า การเชื่อมต่อ", RED)
            !bt.isEnabled -> setStatus("Bluetooth ปิดอยู่ · เปิดใน Settings ของกล่อง", RED)
            else -> chosenDevice(bt)?.let(session::start)
                ?: setStatus("ยังไม่ได้เลือก ELM327 · เปิดหน้า การเชื่อมต่อ", RED)
        }
    }

    private fun setReading(on: Boolean) {
        if (scanning || clearing != null) return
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
        Phase.LIVE -> if (demo) setStatus("ตัวอย่าง · ไม่ใช่ค่าจากรถ", AMBER) else setStatus("กำลังอ่านค่าจากรถ", GREEN)
        Phase.CONNECTING -> setStatus("กำลังเชื่อมต่อ ELM327…", AMBER)
        Phase.WAITING -> setStatus("เชื่อมต่อไม่ได้ · ลองใหม่ใน $seconds วิ", RED)
        Phase.CAR_SILENT -> setStatus("ต่อ ELM327 ได้ แต่รถไม่ตอบ · เปิดรถให้เป็น READY", AMBER)
    }.also { if (p == Phase.WAITING) { snapshot = null; showValues() } }

    private fun onSnapshot(s: Snapshot) { snapshot = s; showValues() }

    // ---------------------------- app update ----------------------------

    private fun onUpdate() {
        updateLine?.text = updateText()
        if (updater.state == updateShown && updater.problem.isEmpty()) return
        updateShown = updater.state
        if (target == null) build()                // never disturb the clear confirmation
    }

    private fun updateText() = when (updater.state) {
        Update.IDLE -> updater.problem
        Update.CHECKING -> "กำลังตรวจหารุ่นใหม่…"
        Update.CURRENT -> "เป็นรุ่นล่าสุดแล้ว"
        Update.AVAILABLE -> "มีรุ่นใหม่ ${updater.release?.version}" +
            updater.problem.let { if (it.isEmpty()) "" else " · $it" }
        Update.DOWNLOADING -> "กำลังโหลด ${updater.percent}%"
        Update.INSTALLING -> "กำลังติดตั้ง · app จะปิดเอง แล้วเปิดใหม่ได้เลย"
    }

    private fun startUpdate() {
        if (scanning || clearing != null) return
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
        if (scanning || clearing != null || updater.busy) return
        scan = null
        cleared = null
        showRaw = false
        scanning = session.scan()
        scanNote = if (scanning) "กำลังเริ่มสแกน…"
            else if (!reading && !demo) "หยุดอ่านอยู่ · กด เริ่มอ่าน ก่อนสแกน"
            else "ยังไม่ได้ต่อ ELM327 จึงสแกนไม่ได้"
        build()
    }

    private fun abandonScan() {
        if (!scanning && clearing == null && target == null) return
        target = null
        if (clearing != null) { onClearDone(null); return }
        if (scanning) scanNote = "การสแกนถูกยกเลิก · กดสแกนใหม่"
        scanning = false
        if (page == Page.DIAG) build()
    }

    private fun onScanStep(name: String) {
        scanNote = "กำลังอ่าน $name…"
        scanStep?.text = scanNote
    }

    private fun onScanDone(result: DtcScan?) {
        if (!scanning) return
        scanning = false
        scan = result
        val now = Date()
        scanNote = when {
            result == null -> "การเชื่อมต่อหลุดระหว่างสแกน · กดสแกนใหม่"
            demo -> "ตัวอย่าง · ไม่ใช่ผลจากรถ"
            else -> "สแกนเมื่อ " + stamp("HH:mm:ss", now) +
                if (save(result, now)) " · บันทึกในเครื่องแล้ว" else " · บันทึกในเครื่องไม่สำเร็จ"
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
        if (target !== t || s == null || scanning || clearing != null || updater.busy) return
        target = null
        cleared = null
        val permits = if (t.all) t.ecus.map { ClearPermit.issue(s, it.ecu, null) }
            else t.codes.map { (r, c) -> ClearPermit.issue(s, r.ecu, c) }
        val ready = permits.filterNotNull()
        scanNote = when {
            ready.isEmpty() || ready.size != permits.size -> "ไม่ได้ล้าง · ผลสแกนเก่าเกิน 5 นาที ให้สแกนใหม่"
            !demo && !saveBeforeClear(s, ready) -> "ไม่ได้ล้าง · บันทึกรหัสเดิมลงเครื่องไม่สำเร็จ"
            !session.clear(ready) -> "ไม่ได้ล้าง · ยังไม่ได้ต่อ ELM327"
            else -> { clearing = t; "กำลังตรวจว่ารถจอดอยู่…" }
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
        if (r == null) {
            scan = null
            scanNote = "การล้างถูกขัดจังหวะ · ไม่ทราบผล ให้สแกนใหม่"
        } else {
            cleared = t to r
            scanNote = when {
                demo -> "ตัวอย่าง · ไม่ใช่ผลจากรถ"
                saveAfterClear(r) -> "บันทึกรหัสก่อนล้างและผลในเครื่องแล้ว"
                else -> "บันทึกรหัสก่อนล้างแล้ว · บันทึกผลไม่สำเร็จ"
            }
            r.after?.let { scan = it }
        }
        clearFile = null
        if (page == Page.DIAG) build()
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
        logView = null
        scanStep = null
        updateLine = null
        tiles.clear()
        moduleViews.clear()
        session.board = if (page == Page.LIVE) BOARDS[board].first else Board.IDLE
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            fitsSystemWindows = true
        }
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        status = TextView(this).apply { textSize = 18f; maxLines = 2 }
        bar.addView(status, LinearLayout.LayoutParams(0, -2, 1f))
        if (!demo) bar.addView(button(if (reading) "หยุดอ่าน" else "เริ่มอ่าน") { setReading(!reading) }
            .apply { isEnabled = !scanning && clearing == null })
        bar.addView(button(if (demo) "ปิดตัวอย่าง" else "ตัวอย่าง") {
            demo = !demo
            connect()
            scan = null; cleared = null; scanNote = ""      // never mix made-up and real codes
            build()
        })
        for ((p, label) in listOf(Page.LIVE to "ค่าสด", Page.DIAG to "Diag", 
            Page.INFO to if (updater.state == Update.AVAILABLE) "การเชื่อมต่อ · มีรุ่นใหม่" else "การเชื่อมต่อ"))
            bar.addView(button(label) { page = p; target = null; build() }.apply { isEnabled = p != page })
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
            else -> grid(TILES)
        }
        col.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        val tabs = LinearLayout(this).apply { gravity = Gravity.CENTER }
        for ((i, b) in BOARDS.withIndex()) tabs.addView(TextView(this).apply {
            text = (if (i == board) "●  " else "○  ") + b.second
            textSize = 16f
            gravity = Gravity.CENTER
            minHeight = dp(40)
            setPadding(dp(18), 0, dp(18), 0)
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

    private fun batteryView(): View {
        val columns = if (wide()) 4 else 2
        val rows = Module.DIDS.indices.chunked(columns)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val top = LinearLayout(this)
        for (key in listOf(T_CELL_MAX, T_CELL_MIN, T_SPREAD))
            top.addView(tile(key), LinearLayout.LayoutParams(0, -1, 1f).margin())
        col.addView(top, LinearLayout.LayoutParams(-1, 0, 1.6f))
        col.line("ค่ารายโมดูล · ทดลอง ยังไม่ยืนยันสูตรกับรถคันนี้", AMBER, 14f)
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

    private fun panel() = GradientDrawable().apply { setColor(PANEL); cornerRadius = dp(10).toFloat() }

    private fun tile(key: String): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = panel()
        }
        val name = TextView(this).apply { text = key; textSize = 16f; setTextColor(MUTED); maxLines = 1 }
        val value = TextView(this).apply {
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            maxLines = 1
            setAutoSizeTextTypeUniformWithConfiguration(16, 72, 2, TypedValue.COMPLEX_UNIT_SP)
        }
        box.addView(name, LinearLayout.LayoutParams(-1, -2))
        box.addView(value, LinearLayout.LayoutParams(-1, 0, 1f))
        tiles[key] = Tile(name, value)
        return box
    }

    private fun showValues() {
        if (tiles.isEmpty()) return
        val s = snapshot
        val kw = s?.powerKw
        set(T_POWER, kw?.let { "%.1f kW".fmt(abs(it)) }, if ((kw ?: 0.0) < -0.05) GREEN else Color.WHITE)
        tiles[T_POWER]?.name?.text = when {
            kw == null || abs(kw) < 0.05 -> T_POWER
            kw > 0 -> "กำลังไฟ · จ่ายออก"
            else -> "กำลังไฟ · ชาร์จเข้า"
        }
        set(T_SOC, s?.get(Pid.SOC)?.let { "%.1f %%".fmt(it) })
        set(T_RPM, s?.get(Pid.MOTOR_RPM)?.let { "%,.0f rpm".fmt(it) })
        set(T_AMP, s?.get(Pid.CURRENT)?.let { "%.1f A".fmt(it) })
        set(T_VOLT, s?.get(Pid.PACK_V)?.let { "%.1f V".fmt(it) })
        set(T_TEMP, s?.temps?.let { (lo, hi) -> "%.1f–%.1f °C".fmt(lo, hi) })
        set(T_SPREAD, s?.spreadMv?.let { "%.0f mV".fmt(abs(it)) })
        set(T_SOH, s?.get(Pid.SOH)?.let { "%.1f %%".fmt(it) })
        set(T_AUX, s?.get(Pid.AUX_12V)?.let { "%.0f V".fmt(it) })
        for ((key, pid) in listOf(T_CELL_MAX to Pid.CELL_MAX, T_CELL_MIN to Pid.CELL_MIN)) {
            set(key, s?.get(pid)?.let { "%.3f V".fmt(it) })
            tiles[key]?.name?.text = key + (s?.cellNumber(pid)?.let { " · เซลล์ #$it" } ?: "")
        }
        set(T_TORQUE, s?.get(Pid.TORQUE)?.let { "%.0f".fmt(it) })
        set(T_MOTOR_TEMP, s?.get(Pid.MOTOR_TEMP)?.let { "%.0f °C".fmt(it) })
        set(T_REGEN, s?.get(Pid.REGEN)?.let { listOf("Low", "Medium", "High")[it.toInt()] })
        set(T_ODO, s?.get(Pid.ODOMETER)?.let { "%,.0f km".fmt(it) })
        for ((i, v) in moduleViews.withIndex()) {
            val m = s?.module(i)
            v.text = "โมดูล ${i + 1}  " + (m?.let {
                "%.3f / %.3f V\n%.1f / %.1f °C".fmt(it.v1, it.v2, it.t1, it.t2) } ?: "--")
            v.setTextColor(if (m == null) MUTED else Color.WHITE)
        }
    }

    private fun set(key: String, text: String?, color: Int = Color.WHITE) {
        val t = tiles[key] ?: return
        t.value.text = text ?: "--"
        t.value.setTextColor(if (text == null) MUTED else color)
    }

    private fun LinearLayout.line(t: String, color: Int = Color.WHITE, size: Float = 16f) =
        TextView(context).apply { text = t; textSize = size; setTextColor(color); setPadding(0, dp(4), 0, dp(4)) }
            .also { addView(it) }

    private fun diagView(): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val t = target
        if (t != null) {
            confirmView(col, t)
        } else {
            col.line("อ่านรหัสปัญหา (DTC) เมื่อกดเท่านั้น · ใช้ตอนรถจอดอยู่ · รหัสจะถูกล้างเมื่อยืนยันเท่านั้น", MUTED)
            col.addView(button("สแกน DTC") { startScan() }.apply { isEnabled = !scanning && clearing == null && !updater.busy },
                LinearLayout.LayoutParams(-2, -2))
            scanStep = col.line(scanNote, if (demo) AMBER else MUTED)
            cleared?.let { (asked, r) -> showCleared(col, asked, r) }
            scan?.let { showScan(col, it) }
        }
        return ScrollView(this).apply { addView(col) }
    }

    @SuppressLint("ClickableViewAccessibility")     // holding is the point: a tap must not clear
    private fun confirmView(col: LinearLayout, t: Target) {
        col.line(if (t.all) "ล้างรหัสทั้งหมด" else "ล้างรหัสนี้", Color.WHITE, 24f)
        if (demo) col.line("ตัวอย่าง · ไม่ส่งอะไรไปที่รถ", AMBER)
        for ((r, c) in t.codes) col.line(row(r, c), AMBER, 18f)
        if (t.all) col.line("จะลบทุกรหัสใน " + t.ecus.joinToString(", ") { it.name } +
            " รวมรหัสที่ยังทดสอบไม่เสร็จ", AMBER)
        col.line("การล้างไม่ใช่การซ่อม ถ้าปัญหายังอยู่ รหัสจะกลับมา\n" +
            "ข้อมูลที่ศูนย์ใช้วินิจฉัยอาจหายและกู้คืนไม่ได้ ควรถ่ายรูปรหัสไว้ก่อน")
        val hold = button(HOLD) {}.apply { isEnabled = false }
        val fire = Runnable { if (hold.isAttachedToWindow) startClear(t) }
        fun release() { hold.removeCallbacks(fire); hold.text = HOLD }
        hold.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.parent.requestDisallowInterceptTouchEvent(true)
                    hold.text = "กดค้างไว้…"
                    v.postDelayed(fire, 2000)
                }
                MotionEvent.ACTION_MOVE ->
                    if (e.x < 0 || e.y < 0 || e.x > v.width || e.y > v.height) release()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> release()
            }
            true
        }
        col.addView(CheckBox(this).apply {
            text = "รถจอดสนิท เกียร์ P"; textSize = 20f; setTextColor(Color.WHITE); minHeight = dp(52)
            setOnCheckedChangeListener { _, on -> release(); hold.isEnabled = on }
        }, LinearLayout.LayoutParams(-2, -2))
        val row = LinearLayout(this)
        row.addView(hold, LinearLayout.LayoutParams(-2, -2))
        row.addView(button("ยกเลิก") { target = null; build() }, LinearLayout.LayoutParams(-2, -2))
        col.addView(row)
    }

    private fun showCleared(col: LinearLayout, t: Target, r: ClearReport) {
        col.line("ผลการล้าง", Color.WHITE, 22f)
        for ((reply, c) in t.codes) {
            val (text, color) = when (r.fate(reply.ecu, c)) {
                Fate.GONE -> "หายแล้ว" to GREEN
                Fate.STILL -> "ยังอยู่" to AMBER
                Fate.UNKNOWN -> "ยังไม่ทราบผล" to AMBER
                Fate.NOT_SENT -> "ไม่ได้ล้าง" to MUTED
            }
            col.line("${c.code}   $text · ${reply.name}", color, 18f)
        }
        for (s in r.steps) col.line("${s.ecu}: ${told(s)}", MUTED)
        if (r.steps.size < t.ecus.size) col.line("หยุดก่อนครบทุกระบบ เพราะระบบก่อนหน้าไม่สำเร็จ", AMBER)
        if (showRaw) for (s in r.steps)
            col.line("${s.ecu} ${s.request} -> ${s.raw}", MUTED, 13f).typeface = Typeface.MONOSPACE
    }

    private fun told(s: ClearStep) = when (s.result) {
        ClearResult.ACCEPTED -> "ระบบรับคำสั่งล้างแล้ว"
        ClearResult.REFUSED -> "ระบบปฏิเสธ · ${DtcClearer.explain(s.nrc)}"
        ClearResult.UNKNOWN -> "ส่งแล้ว แต่ไม่ได้คำตอบที่ชัดเจน"
        ClearResult.NOT_SENT -> "ไม่ได้ส่งคำสั่ง · ${s.raw}"
    }

    private fun ask(t: Target) { target = t; build() }

    private fun showScan(col: LinearLayout, s: DtcScan) {
        if (!s.answered) {
            col.line("ไม่สามารถติดต่อระบบใดได้ · เปิดรถให้เป็น READY แล้วสแกนใหม่", RED, 22f)
        } else {
            val found = s.replies.flatMap { it.codes }.filter { it.isProblem }
            val recent = found.count { it.isRecent }
            col.line((if (found.isEmpty()) "ไม่พบรหัสปัญหาในระบบที่อ่านได้"
                else "Recent $recent รายการ · History ${found.size - recent} รายการ") +
                (if (s.untested > 0) " · ยังทดสอบไม่เสร็จ ${s.untested} รหัส" else ""),
                if (s.problems > 0) AMBER else Color.WHITE, 22f)
            if (s.unread.isNotEmpty())
                col.line("อ่านไม่ได้: " + s.unread.joinToString(", ") { it.name } +
                    " · จึงยังบอกไม่ได้ว่าระบบเหล่านี้มีปัญหาหรือไม่", AMBER)
        }
        if (s.problems > 0) col.line("Exist = ตอนนี้ยังเป็นอยู่ไหม: Yes ตรวจล่าสุดไม่ผ่าน · No ตรวจล่าสุดผ่าน · " +
            "Unknown รอบนี้ยังไม่ได้ตรวจ", MUTED)
        section(col, "Recent · ควรตรวจสอบ", "กำลังเกิด หรือพบเมื่อไม่นานนี้ · ไม่ได้บอกความรุนแรง", s, AMBER) { it.isRecent }
        section(col, "History · ประวัติ", "เคยเกิด แต่ไม่พบในช่วงล่าสุด · ไม่ได้แปลว่าซ่อมแล้ว", s, Color.WHITE) {
            it.isProblem && !it.isRecent
        }
        val all = s.clearable.flatMap { r -> r.codes.filter { it.isProblem }.map { r to it } }
        if (all.isNotEmpty()) col.addView(
            button("ล้างทั้งหมดใน " + s.clearable.joinToString(", ") { it.name }) { ask(Target(all, true)) }
                .apply { isEnabled = clearing == null }, LinearLayout.LayoutParams(-2, -2))
        section(col, "ยังทดสอบไม่เสร็จ", "ไม่ใช่ปัญหา", s, MUTED) { !it.isProblem }
        col.line("ผลการติดต่อ", Color.WHITE, 18f)
        for (r in s.replies) col.line("${r.name} (${r.ecu}): ${outcome(r)}", MUTED)
        col.line("รหัสเหล่านี้ผู้ผลิตกำหนดเอง ยังไม่มีคำอธิบายทางการ ให้แจ้งรหัสกับศูนย์บริการ", MUTED)
        col.addView(button(if (showRaw) "ซ่อนคำตอบดิบ" else "คำตอบดิบ") { showRaw = !showRaw; build() },
            LinearLayout.LayoutParams(-2, -2))
        if (showRaw) for (r in s.replies)
            col.line("${r.ecu} ${r.request} -> ${r.raw}", MUTED, 13f).typeface = Typeface.MONOSPACE
    }

    /** "P1D65-01   Exist: No   CCU (2E)" */
    private fun row(r: DtcReply, c: Dtc) = "${c.code}   Exist: ${c.exist.text}   " +
        r.name.substringAfter('(').substringBefore(')') + (c.status?.let { " (%02X)".fmt(it) } ?: "")

    private fun section(col: LinearLayout, title: String, note: String, s: DtcScan, color: Int, pick: (Dtc) -> Boolean) {
        val rows = s.replies.flatMap { r -> r.codes.filter(pick).map { r to it } }.sortedBy { it.second.urgency }
        if (rows.isEmpty()) return
        col.line(title, Color.WHITE, 20f)
        col.line(note, MUTED, 14f)
        for ((r, c) in rows) {
            col.line(row(r, c), if (c.exist == Exist.YES) RED else color, 18f)
            if (c.isProblem && c.bytes != null && s.clearable.any { it === r })
                col.addView(button("ล้างรหัสนี้") { ask(Target(listOf(r to c), false)) }
                    .apply { isEnabled = clearing == null }, LinearLayout.LayoutParams(-2, -2))
        }
    }

    private fun outcome(r: DtcReply) = when (r.answer) {
        Answer.OK -> if (r.codes.isEmpty()) "ตอบ · ไม่มีรหัสปัญหา" else "ตอบ · ${r.codes.size} รหัส"
        Answer.REFUSED -> "ไม่รองรับหรือปฏิเสธคำขอ (NRC %02X)".fmt(r.nrc ?: 0)
        Answer.INCOMPLETE -> "ตอบไม่ครบ${count(r)} · ลองสแกนใหม่"
        Answer.TOO_LONG -> "รายการยาวเกินที่ ELM327 รับได้${count(r)}"
        Answer.NONE -> if (r.ecu == DtcScan.FUNCTIONAL) "รถไม่ตอบคำขอแบบนี้" else "ไม่สามารถติดต่อได้"
    }

    private fun count(r: DtcReply) = r.announced?.let { " (รถแจ้งว่ามี $it รหัส)" }.orEmpty()

    @SuppressLint("MissingPermission")
    private fun infoView(): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun line(t: String, color: Int = Color.WHITE, size: Float = 16f) = col.line(t, color, size)

        val m = resources.displayMetrics
        val c = resources.configuration
        line("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}")
        line("จอ ${m.widthPixels}×${m.heightPixels} px · ${c.screenWidthDp}×${c.screenHeightDp} dp")
        line("app ${packageManager.getPackageInfo(packageName, 0).versionName} · อ่านอย่างเดียว ยกเว้นการล้าง DTC ที่ยืนยันเอง")

        updateLine = line(updateText(), if (updater.state == Update.AVAILABLE) AMBER else MUTED)
        val found = updater.state == Update.AVAILABLE
        col.addView(button(if (found) "อัปเดตเป็น ${updater.release?.version}" else "ตรวจหารุ่นใหม่") {
            if (found) startUpdate() else updater.check()
        }.apply { isEnabled = !updater.busy && updater.state != Update.CHECKING && !scanning && clearing == null },
            LinearLayout.LayoutParams(-2, -2))

        val bt = adapter
        if (!hasPermission()) {
            line("app ยังไม่ได้รับอนุญาตให้ใช้ Bluetooth", RED)
            col.addView(button("อนุญาต Bluetooth") {
                requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 1)
            }, LinearLayout.LayoutParams(-2, -2))
        } else if (bt != null && bt.isEnabled) {
            line("เลือก ELM327 จากอุปกรณ์ที่จับคู่แล้ว (ปิด ESP32 ก่อน เพราะต่อได้ทีละเครื่อง)", MUTED)
            val chosen = chosenDevice(bt)?.address
            val paired = ObdSession.paired(bt)
            if (paired.isEmpty()) line("ไม่มีอุปกรณ์ที่จับคู่ · จับคู่ใน Settings ของกล่อง (PIN 1234)", RED)
            for (d in paired) {
                val mark = if (d.address == chosen) "✓ " else ""
                col.addView(button(mark + (d.name ?: "ไม่มีชื่อ")) {
                    prefs.edit().putString("device", d.address).apply()
                    demo = false
                    setReading(true)
                }, LinearLayout.LayoutParams(-2, -2))
            }
        }
        line("คำสั่งล่าสุด (ใหม่อยู่บน)", MUTED)
        logView = line(logLines.reversed().joinToString("\n"), MUTED, 13f).apply { typeface = Typeface.MONOSPACE }
        return ScrollView(this).apply { addView(col) }
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; textSize = 16f; isAllCaps = false; minHeight = dp(52)
        setOnClickListener { onClick() }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun LinearLayout.LayoutParams.margin() = apply { dp(4).let { setMargins(it, it, it, it) } }
    private fun String.fmt(vararg a: Any) = String.format(Locale.US, this, *a)

    private companion object {
        val HINTS = listOf("OBD", "ELM", "VLINK", "V-LINK")
        const val HOLD = "กดค้าง 2 วินาทีเพื่อล้าง"
        const val T_POWER = "กำลังไฟ"
        const val T_SOC = "ระดับประจุ (SOC ค่าดิบ)"
        const val T_RPM = "รอบมอเตอร์"
        const val T_AMP = "กระแส (+ จ่ายออก)"
        const val T_VOLT = "แรงดันแพ็ก"
        const val T_TEMP = "อุณหภูมิแบต"
        const val T_SPREAD = "ส่วนต่างแรงดันเซลล์"
        const val T_SOH = "สุขภาพแบต (SOH)"
        const val T_AUX = "แบต 12V"
        val TILES = listOf(T_POWER, T_SOC, T_RPM, T_AMP, T_VOLT, T_TEMP, T_SPREAD, T_SOH, T_AUX)
        const val T_CELL_MAX = "เซลล์สูงสุด"
        const val T_CELL_MIN = "เซลล์ต่ำสุด"
        const val T_TORQUE = "แรงบิด (ค่าดิบ)"
        const val T_MOTOR_TEMP = "อุณหภูมิมอเตอร์"
        const val T_REGEN = "ระดับ regen"
        const val T_ODO = "เลขไมล์"
        val DRIVE_TILES = listOf(T_POWER, T_RPM, T_TORQUE, T_MOTOR_TEMP, T_REGEN, T_ODO)
        val BOARDS = listOf(Board.MAIN to "หลัก", Board.BATTERY to "แบตเตอรี่", Board.DRIVE to "ขับขี่")
        val PANEL = Color.rgb(0x18, 0x1B, 0x20)
        val MUTED = Color.rgb(0x9A, 0xA3, 0xAE)
        val GREEN = Color.rgb(0x6F, 0xDC, 0x5A)
        val AMBER = Color.rgb(0xFF, 0xC1, 0x45)
        val RED = Color.rgb(0xFF, 0x6B, 0x5E)
    }
}

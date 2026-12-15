package app.maxus9.dash

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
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
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.maxus9.dash.core.Answer
import app.maxus9.dash.core.DtcReply
import app.maxus9.dash.core.DtcScan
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
    private class Tile(val name: TextView, val value: TextView)

    private lateinit var session: ObdSession
    private lateinit var status: TextView
    private val tiles = LinkedHashMap<String, Tile>()
    private var logView: TextView? = null

    private var demo = false
    private var page = Page.LIVE
    private var scan: DtcScan? = null
    private var scanNote = ""
    private var scanning = false
    private var showRaw = false
    private var scanStep: TextView? = null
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
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        session = ObdSession(::onPhase, ::onSnapshot, ::onScanStep, ::onScanDone) { line ->
            runOnUiThread { addLog(line) }
        }
        build()
        if (!hasPermission()) requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 1)
    }

    // Reading runs only while the screen is visible.
    override fun onStart() {
        super.onStart()
        registerReceiver(btState, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
        connect()
        window.decorView.postDelayed(ticker, 1000)
    }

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
        if (page != Page.LIVE) { page = Page.LIVE; build() } else @Suppress("DEPRECATION") super.onBackPressed()
    }

    private fun hasPermission() = Build.VERSION.SDK_INT < 31 ||
        checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    // ---------------------------- connection ----------------------------

    private fun connect() {
        session.stop()
        snapshot = null
        showValues()
        abandonScan()
        if (demo) { session.start(null); return }
        val bt = adapter
        when {
            bt == null -> setStatus("กล่องนี้ไม่มี Bluetooth ให้ app ใช้", RED)
            !hasPermission() -> setStatus("ยังไม่ได้อนุญาต Bluetooth · เปิดหน้า การเชื่อมต่อ", RED)
            !bt.isEnabled -> setStatus("Bluetooth ปิดอยู่ · เปิดใน Settings ของกล่อง", RED)
            else -> chosenDevice(bt)?.let(session::start)
                ?: setStatus("ยังไม่ได้เลือก ELM327 · เปิดหน้า การเชื่อมต่อ", RED)
        }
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
        Phase.STOPPED -> Unit
    }.also { if (p == Phase.WAITING) { snapshot = null; showValues() } }

    private fun onSnapshot(s: Snapshot) { snapshot = s; showValues() }

    // ---------------------------- trouble codes ----------------------------

    private fun startScan() {
        if (scanning) return
        scan = null
        showRaw = false
        scanning = session.scan()
        scanNote = if (scanning) "กำลังเริ่มสแกน…" else "ยังไม่ได้ต่อ ELM327 จึงสแกนไม่ได้"
        build()
    }

    private fun abandonScan() {
        if (!scanning) return
        scanning = false
        scanNote = "การสแกนถูกยกเลิก · กดสแกนใหม่"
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
        val replies = JSONArray()
        for (r in s.replies) replies.put(JSONObject().put("ecu", r.ecu).put("request", r.request)
            .put("answer", r.answer.name).put("nrc", r.nrc ?: JSONObject.NULL).put("raw", r.raw))
        File(dir, stamp("yyyyMMdd-HHmmss", at) + ".json")
            .writeText(JSONObject().put("time", at.time).put("replies", replies).toString(1))
        dir.listFiles().orEmpty().sortedByDescending { it.name }.drop(50).forEach { it.delete() }
        true
    } catch (e: IOException) {
        addLog("save: ${e.message}")
        false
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
        tiles.clear()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            fitsSystemWindows = true
        }
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        status = TextView(this).apply { textSize = 18f; maxLines = 2 }
        bar.addView(status, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(button(if (demo) "ปิดตัวอย่าง" else "ตัวอย่าง") { demo = !demo; connect(); build() })
        for ((p, label) in listOf(Page.LIVE to "ค่าสด", Page.DIAG to "Diag", Page.INFO to "การเชื่อมต่อ"))
            bar.addView(button(label) { page = p; build() }.apply { isEnabled = p != page })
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

    private fun liveView(): View {
        val c = resources.configuration
        val columns = if (c.screenWidthDp >= c.screenHeightDp) 3 else 2
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (row in TILES.chunked(columns)) {
            val line = LinearLayout(this)
            for (key in row) line.addView(tile(key), LinearLayout.LayoutParams(0, -1, 1f).margin())
            grid.addView(line, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        return grid
    }

    private fun tile(key: String): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply { setColor(PANEL); cornerRadius = dp(10).toFloat() }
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
        col.line("อ่านรหัสปัญหา (DTC) เมื่อกดเท่านั้น · อ่านอย่างเดียว ไม่ล้างรหัส · ใช้ตอนรถจอดอยู่", MUTED)
        col.addView(button("สแกน DTC") { startScan() }.apply { isEnabled = !scanning },
            LinearLayout.LayoutParams(-2, -2))
        scanStep = col.line(scanNote, if (demo) AMBER else MUTED)
        scan?.let { showScan(col, it) }
        return ScrollView(this).apply { addView(col) }
    }

    private fun showScan(col: LinearLayout, s: DtcScan) {
        if (!s.answered) {
            col.line("ไม่สามารถติดต่อระบบใดได้ · เปิดรถให้เป็น READY แล้วสแกนใหม่", RED, 22f)
        } else {
            col.line("บันทึกว่ามีปัญหา ${s.problems} รหัส · ยังทดสอบไม่เสร็จ ${s.untested} รหัส",
                if (s.problems > 0) AMBER else Color.WHITE, 22f)
            if (s.unread.isNotEmpty())
                col.line("อ่านไม่ได้: " + s.unread.joinToString(", ") { it.name } +
                    " · จึงยังบอกไม่ได้ว่าระบบเหล่านี้มีปัญหาหรือไม่", AMBER)
        }
        section(col, "บันทึกว่ามีปัญหา", s, AMBER) { it.isProblem }
        section(col, "ยังทดสอบไม่เสร็จ · ไม่ใช่ปัญหา", s, MUTED) { !it.isProblem }
        col.line("ผลการติดต่อ", Color.WHITE, 18f)
        for (r in s.replies) col.line("${r.name} (${r.ecu}): ${outcome(r)}", MUTED)
        col.line("รหัสเหล่านี้ผู้ผลิตกำหนดเอง ยังไม่มีคำอธิบายทางการ ให้แจ้งรหัสกับศูนย์บริการ", MUTED)
        col.addView(button(if (showRaw) "ซ่อนคำตอบดิบ" else "คำตอบดิบ") { showRaw = !showRaw; build() },
            LinearLayout.LayoutParams(-2, -2))
        if (showRaw) for (r in s.replies)
            col.line("${r.ecu} ${r.request} -> ${r.raw}", MUTED, 13f).typeface = Typeface.MONOSPACE
    }

    private fun section(col: LinearLayout, title: String, s: DtcScan, color: Int, pick: (app.maxus9.dash.core.Dtc) -> Boolean) {
        val rows = s.replies.flatMap { r -> r.codes.filter(pick).map { r to it } }
        if (rows.isEmpty()) return
        col.line(title, Color.WHITE, 18f)
        for ((r, c) in rows) col.line("${c.code}   ${c.describe()} · ${r.name}", color, 18f)
    }

    private fun outcome(r: DtcReply) = when (r.answer) {
        Answer.OK -> if (r.codes.isEmpty()) "ตอบ · ไม่มีรหัส" else "ตอบ · ${r.codes.size} รหัส"
        Answer.REFUSED -> "ไม่รองรับหรือปฏิเสธคำขอ (NRC %02X)".fmt(r.nrc ?: 0)
        Answer.INCOMPLETE -> "ตอบไม่ครบ · ลองสแกนใหม่"
        Answer.NONE -> "ไม่สามารถติดต่อได้"
    }

    @SuppressLint("MissingPermission")
    private fun infoView(): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun line(t: String, color: Int = Color.WHITE, size: Float = 16f) = col.line(t, color, size)

        val m = resources.displayMetrics
        val c = resources.configuration
        line("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}")
        line("จอ ${m.widthPixels}×${m.heightPixels} px · ${c.screenWidthDp}×${c.screenHeightDp} dp")
        line("app ${packageManager.getPackageInfo(packageName, 0).versionName} · อ่านอย่างเดียว")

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
                    connect(); build()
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
        val PANEL = Color.rgb(0x18, 0x1B, 0x20)
        val MUTED = Color.rgb(0x9A, 0xA3, 0xAE)
        val GREEN = Color.rgb(0x6F, 0xDC, 0x5A)
        val AMBER = Color.rgb(0xFF, 0xC1, 0x45)
        val RED = Color.rgb(0xFF, 0x6B, 0x5E)
    }
}

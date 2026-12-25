package app.maxus9.dash

import android.Manifest
import app.maxus9.dash.Palette.BLUE
import app.maxus9.dash.Palette.NIGHT
import app.maxus9.dash.Palette.PANEL
import app.maxus9.dash.Palette.MUTED
import app.maxus9.dash.Palette.RED
import app.maxus9.dash.Palette.GREEN
import app.maxus9.dash.Palette.PICKED
import app.maxus9.dash.Palette.LINE
import app.maxus9.dash.Palette.AMBER
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.bluetooth.BluetoothAdapter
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
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import app.maxus9.dash.core.AdRule
import app.maxus9.dash.core.Adapters
import app.maxus9.dash.core.CarFind
import app.maxus9.dash.core.Fix
import app.maxus9.dash.core.Chip
import app.maxus9.dash.core.Dial
import app.maxus9.dash.core.Problem
import app.maxus9.dash.core.Seen
import app.maxus9.dash.core.Step
import app.maxus9.dash.core.Answer
import app.maxus9.dash.core.Board
import app.maxus9.dash.core.Demo
import app.maxus9.dash.core.CheckResult
import app.maxus9.dash.core.CarProfile
import app.maxus9.dash.core.ClearPermit
import app.maxus9.dash.core.ClearReport
import app.maxus9.dash.core.ClearResult
import app.maxus9.dash.core.ClearStep
import app.maxus9.dash.core.DriveLog
import app.maxus9.dash.core.Dtc
import app.maxus9.dash.core.DtcClearer
import app.maxus9.dash.core.DtcReply
import app.maxus9.dash.core.DtcRow
import app.maxus9.dash.core.DtcScan
import app.maxus9.dash.core.Elm327
import app.maxus9.dash.core.Exist
import app.maxus9.dash.core.Explorer
import app.maxus9.dash.core.Extremes
import app.maxus9.dash.core.Fate
import app.maxus9.dash.core.Flow
import app.maxus9.dash.core.Found
import app.maxus9.dash.core.FreezeReply
import app.maxus9.dash.core.Group
import app.maxus9.dash.core.Identity
import app.maxus9.dash.core.KitLog
import app.maxus9.dash.core.Module
import app.maxus9.dash.core.Obd
import app.maxus9.dash.core.Pause
import app.maxus9.dash.core.Pid
import app.maxus9.dash.core.QuickCheck
import app.maxus9.dash.core.Snapshot
import app.maxus9.dash.core.Standstill
import app.maxus9.dash.core.StdCheck
import app.maxus9.dash.core.StdEcu
import app.maxus9.dash.core.StdWatch
import app.maxus9.dash.core.Trip
import app.maxus9.dash.core.TripRecord
import app.maxus9.dash.core.TurnsPerKm
import app.maxus9.dash.core.Uds
import app.maxus9.dash.core.Verdict
import app.maxus9.dash.core.Watch
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

class MainActivity : Activity() {
    private enum class Page { LIVE, DIAG, INFO, KIT, DETAIL, FOUND, WATCH, OBD }
    /** What the user asked to clear. [all] = every code in each listed ECU. */
    private class Target(val codes: List<Pair<DtcReply, Dtc>>, val all: Boolean) {
        val ecus get() = codes.map { it.first }.distinctBy { it.ecu }
    }
    private class Tile(val name: TextView?, val value: Readout) {
        var last: Double? = null
        var formatted: String? = null
    }

    // Cache exact inputs, not rounded doubles. Keep the old Locale.US rounding,
    // sign (including negative zero), stale placeholders and independent tint.
    private inline fun metric(key: String, raw: Double?, color: Int = Color.WHITE,
                              units: String = "", format: (Double) -> String) {
        val tile = tiles[key] ?: return
        if (tile.last != raw) {
            tile.last = raw
            tile.formatted = raw?.let(format)
        }
        set(key, tile.formatted, color, units)
    }

    private val icons by lazy { DashIcons(this) }
    private lateinit var cars: List<CarProfile>
    private lateinit var car: CarProfile       // the chosen one
    private var carLine: TextView? = null
    private var adapterLine: TextView? = null
    private var adapterHint = ""
    /** The Stop / Connect button of the top bar, so its word follows the link. */
    private var linkButton: Button? = null
    private lateinit var session: ObdSession
    private val finder by lazy { BleFinder(HINTS) { fillSetup() } }
    private val classic by lazy { ClassicFinder(applicationContext, ::addLog, ::fillSetup) }
    /** The setup dialog while it is open, with the step it shows. */
    private var setup: Dialog? = null
    private var setupBody: LinearLayout? = null
    private var setupStep = Step.PLUG
    /** The car was found or chosen during this setup. */
    private var carKnown = false
    private var carFind: CarFind? = null
    private var findingCar = false
    private var setupNote = ""
    /** A dual adapter tried as BLE first: its Classic side, until the link answers. */
    private var fallback: Seen? = null
    /** The last phase of the link, so a tap on the status knows what to fix. Null after a new start. */
    private var lastPhase: Phase? = null
    /** Sample data instead of a car, or null. Only while the app runs: never saved. */
    private var demo: Demo? = null
    private var demoSince = 0L
    private val demoTick = object : Runnable {
        override fun run() {
            val d = demo ?: return
            val now = SystemClock.elapsedRealtime()
            onSnapshot(d.snapshot(now, demoSince, SystemClock::elapsedRealtime))
            window.decorView.postDelayed(this, 1000)
        }
    }
    private lateinit var updater: Updater
    private lateinit var status: StatusButton
    private var headerStarted = false
    private var updateLine: TextView? = null
    private var updateShown = Update.IDLE
    private val tiles = LinkedHashMap<String, Tile>()
    private lateinit var scale: TurnsPerKm
    private lateinit var trip: Trip            // see [newTrip]
    private val trips by lazy { TripStore(filesDir) { line -> addLog(line) } }
    private var tripSaved = 0                  // full minutes in the last saved copy
    private var barMinutes = 5                 // one of [Trip.STEPS]
    /** The Energy page shows the saved history instead of the trip now. */
    private var historyShown = false
    private val historyPlaces = mutableMapOf<String, HistoryPlace>()
    private var historyPane: HistoryPane? = null
    /** Off = the trip goes on when the app is opened again, until the user resets it. */
    private var autoReset = true
    private var flow: EnergyFlow? = null
    private var motorDial: MotorDial? = null
    private var cellSpread: SpreadBar? = null
    private var tripBars: Bars? = null
    private var drivePanel: DrivePanel? = null
    private val adSlot by lazy { AdSlot(this) }
    // null = portrait footer. Landscape waits for a measured width after system insets.
    private var headerFits: Boolean? = null
    /** When the car was first seen standing still without a break, 0 = not still. */
    private var stillSince = 0L
    private var privacyNeeded = false
    private lateinit var billing: Billing
    private var driveGauges: DriveGauges? = null
    private var driveBody: SwipeFrame? = null
    private var driveHeader: DriveStrip? = null
    private var driveActions: DriveStrip? = null
    private var driveMetrics: DriveStrip? = null
    private var driveValidity = 0
    private var socBar: Gauge? = null
    private val moduleViews = mutableListOf<ModuleCell>()
    private var logView: TextView? = null
    private var logPending = false
    private val refreshLog = Runnable {
        logPending = false
        logView?.update(logLines.reversed().joinToString("\n"))
    }

    private fun cancelLogRefresh() {
        logView?.removeCallbacks(refreshLog)
        logPending = false
    }

    private val lowTimes = arrayOfNulls<Long>(Extremes.WATCHED.size)
    private var lowText: String? = null
    private val lowClock = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val csvClock = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    private val csvCells = arrayOfNulls<Double>(CSV.size)
    private val csvText = Array(CSV.size) { "" }
    private var lastTemps: Pair<Double, Double>? = null
    private var lastLoad: Double? = null
    private var lastTemp: Double? = null
    private var lastSoc: Double? = null
    private var lastRegen: Int? = null
    private var selectedLine: View? = null
    private var storedPanel: View? = null
    private var updateSelection: (() -> Unit)? = null
    private var displayedScan: DtcScan? = null
    private var displayedRows = emptyList<DtcRow>()

    private var reading = true                 // the user's start/stop choice, kept between runs
    private var board = 0                      // index into [BOARDS]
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
    private val busy get() = scanning || clearing != null || freezing != null || kitRun != null || watching

    // The field kit. [kitRun] is the name of a run on the worker, a drive is recorded beside the live values.
    private lateinit var files: FieldFiles
    private var kitRun: String? = null
    private var kitFile: File? = null
    private var kitStop = AtomicBoolean()
    private var kitNote = ""                   // how it is going, or the result
    private var kitAdvice = ""
    private var kitColor = MUTED
    private var kitText = ""                   // what the user typed, kept when the page is drawn again
    private var kitParked = false
    private var kitLine: TextView? = null
    private val driving get() = session.drive != null
    /** Shows the tools for finding values. Hidden from others, not a lock: [app.maxus9.dash.core.SafetyGate] decides what is sent. */
    private var developer = false
    private val taps = ArrayDeque<Long>()
    private val watching get() = session.watch != null
    /** What the user ticked in the found list, for [Page.WATCH]. */
    private val picks = mutableListOf<Found>()
    /** Hex, numbers and changes of each watched DID, refreshed by the ticker. */
    private val watchLines = mutableListOf<Triple<TextView, TextView, TextView>>()
    /** What run D found, until another car is chosen. */
    private var stdResult: List<StdEcu>? = null
    /** Rows of [Page.OBD] by "reply pid", refreshed while it keeps reading. */
    private val stdLines = HashMap<String, TextView>()
    private var snapshot: Snapshot? = null
    private var statusText = ""
    private var statusColor = MUTED
    private val logLines = ArrayDeque<String>()

    private val prefs by lazy { getSharedPreferences("dash", MODE_PRIVATE) }
    private val adapter: BluetoothAdapter?
        get() = (getSystemService(BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    // New snapshots are always bound immediately. On a timer tick only expiry can
    // change a Drive reading. Use Snapshot's own clock and per-car validity rules.
    private fun driveValidity(s: Snapshot?): Int {
        if (s == null) return 0
        var mask = 0
        for (pid in DRIVE_READINGS) mask = (mask shl 1) or if (s[pid] != null) 1 else 0
        return mask
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (session.board != Board.DRIVE || driveValidity != driveValidity(snapshot)) showValues()
            // Pick up changes to the system animation scale while the app stays open.
            status.syncMotion()
            // A recent reply can expire without a phase change. Only refresh a visible Settings line.
            adapterLine?.let { if (adapterHint != recordingHint()) it.update(adapterText()) }
            showWatch()
            updateAds()
            offerUpdate()
            window.decorView.postDelayed(this, 1000)
        }
    }

    private val btState = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                BluetoothAdapter.STATE_ON, BluetoothAdapter.STATE_OFF -> { connect(); build(); if (setup != null) nextStep() }
            }
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        LinkHub.init(this)                           // the link may already run: it outlives the screen
        reading = prefs.getBoolean("reading", true)
        cars = assets.list("cars").orEmpty().sorted()
            .map { CarProfile.parse(assets.open("cars/$it").reader().use { r -> r.readText() }) }
        car = cars.firstOrNull { it.id == prefs.getString("car", FIRST_CAR) } ?: cars.first { it.id == FIRST_CAR }
        board = prefs.getInt("board", 0).coerceIn(BOARDS.indices)
        barMinutes = prefs.getInt("barMinutes", 5).takeIf { it in Trip.STEPS } ?: 5
        historyShown = prefs.getBoolean("historyShown", false)
        autoReset = prefs.getBoolean("autoReset", true)
        developer = prefs.getBoolean("developer", false)
        // A state means that Android made this screen again, not that the user opened the app.
        newTrip(keep = !autoReset || state != null)
        session = LinkHub.session
        LinkHub.screen = screenLink
        updater = Updater(applicationContext, ::addLog, ::onUpdate)
        recorder = Recorder(applicationContext, ::addLog)
        files = FieldFiles(applicationContext) { line -> runOnUiThread { addLog(line) } }
        checkIn = CheckIn(prefs) { line -> runOnUiThread { addLog(line) } }
        billing = Billing(applicationContext, prefs, { line -> runOnUiThread { addLog(line) } }, ::onBilling)
        build()
        // A first start opens the setup, which asks for Bluetooth itself.
        if (state == null && Fix.firstStart(prefs.getBoolean("setupDone", false), adapterSaved())) openSetup()
        else if (!hasPermission()) requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 1)
        billing.start()
        startAds()
    }

    /** Consent first (EEA/UK), then the ads SDK. Nothing about the car is involved. */
    private fun startAds() {
        if (!AdSlot.ENABLED || billing.removed) return    // bought: no ads SDK, no consent form
        val info = UserMessagingPlatform.getConsentInformation(this)
        fun ready() {
            privacyNeeded = info.privacyOptionsRequirementStatus ==
                ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED
            if (info.canRequestAds()) adSlot.start()
        }
        info.requestConsentInfoUpdate(this, ConsentRequestParameters.Builder().build(), {
            UserMessagingPlatform.loadAndShowConsentFormIfRequired(this) { ready() }
        }, { ready() })
        if (info.canRequestAds()) adSlot.start()       // consent from an earlier start
    }

    /** Losing the adapter is distinct from missing speed on a live link. */
    private fun updateAds() {
        // The demo's motion is made up: the phone is not moving, so the parked rule applies.
        val moving = if (demo != null) false else Flow.moving(snapshot)
        val now = SystemClock.elapsedRealtime()
        if (moving == false) { if (stillSince == 0L) stillSince = now } else stillSince = 0L
        val onDrive = page == Page.LIVE && session.board == Board.DRIVE
        val blocked = target != null || kitRun != null
        val mode = AdRule.mode(reading, onDrive, moving, if (stillSince == 0L) 0L else now - stillSince,
            blocked, billing.removed,
            resources.configuration.screenHeightDp < AdRule.SHORT_DP,
            resources.configuration.screenHeightDp < AdRule.LOW_DP, headerFits,
            disconnected = snapshot == null && !session.ready)
        adSlot.show(mode, reserveHeader = onDrive && headerFits == true && !blocked && !billing.removed)
    }

    /** "Remove ads" changed: the banner goes at once, Settings shows the new line. */
    private fun onBilling() {
        updateAds()
        if (page == Page.INFO && target == null) build()
    }

    /** The distance is learned per car. The first car keeps the names used before there were several. */
    private fun newTrip(keep: Boolean) {
        // Recording went on while the app was closed: carry on with that trip.
        val going = LinkHub.trip
        val same = LinkHub.recording && LinkHub.car?.id == car.id && going != null && LinkHub.scale != null
        LinkHub.useCar(car)
        if (same && going != null) {
            trip = going; scale = LinkHub.scale!!; tripSaved = LinkHub.tripSaved
            return
        }
        newTripFresh(keep)
        shareTrip()
    }

    /** The recording service keeps adding to this trip while no screen is shown. */
    private fun shareTrip() {
        if (demo != null) return                     // the demo's trip and scale stay on the screen
        LinkHub.trip = trip; LinkHub.scale = scale; LinkHub.tripSaved = tripSaved
    }

    private fun newTripFresh(keep: Boolean) {
        val old = if (keep) trips.load(car.id) else null
        if (car.has(Pid.SPEED)) { scale = Trip.metres(); trip = Trip.restore(old, scale, true); tripSaved = trip.fullMinutes; return }
        val of = if (car.id == FIRST_CAR) "" else "." + car.id
        scale = TurnsPerKm(prefs.getFloat("learnedKm$of", 0f).toDouble(), prefs.getFloat("learnedTurns$of", 0f).toDouble()) { km, turns ->
            prefs.edit().putFloat("learnedKm$of", km.toFloat()).putFloat("learnedTurns$of", turns.toFloat()).apply()
        }
        trip = Trip.restore(old, scale)
        tripSaved = trip.fullMinutes
    }

    /** The demo trip is never stored: it would mix with the car's own. */
    private fun saveTrip() { if (demo != null) return; trips.save(car.id, trip.save()); tripSaved = trip.fullMinutes }

    /** Nothing on the screen may come from the car before. */
    private fun chooseCar(c: CarProfile) {
        if (c === car || busy || updater.busy) return
        val wasDemo = demo != null
        if (wasDemo) stopDemo()
        stopRecording()
        endDrive()
        endWatch()
        saveTrip()
        picks.clear()
        stdResult = null
        kitNote = ""
        kitAdvice = ""
        recordNote = ""
        prefs.edit().putString("car", c.id).putInt("board", 0).apply()
        car = c
        board = 0
        scan = null
        cleared = null
        scanNote = ""
        forgetLines()
        session.extremes.reset()
        newTrip(keep = !autoReset)
        connect()
        build()
        if (wasDemo) startDemo()
    }

    // Reading runs only while the screen is visible.
    override fun onStart() {
        super.onStart()
        registerReceiver(btState, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
        LinkHub.visible = true
        // The trip went on in the background: take it back before anything is added.
        if (LinkHub.recording && LinkHub.car?.id == car.id) LinkHub.trip?.let { trip = it; tripSaved = LinkHub.tripSaved }
        connect(rejoin = true)
        headerStarted = true
        status.syncMotion()
        window.decorView.postDelayed(ticker, 1000)
        if (demo != null) window.decorView.post(demoTick)
        updater.checkIfDue()
        checkIn.runIfDue()
    }

    private var resumed = false

    override fun onResume() {
        super.onResume()
        resumed = true
        historyPane?.let { if (it.dirty) it.refresh() }
        askRecordingNotifications()
        updater.onResume()
        adSlot.resume()
    }

    override fun onPause() { resumed = false; adSlot.pause(); super.onPause() }

    override fun onDestroy() {
        if (LinkHub.screen === screenLink) LinkHub.screen = null
        updater.close(); adSlot.destroy(); billing.close(); super.onDestroy()
    }

    /** What the shared link reports, passed to this screen. */
    private val screenLink = object : LinkHub.Screen {
        override fun onPhase(p: Phase, seconds: Int) = this@MainActivity.onPhase(p, seconds)
        override fun onSnapshot(s: Snapshot) = this@MainActivity.onSnapshot(s)
        override fun onScanStep(step: String) = this@MainActivity.onScanStep(step)
        override fun onScanDone(scan: DtcScan?) = this@MainActivity.onScanDone(scan)
        override fun onClearDone(report: ClearReport?) = this@MainActivity.onClearDone(report)
        override fun onFreezeDone(replies: List<FreezeReply>?) = this@MainActivity.onFreezeDone(replies)
        override fun onLog(line: String) = addLog(line)
        override fun onRecordingStopped() { reading = false; connect(); build() }
        override fun onHistoryChanged() {
            // The tab preference can remain set while a different page or the demo is visible.
            val pane = historyPane ?: return
            if (resumed) pane.refresh() else pane.dirty = true
        }
    }

    override fun onStop() {
        headerStarted = false
        status.syncMotion()
        window.decorView.removeCallbacks(ticker)
        window.decorView.removeCallbacks(demoTick)
        cancelLogRefresh()
        finder.stop()
        saveTrip()
        if (LinkHub.recording && demo == null) {
            // Recording goes on: only what the energy history needs is read from now on.
            endDrive()
            endWatch()
            shareTrip()
            LinkHub.visible = false
        } else session.stop()
        unregisterReceiver(btState)
        stopRecording()
        abandonScan()
        snapshot = null
        showValues()
        super.onStop()
    }

    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); build() }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) {
        // Notification permission has no effect on the adapter or the Bluetooth setup.
        if (code == ASK_NOTIFICATIONS) return
        if (code == ASK_SETUP && !mayAll()) {
            prefs.edit().putInt("refusals", prefs.getInt("refusals", 0) + 1).apply()
        }
        connect()
        build()
        if (setup != null) nextStep()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(code, result, data)
        // Bluetooth on: the state broadcast follows, this only moves the setup on.
        if (code == ASK_BLUETOOTH && setup != null) nextStep()
    }

    /** One step back inside the app. False on Live: then Back leaves the app. */
    private fun goBack(): Boolean {
        when {
            target != null -> target = null
            page == Page.KIT -> page = Page.INFO
            page == Page.FOUND -> page = Page.KIT
            page == Page.WATCH -> page = Page.FOUND
            page == Page.OBD -> page = Page.KIT
            page != Page.LIVE -> page = Page.LIVE
            else -> return false
        }
        build()
        return true
    }

    // Android 13+ (and always from target 36) reports Back through this callback.
    // It is registered only while goBack has somewhere to go, so on Live the
    // system closes the app as before.
    private val backStep: Any? = if (Build.VERSION.SDK_INT >= 33)
        android.window.OnBackInvokedCallback { goBack() } else null
    private var backRegistered = false

    private fun updateBack() {
        if (Build.VERSION.SDK_INT < 33) return
        val wanted = target != null || page != Page.LIVE
        if (wanted == backRegistered) return
        val callback = backStep as android.window.OnBackInvokedCallback
        if (wanted) onBackInvokedDispatcher.registerOnBackInvokedCallback(
            android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
        else onBackInvokedDispatcher.unregisterOnBackInvokedCallback(callback)
        backRegistered = wanted
    }

    // Fallback only: Android 12 and older, and 13-15 when the system does not use
    // the callback above. Both paths end in goBack(), so Back is never handled twice.
    @SuppressLint("GestureBackNavigation")
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        @Suppress("DEPRECATION")
        if (!goBack()) super.onBackPressed()
    }

    private fun hasPermission() = Build.VERSION.SDK_INT < 31 ||
        checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    // ---------------------------- connection ----------------------------

    private fun connect(rejoin: Boolean = false) {
        val bt0 = adapter
        val device = if (bt0 != null && hasPermission() && bt0.isEnabled) chosenDevice(bt0) else null
        // Coming back while the link records in the background: keep it, only show it again.
        if (rejoin && reading && demo == null && device != null && LinkHub.reads(car, device.device.address)) {
            lastPhase = null
            LinkHub.phase?.let { onPhase(it, LinkHub.phaseSeconds) }
            return
        }
        session.stop()
        snapshot = null
        showValues()
        abandonScan()
        lastPhase = null
        // Let the screen sleep as usual while nothing is being read.
        val keepOn = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (reading) window.addFlags(keepOn) else window.clearFlags(keepOn)
        // Nothing is sent to any adapter while the demo runs.
        if (demo != null) { LinkHub.stopRecording(); setStatus(Demo.STATUS, AMBER); return }
        if (!reading) { LinkHub.stopRecording(); setStatus(Fix.STOPPED, MUTED); return }
        val bt = adapter
        when {
            bt == null -> setStatus("This device has no Bluetooth the app can use", RED)
            !hasPermission() -> setStatus("Bluetooth is not allowed yet · ${Fix.TAP}", RED)
            !bt.isEnabled -> setStatus("Bluetooth is off · ${Fix.TAP}", RED)
            else -> chosenDevice(bt)?.let { shareTrip(); LinkHub.start(it, car) }
                ?: setStatus("No ELM327 chosen · ${Fix.TAP}", RED)
        }
        if (device == null) LinkHub.stopRecording()
        updateLinkButton()
        if (resumed) askRecordingNotifications()
    }

    private fun setReading(on: Boolean, pressed: Boolean = false) {
        if (busy) return
        reading = on
        prefs.edit().putBoolean("reading", on).apply()
        connect()
        build()
        if (on && Fix.opens(pressed)) problem()?.let(::fix)
    }

    /**
     * The saved adapter, else the only paired device that looks like one. A BLE adapter is
     * only ever used after the user picked it: no pairing stands between it and a stranger's.
     */
    @SuppressLint("MissingPermission")
    private fun chosenDevice(bt: BluetoothAdapter): Dongle? {
        val saved = prefs.getString("device", null)
        if (saved != null && prefs.getBoolean("deviceBle", false)) return Dongle(bt.getRemoteDevice(saved), true, prefs.getString("deviceName", null))
        val paired = ObdSession.paired(bt)
        val d = paired.firstOrNull { it.address == saved }
            ?: paired.filter { d -> HINTS.any { (d.name ?: "").uppercase(Locale.ROOT).contains(it) } }.singleOrNull()
        return d?.let { Dongle(it, false) }
    }

    private fun choose(address: String, name: String, ble: Boolean) {
        stopDemo()
        finder.stop()
        prefs.edit().putString("device", address).putString("deviceName", name).putBoolean("deviceBle", ble).apply()
        setReading(true)
    }

    // ---------------------------- demo ----------------------------

    /** Sample data on every page, for someone without a car or an adapter. */
    private fun startDemo() {
        if (demo != null || busy || updater.busy || driving) return
        if (car.generic) { say("Choose a car first: the demo shows that car's pages"); return }
        stopRecording()
        saveTrip()
        demo = Demo(car)
        demoSince = SystemClock.elapsedRealtime()
        // Its own trip and distance scale: nothing it shows is learned or kept.
        scale = TurnsPerKm(TurnsPerKm.NEEDED_KM.toDouble(), TurnsPerKm.NEEDED_KM * Demo.TURNS_PER_KM)
        trip = Trip.restore(null, scale, car.has(Pid.SPEED))
        connect()
        build()
        window.decorView.removeCallbacks(demoTick)
        window.decorView.post(demoTick)
        say("Demo: the values are made up, not from a car")
    }

    private fun stopDemo() {
        if (demo == null) return
        demo = null
        window.decorView.removeCallbacks(demoTick)
        snapshot = null
        newTrip(keep = true)
        connect()
        build()
    }

    // ---------------------------- setup ----------------------------

    /** Someone who used the app before has an adapter: saved, or the one paired device that looks like one. */
    private fun adapterSaved(): Boolean {
        if (prefs.contains("device")) return true
        val bt = adapter ?: return false
        return hasPermission() && bt.isEnabled && chosenDevice(bt) != null
    }

    /** Both Bluetooth permissions: talking to the adapter and finding it. */
    private fun mayAll() = hasPermission() && mayFind()

    private fun askAll() {
        if (Fix.toSystemPage(prefs.getInt("refusals", 0))) {
            // Android no longer shows its question: open the app's own system page.
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            return
        }
        val wanted = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
            else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        requestPermissions(wanted, ASK_SETUP)
    }

    /** Recording can start in onStart with a saved adapter, or later during setup. */
    private fun askRecordingNotifications() {
        if (Build.VERSION.SDK_INT < 33 || !LinkHub.recording || prefs.getBoolean("notificationAsked", false)) return
        prefs.edit().putBoolean("notificationAsked", true).apply()
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), ASK_NOTIFICATIONS)
    }

    private fun notificationSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
    }

    @SuppressLint("MissingPermission")                 // asked only after BLUETOOTH_CONNECT was given
    private fun askBluetooth() {
        if (!hasPermission()) { askAll(); return }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), ASK_BLUETOOTH)
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        }
    }

    /** What stops reading now and can be fixed by the user, or null. */
    private fun problem(): Problem? {
        if (!reading || demo != null) return null
        val bt = adapter ?: return null
        return when {
            !hasPermission() -> Problem.NOT_ALLOWED
            !bt.isEnabled -> Problem.BLUETOOTH_OFF
            chosenDevice(bt) == null -> Problem.NO_ADAPTER
            lastPhase == Phase.UNKNOWN_ADAPTER || lastPhase == Phase.NOT_ELM ||
                (lastPhase == Phase.WAITING && session.elsewhere) -> Problem.BAD_ADAPTER
            lastPhase == Phase.OTHER_CAR -> Problem.OTHER_CAR
            else -> null
        }
    }

    /** Takes the user to where [p] is fixed: Android's own question where there is one, else the setup. */
    private fun fix(p: Problem) = when (p) {
        Problem.NOT_ALLOWED -> askAll()
        Problem.BLUETOOTH_OFF -> askBluetooth()
        else -> openSetup(Fix.step(p))
    }

    /** The setup as a dialog over the app. [at] = the step to start with. */
    private fun openSetup(at: Step = Step.PLUG) {
        carKnown = false
        carFind = null
        setupNote = ""
        setupStep = at
        val d = setup ?: Dialog(this).also { dlg ->
            dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
            dlg.setOnDismissListener { closedSetup() }
            setup = dlg
        }
        val body = column().apply { setPadding(dp(20), dp(16), dp(20), dp(16)) }
        setupBody = body
        d.setContentView(ScrollView(this).apply {
            background = panel().apply { setColor(NIGHT); setStroke(dp(1), LINE) }
            addView(body)
        })
        d.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        d.window?.setLayout(minOf((resources.displayMetrics.widthPixels * 0.94).toInt(), dp(640)), ViewGroup.LayoutParams.WRAP_CONTENT)
        if (at == Step.FIND) startSearch()
        if (at == Step.CAR) findCar()
        if (!d.isShowing) d.show()
        fillSetup()
    }

    private fun closedSetup() {
        classic.close()
        finder.stop()
        setup = null
        setupBody = null
    }

    private fun closeSetup(done: Boolean) {
        if (done) prefs.edit().putBoolean("setupDone", true).apply()
        setup?.dismiss()
    }

    /** The first step still to do. Entering a step starts what it needs. */
    private fun nextStep() {
        if (setup == null) return
        val was = setupStep
        // Permission and Bluetooth come first. Past them, the adapter is always chosen in the
        // list (a saved one may be the wrong one); only a tap and the link move further.
        val need = Fix.next(mayAll(), adapter?.isEnabled == true, chosen = true, linked = true, carKnown = true)
        setupStep = when {
            need != Step.DONE -> need
            was == Step.CONNECT || was == Step.CAR -> was
            else -> Step.FIND
        }
        if (setupStep == Step.FIND && was != Step.FIND) startSearch()
        if (setupStep == Step.CAR && was != Step.CAR) findCar()
        fillSetup()
    }

    /** The link moved on: the setup follows while it waits for it. */
    private fun onSetupPhase(p: Phase) {
        if (setup == null || setupStep != Step.CONNECT) return
        if (session.ready) { setupStep = Step.CAR; fallback = null; findCar() }
        // BLE did not work: the same adapter's Classic side is tried without asking.
        else if ((p == Phase.NOT_ELM || p == Phase.UNKNOWN_ADAPTER) && fallback?.classic != null) {
            val f = fallback!!
            fallback = null
            setupNote = "Trying the adapter's other connection…"
            pick(Seen(f.classic!!, f.name, false, f.paired, f.rssi), retry = true)
            return
        }
        fillSetup()
    }

    @SuppressLint("MissingPermission")                 // the step is reached only with both permissions
    private fun startSearch() {
        val bt = adapter ?: return
        if (!mayAll() || !bt.isEnabled) return
        setupNote = ""
        classic.start(bt)
        finder.start(bt)
    }

    /** One list from both searches. A BLE adapter is only ever used after the user picked it. */
    private fun candidates(): List<Seen> = Adapters.merge(classic.found,
        finder.found.map { Seen(it.address, it.name, true, false, it.rssi) })

    @SuppressLint("MissingPermission")
    private fun pick(s: Seen, retry: Boolean = false) {
        val bt = adapter ?: return
        classic.stop()
        finder.stop()
        if (!retry) setupNote = ""
        fallback = s.takeIf { it.ble && it.classic != null }
        if (s.ble) { setupStep = Step.CONNECT; choose(s.address, s.name, true); fillSetup(); return }
        setupStep = Step.CONNECT
        classic.pair(bt.getRemoteDevice(s.address)) { d ->
            if (d != null) choose(s.address, s.name, false)
            else { setupStep = Step.FIND; setupNote = "Pairing with ${s.name} did not work · try again, or choose another" }
            fillSetup()
        }
        fillSetup()
    }

    /** Asks the car which model it is, once the adapter answers. */
    private fun findCar() {
        carFind = null
        findingCar = session.detect(cars) { r ->
            findingCar = false
            carFind = r
            if (r is CarFind.Found) { chooseCar(r.car); carKnown = true }
            fillSetup()
        }
        if (!findingCar) setupNote = "The adapter is not answering yet · wait a moment, then Try again"
        fillSetup()
    }

    /** Draws the step again. Called often: by both searches, the link and the car. */
    private fun fillSetup() {
        val body = setupBody ?: return
        body.removeAllViews()
        fun title(t: String) = body.line(t, Color.WHITE, 22f)
        fun text(t: String, c: Int = MUTED) = body.line(t, c)
        fun row(label: String, onClick: () -> Unit) = body.addView(button(label, onClick), LinearLayout.LayoutParams(-1, -2))
        fun main(label: String, onClick: () -> Unit) = row(label, onClick)
        val stepNo = setupStep.ordinal + 1
        if (setupStep != Step.DONE) body.line("Step $stepNo of ${Step.DONE.ordinal}", BLUE, 14f)
        when (setupStep) {
            Step.PLUG -> {
                title("Connect your ELM327 adapter")
                text("1. Plug the adapter into the car's OBD socket. It is usually under the dashboard, near the driver's knees", Color.WHITE)
                text("2. Switch the car on (READY)", Color.WHITE)
                text("Use a compatible Bluetooth or BLE ELM327. Trip recording only reads data.")
                main("Next") { nextStep() }
                row(NO_ADAPTER_DEMO) { closeSetup(false); startDemo() }
            }
            Step.ALLOW -> {
                title("Allow Bluetooth")
                text("The app needs Bluetooth to talk to the adapter and to find it nearby", Color.WHITE)
                text("Recording starts when your adapter answers and can continue with the screen off. You can always stop it in the app.", Color.WHITE)
                if (Build.VERSION.SDK_INT >= 33) {
                    text("When recording starts, Android may ask separately about notifications. They let you stop from the notification shade. Recording works without them.")
                }
                if (Fix.toSystemPage(prefs.getInt("refusals", 0)))
                    text("Android will not ask again: in the page that opens, choose Permissions → Nearby devices → Allow", AMBER)
                main(if (Fix.toSystemPage(prefs.getInt("refusals", 0))) "Open the app's settings" else "Allow") { askAll() }
            }
            Step.BLUETOOTH -> {
                title("Turn on Bluetooth")
                if (adapter == null) text("This device has no Bluetooth the app can use", RED)
                else main("Turn on Bluetooth") { askBluetooth() }
            }
            Step.FIND -> {
                title("Choose your adapter")
                val list = candidates()
                val looking = classic.looking || finder.looking
                text(if (looking) "Looking for adapters nearby…" else if (list.isEmpty()) "Nothing found" else
                    "Tap yours. It is often called OBDII, OBD2, V-LINK, Vgate or ELM327", if (list.isEmpty() && !looking) AMBER else MUTED)
                for (s in list.take(14)) row(Adapters.label(s)) { pick(s) }
                if (setupNote.isNotEmpty()) text(setupNote, RED)
                if (!looking) {
                    if (list.isEmpty()) text("Plug the adapter in, switch the car on and close other OBD apps. " +
                        "On Android 11 or older, location must also be on")
                    row("Search again") { startSearch() }
                }
                row(NO_ADAPTER_DEMO) { closeSetup(false); startDemo() }
            }
            Step.CONNECT -> {
                title("Connecting")
                val pairing = classic.pairing
                if (setupNote.isNotEmpty()) text(setupNote, AMBER)
                if (pairing != null) {
                    text("Pairing with ${pairing.name ?: "the adapter"}…", Color.WHITE)
                    text("If Android asks for a PIN, type ${classic.pinNow} (or ${Adapters.PINS.last()})", AMBER)
                } else {
                    text(statusText, statusColor)
                    when (lastPhase) {
                        Phase.NOT_ELM, Phase.UNKNOWN_ADAPTER -> text("This device does not work as an ELM327 · choose another one", AMBER)
                        Phase.WAITING -> text("Is the adapter plugged in and the car on? Close other OBD apps: the adapter takes one at a time")
                        else -> Unit
                    }
                }
                row("Back to the list") { setupStep = Step.FIND; startSearch(); fillSetup() }
                if (reading && classic.pairing == null) row("Stop connecting") { setReading(false, pressed = true); closeSetup(false) }
            }
            Step.CAR -> {
                title("Your car")
                val r = carFind
                when {
                    findingCar -> text("Asking the car which model it is…", Color.WHITE)
                    r is CarFind.Found -> {
                        text("Found: ${r.car.name}" + (if (r.car.also.isEmpty()) "" else " · ${r.car.also}"), GREEN)
                        if (r.car.trial) text("Values for this car were not checked in a car yet: they may be wrong", AMBER)
                        main("Done") { closeSetup(true) }
                    }
                    else -> {
                        text(when (r) {
                            CarFind.Silent -> "The car did not answer · switch it on (READY), then Try again, or choose it below"
                            CarFind.Unknown -> "The app does not know this car by itself · choose it below"
                            else -> setupNote.ifEmpty { "The link to the adapter was lost · Try again" }
                        }, AMBER)
                        row("Try again") { setupNote = ""; findCar() }
                        for (c in cars) row(c.name + (if (c.generic) " · no profile yet" else c.also.let { if (it.isEmpty()) "" else " · $it" })) {
                            chooseCar(c); carKnown = true; carFind = CarFind.Found(c); fillSetup()
                        }
                    }
                }
            }
            Step.DONE -> { title("Ready"); main("Done") { closeSetup(true) } }
        }
        if (setupStep != Step.DONE && !(setupStep == Step.CAR && carFind is CarFind.Found)) {
            body.rule()
            row("Not now") { closeSetup(false) }
            if (setupStep == Step.PLUG) row("Don't show this again") { closeSetup(true) }
        }
    }

    // ---------------------------- BLE adapters ----------------------------

    /** Android 12 asks for "nearby devices", older versions call the same thing location. */
    private val findPermission = if (Build.VERSION.SDK_INT >= 31) Manifest.permission.BLUETOOTH_SCAN else Manifest.permission.ACCESS_FINE_LOCATION
    private fun mayFind() = checkSelfPermission(findPermission) == PackageManager.PERMISSION_GRANTED

    private fun onPhase(p: Phase, seconds: Int) = when (p) {
        Phase.LIVE -> setStatus(Fix.LIVE, GREEN)
        Phase.CONNECTING -> setStatus(Fix.CONNECTING, AMBER)
        Phase.WAITING -> {
            setStatus(if (session.elsewhere) "Adapter not found, but one with its name is near · ${Fix.TAP}"
                else "Cannot connect · trying again in $seconds s", RED)
            snapshot = null
            showValues()
            updateAds()
        }
        Phase.CAR_SILENT -> setStatus(Fix.CAR_SILENT, AMBER)
        Phase.UNKNOWN_ADAPTER -> setStatus("The app does not know this BLE adapter · ${Fix.TAP}", RED)
        Phase.NOT_ELM -> setStatus("This BLE device does not answer like an ELM327 · ${Fix.TAP}", RED)
        Phase.OTHER_CAR -> setStatus("This is not a ${car.name} · ${Fix.TAP}", RED)
        Phase.UNSURE -> setStatus(Fix.UNSURE, AMBER)
        Phase.NO_PROFILE -> setStatus(Fix.NO_PROFILE, AMBER)
    }.also { carLine?.update(carText()) }.also { lastPhase = p; onSetupPhase(p) }

    private fun onSnapshot(s: Snapshot) {
        snapshot = s
        trip.add(s)
        if (demo == null) { if (trip.fullMinutes != tripSaved) saveTrip(); record(s) }   // a demo is never recorded
        showValues()
        updateAds()
    }

    // ---------------------------- app update ----------------------------

    private fun onUpdate() {
        offerUpdate()
        updateLine?.text = updateText()
        if (updater.state == updateShown && updater.problem.isEmpty()) return
        updateShown = updater.state
        if (target == null) build()                // never disturb the clear confirmation
    }

    /** Asked once this run, so "Later" is not asked again at once. */
    private var restartAsked = false

    /**
     * A dialog when a new version is ready: once per version, never while the car is read and
     * may be moving. "Later" keeps the line and the mark on the Settings tab.
     */
    private fun offerUpdate() {
        if (isFinishing || target != null || busy) return
        val maybeDriving = demo == null && session.ready && Flow.moving(snapshot) != false
        if (maybeDriving) return
        val v = updater.offered
        if (updater.state == Update.AVAILABLE && v != null && prefs.getString("updateOffered", null) != v) {
            prefs.edit().putString("updateOffered", v).apply()
            AlertDialog.Builder(this)
                .setTitle("Update available")
                .setMessage(if (updater.selfUpdate) "Version $v of EVLiveCheck is ready." else "A new version of EVLiveCheck is on Google Play.")
                .setPositiveButton("Update") { _, _ -> if (updater.selfUpdate) startUpdate() else updater.start(this) }
                .setNegativeButton("Later", null)
                .show()
        }
        // Play build: downloaded in the background, installed when the user says so.
        if (!updater.selfUpdate && updater.state == Update.INSTALLING && !restartAsked) {
            restartAsked = true
            AlertDialog.Builder(this)
                .setTitle("Update downloaded")
                .setMessage("EVLiveCheck closes for a moment and opens again.")
                .setPositiveButton("Restart now") { _, _ -> updater.finish() }
                .setNegativeButton("Later", null)
                .show()
        }
    }

    private fun updateText() = when (updater.state) {
        Update.IDLE -> updater.problem
        Update.CHECKING -> "Checking for updates…"
        Update.CURRENT -> if (updater.selfUpdate) "This is the latest version" else "Up to date on Google Play"
        Update.AVAILABLE -> (if (updater.selfUpdate) "Version ${updater.release?.version} is available" else "A new version is on Google Play") +
            updater.problem.let { if (it.isEmpty()) "" else " · $it" }
        Update.DOWNLOADING -> "Downloading ${updater.percent}%"
        Update.INSTALLING -> if (updater.selfUpdate) "Installing · the app closes by itself, then open it again"
            else "The update is downloaded · restart to install it"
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
        if (demo != null) { say("Scan needs a car · stop the demo first"); return }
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
        endDrive()
        if (watching) { endWatch(); if (page == Page.WATCH) { page = Page.FOUND; build() } else if (page == Page.OBD) build() }
        if (kitRun != null) { onKitDone("The connection dropped · what was read so far is saved", AMBER); return }
        if (!busy && target == null) return
        target = null
        if (freezing != null) { onFreezeDone(null); return }
        if (clearing != null) { onClearDone(null); return }
        if (scanning) scanNote = "Scan cancelled · scan again"
        scanning = false
        if (page == Page.DIAG) build()
    }

    private fun onScanStep(name: String) {
        if (kitRun != null) { kitNote = name; kitLine?.text = name; return }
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
            else -> { clearing = t; "Checking that this is a parked ${car.name}…" }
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

    // ---------------------------- field kit ----------------------------

    private fun openKit(kind: String): KitLog {
        val f = files.open("${car.id}-$kind-" + stamp("yyyyMMdd-HHmmss", Date()) + ".jsonl")
        kitFile = f
        return KitLog(write = files::write).also {
            it.mark("start", "format" to 1, "kit" to kind, "app" to packageManager.getPackageInfo(packageName, 0).versionName,
                "car" to car.id, "at" to stamp("yyyy-MM-dd'T'HH:mm:ssZ", Date()), "note" to kitText.trim())
            session.kit = it
        }
    }

    private fun closeKit() {
        session.kit = null
        files.close()
        kitFile?.let { if (files.publish(it) != null) addLog("field kit: ${Recorder.FOLDER}/${it.name}") }
        kitFile = null
    }

    /** Runs [work] on the worker. Live reading pauses meanwhile. */
    private fun <T> runKit(kind: String, work: (Elm327, CarProfile, KitLog, (String) -> Unit) -> T, done: (T) -> Unit) {
        if (busy || updater.busy || driving) return
        if (!session.ready) { showVerdict(null); build(); return }
        val out = openKit(kind)
        kitStop = AtomicBoolean()
        kitAdvice = ""
        kitNote = "Starting…"
        kitColor = AMBER
        kitRun = kind
        val ok = session.field({ elm, c, step -> work(elm, c, out, step) }) { r ->
            if (kitRun == null) return@field
            if (r == null) onKitDone("The connection dropped · what was read so far is saved", AMBER)
            else { done(r); onKitDone(kitNote, kitColor) }
        }
        if (!ok) { kitRun = null; closeKit(); showVerdict(null) }
        build()
    }

    private fun onKitDone(note: String, color: Int) {
        kitRun = null
        kitNote = note
        kitColor = color
        closeKit()
        if (page == Page.KIT) build()
    }

    private fun quickCheck() = runKit("check", { elm, c, out, step -> QuickCheck(elm, c, out).run(step) }, ::showVerdict)

    /** Null = it could not start, because no adapter is connected. */
    private fun showVerdict(r: CheckResult?) {
        val systems = r?.ecus.orEmpty().map { (e, n) -> if (n.isEmpty()) e else "$e $n" }.joinToString(" · ")
        val v = r?.verdict ?: Verdict.NO_ADAPTER
        kitColor = when (v) { Verdict.COMPLETE -> GREEN; Verdict.PARTLY -> AMBER; else -> RED }
        kitNote = when (v) {
            Verdict.NO_ADAPTER -> "1 of 5 · The adapter does not answer"
            Verdict.SILENT -> "2 of 5 · The adapter answers, the car does not" +
                if (r!!.protocol.isEmpty()) "" else " on the usual protocol. It answers on protocol ${r.protocol}"
            Verdict.OTHER_CAR -> if (car.generic) "3 of 5 · The car answers · the app has no profile for it yet"
                else "3 of 5 · The car answers, but not as a ${car.name}"
            Verdict.PARTLY -> "4 of 5 · ${car.name} found · ${r!!.good.size} values read, missing ${r.missing.joinToString(", ") { it.name }}"
            Verdict.COMPLETE -> "5 of 5 · ${car.name} found · all ${r!!.good.size} values read"
        } + (if (systems.isEmpty()) "" else "\nSystems: $systems") + (if (r != null && r.extras > 0) "\nUncertain addresses that answer: ${r.extras}" else "") +
            several(r)
        kitAdvice = when (v) {
            Verdict.NO_ADAPTER -> "Plug it in, choose it in Settings, press Read. Try the other kind, Bluetooth or BLE"
            Verdict.SILENT -> if (r!!.protocol.isEmpty()) "Set the car to READY and check again. If it stays silent, share the file"
                else "Share the file. The app has to learn this protocol first, so Explore and the drive log cannot help yet"
            Verdict.OTHER_CAR -> "Share the file: it has the names of the systems. Then run Explore, a profile can be made from it"
            Verdict.PARTLY -> "Share the file, then run Explore while parked: the missing values may be somewhere else"
            Verdict.COMPLETE -> "Compare with the dash and photograph both. Share the file, then record a drive"
        }
    }

    /** "Several values per request: 7E5 yes (2), no (4)". Only a test so far (H18). */
    private fun several(r: CheckResult?): String {
        val all = r?.several.orEmpty().ifEmpty { return "" }
        return "\nSeveral values per request: " + all.entries.joinToString(" · ") { (ecu, tries) ->
            "$ecu " + tries.joinToString(", ") { (n, ok) -> (if (ok) "yes" else "no") + " ($n)" }
        }
    }

    private fun exploreFile() = File(filesDir, "explored-${car.id}.txt")
    /** Finished blocks as "#block", the DIDs found as "ECU DID bytes hex" ("ECU DID bytes" before 0.13.0). */
    private fun explored(): List<String> = exploreFile().let { if (it.exists()) it.readLines() else emptyList() }

    private fun explore() {
        val f = exploreFile()
        val done = explored().filter { it.startsWith("#") }.map { it.drop(1) }.toSet()
        val stop = AtomicBoolean()
        val same = session.identity == Identity.SAME
        runKit("explore", { elm, c, out, step ->
            val e = Explorer(elm, c, out, Standstill(elm, c, same), done, stop) { block, found ->
                f.appendText((listOf("#$block") + found).joinToString("\n") + "\n")
            }
            Triple(e.run(step), e.found, e.blocks)
        }) { (why, found, blocks) ->
            kitColor = if (why == Pause.FINISHED || why == Pause.STOPPED) GREEN else AMBER
            kitNote = when (why) {
                Pause.FINISHED -> "Everything was asked"
                Pause.STOPPED -> "Stopped"
                Pause.MOVING -> "Stopped, because the car moves"
                Pause.TIME -> "5 minutes are over and the app cannot see whether the car stands still. Tick the box again to go on"
                Pause.SILENT -> "The car went silent · set it to READY"
            } + " · $found found in $blocks ranges this time, the next run goes on from here"
            kitAdvice = "Share the file. What was found is also recorded during a drive"
        }
        if (kitRun == "explore") kitStop = stop
        kitParked = false
        build()
    }

    private fun startDrive() {
        if (busy || driving || updater.busy) return
        if (!session.ready) { showVerdict(null); build(); return }
        openKit("drive")
        val d = DriveLog(car, explored().filterNot { it.startsWith("#") })
        session.drive = d
        kitColor = GREEN
        kitNote = "Recording the live values and ${d.size} uncertain addresses"
        kitAdvice = "Leave the app on the screen. Do not touch the phone while driving"
        build()
    }

    private fun endDrive() {
        if (!driving) return
        session.drive = null
        kitNote = "The drive is saved"
        kitAdvice = "Share the file when the car is parked"
        closeKit()
        if (page == Page.KIT) build()
    }

    /** What Explore found for this car, once per address. */
    private fun foundList(): List<Found> = explored().filterNot { it.startsWith("#") }.mapNotNull(Found::parse).distinctBy { it.ecu + it.did }

    private fun startWatch() {
        if (busy || driving || updater.busy || picks.isEmpty()) return
        if (!session.ready) { kitNote = "Cannot watch: the ELM327 is not connected"; kitColor = RED; kitAdvice = ""; page = Page.KIT; build(); return }
        openKit("watch")
        session.watch = Watch(picks.toList())
        page = Page.WATCH
        build()
    }

    /** Does not redraw: [build] calls it too. */
    private fun endWatch() {
        if (!watching) return
        session.watch = null
        closeKit()
        kitNote = "The readings are saved"
        kitColor = GREEN
        kitAdvice = "Share the file with what the dash showed"
    }

    private fun foundView(): View {
        val col = column()
        val all = foundList()
        col.line("Found values · ${car.name}", Color.WHITE, 24f)
        col.line("What answered in Explore, with its first bytes. Tap up to ${Watch.MAX}, then Watch them once a second " +
            "while you compare with the dash. Nothing here says what a value means", MUTED)
        val go = button("Watch ${picks.size} ›") { startWatch() }.apply { isEnabled = picks.isNotEmpty() && !busy && !driving && !updater.busy }
        col.addView(go, LinearLayout.LayoutParams(-2, -2))
        if (driving) col.line("Stop the drive log first", AMBER)
        for ((ecu, list) in all.groupBy { it.ecu }) {
            col.line("$ecu · ${list.size}", BLUE, 18f)
            for (f in list) col.line("", Color.WHITE, 15f).apply {
                typeface = Typeface.MONOSPACE
                minHeight = dp(44)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), 0, dp(8), 0)
                fun draw() {
                    val on = picks.any { it.ecu == f.ecu && it.did == f.did }
                    text = (if (on) "✓ " else "  ") + "${f.did}  ${f.bytes} B  " + f.hex.ifEmpty { "–" } + if (f.bytes > Explorer.FIRST) " …" else ""
                    setBackgroundColor(if (on) PICKED else Color.TRANSPARENT)
                }
                draw()
                setOnClickListener {
                    val at = picks.indexOfFirst { it.ecu == f.ecu && it.did == f.did }
                    if (at >= 0) picks.removeAt(at) else if (picks.size < Watch.MAX) picks += f
                    draw()
                    go.text = "Watch ${picks.size} ›"
                    go.isEnabled = picks.isNotEmpty() && !busy && !driving && !updater.busy
                }
            }
        }
        return ScrollView(this).apply { addView(col) }
    }

    private fun watchView(): View {
        val col = column()
        val w = session.watch as? Watch
        col.line("Watch · once a second", Color.WHITE, 24f)
        col.line("Recorded in ${kitFile?.name ?: "the file"} · it stops when you leave this page", MUTED)
        val note = EditText(this).apply {
            hint = "What the dash shows now, e.g. 69 %, A/C on"
            textSize = 16f; setTextColor(Color.WHITE); setHintTextColor(MUTED)
        }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(note, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(button("Add to the file") {
            val t = note.text.toString().trim()
            if (t.isNotEmpty()) { session.kit?.mark("note", "text" to t); note.setText("") }
        })
        col.addView(row, LinearLayout.LayoutParams(-1, -2))
        for (item in w?.items.orEmpty()) {
            col.rule()
            col.line("${item.found.ecu} ${item.found.did} · ${item.found.bytes} bytes", BLUE, 18f)
            val hex = col.line("--", Color.WHITE, 26f).apply { typeface = Typeface.MONOSPACE }
            val numbers = col.line("", Color.WHITE, 16f)
            val range = col.line("", MUTED, 14f)
            watchLines += Triple(hex, numbers, range)
        }
        col.rule()
        col.addView(button("Stop watching") { endWatch(); page = Page.FOUND; build() }, LinearLayout.LayoutParams(-2, -2))
        showWatch()
        return ScrollView(this).apply { addView(col) }
    }

    /** Run D: which ECUs answer standard OBD, and every value each of them has, once. */
    private fun stdCheck() = runKit("obd", { elm, _, out, step -> StdCheck(elm, out).run(step) }) { r ->
        stdResult = r
        val values = r.sumOf { it.values.size }
        kitColor = if (values > 0) GREEN else AMBER
        kitNote = if (r.isEmpty()) "No system answers standard OBD on this protocol"
            else "${r.size} systems answer standard OBD · $values values read"
        kitAdvice = if (r.isEmpty()) "Share the file. Run A to see whether the car uses another protocol"
            else "Open the standard values and compare with the dash. Share the file"
    }

    private fun startStdWatch() {
        val chosen = StdWatch.of(stdResult.orEmpty())
        if (busy || driving || updater.busy || chosen.isEmpty()) return
        if (!session.ready) { kitNote = "Cannot read: the ELM327 is not connected"; kitColor = RED; kitAdvice = ""; page = Page.KIT; build(); return }
        openKit("obdwatch")
        session.watch = StdWatch(chosen)
        build()
    }

    /** "Speed  62 km/h  (3E)". A PID the app cannot read yet shows its bytes only. */
    private fun stdRow(pid: Int, d: IntArray?, again: Boolean = false): String {
        val name = Obd.KNOWN[pid]?.name ?: "PID %02X".format(pid)
        val value = when {
            d == null -> if (again) "no answer" else "–"
            else -> Obd.text(pid, d) ?: "raw"
        }
        // The value may hold a "%" itself, so it is not part of the format.
        return "%02X".format(pid) + "  $name  $value" + (d?.let { "  (${Obd.hex(it)})" } ?: "")
    }

    private fun obdView(): View {
        val col = column()
        val r = stdResult.orEmpty()
        col.line("Standard OBD · ${car.name}", Color.WHITE, 24f)
        col.line("Values with a meaning fixed by the OBD standard (SAE J1979), read once by D. " +
            "Not compared with this car's dash yet", MUTED)
        val std = session.watch as? StdWatch
        if (std != null) col.addView(button("Stop reading") { endWatch(); build() }, LinearLayout.LayoutParams(-2, -2))
        else if (StdWatch.of(r).isNotEmpty()) col.addView(button("Keep reading · every 2 s") { startStdWatch() }.apply {
            isEnabled = !busy && !driving && !updater.busy
        }, LinearLayout.LayoutParams(-2, -2))
        if (std != null) col.line("Reading ${std.items.size} values again and again · recorded in ${kitFile?.name ?: "the file"}", GREEN)
        if (r.isEmpty()) col.line("No system answered. Run D again with the car switched on", AMBER)
        for (e in r) {
            col.rule()
            col.line(e.reply + (if (e.name.isEmpty()) "" else " · ${e.name}") + " · ${e.supported.count { !Obd.isMap(it) }} values listed", BLUE, 18f)
            for (pid in e.supported.filterNot(Obd::isMap)) {
                stdLines["${e.reply} $pid"] = col.line(stdRow(pid, e.values[pid]), if (pid in Obd.KNOWN) Color.WHITE else MUTED, 15f)
                    .apply { typeface = Typeface.MONOSPACE }
            }
        }
        showWatch()
        return ScrollView(this).apply { addView(col) }
    }

    /** Raw bytes and a few ways to read them. Which one is right is decided at the desk. */
    private fun showWatch() {
        (session.watch as? StdWatch)?.let { std ->
            for (it in std.items) stdLines["${Uds.replyId(it.ecu)} ${it.pid}"]?.text = stdRow(it.pid, it.data, true)
            return
        }
        val items = (session.watch as? Watch)?.items ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        for ((i, lines) in watchLines.withIndex()) {
            val seen = items.getOrNull(i)?.seen ?: continue
            val d = seen.data
            val (hex, numbers, range) = lines
            hex.text = d?.joinToString(" ") { "%02X".format(it) } ?: "--"
            // Just changed: easy to spot while something is switched on or off.
            hex.setTextColor(if (seen.changes > 0 && now - seen.changedAt < 2_000) AMBER else Color.WHITE)
            val u = d?.let(Watch::unsigned)
            numbers.text = if (u == null) (if (d == null) "No answer yet" else "Longer than 4 bytes · raw only")
                else "unsigned $u · signed ${Watch.signed(d)} · ÷10 " + "%.1f".fmt(u / 10.0)
            range.text = (if (seen.low != null) "lowest ${seen.low} · highest ${seen.high} · " else "") + "changed ${seen.changes}×"
        }
    }

    private fun share(f: File) {
        val i = files.share(f)
        if (i == null) { kitNote = "This file is too long to share on Android 9 or older"; build(); return }
        try { startActivity(i) } catch (e: ActivityNotFoundException) { kitNote = "No app can share a file here · it is in ${Recorder.FOLDER}"; build() }
    }

    private fun kitView(): View {
        val left = column(); val right = column()
        fun small() = LinearLayout.LayoutParams(-2, -2)
        left.line("Developer mode · ${car.name}", Color.WHITE, 24f)
        left.line("Collects raw answers for the desk. It only reads, and never asks for the VIN", MUTED)
        val list = files.list().filter { it != kitFile }
        // The result first: on a phone it would otherwise be below the buttons.
        val result = if (roomy()) right else left
        kitLine = result.line(kitNote.ifEmpty { "Start with A" }, if (kitNote.isEmpty()) MUTED else kitColor, if (phone()) 17f else 20f)
        if (kitAdvice.isNotEmpty()) result.line("Next: $kitAdvice", Color.WHITE)
        if (kitAdvice.isNotEmpty() && !busy && !driving) list.firstOrNull()?.let { f ->
            result.addView(button("Share the newest file") { share(f) }, small())
        }
        result.rule()
        left.addView(EditText(this).apply {
            hint = "Note for the file, e.g. dash 63 %, 12 345 km, A/C on"
            setText(kitText)
            textSize = 16f; setTextColor(Color.WHITE); setHintTextColor(MUTED)
            isEnabled = kitRun == null && !driving
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable) { kitText = s.toString() }
            })
        }, LinearLayout.LayoutParams(-1, -2))
        val free = !busy && !driving && !updater.busy
        left.line("A  Quick check · a minute or two, parked", BLUE, 18f)
        left.addView(button("Quick check") { quickCheck() }.apply { isEnabled = free }, small())
        val blocks = explored().count { it.startsWith("#") }
        left.line("B  Explore · looks for unknown values, parked, can be continued" + if (blocks > 0) " · $blocks ranges done" else "", BLUE, 18f)
        val go = button(if (blocks > 0) "Continue exploring" else "Explore") { explore() }.apply { isEnabled = free && kitParked }
        left.addView(CheckBox(this).apply {
            text = "The car is parked, gear P"; textSize = 16f; setTextColor(Color.WHITE); minHeight = dp(48)
            isChecked = kitParked; isEnabled = free
            setOnCheckedChangeListener { _, on -> kitParked = on; go.isEnabled = free && on }
        }, small())
        if (kitRun == "explore") left.addView(button("Stop exploring") { kitStop.set(true) }, small()) else left.addView(go, small())
        val found = foundList()
        if (found.isNotEmpty()) left.addView(button("Found values (${found.size}) · watch them ›") { page = Page.FOUND; build() }, small())
        if (car.generic && blocks > 0) left.addView(button("Forget the found list") {
            exploreFile().delete(); picks.clear(); kitNote = "The found list is empty · the next run starts again"; kitColor = MUTED; build()
        }.apply { isEnabled = free }, small())
        left.line("C  Drive log · start it before you drive, stop it when parked", BLUE, 18f)
        left.addView(if (driving) button("Stop the drive log") { endDrive() } else button("Record a drive") { startDrive() }.apply { isEnabled = free }, small())

        left.line("D  Standard OBD · the values every car with OBD knows, about a minute", BLUE, 18f)
        left.addView(button("Standard OBD") { stdCheck() }.apply { isEnabled = free }, small())
        if (stdResult != null) left.addView(button("Standard values ›") { page = Page.OBD; build() }, small())

        right.line("Files · also in ${Recorder.FOLDER}", Color.WHITE, 20f)
        if (list.isEmpty()) right.line("None yet", MUTED)
        for (f in list) right.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply { text = "${f.name}\n${maxOf(1, f.length() / 1024)} KB"; textSize = 14f; setTextColor(MUTED) },
                LinearLayout.LayoutParams(0, -2, 1f))
            addView(button("Share") { share(f) })
        }, LinearLayout.LayoutParams(-1, -2))
        right.line("Send files only to people you trust. Do not publish them", AMBER, 14f)
        return ScrollView(this).apply { addView(split(left, right).apply { gravity = Gravity.TOP }) }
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
        for ((i, pid) in CSV.withIndex()) {
            val v = s[pid]
            if (v != csvCells[i]) {
                csvCells[i] = v
                csvText[i] = v?.let { "%.3f".fmt(it) } ?: ""
            }
        }
        val low = session.extremes[Pid.OBD_12V]?.low?.let { "%.1f".fmt(it) } ?: ""
        csvClock.timeZone = java.util.TimeZone.getDefault()
        recorder.row(csvClock.format(Date()) + "," + csvText.joinToString(",") + "," + low)
        if (!recorder.active) { recordNote = "Recording stopped: the file could not be written"; build() }
    }

    private fun stamp(pattern: String, at: Date) = SimpleDateFormat(pattern, Locale.US).format(at)

    /** Only the glyph moves. The button, its ripple and its accessibility bounds stay fixed. */
    private inner class StatusButton : FrameLayout(this@MainActivity) {
        private val glyph = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        private var visibleInWindow = false
        private var motion: ObjectAnimator? = null

        init {
            addView(glyph, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            isFocusable = true
            background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(PICKED), null, panel())
            setOnClickListener {
                say(statusText)
                if (Fix.link(statusText) == Chip.DISCONNECTED && demo == null) connectPressed()
            }
        }

        override fun getAccessibilityClassName(): CharSequence = ImageButton::class.java.name

        fun show(dial: Dial) {
            if (tag == dial) return
            stopMotion()
            tag = dial
            glyph.setImageResource(when (dial) {
                Dial.LIVE -> R.drawable.ic_dial_live
                Dial.UNCERTAIN -> R.drawable.ic_dial_uncertain
                Dial.CONNECTING -> R.drawable.ic_dial_connecting
                Dial.STOPPED -> R.drawable.ic_dial_stopped
                Dial.CAR_SILENT -> R.drawable.ic_dial_car_silent
                Dial.ERROR -> R.drawable.ic_dial_error
                Dial.DEMO -> R.drawable.ic_dial_demo
            })
            syncMotion()
        }

        override fun onVisibilityAggregated(isVisible: Boolean) {
            super.onVisibilityAggregated(isVisible)
            visibleInWindow = isVisible
            syncMotion()
        }

        override fun onDetachedFromWindow() {
            visibleInWindow = false
            stopMotion()
            super.onDetachedFromWindow()
        }

        private fun stopMotion() {
            val running = motion ?: return
            running.cancel()
            motion = null
            glyph.scaleX = 1f
            glyph.scaleY = 1f
            glyph.rotation = 0f
        }

        fun syncMotion() {
            val dial = tag
            if (dial != Dial.LIVE && dial != Dial.CONNECTING) return
            if (!headerStarted || !visibleInWindow || !isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled()) {
                stopMotion()
                return
            }
            if (motion?.isStarted == true) return
            val animator = if (dial == Dial.LIVE) {
                // Even 100 ms steps: two beats in 400 ms, then 600 ms at rest.
                val beat = floatArrayOf(1f, 1.12f, 1f, 1.10f, 1f, 1f, 1f, 1f, 1f, 1f, 1f)
                ObjectAnimator.ofPropertyValuesHolder(glyph,
                    PropertyValuesHolder.ofFloat(View.SCALE_X, *beat),
                    PropertyValuesHolder.ofFloat(View.SCALE_Y, *beat))
            } else ObjectAnimator.ofFloat(glyph, View.ROTATION, 0f, 360f)
            animator.duration = 1000L
            animator.interpolator = LinearInterpolator()
            animator.repeatCount = ValueAnimator.INFINITE
            motion = animator
            animator.start()
        }
    }

    private fun setStatus(text: String, color: Int) {
        statusText = text; statusColor = color
        status.show(Fix.dial(text))
        status.contentDescription = text
        status.tooltipText = text
        updateLinkButton()
        adapterLine?.update(adapterText())
    }

    private fun updateLinkButton() {
        val button = linkButton ?: return
        val label = linkLabel()
        if (!android.text.TextUtils.equals(button.text, label)) {
            driveActions?.discardImage()
            button.text = label
        }
    }

    /** The status still offers connection help while the recording waits for the car. */
    private fun canStopReading() = LinkHub.recording || when (Fix.link(statusText)) {
        Chip.LIVE, Chip.CONNECTING -> true
        else -> false
    }

    private fun linkLabel() = when {
        demo != null -> STOP_DEMO
        canStopReading() -> "Stop"
        else -> CONNECT
    }

    private fun onLinkButton() = when {
        demo != null -> stopDemo()
        canStopReading() -> setReading(false, pressed = true)
        else -> connectPressed()
    }

    /** Connect: start reading, else go to the fix, else show how the link is doing. */
    private fun connectPressed() {
        if (!reading) { setReading(true, pressed = true); return }
        val p = problem()
        if (p != null) fix(p) else openSetup(Step.CONNECT)
    }

    private fun addLog(line: String) {
        logLines.addLast(line.take(200))
        while (logLines.size > 80) logLines.removeFirst()
        // Keep every log entry in the existing ring. Only batch the visible text.
        val view = logView ?: return
        if (!logPending) logPending = view.postDelayed(refreshLog, 200)
    }

    // ------------------------------ screen ------------------------------

    private fun build() {
        historyPane?.remember()
        historyPane = null
        diagScroll?.let { scrollY = it.scrollY }
        diagScroll = null
        cancelLogRefresh()
        logView = null
        selectedLine = null
        storedPanel = null
        updateSelection = null
        lastTemps = null
        lastLoad = null
        lastTemp = null
        lastSoc = null
        lastRegen = null
        lowText = null
        scanStep = null
        updateLine = null
        carLine = null
        linkButton = null
        adapterLine = null
        kitLine = null
        if (page != Page.INFO) finder.stop()
        // A watch reads only while its own page is on the screen.
        if (!(page == Page.WATCH && session.watch is Watch) && !(page == Page.OBD && session.watch is StdWatch)) endWatch()
        watchLines.clear()
        stdLines.clear()
        flow = null
        motorDial = null
        cellSpread = null
        tripBars = null
        drivePanel = null
        driveGauges = null
        driveBody = null
        driveHeader = null
        driveActions = null
        driveMetrics = null
        socBar = null
        tiles.clear()
        moduleViews.clear()
        recordLine = null
        session.board = when (page) {
            Page.LIVE -> BOARDS[board].first
            Page.DETAIL -> Board.TEST
            else -> Board.IDLE
        }
        if (session.board != Board.TEST) stopRecording()
        val root = column().apply {
            setBackgroundColor(NIGHT)
            fitsSystemWindows = true
        }
        val inset = dp(if (phone()) 16 else if (roomy()) 36 else 20)
        val horizontal = landscape()
        val drive = session.board == Board.DRIVE
        val switchable = drive && horizontal
        val config = resources.configuration
        val header = horizontal && config.screenWidthDp >= 730 && !billing.removed &&
            target == null && kitRun == null
        // Keep the ad and animated dial outside every DriveStrip software bitmap.
        fun cachedControl(view: View) = DriveStrip(this).apply { addView(view) }
        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(inset, 0, inset, 0)
        }
        val title = when (page) {
            Page.LIVE -> BOARDS[board].third
            Page.DIAG -> "Diagnostics"
            Page.INFO -> "Settings"
            Page.KIT -> "Developer mode"
            Page.DETAIL -> "12 V details"
            Page.FOUND -> "Found values"
            Page.WATCH -> "Watch"
            Page.OBD -> "Standard OBD"
        }
        val gauges = switchable && prefs.getBoolean(DRIVE_GAUGES, false)
        val compactBar = if (header) config.screenWidthDp < 1240 || config.fontScale > 1.15f
            else switchable && config.screenWidthDp < 740
        headerFits = if (horizontal) false else null
        (adSlot.parent as? ViewGroup)?.removeView(adSlot)
        adSlot.inHeader(header)
        val heading = TextView(this).apply {
            val name = car.name.replace(" ", "  ")
            val shown = if (car.trial) "${car.name} · trial" else name
            text = when {
                header && (compactBar || switchable) -> "$shown\n$title"
                phone() || compactBar -> shown
                else -> "$shown      /      $title"
            }
            setTextColor(if (car.trial) AMBER else Color.WHITE)
            textSize = if (phone() || compactBar) 14f else 17f
            typeface = Typeface.DEFAULT_BOLD
            if (!(header && switchable && compactBar)) setCompoundDrawables(icons.brand(), null, null, null)
            compoundDrawablePadding = dp(8)
            if (switchable || header) {
                maxLines = if (header) 2 else 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
        }
        if (header) {
            // Equal weights keep the ad centred independently of the status or the car name.
            val left = (if (switchable) DriveStrip(this).also { driveHeader = it } else LinearLayout(this)).apply {
                gravity = Gravity.CENTER_VERTICAL
                if (switchable) {
                    addView(driveModes(gauges, iconsOnly = compactBar))
                    heading.setPadding(dp(6), 0, 0, 0)
                }
                addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
            }
            bar.addView(left, LinearLayout.LayoutParams(0, -2, 1f))
            bar.addView(adSlot, LinearLayout.LayoutParams(adSlot.headerWidth, adSlot.headerHeight))
            // The window can include a cutout or side navigation. Use the bar's real
            // width, not just screenWidthDp, before requesting a fixed-size creative.
            val minSide = dp(if (compactBar) 168 else 400)
            bar.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                val fits = v.width - 2 * inset >= adSlot.headerWidth + 2 * minSide
                if (adSlot.parent === v && headerFits != fits) {
                    headerFits = fits
                    updateAds()
                }
            }
        } else {
            bar.addView(if (drive) cachedControl(heading) else heading, LinearLayout.LayoutParams(0, -2, 1f))
            if (switchable) bar.addView(cachedControl(driveModes(gauges)).also { driveHeader = it })
        }
        val actions = if (switchable || header) {
            val group = LinearLayout(this)
            group.gravity = Gravity.END or Gravity.CENTER_VERTICAL
            bar.addView(group, LinearLayout.LayoutParams(0, -2, 1f))
            group
        } else bar
        status = StatusButton()
        actions.addView(status, LinearLayout.LayoutParams(dp(46), dp(46)))
        val link = button(linkLabel()) { onLinkButton() }.apply { isEnabled = !busy }
        linkButton = link
        actions.addView(if (drive) cachedControl(link).also { driveActions = it } else link)
        // Reuse the two 4 dp body margins and 4 dp of tab height. Do this in
        // pixels so fractional densities retain the original no-ad body height.
        val barHeight = if (header) dp(46) + 2 * dp(4) + dp(52) - dp(48) else -2
        root.addView(bar, LinearLayout.LayoutParams(-1, barHeight))
        root.rule()
        val body = when (page) {
            Page.LIVE -> liveView(gauges)
            Page.DIAG -> diagView()
            Page.INFO -> infoView()
            Page.KIT -> kitView()
            Page.DETAIL -> testView()
            Page.FOUND -> foundView()
            Page.WATCH -> watchView()
            Page.OBD -> obdView()
        }
        val gap = if (header) 0 else dp(4)
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f).apply { setMargins(inset, gap, inset, gap) })
        if (!horizontal) root.addView(adSlot, LinearLayout.LayoutParams(-1, -2))
        root.rule()
        root.addView(navigation(if (header) 48 else if (phone()) 60 else 52))
        setContentView(root)
        setStatus(statusText, statusColor)
        updateBack()
        showValues()
        updateAds()
    }

    private fun navigation(heightDp: Int) = (if (session.board == Board.DRIVE) DriveStrip(this) else LinearLayout(this)).apply {
        val selected = when (page) {
            Page.LIVE -> board
            Page.DETAIL -> 0                    // opened from the overview
            Page.DIAG -> BOARDS.size
            Page.INFO, Page.KIT, Page.FOUND, Page.WATCH, Page.OBD -> BOARDS.size + 1
        }
        val labels = BOARDS.map { (b, name) -> if (b == Board.TRIP && phone()) "Cons." else name } + listOf("Scan", "Settings")
        val news = updater.state == Update.AVAILABLE
        for ((i, label) in labels.withIndex()) {
            val active = selected == i
            val color = if (active) BLUE else MUTED
            val stacked = !roomy()
            val tab = LinearLayout(context).apply {
                gravity = Gravity.CENTER
                isSelected = active
                isFocusable = true
                if (active) setBackgroundColor(PANEL)
                setOnClickListener {
                    if (active && page == selectedPage(i)) return@setOnClickListener
                    target = null
                    if (i < BOARDS.size) {
                        page = Page.LIVE
                        if (board == i) build() else showBoard(i)
                    } else {
                        page = if (i == BOARDS.size) Page.DIAG else Page.INFO
                        build()
                    }
                }
                addView(TextView(context).apply {
                    text = label
                    gravity = Gravity.CENTER
                    setTextColor(color)
                    textSize = if (stacked) 11f else 16f
                    val icon = icons.get(when {
                        i < BOARDS.size -> BOARDS[i].first.ordinal
                        i == BOARDS.size -> SCAN_ICON
                        else -> if (news) DashIcons.GEAR_NEWS else GEAR_ICON
                    }, color)
                    if (news && i > BOARDS.size) contentDescription = "Settings, update available"
                    compoundDrawablePadding = dp(if (stacked) 3 else 8)
                    if (stacked) setCompoundDrawables(null, icon, null, null)
                    else setCompoundDrawables(icon, null, null, null)
                })
            }
            addView(tab, LinearLayout.LayoutParams(0, dp(heightDp), 1f))
        }
    }

    private fun switchDriveMode(gauges: Boolean) {
        val body = driveBody ?: return
        prefs.edit().putBoolean(DRIVE_GAUGES, gauges).apply()
        // Keep the status, swipe target, navigation, reader and current snapshot.
        body.removeAllViews()
        driveMetrics = null
        drivePanel = null
        motorDial = null
        driveGauges = null
        tiles.clear()
        lastTemps = null
        lastRegen = null
        body.addView(if (gauges) gaugesView() else mainView(true))
        showValues()
    }

    private fun driveModes(gauges: Boolean, iconsOnly: Boolean = false) = LinearLayout(this).apply {
        val widthDp = if (iconsOnly) 0 else resources.configuration.screenWidthDp
        background = panel()
        val choices = ArrayList<(Boolean) -> Unit>(2)
        fun option(label: String, dial: Boolean) {
            val item = button(label) {
                if (driveBody != null && (driveGauges != null) != dial) {
                    switchDriveMode(dial)
                    choices.forEach { it(dial) }
                    driveHeader?.discardImage()
                }
            }.apply {
                maxLines = 1
                val normal = background
                val selected = android.graphics.drawable.InsetDrawable(panel().apply {
                    setColor(PICKED)
                    setStroke(dp(1), BLUE)
                }, dp(3))
                textSize = if (widthDp >= 740) 15f else 13f
                val pad = dp(if (widthDp >= 740) 14 else if (widthDp < 500) 11 else 6)
                choices.add { mode ->
                    val active = dial == mode
                    val tint = if (active) BLUE else MUTED
                    isSelected = active
                    background = if (active) selected else normal
                    setTextColor(tint)
                    setPadding(pad, 0, pad, 0)
                    if (widthDp >= 740 || widthDp < 500) {
                        setCompoundDrawables(icons.get(if (dial) 0 else DashIcons.FLOW, tint), null, null, null)
                    }
                }
                choices.last()(gauges)
                if (widthDp >= 740) compoundDrawablePadding = dp(6)
                if (widthDp < 500) {
                    contentDescription = label
                    tooltipText = label
                    text = ""
                    minimumWidth = dp(44)
                    minWidth = dp(44)
                }
            }
            addView(item, LinearLayout.LayoutParams(-2, dp(46)))
        }
        option("Energy Flow", false)
        option("Gauges", true)
    }

    private fun liveView(gauges: Boolean): View {
        val body = when (BOARDS[board].first) {
            Board.BATTERY -> batteryView()
            Board.DRIVE -> if (gauges) gaugesView() else mainView(true)
            Board.TRIP -> tripView()
            else -> mainView()
        }
        return SwipeFrame(this) { step -> showBoard(board + step) }.apply {
            addView(body)
            if (session.board == Board.DRIVE) driveBody = this
        }
    }

    /** The page a tab opens. A second press on Settings goes back to it from the field kit. */
    private fun selectedPage(tab: Int) = when {
        tab < BOARDS.size -> Page.LIVE
        tab == BOARDS.size -> Page.DIAG
        else -> Page.INFO
    }

    private fun showBoard(i: Int) {
        if (i == board || i !in BOARDS.indices) return
        board = i
        prefs.edit().putInt("board", i).apply()
        build()
    }

    private fun phone() = resources.configuration.screenWidthDp < 600

    private fun wide() = resources.configuration.let { it.screenWidthDp >= it.screenHeightDp }

    // A short portrait window can use the compact Flow layout, but never the twin dials.
    private fun landscape() = resources.configuration.let {
        it.orientation == Configuration.ORIENTATION_LANDSCAPE && it.screenWidthDp > it.screenHeightDp
    }

    /** A narrow part of a split car screen: no room for the tall layout of a phone. */
    private fun tight() = phone() && resources.configuration.screenHeightDp < 600

    private fun roomy() = resources.configuration.screenWidthDp >= 1000
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun LinearLayout.rule() = addView(View(context).apply { setBackgroundColor(LINE) },
        LinearLayout.LayoutParams(-1, dp(1)))

    private fun LinearLayout.section(view: View, weight: Float) =
        addView(view, LinearLayout.LayoutParams(-1, 0, weight))

    private fun LinearLayout.cell(view: View, weight: Float = 1f) =
        addView(view, LinearLayout.LayoutParams(0, -1, weight))

    private fun grid(keys: List<Pair<String, String>>, columns: Int, size: Int) =
        (if (session.board == Board.DRIVE && !car.has(Pid.SPEED)) {
            DriveStrip(this).also { driveMetrics = it; it.orientation = LinearLayout.VERTICAL }
        } else column()).apply {
        for (row in keys.chunked(columns)) {
            val line = LinearLayout(context)
            for ((key, label) in row) line.cell(tile(key, size, label))
            section(line, 1f)
        }
    }

    private fun gaugesView(): View {
        val lower = DriveStrip(this).also { driveMetrics = it }
        val narrow = resources.configuration.screenWidthDp < 700
        for ((key, label) in listOf(batteryTempTile, motorTempTile, regenTile)) {
            val title = (if (narrow) label.removeSuffix(" temp") else label) + star(*NEEDS.getValue(key))
            lower.cell(tile(key, if (roomy()) 25 else 20, title, compact = true),
                if (key == T_TEMP) 1.36f else 1f)
        }
        val star = star(Pid.DCDC_W)
        val warning = if (star.isEmpty()) null else note("* 12 V reading & path unverified").apply {
            gravity = Gravity.CENTER
        }
        return DriveGauges(this, car, star, icons, lower, warning).also { driveGauges = it }
    }

    /** Overview: a parked car and the values that change slowly. Drive: what changes while driving. */
    private fun mainView(drive: Boolean = false) = column().apply {
        val horizontal = wide() || tight()
        val primary = LinearLayout(context).apply {
            orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        }
        val first: LinearLayout
        val second: LinearLayout
        if (drive) {
            first = DrivePanel(context, car, star(Pid.DCDC_W), icons).also { drivePanel = it }
            second = column()
            motorDial = MotorDial(context, icons.get(DashIcons.MOTOR, BLUE), if (car.has(Pid.MOTOR_RPM)) "--" else NO_DATA).also { second.section(it, 1f) }
        } else {
            first = tile(T_SOC, 126)
            second = tile(T_SOH, 112, "SOH" + star(Pid.SOH))
        }
        if (horizontal) {
            primary.cell(first, if (drive && roomy()) 1.86f else 1.4f)
            primary.addView(View(context).apply { setBackgroundColor(LINE) },
                LinearLayout.LayoutParams(dp(1), -1).apply { dp(if (tight()) 10 else 24).let { setMargins(it, dp(20), it, dp(20)) } })
            primary.cell(second)
        } else {
            primary.section(first, 1.15f)
            primary.section(second, 1f)
        }
        section(primary, when {
            drive && horizontal -> if (roomy()) 4.25f else 3f
            drive -> 4f
            roomy() && horizontal -> 2.65f
            !horizontal -> 2.1f
            else -> 1.5f
        })
        val entries = when {
            !drive -> SMALL
            horizontal -> DRIVE_TILES
            else -> DRIVE_PHONE_TILES
        }
        val metrics = entries.map { (key, label) ->
            key to label + star(*NEEDS[key] ?: emptyArray())
        }
        rule()
        val columns = when {
            drive && !horizontal -> 2
            drive || roomy() -> metrics.size
            horizontal -> 3
            else -> 2
        }
        section(grid(metrics, columns, if (drive && horizontal) 32 else 26), 1f)
        if (drive) {
            if (star(Pid.DCDC_W).isNotEmpty()) {
                addView(note("* 12 V reading & path unverified"), LinearLayout.LayoutParams(-1, dp(17)))
            }
            return@apply
        }
        rule()
        section(powerRow(), if (horizontal) 1f else 0.95f)
    }

    private fun note(label: String = "* Unconfirmed on ${car.name}") = fitted(if (phone()) 12 else 14).apply {
        text = label
        setTextColor(AMBER)
        gravity = Gravity.CENTER_VERTICAL or Gravity.END
    }

    private fun flowView() =
        EnergyFlow(this, star(Pid.DCDC_W), car.has(Pid.CURRENT, Pid.PACK_V), car.has(Pid.DCDC_W)).also { flow = it }

    /** Where the energy goes, and the button to the 12 V details. */
    private fun powerRow() = column().apply {
        val details = button("12 V details ›") { page = Page.DETAIL; build() }
        if (phone() && !tight()) {
            section(flowView(), 1f)
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL or Gravity.END
                if (star(Pid.DCDC_W).isNotEmpty()) cell(note().apply { gravity = Gravity.CENTER_VERTICAL })
                addView(details)
            }, LinearLayout.LayoutParams(-1, dp(46)))
            return@apply
        }
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        row.cell(flowView())
        val side = column().apply { gravity = Gravity.CENTER_VERTICAL or Gravity.END }
        side.addView(details)
        val noted = star(Pid.DCDC_W).isNotEmpty()
        if (noted && !tight()) side.addView(note(), LinearLayout.LayoutParams(dp(170), dp(18)))
        row.addView(side)
        section(row, 1f)
        if (noted && tight()) addView(note(), LinearLayout.LayoutParams(-1, dp(16)))
    }

    /** "*" after a value that was not confirmed in a car. A trial car says so once, in the top bar. */
    private fun star(vararg p: Pid) = if (!car.trial && p.any { car[it]?.confirmed == false }) " *" else ""

    private class ModuleCell(val volts: TextView, val spread: TextView, val temps: TextView, val bar: SpreadBar) {
        var last: Module? = null
        var initialized = false
    }
    private fun batteryView() = column().apply {
        val top = LinearLayout(context)
        top.cell(tile(T_CELL_MAX, 46, "High"))
        top.cell(tile(T_SPREAD, 46, "Spread"))
        top.cell(tile(T_CELL_MIN, 46, "Low"))
        section(top, if (wide()) 1.4f else 1f)
        val modules = car.modules
        if (modules == null) {
            val box = TextView(context).apply {
                text = "No module data for this car"
                textSize = 18f
                setTextColor(MUTED)
                gravity = Gravity.CENTER
                background = panel()
            }
            addView(box, LinearLayout.LayoutParams(-1, 0, if (wide()) 3f else 4f).margin())
            return@apply
        }
        line("Bar: cell difference inside each module, 0–${SpreadBar.FULL_MV} mV" + if (modules.confirmed) "" else " · unconfirmed", AMBER, if (phone()) 12f else 14f)
        for (row in modules.dids.indices.chunked(if (wide()) 4 else if (tight()) 3 else 2)) {
            val line = LinearLayout(context)
            for (i in row) {
                val box = column().apply {
                    background = panel()
                    setPadding(dp(8), dp(2), dp(8), dp(2))
                }
                val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
                header.line("%02d".fmt(i + 1), BLUE, if (tight()) 12f else 14f).setPadding(0, 0, dp(4), 0)
                val volts = fitted(17).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
                header.cell(volts)
                box.section(header, 1f)
                val bar = SpreadBar(context)
                box.addView(bar, LinearLayout.LayoutParams(-1, dp(5)))
                val footer = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
                val spread = fitted(15).apply { setTextColor(BLUE) }
                footer.cell(spread, 1f)
                val temps = fitted(15).apply {
                    gravity = Gravity.END or Gravity.CENTER_VERTICAL
                    setTextColor(MUTED)
                }
                footer.cell(temps, 2f)
                box.section(footer, 1f)
                moduleViews += ModuleCell(volts, spread, temps, bar)
                line.addView(box, LinearLayout.LayoutParams(0, -1, 1f).margin())
            }
            section(line, 1f)
        }
    }

    private fun showModules(snapshot: Snapshot?) {
        for ((i, view) in moduleViews.withIndex()) {
            // Query freshness even if the reader hasn't posted a new snapshot.
            val m = snapshot?.module(i)
            val old = view.last
            if (view.initialized && (m === old || (old != null && m != null &&
                old.v1 == m.v1 && old.v2 == m.v2 && old.t1 == m.t1 && old.t2 == m.t2))) continue
            view.last = m
            view.initialized = true
            view.volts.update(m?.let { "%.3f / %.3f V".fmt(it.v1, it.v2) } ?: "--")
            view.temps.update(m?.let { "%.1f / %.1f °C".fmt(it.t1, it.t2) } ?: "--")
            view.spread.update(m?.let { "%.0f mV".fmt(it.spreadMv) } ?: "--")
            view.bar.show(m?.spreadMv)
        }
    }

    /** Whether this car has the values a trip is worked out from. */
    private fun tripPossible() = car.has(Pid.CURRENT, Pid.PACK_V) && (car.has(Pid.SPEED) || car.has(Pid.MOTOR_RPM, Pid.ODOMETER))

    private fun tripView() = column().apply {
        // This trip | History: the history is what the recording kept, on this phone only.
        addView(LinearLayout(context).apply {
            for ((label, history) in listOf("This trip" to false, "History" to true)) addView(button(label) {
                historyShown = history
                prefs.edit().putBoolean("historyShown", history).apply()
                build()
            }.apply {
                isSelected = history == historyShown
                if (history == historyShown) {
                    setTextColor(NIGHT)
                    background = android.graphics.drawable.InsetDrawable(panel().apply { setColor(BLUE) }, dp(3))
                }
            }, LinearLayout.LayoutParams(0, dp(48), 1f))
        }, LinearLayout.LayoutParams(-1, -2))
        if (historyShown) {
            // Only the history body scrolls. Keep the trip switch above it in either orientation.
            section(historyBody(), 1f)
            return@apply
        }
        addView(grid(listOf("avg" to "Trip average", "km" to "Distance", "energy" to "Energy",
            "duration" to "Duration"), if (wide()) 4 else 2, 28), LinearLayout.LayoutParams(-1, dp(if (wide()) 76 else 140)))
        val bar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        bar.line("kWh/100 km · minutes with readings" + if (phone()) "" else " · dashed: average · distance from " +
            (if (car.has(Pid.SPEED)) "road speed" else "motor turns and odometer"), MUTED, 13f)
            .layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        for (m in Trip.STEPS) bar.addView(button("${m}m") {
            barMinutes = m
            prefs.edit().putInt("barMinutes", m).apply()
            build()
        }.apply {
            contentDescription = "$m minutes per bar"
            isSelected = m == barMinutes
            minWidth = 0; minimumWidth = 0
            setPadding(0, 0, 0, 0)
            if (m == barMinutes) {
                setTextColor(NIGHT)
                background = android.graphics.drawable.InsetDrawable(panel().apply { setColor(BLUE) }, dp(3))
            }
        }, LinearLayout.LayoutParams(dp(50), dp(46)))
        addView(bar, LinearLayout.LayoutParams(-1, -2))
        tripBars = Bars(context, barsShown()).also { section(it, 1f) }
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(CheckBox(context).apply {
                text = "Auto reset when the app opens"
                textSize = if (phone()) 14f else 16f; setTextColor(MUTED); minHeight = dp(46)
                isChecked = autoReset
                setOnCheckedChangeListener { _, on -> autoReset = on; prefs.edit().putBoolean("autoReset", on).apply() }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(button("Reset trip") { trip = Trip.restore(null, scale, car.has(Pid.SPEED)); saveTrip(); shareTrip(); showValues() })
        }, LinearLayout.LayoutParams(-1, -2))
    }

    private fun barsShown() = if (roomy()) 12 else 8

    // ---------------------------- history ----------------------------

    private class HistoryPlace {
        var limit = HISTORY_PAGE
        var y = 0
        var tripId: Long? = null
        var offset = 0
    }

    /** Keep the same trip in view when rows wrap differently or a new trip arrives above it. */
    private inner class HistoryPane {
        val scroll = ScrollView(this@MainActivity)
        private val place = historyPlaces.getOrPut(car.id) { HistoryPlace() }
        var dirty = false

        fun remember() {
            val body = scroll.getChildAt(0) as? LinearLayout ?: return
            if (!body.isLaidOut) return  // consecutive builds before the first layout
            place.y = scroll.scrollY
            place.tripId = null
            for (i in 0 until body.childCount) {
                val row = body.getChildAt(i)
                if (row.bottom <= place.y) continue
                place.tripId = row.tag as? Long
                place.offset = place.y - row.top
                break
            }
        }

        fun refresh() {
            remember()
            dirty = false
            val body = column()
            historyView(body, place)
            scroll.removeAllViews()
            scroll.addView(body)
            if (place.y == 0) return
            body.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                    body.removeOnLayoutChangeListener(this)
                    val row = place.tripId?.let { body.findViewWithTag<View>(it) }
                    val y = if (row == null) place.y else row.top + minOf(place.offset, row.height - 1)
                    scroll.scrollTo(0, y)
                }
            })
        }
    }

    private fun historyBody(): ScrollView {
        if (demo != null) {
            val body = column()
            historyHeader(body, "The demo records no trips. Your own trips appear here when you read your car.")
            return ScrollView(this).apply { addView(body) }
        }
        val pane = HistoryPane()
        historyPane = pane
        pane.refresh()
        return pane.scroll
    }

    private fun historyHeader(col: LinearLayout, disabledReason: String?) {
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.line(if (demo == null) "Trips" else "Demo trips", Color.WHITE, 20f)
            .layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        val export = button("Export CSV") { exportHistory() }
        if (disabledReason != null) {
            export.isEnabled = false
            export.contentDescription = "Export CSV unavailable. $disabledReason"
            // InsetDrawable replaces the padding set by button() with its own insets.
            val padding = android.graphics.Rect(export.paddingLeft, export.paddingTop, export.paddingRight, export.paddingBottom)
            export.background = android.graphics.drawable.InsetDrawable(panel().apply {
                setColor(Color.TRANSPARENT)
                setStroke(dp(1), LINE)
            }, dp(3))
            export.setPadding(padding.left, padding.top, padding.right, padding.bottom)
        }
        head.addView(export)
        col.addView(head, LinearLayout.LayoutParams(-1, -2))
        if (disabledReason != null) col.line(disabledReason, MUTED)
        if (demo == null) col.line("CSV files are saved in ${Recorder.folder(this)}", MUTED, 14f)
    }

    /**
     * Learned turns per km of the real car. During the demo [scale] is a made-up one, which
     * must never fill in the distance of a saved trip (review H8).
     */
    private fun historyPerKm() = (LinkHub.scale ?: scale).value

    private fun historyView(col: LinearLayout, place: HistoryPlace) {
        val perKm = historyPerKm()
        val trips = LinkHub.history.trips(car.id)          // all of them: older ones still count (review E4)
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val first = today.minusDays(13)
        val from = first.atStartOfDay(zone).toInstant().toEpochMilli()
        val recent = trips.takeWhile { it.start >= from }
        val daily = recent.groupBy { Instant.ofEpochMilli(it.start).atZone(zone).toLocalDate() }
        col.line("Last 14 days · kWh/100 km per day · weighted by distance", MUTED, 13f)
        col.addView(Bars(this, 14).apply {
            val average = TripRecord.average(recent, perKm)
            if (average == null) {
                val empty = when {
                    trips.isEmpty() -> "No trips yet"
                    recent.isEmpty() -> "No trips in 14 days"
                    else -> "No eligible averages yet"
                }
                show(emptyList(), null, empty)
            } else {
                val format = DateTimeFormatter.ofPattern("d MMM", Locale.US)
                val narrow = phone()
                val descriptions = ArrayList<String>(14)
                val days = List(14) { index ->
                    val date = first.plusDays(index.toLong())
                    val day = daily[date].orEmpty()
                    val v = TripRecord.average(day, perKm)
                    val label = date.format(format)
                    descriptions.add(label + " " + (v?.let { "%.1f kWh/100 km".fmt(it) } ?: NO_DATA))
                    Bars.Bar(if (narrow) date.dayOfMonth.toString() else label,
                        v?.let { "%.0f".fmt(it) } ?: if (day.isEmpty()) "" else "–", v?.let(::chartValue))
                }
                show(days, chartValue(average), "")
                contentDescription = descriptions.joinToString()
            }
        }, LinearLayout.LayoutParams(-1, dp(if (roomy()) 200 else 160)))
        val monthStart = today.withDayOfMonth(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val month = trips.takeWhile { it.start >= monthStart }
        val km = month.sumOf { it.km(perKm) ?: 0.0 }
        col.line(stamp("MMMM", Date(monthStart)) + " · " + "%.0f km".fmt(km) +
            (TripRecord.average(month, perKm)?.let { " · %.1f kWh/100 km".fmt(it) } ?: ""), Color.WHITE, 18f)
        // Health only as a screen saw it, with its date: it is never read in the background.
        trips.firstOrNull { it.soh != null }?.let { r ->
            val oldest = trips.lastOrNull { it.soh != null }
            col.line("Battery health (SoH) %.1f %% · %s".fmt(r.soh!!, stamp("d MMM", Date(r.sohAt ?: r.start))) +
                (if (oldest != null && oldest !== r) " · %+.1f since %s".fmt(r.soh - oldest.soh!!, stamp("d MMM", Date(oldest.sohAt ?: oldest.start))) else "") +
                (if (car[Pid.SOH]?.confirmed == false) " · unconfirmed on ${car.name}" else ""), MUTED)
        }
        historyHeader(col, if (trips.isEmpty())
            "A trip is saved when recording stops, or after a 30-minute break." else null)
        fun appendPage(start: Int) {
            val end = minOf(place.limit, trips.size)
            for (i in start until end) {
                val r = trips[i]
                val rate = r.per100(perKm)?.let { "%.1f kWh/100 km".fmt(it) } ?: "not counted"
                val dist = r.km(perKm)?.let { "%.1f km".fmt(it) } ?: "distance learning"
                col.addView(button("${tripWhen(r.start, today)} · $dist · $rate") { tripDetail(r) }.apply {
                    tag = r.id
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                }, LinearLayout.LayoutParams(-1, -2))
            }
            if (end < trips.size) {
                lateinit var more: Button
                more = button("Show more") {
                    col.removeView(more)
                    place.limit += HISTORY_PAGE
                    appendPage(end)
                }
                col.addView(more, LinearLayout.LayoutParams(-1, -2))
            }
        }
        appendPage(0)
    }

    private fun tripWhen(at: Long, today: LocalDate): String {
        val date = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()
        return when {
            date.year != today.year -> stamp("EEE d MMM yyyy HH:mm", Date(at))
            date == today -> "Today " + stamp("HH:mm", Date(at))
            date == today.minusDays(1) -> "Yesterday " + stamp("HH:mm", Date(at))
            else -> stamp("EEE d MMM HH:mm", Date(at))
        }
    }

    /** A separate window keeps the expanded history list and its scroll position intact. */
    private fun tripDetail(r: TripRecord) {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val root = column().apply {
            background = panel().apply { setColor(NIGHT); setStroke(dp(1), LINE) }
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(button("‹ Trips") { dialog.dismiss() }.apply { setTextColor(BLUE) })
            line("One trip", Color.WHITE, 18f).setPadding(dp(12), 0, 0, 0)
        }
        root.addView(header)
        root.rule()
        val body = column()
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val startDate = Instant.ofEpochMilli(r.start).atZone(zone).toLocalDate()
        val endDate = Instant.ofEpochMilli(r.end).atZone(zone).toLocalDate()
        val end = stamp(when {
            startDate == endDate -> "HH:mm"
            endDate.year != today.year -> "d MMM yyyy HH:mm"
            else -> "d MMM HH:mm"
        }, Date(r.end))
        val minutes = (r.end - r.start) / 60_000
        body.line("${tripWhen(r.start, today)} – $end", Color.WHITE, 18f).setTypeface(null, Typeface.BOLD)
        body.line(car.name + " · " + if (minutes < 1) "<1 min" else "$minutes min", MUTED, 14f)

        fun card() = column().apply {
            background = panel()
            setPadding(dp(12), dp(8), dp(12), dp(8))
            body.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        fun LinearLayout.metric(label: String, value: String, color: Int = Color.WHITE) {
            val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            row.line(label, MUTED, 15f).layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            row.line(value, if (value == NO_DATA) MUTED else color).apply {
                gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(0, -2, 1.2f)
            }
            addView(row)
        }
        val scale = historyPerKm()
        val km = r.km(scale)
        val rate = r.per100(scale)
        card().apply {
            line("Net consumption", MUTED, 15f)
            line(rate?.let { "%.1f kWh/100 km".fmt(it) } ?: NO_DATA,
                if (rate != null) BLUE else MUTED, if (phone()) 24f else 28f).setTypeface(null, Typeface.BOLD)
            metric("Distance", km?.let { "%.1f km".fmt(it) } ?: "Learning")
            if (km == null) line("Distance is still being calibrated.", MUTED, 14f)
            else if (km < TripRecord.MIN_KM) line("Under 0.3 km · excluded from averages", MUTED, 14f)
        }
        card().apply {
            metric("Energy out", "%.2f kWh".fmt(r.kwhOut))
            metric("Recovered", "%.2f kWh".fmt(r.kwhBack), GREEN)
            rule()
            metric("Net used", "%.2f kWh".fmt(r.kwhNet), BLUE)
        }
        card().apply {
            val lastCharge = r.socEnd?.let { soc ->
                "%.0f %%".fmt(soc) + (r.socEndAt?.let { " at " + stamp("HH:mm", Date(it)) } ?: "")
            }
            val unconfirmed = r.soh != null && car[Pid.SOH]?.confirmed == false
            metric("Start charge", r.socStart?.let { "%.0f %%".fmt(it) } ?: NO_DATA)
            metric("Last charge", lastCharge ?: NO_DATA)
            if (car.dashFit != null && (r.socStart != null || r.socEnd != null))
                line("Charge is estimated.", MUTED, 14f)
            metric("Battery temp", if (r.tempMin != null && r.tempMax != null)
                "%.1f–%.1f °C".fmt(r.tempMin, r.tempMax) else NO_DATA)
            metric(if (unconfirmed) "Battery health*" else "Battery health",
                r.soh?.let { "%.1f %%".fmt(it) + (r.sohAt?.let { at -> " · " + stamp("d MMM", Date(at)) } ?: "") } ?: NO_DATA)
            if (unconfirmed) line("* Unconfirmed on ${car.name}", AMBER, 14f)
        }
        body.line("Battery readings come from times the app was on screen. Saved on this device. Export CSV from History to ${Recorder.folder(this)}", MUTED, 14f)
        root.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(-1, -2, 1f))
        dialog.setContentView(root)
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        dialog.window?.setLayout(minOf((resources.displayMetrics.widthPixels * 0.94).toInt(), dp(640)), ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.show()
    }

    /** All saved trips of this car as CSV in Downloads. Nothing leaves the phone otherwise. */
    private fun exportHistory() {
        if (demo != null) return
        val perKm = historyPerKm()
        val all = LinkHub.history.tripsOrNull(car.id) ?: run { say("The history could not be read"); return }
        val out = Recorder(applicationContext, ::addLog)
        val name = "evlivecheck-history-${car.id}-${stamp("yyyyMMdd-HHmm", Date())}.csv"
        if (!out.start(name, "start,end,km,kwh_out,kwh_recovered,kwh_net,kwh_per_100km,soc_start,soc_end,soc_end_at,temp_min,temp_max,soh")) {
            say("The file could not be written"); return
        }
        fun n(v: Double?, f: String) = v?.let { f.fmt(it) } ?: ""
        fun t(at: Long?) = at?.let { stamp("yyyy-MM-dd HH:mm", Date(it)) } ?: ""
        // soc_end is the last charge a screen showed, so the time it was read goes with it (review D4).
        for (r in all.reversed())
            out.row(listOf(t(r.start), t(r.end),
                n(r.km(perKm), "%.2f"), n(r.kwhOut, "%.3f"), n(r.kwhBack, "%.3f"), n(r.kwhNet, "%.3f"), n(r.per100(perKm), "%.2f"),
                n(r.socStart, "%.0f"), n(r.socEnd, "%.0f"), t(r.socEndAt), n(r.tempMin, "%.1f"), n(r.tempMax, "%.1f"),
                n(r.soh, "%.1f")).joinToString(","))
        out.stop()
        // "Saved" only for a complete file (review E6).
        say(if (out.failed || out.rows != all.size) "Export failed · the file in ${out.place} is not complete"
            else "Saved ${out.rows} trips to ${out.place}")
    }

    // Keep full precision in Trip. Sub-tenth changes do not need another chart redraw.
    private fun chartValue(value: Double) = kotlin.math.round(value * 10) / 10

    private fun showTrip() {
        val chart = tripBars ?: return
        if (!tripPossible()) {
            for (key in listOf("avg", "km", "energy", "duration")) tiles[key]?.value?.show(NO_DATA, MUTED, "")
            chart.show(emptyList(), null, "No data for this car")
            return
        }
        val all = trip.total
        val average = trip.per100(all)
        set("avg", average?.let { "%.1f kWh/100 km".fmt(it) }, BLUE)
        set("km", trip.km(all)?.let { "%.1f km".fmt(it) }
            ?: "Learning ${scale.learnedKm.toInt()}/${TurnsPerKm.NEEDED_KM} km")
        set("energy", "%.1f kWh".fmt(all.kwh).replace('-', '−'))
        set("duration", "${all.millis / 60_000} min")
        chart.show(trip.finished(barMinutes, barsShown()).map { s ->
            val v = trip.per100(s)
            val from = s.index * barMinutes
            Bars.Bar("$from–${from + barMinutes}", if (v != null) "%.0f".fmt(v).replace('-', '−')
                else "%.1f kWh".fmt(s.kwh).replace('-', '−'), v?.let(::chartValue))
        }, average?.let(::chartValue), "First bar after $barMinutes minute" + if (barMinutes == 1) "" else "s")
    }

    /** Live check of the 12 V findings: docs/findings/18-ccu-dcdc-and-other-ecus.md. */
    private fun testView(): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.section(grid(listOf(T_DCDC_V to "DC/DC", T_IMCU_V to "IMCU", T_OBD_V to "OBD plug"), 3, 46), 1f)
        col.rule()
        col.section(grid(TEST_TILES, if (roomy()) 6 else if (wide()) 3 else 2, 28),
            if (roomy()) 1f else if (wide()) 1.6f else 2.5f)
        col.rule()
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        recordLine = TextView(this).apply { textSize = 14f; setTextColor(MUTED) }
        if (phone()) col.addView(recordLine) else row.addView(recordLine, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(button("‹ Overview") { page = Page.LIVE; build() })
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
            metric(key, v, if (v == null) MUTED else voltColor(v)) { "%.1f V".fmt(it) }
            val low = session.extremes[pid]?.low
            tiles[key]?.name?.run {
                val source = when (pid) {
                    Pid.DCDC_V -> "DC/DC"
                    Pid.IMCU_12V -> "IMCU"
                    else -> "OBD plug"
                }
                update(source + (low?.let { " · Low %.1f".fmt(it) } ?: ""),
                    if (low != null && low < LOW_V) RED else MUTED)
            }
        }
        val wrong = s?.dcdcAddsUp == false
        metric(T_DCDC_A, s?.get(Pid.DCDC_A)) { "%.0f A".fmt(it) }
        metric(T_DCDC_W, s?.get(Pid.DCDC_W), if (wrong) AMBER else Color.WHITE) { "%,.0f W".fmt(it) }
        tiles[T_DCDC_W]?.name?.update(if (wrong) "Power ≠ V×A" else "Power")
        metric(T_DROP, s?.wiringDrop) { "%.1f V".fmt(it) }
        val load = s?.get(Pid.DCDC_LOAD)
        val temp = s?.get(Pid.DCDC_TEMP)
        if (lastLoad != load || lastTemp != temp || load == null || temp == null) {
            lastLoad = load
            lastTemp = temp
            set(T_LOAD, if (load == null || temp == null) null else "%.0f %% · %.0f °C".fmt(load, temp))
        }
        val flags = s?.get(Pid.DCDC_FLAGS)?.toLong()
        set(T_FLAGS, flags?.let { if (it == 0L) "none" else "%08X".fmt(it) }, if (flags == 0L) Color.WHITE else RED)
        metric(T_INSULATION, s?.get(Pid.INSULATION)) { "%,.0f kΩ".fmt(it) }
        line.update(when {
            recorder.active -> "Recording ${recorder.rows} rows · ${recorder.place}"
            recordNote.isNotEmpty() -> recordNote
            else -> lowSummary()
        }, if (recorder.active) GREEN else AMBER)
    }

    private fun lowSummary(): String {
        var changed = lowText == null
        for ((i, p) in Extremes.WATCHED.withIndex()) {
            val at = session.extremes[p]?.lowAt
            if (lowTimes[i] != at) {
                changed = true
                lowTimes[i] = at
            }
        }
        val zone = java.util.TimeZone.getDefault()
        if (!changed && lowClock.timeZone == zone) return checkNotNull(lowText)
        lowClock.timeZone = zone
        val sources = listOf("DC-DC", "IMCU", "OBD")
        val note = if (CSV.all { car[it]?.confirmed != false }) "Time" else "Unconfirmed values · time"
        return lowTimes.indices.joinToString(" · ", "$note of each low: ") { i ->
            sources[i] + " " + (lowTimes[i]?.let { lowClock.format(Date(it)) } ?: "--")
        }.also { lowText = it }
    }

    /** Limits from SAIC's MG4 manuals: fault below 9 V or above 16 V, normal from 12 V. */
    private fun voltColor(v: Double) = if (v < LOW_V || v > 16) RED else if (v < 12) AMBER else Color.WHITE

    private fun panel() = GradientDrawable().apply { setColor(PANEL); cornerRadius = dp(10).toFloat() }

    private fun fitted(limit: Int) = TextView(this).apply {
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setTextColor(Color.WHITE)
        maxLines = 1
        includeFontPadding = false
        setAutoSizeTextTypeUniformWithConfiguration(10, limit, 2, TypedValue.COMPLEX_UNIT_SP)
    }

    private fun tile(key: String, most: Int, label: String = key, compact: Boolean = false) = column().apply {
        val hero = most >= 100
        val dash = session.board == Board.MAIN || session.board == Board.DRIVE
        val health = key == T_SOH
        val symbol = if (!dash) null else when (key) {
            T_SOC -> 1
            T_SOH -> DashIcons.HEART
            T_ODO -> DashIcons.ROAD
            T_INSULATION -> DashIcons.SHIELD
            T_TEMP -> DashIcons.BAT_TEMP
            T_MOTOR_TEMP -> DashIcons.MOTOR_TEMP
            T_SPREAD -> DashIcons.CELLS
            T_VOLT -> DashIcons.BOLT
            T_AUX -> DashIcons.AUX
            T_REGEN -> DashIcons.REGEN
            T_SPEED -> 0
            else -> null
        }
        if (compact) setPadding(dp(2), dp(3), dp(2), dp(2))
        else setPadding(dp(4), dp(if (hero) 10 else 4), dp(5), dp(4))
        val limit = if (compact) (if (roomy()) 16 else 13) else if (health) 23 else if (phone()) 14 else 17
        val name = if (symbol != null && !health && !hero) {
            MetricCaption(context, label, icons.get(symbol, if (key == T_REGEN || key == T_SOC) GREEN else BLUE), limit, centered = compact)
        } else fitted(limit).apply {
            text = label
            setTextColor(MUTED)
            if (symbol != null) {
                val tint = if (health || key == T_SOC || key == T_REGEN) GREEN else BLUE
                setCompoundDrawables(icons.get(symbol, tint), null, null, null)
                compoundDrawablePadding = dp(6)
            }
        }
        val value = Readout(context, most, health || compact, if (dash && !hero) .62f else .38f)
        if (health) {
            gravity = Gravity.CENTER_HORIZONTAL
            addView(name, LinearLayout.LayoutParams(-2, dp(40)))
        } else if (compact) section(name, .65f)
        else addView(name, LinearLayout.LayoutParams(-1, dp(if (phone()) 20 else 24)))
        section(value, 1f)
        if (key == T_SOC) {
            socBar = Gauge(context, listOf(0, 50, 100), GREEN, GREEN).also {
                addView(it, LinearLayout.LayoutParams(-1, dp(if (hero && !tight()) 32 else 14)))
            }
        }
        if (dash && key == T_SPREAD) cellSpread = SpreadBar(context).also {
            addView(it, LinearLayout.LayoutParams(dp(112), dp(4)))
        }
        // Unsupported Drive slots stay visible. Only register live values for snapshot updates.
        if (session.board == Board.DRIVE && !known(key)) value.show(NO_DATA, MUTED, "")
        else tiles[key] = Tile(name as? TextView, value)
    }

    private fun TextView.update(label: CharSequence, tint: Int = currentTextColor) {
        if (!android.text.TextUtils.equals(text, label)) text = label
        if (currentTextColor != tint) setTextColor(tint)
    }

    private fun showValues() {
        val s = snapshot
        if (session.board == Board.DRIVE) driveValidity = driveValidity(s)
        when (session.board) {
            Board.IDLE -> return
            Board.TEST -> return showTest(s)
            Board.TRIP -> return showTrip()
            Board.BATTERY -> {
                metric(T_SPREAD, s?.spreadMv, BLUE) { "%.0f mV".fmt(abs(it)) }
                for ((key, pid) in listOf(T_CELL_MAX to Pid.CELL_MAX, T_CELL_MIN to Pid.CELL_MIN)) {
                    metric(key, s?.get(pid)) { "%.3f V".fmt(it) }
                    val title = if (pid == Pid.CELL_MAX) "High" else "Low"
                    tiles[key]?.name?.update(title + (s?.cellNumber(pid)?.let { " · #$it" } ?: ""))
                }
                return showModules(s)
            }
            else -> Unit
        }
        val temperatures = s?.temps
        if (temperatures != lastTemps || temperatures == null) {
            lastTemps = temperatures
            set(T_TEMP, temperatures?.let { (lo, hi) -> "%.1f–%.1f".fmt(lo, hi) }, units = " °C")
        }
        if (session.board == Board.DRIVE) {
            val gauges = driveGauges
            if (gauges != null) gauges.show(s) else {
                drivePanel?.show(s)
                motorDial?.show(s?.get(Pid.MOTOR_RPM))
                metric(T_SPEED, s?.get(Pid.SPEED), units = " km/h") { "%.0f".fmt(it) }
            }
            metric(T_MOTOR_TEMP, s?.get(Pid.MOTOR_TEMP), units = " °C") { "%.0f".fmt(it) }
            val level = s?.get(Pid.REGEN)?.toInt()
            if (lastRegen != level || level == null) {
                lastRegen = level
                val label = level?.let { index ->
                    car[Pid.REGEN]?.labels?.getOrNull(index)?.let { "❮".repeat((index + 1).coerceAtMost(3)) + "  $it" }
                }
                set(T_REGEN, label, GREEN)
            }
            return
        }
        flow?.show(Flow.of(s))
        val raw = s?.get(Pid.SOC)
        if (lastSoc != raw || raw == null) {
            lastSoc = raw
            val soc = s?.dashSoc
            set(T_SOC, soc?.let { (if (it.compared) "" else "~") + it.percent }, units = " %")
            tiles[T_SOC]?.name?.update(if (car.dashFit == null) "Battery" else "Battery · Est." + (soc?.let { "        Raw %.1f %%".fmt(it.raw) } ?: ""))
            socBar?.value = soc?.percent?.toDouble()
        }
        metric(T_SOH, s?.get(Pid.SOH), units = " %") { "%.1f".fmt(it) }
        metric(T_ODO, s?.get(Pid.ODOMETER), units = " km") { "%,.0f".fmt(it) }
        metric(T_INSULATION, s?.get(Pid.INSULATION), units = " kΩ") { "%,.0f".fmt(it) }
        metric(T_VOLT, s?.get(Pid.PACK_V), units = " V") { "%.1f".fmt(it) }
        val spread = s?.spreadMv?.let { abs(it) }
        metric(T_SPREAD, spread, units = " mV") { "%.0f".fmt(it) }
        cellSpread?.show(spread)
        metric(T_AUX, s?.get(Pid.AUX_12V), units = " V") { (if ((car[Pid.AUX_12V]?.scale ?: 1.0) < 1) "%.1f" else "%.0f").fmt(it) }
    }

    /** Whether the profile of this car says where to read it. "Other car" has none. */
    private fun known(key: String) = !car.generic && car.has(*NEEDS[key] ?: emptyArray())

    private fun set(key: String, text: String?, color: Int = Color.WHITE, units: String = "") {
        val value = tiles[key]?.value ?: return
        if (value.show(text ?: if (known(key)) "--" else NO_DATA, if (text == null) MUTED else color,
                if (text == null) "" else units)) driveMetrics?.discardImage()
    }

    private fun LinearLayout.line(t: String, color: Int = Color.WHITE, size: Float = 16f) =
        TextView(context).apply { text = t; textSize = size; setTextColor(color); setPadding(0, dp(4), 0, dp(4)) }
            .also { addView(it) }

    /** Title, buttons and column names stay put, the lines scroll. A narrow screen has the buttons at the bottom. */
    private fun diagView(): View {
        val inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        target?.let { confirmView(inner, it); return ScrollView(this).apply { addView(inner) } }

        val s = scan
        if (displayedScan !== s) {
            displayedScan = s
            displayedRows = s?.rows().orEmpty()
        }
        val rows = displayedRows
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scanButton = button("Scan codes") { startScan() }.apply { isEnabled = !busy && !updater.busy }
        if (s == null) {
            val intro = column().apply {
                line("DIAGNOSTICS", BLUE)
                line("Scan vehicle", Color.WHITE, if (phone()) 36f else 46f)
                line(INTRO, MUTED, 17f)
                scanStep = line(scanNote, AMBER)
                addView(scanButton)
            }
            val systems = column()
            for ((id, label) in car.ecus.map { it.id to it.about } + (DtcScan.FUNCTIONAL to "Standard OBD")) {
                systems.rule()
                systems.line("$id      $label", BLUE, 18f).setPadding(0, dp(14), 0, dp(14))
            }
            val start = split(intro, systems)
            return ScrollView(this).apply { isFillViewport = true; addView(start) }
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val text = column()
        summary(text, s)
        top.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(scanButton)
        scanStep = TextView(this).apply { this.text = scanNote; textSize = 14f; setTextColor(MUTED) }
        if (roomy()) {
            scanStep?.setPadding(dp(20), 0, 0, 0)
            top.addView(scanStep, LinearLayout.LayoutParams(0, -2, 1.6f))
        }
        col.addView(top)
        if (!roomy()) col.addView(scanStep)
        if (s.answered && s.unread.isNotEmpty())
            col.line("Could not read: " + s.unread.joinToString(", ") { it.name } +
                " · so nothing can be said about these systems", AMBER)
        if (rows.isNotEmpty() && !phone() && !details)
            col.addView(cells(listOf("No.", "Code", "ECU", "Description", "Exist", "Mileage"), MUTED, 15f)
                .apply { setBackgroundColor(PANEL) }, LinearLayout.LayoutParams(-1, -2))

        cleared?.let { (asked, r) -> showCleared(inner, asked, r) }
        showRows(inner, rows)
        val end = inner.childCount
        if (details) showDetails(inner, s, rows)
        val scroll = ScrollView(this).apply { addView(inner) }
        col.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        col.addView(actions(s), LinearLayout.LayoutParams(-1, -2))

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

    private fun split(first: View, second: View) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        if (roomy()) {
            addView(first, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(36) })
            addView(second, LinearLayout.LayoutParams(0, -2, 1f))
        } else {
            orientation = LinearLayout.VERTICAL
            addView(first, LinearLayout.LayoutParams(-1, -2))
            addView(second, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20) })
        }
    }

    @SuppressLint("ClickableViewAccessibility")     // holding is the point: a tap must not clear
    private fun confirmView(col: LinearLayout, t: Target) {
        val codes = column()
        val controls = column()
        col.addView(split(codes, controls))
        codes.line(if (t.all) "CLEAR ALL CODES" else "CLEAR THIS CODE", AMBER, 18f)
        for ((r, c) in t.codes) {
            codes.line(row(r, c), Color.WHITE, if (t.all) 18f else 22f)
            car.meaning(r.ecu, c.code)?.let { codes.line(it, MUTED) }
        }
        if (t.all) codes.line("This erases every code in " + t.ecus.joinToString(", ") { it.name } +
            ", including codes not tested yet", AMBER)
        controls.line("Clearing is not a repair. If the fault is still there, the code comes back.\n" +
            "It can erase data a workshop needs and cannot be undone. Photograph the codes first.")
        val hold = button(HOLD) {}.apply { isEnabled = false; minHeight = dp(52) }
        val fire = Runnable { if (hold.isAttachedToWindow) startClear(t) }
        fun release() { hold.removeCallbacks(fire); hold.text = HOLD }
        hold.setOnTouchListener { v, e ->
            if (!v.isEnabled) return@setOnTouchListener false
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
        controls.addView(CheckBox(this).apply {
            text = "The car is parked, gear P"; textSize = 20f; setTextColor(Color.WHITE); minHeight = dp(52)
            setOnCheckedChangeListener { _, on -> release(); hold.isEnabled = on }
        }, LinearLayout.LayoutParams(-2, -2))
        val row = LinearLayout(this)
        row.addView(button("Cancel") { target = null; build() })
        row.addView(hold, LinearLayout.LayoutParams(0, -2, 1f))
        controls.addView(row)
    }

    private fun showCleared(col: LinearLayout, t: Target, r: ClearReport) {
        col.line("Clear result", BLUE, 18f)
        for ((reply, c) in t.codes) {
            val (text, color) = when (r.fate(reply.ecu, c)) {
                Fate.GONE -> "gone" to GREEN
                Fate.STILL -> "still there" to AMBER
                Fate.UNKNOWN -> "result unknown" to AMBER
                Fate.NOT_SENT -> "not sent" to AMBER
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
            Color.WHITE, if (phone()) 17f else 20f)
    }

    /** One table line. A narrow screen has no room for the mileage, which is never known so far. */
    private fun cells(texts: List<String>, color: Int, size: Float) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        val roomy = resources.configuration.screenWidthDp >= 700
        val widths = if (roomy) listOf(44, 108, 68, 0, 96, 84) else listOf(30, 86, 52, 0, 76)
        for ((idx, entry) in widths.zip(texts).withIndex()) addView(TextView(context).apply {
            text = entry.second
            textSize = if (roomy) size else size - 3
            setTextColor(if (idx == 3 && color != MUTED) Color.WHITE else color)
            setPadding(dp(4), dp(2), dp(4), dp(2))
        }, if (entry.first == 0) LinearLayout.LayoutParams(0, -2, 1f) else LinearLayout.LayoutParams(dp(entry.first), -2))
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
            val text = car.meaning(r.reply.ecu, c.code) ?: "No checked meaning yet, ask a workshop"
            val line = if (phone()) column().apply {
                val heading = LinearLayout(context)
                val code = heading.line("${r.no}   ${c.code}     ${r.ecu}", color, 16f)
                code.layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                heading.line("Exists: ${c.exist.text}", color, 14f)
                addView(heading)
                line(text, Color.WHITE, 14f)
            } else cells(listOf("${r.no}", c.code, r.ecu, text, c.exist.text, "–"), color, 16f)
            line.minimumHeight = dp(if (phone()) 52 else 32)
            if (c === picked?.dtc) {
                selectedLine = line
                line.setBackgroundColor(PICKED)
            }
            line.setOnClickListener { pick(r, line) }
            col.addView(line, LinearLayout.LayoutParams(-1, -2))
            frozen?.let { (of, replies) ->
                if (of === c) {
                    val section = column()
                    showFreeze(section, replies)
                    storedPanel = section
                    col.addView(section)
                }
            }
        }
    }

    /** The group name with a thin line behind it. */
    private fun divider(col: LinearLayout, title: String) {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(TextView(this).apply { text = title; textSize = 13f; setTextColor(MUTED); setPadding(dp(4), 0, dp(10), 0) })
        row.addView(View(this).apply { setBackgroundColor(LINE) }, LinearLayout.LayoutParams(0, dp(1), 1f))
        col.addView(row, LinearLayout.LayoutParams(-1, -2))
    }

    private fun pick(r: DtcRow, line: View) {
        if (busy || r.dtc === picked?.dtc) return
        selectedLine?.background = null
        selectedLine = line
        line.setBackgroundColor(PICKED)
        picked = r
        frozen = null
        storedPanel?.let { (it.parent as? ViewGroup)?.removeView(it) }
        storedPanel = null
        updateSelection?.invoke()
    }

    /** The table's buttons act on the picked line. */
    private fun actions(s: DtcScan): View {
        val bar = LinearLayout(this)
        val all = s.clearable.flatMap { r -> r.codes.filter { it.isProblem }.map { r to it } }
        if (s.problems > 0) {
            fun selected() = picked?.takeIf { it.dtc.isProblem && it.dtc.bytes != null }
            val stored = button(if (phone()) "Stored" else "Stored data") {
                selected()?.let { startFreeze(it.reply, it.dtc) }
            }
            val clear = button(if (phone()) "Clear one" else "Clear this code") {
                selected()?.let { ask(Target(listOf(it.reply to it.dtc), false)) }
            }
            val mayClear = DtcClearer.allowed(car)
            bar.addView(stored)
            if (mayClear) bar.addView(clear)
            updateSelection = {
                val p = selected()
                stored.isEnabled = p != null && !busy && !updater.busy
                clear.isEnabled = p != null && !busy && s.clearable.any { it === p.reply }
            }
            updateSelection?.invoke()
            if (mayClear) bar.addView(button(if (phone()) "Clear all" else "Clear all codes") { ask(Target(all, true)) }.apply { isEnabled = all.isNotEmpty() && !busy })
        }
        bar.addView(button(if (details) "Hide details" else "Details") {
            details = !details
            if (details) toDetails = true
            build()
        })
        if (!roomy()) for (i in 0 until bar.childCount)
            bar.getChildAt(i).layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        return bar
    }

    private fun showDetails(col: LinearLayout, s: DtcScan, rows: List<DtcRow>) {
        val guide = column()
        val systems = column()
        col.addView(split(guide, systems))
        guide.line("Scan details", Color.WHITE, 22f)
        if (s.problems > 0) {
            guide.line("Recent: found now or recently, have it checked · does not say how serious it is", MUTED)
            guide.line("History: found in the past, not recently · does not mean it was repaired", MUTED)
            guide.line("Exist = is the fault there now? Yes: the latest test failed · No: the latest test passed · " +
                "Unknown: not tested since the car was started", MUTED)
            guide.line("Mileage: the scan does not give the mileage of a code. The car may keep it in the stored data, " +
                "whose layout is not known yet", MUTED)
            if (car.codeSource.isNotEmpty()) guide.line(car.codeSource, MUTED)
        }
        if (s.untested > 0) guide.line("Not tested yet: not a fault", MUTED)
        if (rows.isNotEmpty()) guide.line("Status bytes: " +
            rows.joinToString(" · ") { r -> "${r.no} = " + (r.dtc.status?.let { "%02X".fmt(it) } ?: "none") }, MUTED)
        systems.line("Systems queried", BLUE, 18f)
        for (r in s.replies) systems.line("${r.name} (${r.ecu}): ${outcome(r)}", MUTED)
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
            }, if (f.answer == Answer.OK) BLUE else AMBER)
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

        val log = column()
        // An update comes first. Without one the line is beside the version.
        val news = updater.state in setOf(Update.AVAILABLE, Update.DOWNLOADING, Update.INSTALLING)
        fun update(to: LinearLayout) {
            val found = updater.state == Update.AVAILABLE
            updateLine = to.line(updateText(), if (news) AMBER else MUTED)
            if (updater.selfUpdate) to.addView(button(if (found) "Update to ${updater.release?.version}" else "Check for updates") {
                if (found) startUpdate() else updater.check()
            }.apply { isEnabled = !updater.busy && updater.state != Update.CHECKING && !busy }, LinearLayout.LayoutParams(-2, -2))
            // Play build: Play downloads, then installs on "Restart".
            else if (found) to.addView(button("Update") { updater.start(this@MainActivity) }, LinearLayout.LayoutParams(-2, -2))
            else if (updater.state == Update.INSTALLING) to.addView(button("Restart to update") { updater.finish() },
                LinearLayout.LayoutParams(-2, -2))
        }
        if (news) { update(col); col.rule() }
        line("Adapter", Color.WHITE, 24f)
        // Which kind it is never matters to the user: the setup finds both and picks for them.
        adapterLine = line(adapterText(), MUTED)
        if (prefs.getBoolean("deviceBle", false) && prefs.contains("device"))
            line("Anyone nearby may be able to connect to a BLE adapter · unplug it when you leave the car", AMBER)
        if (session.unknownServices.isNotEmpty()) line("This BLE device has none of the services the app knows. " +
            "It has: " + session.unknownServices.joinToString(" "), RED)
        col.addView(button(SET_UP) { openSetup(Step.FIND) }.apply { isEnabled = !busy },
            LinearLayout.LayoutParams(-2, -2))
        col.addView(button("Recording notifications", ::notificationSettings), LinearLayout.LayoutParams(-2, -2))
        col.addView(if (demo != null) button(STOP_DEMO) { stopDemo() } else button(TRY_DEMO) { startDemo() }
            .apply { isEnabled = !busy && !driving && !car.generic }, LinearLayout.LayoutParams(-2, -2))
        col.rule()
        line("Car", Color.WHITE, 24f)
        for (c in cars.filter { !it.generic || developer || it === car }) col.addView(button((if (c === car) "✓ " else "") + c.name + (if (c.generic) "no profile yet" else c.also).let { if (it.isEmpty()) "" else " · $it" }) {
            chooseCar(c)
        }.apply { isEnabled = !busy && !updater.busy }, LinearLayout.LayoutParams(-2, -2))
        carLine = line(carText(), MUTED)
        if (!car.generic || cars.any { !it.generic }) col.addView(button("Find my car") { findMyCar() }
            .apply { isEnabled = session.ready && !busy && !updater.busy }, LinearLayout.LayoutParams(-2, -2))
        if (developer) {
            col.rule()
            line("Developer mode", Color.WHITE, 24f)
            line("Finds and records values the app does not know yet", MUTED)
            col.addView(button("Open the tools ›") { page = Page.KIT; build() }, LinearLayout.LayoutParams(-2, -2))
            col.addView(button("Turn off") { setDeveloper(false) }.apply { isEnabled = !busy && !driving }, LinearLayout.LayoutParams(-2, -2))
        }
        if (!roomy()) log.rule()
        log.line("EVLiveCheck ${packageManager.getPackageInfo(packageName, 0).versionName} · read-only, except for clearing codes you confirm yourself").apply {
            minHeight = dp(48); gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { tapVersion() }
        }

        if (!news) update(log)

        // Only where the consent rules apply (EEA/UK): change the ads choice made at the start.
        if (privacyNeeded) log.addView(button("Privacy choices") {
            UserMessagingPlatform.showPrivacyOptionsForm(this) {}
        }, LinearLayout.LayoutParams(-2, -2))
        // "Remove ads" lives only here, never next to the banner.
        when (val sale = billing.sale) {
            is Sale.ForSale -> log.addView(button("Remove ads · ${sale.price}") { billing.buy(this) },
                LinearLayout.LayoutParams(-2, -2))
            Sale.Pending -> log.line("Payment pending: ads go when Google Play confirms it", AMBER)
            Sale.Owned -> log.line("Ads removed · thank you", GREEN)
            Sale.Unavailable -> if (AdSlot.ENABLED)
                log.line("Ads can be removed with a purchase from a device with Google Play", MUTED)
            Sale.NotOffered -> log.line("Remove ads is not offered yet", MUTED)
            Sale.Loading -> Unit
        }

        if (developer) {
            // Only what the developer needs to tell devices apart.
            val m = resources.displayMetrics
            val c = resources.configuration
            log.line("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}")
            log.line("Screen ${m.widthPixels}×${m.heightPixels} px · ${c.screenWidthDp}×${c.screenHeightDp} dp")
            log.rule()
            log.line("Latest commands  ·  newest first", Color.WHITE, 20f)
            logView = log.line(logLines.reversed().joinToString("\n"), BLUE, 14f).apply { typeface = Typeface.MONOSPACE }
        }
        val body = split(col, log).apply { gravity = Gravity.TOP }
        return ScrollView(this).apply { addView(body) }
    }

    private fun recordingHint() = when {
        !LinkHub.recording -> ""
        LinkHub.answering -> " · recording in the background"
        else -> " · waiting for the car"
    }

    /** The chosen adapter and its link, without saying which kind it is. */
    @SuppressLint("MissingPermission")
    private fun adapterText(): String {
        adapterHint = recordingHint()
        val bt = adapter
        val name = prefs.getString("deviceName", null)
            ?: bt?.takeIf { hasPermission() }?.let { chosenDevice(it)?.device?.name }
        if (name == null) return "No adapter chosen"
        return if (demo != null) "$name · not used during the demo"
            else "$name · $statusText$adapterHint"
    }

    /** "Find my car" on Settings: the same question as in the setup, answered in a short message. */
    private fun findMyCar() {
        val asked = session.detect(cars) { r ->
            when (r) {
                is CarFind.Found -> { say("Your car: ${r.car.name}"); chooseCar(r.car) }
                CarFind.Unknown -> say("The app does not know this car by itself · choose it in the list")
                CarFind.Silent -> say("The car did not answer · switch it on (READY) and try again")
                null -> say("The link to the adapter was lost")
            }
        }
        say(if (asked) "Asking the car which model it is…" else "The adapter is not answering yet")
    }

    /** The hidden way in: [DEV_TAPS] taps on the version within [DEV_MS]. */
    private fun tapVersion() {
        if (developer) return
        val now = android.os.SystemClock.elapsedRealtime()
        while (taps.isNotEmpty() && now - taps.first() > DEV_MS) taps.removeFirst()
        taps.addLast(now)
        val left = DEV_TAPS - taps.size
        if (left <= 0) setDeveloper(true)
        else if (left <= 2) say("$left more to open Developer mode")
    }

    private fun setDeveloper(on: Boolean) {
        developer = on
        taps.clear()
        prefs.edit().putBoolean("developer", on).apply()
        say(if (on) "Developer mode is on" else "Developer mode is off")
        build()
    }

    /** One short message at a time. */
    private fun say(text: String) {
        toast?.cancel()
        toast = Toast.makeText(this, text, Toast.LENGTH_SHORT).also { it.show() }
    }
    private var toast: Toast? = null

    private fun carText() = if (car.generic) "No profile: the pages have no data · " +
            (if (developer) "Developer mode finds what the car answers, " else "") + "Scan reads its codes"
        else "${car.count(true)} values confirmed in a car, ${car.count(false)} not yet · " + when (session.identity) {
        Identity.ASKING -> "model not checked yet"
        Identity.SAME -> "the car says it is this model"
        Identity.OTHER -> "the car on the plug is another model"
        Identity.UNKNOWN -> "the car did not say its model"
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        textSize = if (phone()) 14f else 16f
        isAllCaps = false
        minWidth = dp(56)
        minimumWidth = dp(56)
        minHeight = dp(46)
        minimumHeight = dp(46)
        val primary = label == "Record CSV" || label == "Share the newest file" || label == "Scan codes" || label.startsWith("✓ ") || label in PRIMARY
        val fill = when {
            primary -> BLUE
            label == HOLD -> RED
            else -> PANEL
        }
        val foreground = when {
            fill != PANEL -> NIGHT
            label.startsWith("Clear all") -> AMBER
            else -> Color.WHITE
        }
        val states = arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf())
        setTextColor(android.content.res.ColorStateList(states, intArrayOf(MUTED, foreground)))
        val shape = panel().apply {
            setColor(android.content.res.ColorStateList(states, intArrayOf(PANEL, fill)))
        }
        background = android.graphics.drawable.InsetDrawable(android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(PICKED), shape, null), dp(3))
        setPadding(dp(if (phone()) 6 else 16), 0, dp(if (phone()) 6 else 16), 0)
        setOnClickListener { onClick() }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun LinearLayout.LayoutParams.margin() = apply { dp(4).let { setMargins(it, it, it, it) } }
    private fun String.fmt(vararg a: Any) = String.format(Locale.US, this, *a)

    private companion object {
        const val DRIVE_GAUGES = "driveGauges"
        val DRIVE_READINGS = arrayOf(Pid.CURRENT, Pid.PACK_V, Pid.MOTOR_RPM, Pid.SPEED,
            Pid.SOC, Pid.DCDC_W, Pid.TEMP_LO, Pid.TEMP_HI, Pid.MOTOR_TEMP, Pid.REGEN)
        const val FIRST_CAR = "maxus9"
        const val ASK_SETUP = 3
        const val ASK_NOTIFICATIONS = 5
        const val HISTORY_PAGE = 30
        const val ASK_BLUETOOTH = 4
        const val SET_UP = "Choose the adapter"
        const val TRY_DEMO = "Try the demo"
        const val STOP_DEMO = "Stop demo"
        const val CONNECT = "Connect"
        const val NO_ADAPTER_DEMO = "No adapter yet? Try the demo"
        /** Setup buttons drawn like the main action of a page. */
        val PRIMARY = setOf(SET_UP, "Next", "Allow", "Open the app's settings", "Turn on Bluetooth", "Done")
        val HINTS = listOf("OBD", "ELM", "VLINK", "V-LINK")
        const val HOLD = "Hold for 2 seconds to clear"
        const val INTRO = "Trouble codes are read only when you press Scan · use it while parked · " +
            "nothing is cleared without your confirmation"
        const val T_SOC = "Charge"
        const val T_VOLT = "Pack voltage"
        const val T_TEMP = "Battery temperature"
        const val T_SPREAD = "Cell voltage spread"
        const val T_SOH = "Battery health (SOH)"
        const val T_AUX = "12 V battery"
        /** The small tiles of the overview, with names short enough for six in a row. */
        val SMALL = listOf(T_ODO to "ODO", T_INSULATION to "HV Ins.", T_TEMP to "Batt. temp",
            T_SPREAD to "Cell Δ", T_VOLT to "Pack", T_AUX to "12 V")
        const val T_CELL_MAX = "Highest cell"
        const val T_CELL_MIN = "Lowest cell"
        const val T_MOTOR_TEMP = "Motor temperature"
        const val T_REGEN = "Regen level"
        const val T_ODO = "Odometer"
        const val T_SPEED = "Road speed"
        private val speedTile = T_SPEED to "Speed"
        private val regenTile = T_REGEN to "Regen"
        private val batteryTempTile = T_TEMP to "Batt. temp"
        private val motorTempTile = T_MOTOR_TEMP to "Motor temp"
        val DRIVE_TILES = listOf(speedTile, batteryTempTile, motorTempTile, regenTile)
        val DRIVE_PHONE_TILES = listOf(speedTile, regenTile, batteryTempTile, motorTempTile)
        const val T_DCDC_V = "DC-DC output"
        const val T_DCDC_A = "DC-DC current"
        const val T_DCDC_W = "DC-DC power"
        const val T_IMCU_V = "12 V at the IMCU"
        const val T_OBD_V = "12 V at the OBD plug"
        const val T_DROP = "Drop DC-DC − IMCU"
        const val T_LOAD = "DC-DC load · temperature"
        const val T_FLAGS = "DC-DC fault flags"
        const val T_INSULATION = "HV insulation"
        val TEST_TILES = listOf(T_DCDC_A to "DC/DC current", T_DCDC_W to "Power", T_DROP to "DC/DC − IMCU",
            T_LOAD to "Load / temp", T_FLAGS to "Fault flags", T_INSULATION to "HV insulation")
        val CSV = listOf(Pid.DCDC_V, Pid.IMCU_12V, Pid.OBD_12V, Pid.DCDC_A, Pid.DCDC_W, Pid.DCDC_LOAD,
            Pid.DCDC_TEMP, Pid.DCDC_FLAGS, Pid.INSULATION)
        /** What a tile needs. A car without it shows [NO_DATA] there. */
        val NEEDS = mapOf(
            T_SOH to arrayOf(Pid.SOH), T_AUX to arrayOf(Pid.AUX_12V),
            T_TEMP to arrayOf(Pid.TEMP_LO, Pid.TEMP_HI), T_SPREAD to arrayOf(Pid.CELL_MAX, Pid.CELL_MIN),
            T_MOTOR_TEMP to arrayOf(Pid.MOTOR_TEMP), T_SOC to arrayOf(Pid.SOC),
            T_ODO to arrayOf(Pid.ODOMETER), T_SPEED to arrayOf(Pid.SPEED), T_REGEN to arrayOf(Pid.REGEN),
            T_DCDC_A to arrayOf(Pid.DCDC_A), T_DCDC_W to arrayOf(Pid.DCDC_W),
            T_LOAD to arrayOf(Pid.DCDC_LOAD, Pid.DCDC_TEMP), T_FLAGS to arrayOf(Pid.DCDC_FLAGS),
            T_INSULATION to arrayOf(Pid.INSULATION), T_VOLT to arrayOf(Pid.PACK_V),
            T_CELL_MAX to arrayOf(Pid.CELL_MAX), T_CELL_MIN to arrayOf(Pid.CELL_MIN), T_DCDC_V to arrayOf(Pid.DCDC_V),
            T_IMCU_V to arrayOf(Pid.IMCU_12V), T_OBD_V to arrayOf(Pid.OBD_12V), T_DROP to arrayOf(Pid.DCDC_V, Pid.IMCU_12V))
        const val LOW_V = 9.0
        /** Tab and title, the same for every car. The 12 V board is not a tab: it opens from the overview ([Page.DETAIL]). */
        val BOARDS = listOf(Triple(Board.MAIN, "Overview", "Overview"), Triple(Board.BATTERY, "Battery", "Battery"),
            Triple(Board.DRIVE, "Drive", "Drive"), Triple(Board.TRIP, "Energy cons.", "Energy consumption"))
        /** Tab glyphs: 0 to 4 by [Board], then Scan and Settings. */
        const val SCAN_ICON = 5
        const val GEAR_ICON = 6
        const val DEV_TAPS = 5
        const val DEV_MS = 3_000L
    }
}

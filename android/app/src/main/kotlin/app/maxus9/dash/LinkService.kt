package app.maxus9.dash

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import app.maxus9.dash.core.CarProfile
import app.maxus9.dash.core.ClearReport
import app.maxus9.dash.core.DtcScan
import app.maxus9.dash.core.EnergyLog
import app.maxus9.dash.core.FreezeReply
import app.maxus9.dash.core.Pid
import app.maxus9.dash.core.Replies
import app.maxus9.dash.core.Snapshot
import app.maxus9.dash.core.Trip
import app.maxus9.dash.core.TurnsPerKm
import java.util.Locale

/**
 * The one adapter link of the app, shared by the screen and the recording service, so a trip
 * goes on while the screen is off or another app is in front. Main thread only.
 * With no screen showing values, the session reads only what the energy history needs
 * ([ObdSession.recordOnly]); the car is asked for nothing new.
 * It keeps only the application context (in itself, the session and the history), which lives
 * as long as the process anyway; the screen is set back to null when the activity goes.
 */
@SuppressLint("StaticFieldLeak")
object LinkHub {
    /** The screen while it exists. It gets everything the session reports. */
    interface Screen {
        fun onPhase(p: Phase, seconds: Int)
        fun onSnapshot(s: Snapshot)
        fun onScanStep(step: String)
        fun onScanDone(scan: DtcScan?)
        fun onClearDone(report: ClearReport?)
        fun onFreezeDone(replies: List<FreezeReply>?)
        fun onLog(line: String)
        /** Stop was pressed in the notification. */
        fun onRecordingStopped()
        /** A finished trip was written: a History on screen can show it now. */
        fun onHistoryChanged() {}
        /** Start was pressed on the car screen while the app is on the phone: start as Connect does. */
        fun onStartFromCar() {}
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var app: Context
    lateinit var session: ObdSession; private set
    lateinit var trips: TripStore; private set
    lateinit var history: HistoryStore; private set

    var screen: Screen? = null
    /** A screen shows values: it decides what is read. Otherwise only the history set is read. */
    var visible = true
        set(v) { field = v; if (::session.isInitialized) session.recordOnly = !v }

    /**
     * The trip while no screen shows values. The screen hands it over when it goes away and
     * takes it back when it returns, so exactly one of them adds each snapshot.
     */
    var trip: Trip? = null
    var scale: TurnsPerKm? = null
    var tripSaved = 0
    /** The car whose trip and history are kept. */
    var car: CarProfile? = null; private set
    private var energy: EnergyLog? = null
    private var checkpoint = 0L

    /** The recording service runs. */
    var recording = false; private set
    /** The car answered in the last seconds, so a trip is really being recorded (not only waited for). */
    val answering get() = recording && replies.answering(SystemClock.elapsedRealtime())
    var phase: Phase? = null; private set
    var phaseSeconds = 0; private set
    /** Real replies only: an old value kept in a snapshot is no answer (review N1). */
    private val replies = Replies()
    private var running: String? = null           // "<car id> <adapter address>" of the session
    private var lastKm: Double? = null
    private var lastPer100: Double? = null

    /** The car screen (Android Auto) while it is shown: told after every phase and snapshot. */
    var carView: (() -> Unit)? = null
    /** The car screen is shown: without a phone screen the charge is also read, every 30 s (owner, 0.26.0). */
    var carShown = false
        set(v) { field = v; if (::session.isInitialized) session.carShown = v }
    /** The phone app is started (onStart to onStop): then it leads the link, also for Start on the car. */
    var phoneStarted = false
    /** The demo runs on the phone: nothing of it reaches the car screen. */
    var demo = false
        set(v) { field = v; carView?.invoke() }
    /** The latest snapshot of this session, for the car screen; null after Stop. */
    var last: Snapshot? = null; private set
    /** The last charge the car gave in this session, and when (wall clock). */
    var lastSoc: Int? = null; private set
    var lastSocAt = 0L; private set
    val tripKm get() = lastKm
    val tripPer100 get() = lastPer100
    var tripKwh: Double? = null; private set
    val everAnswered get() = replies.everAnswered

    fun init(context: Context) {
        if (::app.isInitialized && app === context.applicationContext) return
        if (::session.isInitialized) session.stop()   // a new application (tests): start clean
        app = context.applicationContext
        visible = true
        recording = false
        running = null
        trips = TripStore(app.filesDir) { line -> main.post { screen?.onLog(line) } }
        history = HistoryStore(app, { line -> main.post { screen?.onLog(line) } }) { main.post { screen?.onHistoryChanged() } }
        // A trip whose process ended without a goodbye: its last saved copy is all there is.
        history.finishLeftovers()
        session = ObdSession(app, ::phase, ::snapshot, { screen?.onScanStep(it) }, { screen?.onScanDone(it) },
            { screen?.onClearDone(it) }, { screen?.onFreezeDone(it) }) { line -> main.post { screen?.onLog(line) } }
    }

    /** The car the screen reads; a new car ends the history trip of the old one. */
    fun useCar(c: CarProfile) {
        if (car?.id != c.id) { closeTrip(); energy = if (c.generic) null else EnergyLog(c.id, c.has(Pid.SPEED), System::currentTimeMillis) }
        car = c
    }

    /** Whether the session already reads [c] through [address]: the screen can join it as it is. */
    fun reads(c: CarProfile, address: String) = recording && running == "${c.id} $address"

    /** Starts reading; the recording service starts with it for a car that has a profile. */
    fun start(dongle: Dongle, c: CarProfile) {
        session.start(dongle, c)
        running = "${c.id} ${dongle.device.address}"
        // A new session: nothing it shows may come from the one before (review N2).
        val now = SystemClock.elapsedRealtime()
        replies.start(now)
        checkpoint = now
        phase = null
        lastKm = null
        lastPer100 = null
        last = null
        lastSoc = null
        tripKwh = null
        if (c.generic) {
            // Other car: nothing is recorded, so a service still running for the car before goes.
            closeTrip()
            endService()
        } else if (!recording) {
            recording = true
            app.startForegroundService(Intent(app, LinkService::class.java))
        }
    }

    /** Reading ends (Stop, demo, no adapter, car off): the trip so far goes into the history. */
    fun stopRecording() {
        session.stop()
        running = null
        closeTrip()
        endService()
        last = null
        carView?.invoke()
    }

    /** Why Start on the car screen did not start reading. */
    enum class CarStart { STARTED, NO_BLUETOOTH, NOT_ALLOWED, BLUETOOTH_OFF, NO_ADAPTER, OTHER_CAR, DEMO, REFUSED }

    /**
     * Start on the car screen: the saved adapter and car, as Connect in the app. With the app on
     * the phone screen the app starts itself, so both show the same. Nothing new is asked of the car.
     */
    @SuppressLint("MissingPermission")             // checked first
    fun startSaved(): CarStart {
        if (demo) return CarStart.DEMO
        val bt = app.getSystemService(BluetoothManager::class.java)?.adapter ?: return CarStart.NO_BLUETOOTH
        if (Build.VERSION.SDK_INT >= 31 &&
            app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return CarStart.NOT_ALLOWED
        if (!bt.isEnabled) return CarStart.BLUETOOTH_OFF
        val c = savedCar()
        if (c.generic) return CarStart.OTHER_CAR
        val d = chosenDevice(bt) ?: return CarStart.NO_ADAPTER
        prefs().edit().putBoolean("reading", true).apply()
        val s = screen
        if (phoneStarted && s != null) { s.onStartFromCar(); return CarStart.STARTED }
        if (reads(c, d.device.address)) return CarStart.STARTED
        val same = car?.id == c.id
        useCar(c)
        if (!same || trip == null || scale == null) {
            val (t, sc) = freshTrip(c, keep = !prefs().getBoolean("autoReset", true))
            trip = t; scale = sc; tripSaved = t.fullMinutes
        }
        visible = false                              // no phone screen: the history set only
        return try { start(d, c); CarStart.STARTED }
        catch (e: IllegalStateException) {           // Android refused the foreground service here
            stopRecording(); CarStart.REFUSED
        }
    }

    /** The car profiles in the app, as the screen loads them. */
    fun cars(): List<CarProfile> = app.assets.list("cars").orEmpty().sorted()
        .map { CarProfile.parse(app.assets.open("cars/$it").reader().use { r -> r.readText() }) }

    /** The car chosen in the app (the first car before anything was chosen). */
    fun savedCar(list: List<CarProfile> = cars()): CarProfile =
        list.firstOrNull { it.id == prefs().getString("car", FIRST_CAR) } ?: list.first { it.id == FIRST_CAR }

    /**
     * The saved adapter, else the only paired device that looks like one. A BLE adapter is
     * only ever used after the user picked it: no pairing stands between it and a stranger's.
     */
    @SuppressLint("MissingPermission")
    fun chosenDevice(bt: BluetoothAdapter): Dongle? {
        val p = prefs()
        val saved = p.getString("device", null)
        if (saved != null && p.getBoolean("deviceBle", false)) return Dongle(bt.getRemoteDevice(saved), true, p.getString("deviceName", null))
        val paired = ObdSession.paired(bt)
        val d = paired.firstOrNull { it.address == saved }
            ?: paired.filter { d -> HINTS.any { (d.name ?: "").uppercase(Locale.ROOT).contains(it) } }.singleOrNull()
        return d?.let { Dongle(it, false) }
    }

    /** A new trip of [c], or its saved one when [keep]. The distance is learned per car; the first car keeps the names used before there were several. */
    fun freshTrip(c: CarProfile, keep: Boolean): Pair<Trip, TurnsPerKm> {
        val old = if (keep) trips.load(c.id) else null
        if (c.has(Pid.SPEED)) { val m = Trip.metres(); return Trip.restore(old, m, true) to m }
        val of = if (c.id == FIRST_CAR) "" else "." + c.id
        val p = prefs()
        val s = TurnsPerKm(p.getFloat("learnedKm$of", 0f).toDouble(), p.getFloat("learnedTurns$of", 0f).toDouble()) { km, turns ->
            p.edit().putFloat("learnedKm$of", km.toFloat()).putFloat("learnedTurns$of", turns.toFloat()).apply()
        }
        return Trip.restore(old, s) to s
    }

    private fun prefs() = app.getSharedPreferences("dash", 0)

    private fun endService() {
        if (!recording) return
        recording = false
        app.stopService(Intent(app, LinkService::class.java))
    }

    private fun saveTrip() {
        val c = car ?: return
        val t = trip ?: return
        trips.save(c.id, t.save())
        tripSaved = t.fullMinutes
    }

    private fun closeTrip() {
        val e = energy ?: return
        e.close(scale?.value)?.let { history.save(it, done = true) }
        forgetDropped(e)
    }

    /** A trip too short to keep: its in-between copy must not stay in the history (review E1). */
    private fun forgetDropped(e: EnergyLog) { e.dropped?.let(history::delete); e.dropped = null }

    private fun phase(p: Phase, seconds: Int) {
        phase = p
        phaseSeconds = seconds
        // NO_PROFILE comes every round for Other car without anything asked: it is no answer.
        if (p == Phase.LIVE || p == Phase.UNSURE) replies.answered(SystemClock.elapsedRealtime())
        screen?.onPhase(p, seconds)
        carView?.invoke()
    }

    /** Every snapshot of the link: the trip and the history first, then the screen. */
    private fun snapshot(s: Snapshot) {
        val t = trip
        if (!visible && t != null && car != null) {
            t.add(s)
            if (t.fullMinutes != tripSaved) saveTrip()
        }
        val perKm = scale?.value
        session.learning = perKm == null
        if (t != null) { lastKm = t.km(t.total); lastPer100 = t.per100(t.total); tripKwh = t.total.kwh }
        val now = SystemClock.elapsedRealtime()
        last = s
        s.dashSoc?.let { soc ->
            lastSoc = soc.percent
            lastSocAt = System.currentTimeMillis() - (now - (s.readAt(Pid.SOC) ?: now))
        }
        replies.snapshot(s.readAt(Pid.CURRENT), now)
        energy?.let { e ->
            // Battery values only from what a screen shows now (review D4).
            e.add(s, perKm, seen = visible)?.let { history.save(it, done = true) }
            forgetDropped(e)
            if (now - checkpoint > CHECKPOINT_MS) { checkpoint = now; e.current(perKm)?.let { history.save(it, done = false) } }
        }
        // A screen that is not shown would add the trip a second time and draw for nobody.
        if (visible) screen?.onSnapshot(s)
        carView?.invoke()
    }

    /** Called by the service every 30 s: stops when the car has not answered for 5 minutes and no screen is open. */
    internal fun tick(): Boolean {
        if (!visible && recording && replies.quiet(SystemClock.elapsedRealtime())) {
            stopRecording()
            return false
        }
        return recording
    }

    internal fun notificationText(): Pair<String, String> {
        val name = car?.name ?: "EVLiveCheck"
        val now = SystemClock.elapsedRealtime()
        if (!replies.everAnswered) return "$name · waiting for the car" to "Recording starts when the car answers"
        if (!replies.answering(now)) return "$name · waiting for the car" to
            (if (visible) "No answer" else "No answer · stops by itself after 5 minutes")
        val km = lastKm?.let { String.format(Locale.US, "%.1f km", it) } ?: "Distance learning"
        val rate = lastPer100?.let { String.format(Locale.US, "%.1f kWh/100 km", it) } ?: "kWh/100 km after 0.3 km"
        return "$name · recording this trip" to "$km · $rate"
    }

    /** The notification's Stop: the same as Stop in the app. */
    internal fun stopFromNotification() {
        app.getSharedPreferences("dash", 0).edit().putBoolean("reading", false).apply()
        stopRecording()
        screen?.onRecordingStopped()
    }

    private const val CHECKPOINT_MS = 60_000L
    const val FIRST_CAR = "maxus9"
    /** Names of paired devices that look like an OBD adapter. */
    val HINTS = listOf("OBD", "ELM", "VLINK", "V-LINK")
}

/**
 * Keeps the app reading while the screen is off or another app is in front, with a notification
 * that says so and has Stop. Started and stopped by [LinkHub]; it owns no link of its own.
 */
class LinkService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            if (LinkHub.tick()) { show(); main.postDelayed(this, TICK_MS) }
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Recording", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Shown while a trip is recorded"
        })
        val n = build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        else startForeground(ID, n)
        main.postDelayed(ticker, TICK_MS)
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (i?.action == STOP) LinkHub.stopFromNotification()
        return START_NOT_STICKY
    }

    override fun onDestroy() { main.removeCallbacks(ticker); super.onDestroy() }

    private fun show() = getSystemService(NotificationManager::class.java).notify(ID, build())

    private fun build(): Notification {
        val (title, text) = LinkHub.notificationText()
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, LinkService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_ev_live_check)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "Open", open).build())
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    private companion object {
        const val CHANNEL = "recording"
        const val ID = 25
        const val STOP = "app.maxus9.dash.STOP"
        const val TICK_MS = 30_000L
    }
}

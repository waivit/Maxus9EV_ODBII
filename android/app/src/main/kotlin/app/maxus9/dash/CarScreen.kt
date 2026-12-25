package app.maxus9.dash

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SessionInfo
import androidx.car.app.model.Action
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import app.maxus9.dash.core.CarRows
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * EVLiveCheck on Android Auto (0.26.0, first simple version): one screen with what the link
 * already reads, plus the charge every 30 s while it is shown. Start and Stop act like
 * Connect and Stop in the app. The car is only read, through the same [LinkHub] session.
 */
class CarScreenService : CarAppService() {
    override fun onCreate() {
        super.onCreate()
        LinkHub.init(this)
    }

    // Debug builds run on the Desktop Head Unit; release builds talk only to known car hosts.
    override fun createHostValidator(): HostValidator =
        if (BuildConfig.DEBUG) HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        else HostValidator.Builder(applicationContext).addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample).build()

    @Deprecated("Replaced by onCreateSession(SessionInfo) in the library")
    override fun onCreateSession(): Session = CarSession()

    override fun onCreateSession(sessionInfo: SessionInfo): Session = CarSession()
}

private class CarSession : Session() {
    override fun onCreateScreen(intent: Intent): Screen = LiveScreen(carContext)
}

/** The one car screen: status, charge, power and this trip, with Start or Stop. */
private class LiveScreen(car: CarContext) : Screen(car) {
    private class Content(val title: String, val state: String, val rows: List<Pair<String, String>>,
                          val action: String?, val message: String?) {
        val key = listOf(title, state, rows, action, message).toString()
    }

    private val main = Handler(Looper.getMainLooper())
    private val savedName by lazy { LinkHub.savedCar().name }
    private val clock = SimpleDateFormat("HH:mm", Locale.US)
    private var shownKey = ""
    private var shownState = ""
    private var sentAt = 0L
    /** Why the last Start did not start, until reading starts or Stop is pressed. */
    private var note: String? = null
    private val later = Runnable { invalidate() }

    /** Called by the link after each phase and snapshot: at once for a new state, else at most every 5 s. */
    private val changed: () -> Unit = {
        val c = content()
        if (c.key != shownKey) {
            val now = SystemClock.elapsedRealtime()
            main.removeCallbacks(later)
            if (c.state != shownState || now - sentAt >= REFRESH_MS) invalidate()
            else main.postDelayed(later, REFRESH_MS - (now - sentAt))
        }
    }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                LinkHub.carShown = true
                LinkHub.carView = changed
                changed()
            }

            override fun onStop(owner: LifecycleOwner) {
                LinkHub.carShown = false
                if (LinkHub.carView === changed) LinkHub.carView = null
                main.removeCallbacks(later)
            }
        })
    }

    private fun content(): Content {
        val name = LinkHub.car?.name ?: savedName
        val title = "EVLiveCheck · $name"
        if (LinkHub.demo) return Content(title, "demo", emptyList(), null,
            "The demo runs on the phone only. Stop it there to read your car here.")
        val recording = LinkHub.recording
        if (recording) note = null
        val status = note ?: CarRows.status(recording, LinkHub.everAnswered, LinkHub.answering, LinkHub.phoneStarted)
        val s = LinkHub.last
        val socAt = LinkHub.lastSoc?.let { clock.format(Date(LinkHub.lastSocAt)) }
        val rows = listOf(
            "Status" to status,
            "Charge" to CarRows.charge(s?.dashSoc?.percent, LinkHub.lastSoc, socAt),
            "Power" to CarRows.power(s?.powerKw),
            "This trip" to if (recording) CarRows.trip(LinkHub.tripKm, LinkHub.tripKwh, LinkHub.tripPer100) else CarRows.NO_DATA,
        )
        val state = when {
            !recording -> "stopped $note"
            LinkHub.answering -> "recording"
            else -> "waiting ${LinkHub.everAnswered}"
        }
        return Content(title, state, rows, if (recording) "Stop" else "Start", null)
    }

    override fun onGetTemplate(): Template {
        val c = content()
        shownKey = c.key
        shownState = c.state
        sentAt = SystemClock.elapsedRealtime()
        if (c.message != null) return MessageTemplate.Builder(c.message).setTitle(c.title)
            .setHeaderAction(Action.APP_ICON).build()
        val pane = Pane.Builder()
        for ((title, text) in c.rows) pane.addRow(Row.Builder().setTitle(title).addText(text).build())
        c.action?.let { label ->
            pane.addAction(Action.Builder().setTitle(label).setOnClickListener { pressed(label) }.build())
        }
        return PaneTemplate.Builder(pane.build()).setTitle(c.title).setHeaderAction(Action.APP_ICON).build()
    }

    private fun pressed(label: String) {
        if (label == "Stop") {
            note = null
            LinkHub.stopFromNotification()             // the same as Stop in the app
        } else {
            note = when (LinkHub.startSaved()) {
                LinkHub.CarStart.STARTED -> null
                LinkHub.CarStart.NO_BLUETOOTH -> "This phone has no Bluetooth the app can use"
                LinkHub.CarStart.NOT_ALLOWED -> "Open EVLiveCheck on the phone and allow Bluetooth"
                LinkHub.CarStart.BLUETOOTH_OFF -> "Turn on Bluetooth on the phone"
                LinkHub.CarStart.NO_ADAPTER -> "Open EVLiveCheck on the phone and choose the adapter"
                LinkHub.CarStart.OTHER_CAR -> "Choose your car in EVLiveCheck on the phone"
                LinkHub.CarStart.DEMO -> "Stop the demo on the phone first"
                LinkHub.CarStart.REFUSED -> "Open EVLiveCheck on the phone and press Connect"
            }
        }
        invalidate()
    }

    private companion object { const val REFRESH_MS = 5_000L }
}

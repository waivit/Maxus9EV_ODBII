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
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.CarText
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import app.maxus9.dash.core.CarRows
import app.maxus9.dash.core.CarRows.Notice
import app.maxus9.dash.core.CarRows.State
import app.maxus9.dash.core.Pid
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * EVLiveCheck on Android Auto: one screen with what the link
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

/** Two fixed rows keep the drive and trip visible above the single recording action. */
private class LiveScreen(car: CarContext) : Screen(car) {
    private data class Content(val title: String, val state: State, val notice: Notice?,
                               val drive: List<String> = emptyList(), val trip: List<String> = emptyList())

    private val main = Handler(Looper.getMainLooper())
    private val savedCar by lazy { LinkHub.savedCar() }
    private val clock = SimpleDateFormat("HH:mm", Locale.US)
    private var shown: Content? = null
    private var sentAt = 0L
    private var problem: Notice? = null
    private var pending = false
    private val later = Runnable { pending = false; refresh() }
    private val changed: () -> Unit = { refresh() }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                LinkHub.carShown = true
                LinkHub.carView = changed
                refresh()
            }

            override fun onStop(owner: LifecycleOwner) {
                if (LinkHub.carView === changed) {
                    LinkHub.carView = null
                    LinkHub.carShown = false
                }
                cancelRefresh()
            }
        })
    }

    private fun state() = CarRows.state(LinkHub.recording, LinkHub.everAnswered, LinkHub.answering)

    private fun notice(): Notice? {
        if (LinkHub.recording || LinkHub.demo) problem = null
        return if (LinkHub.demo) Notice.DEMO else problem
    }

    private fun schedule(delay: Long) {
        if (!pending && LinkHub.carView === changed) pending = main.postDelayed(later, delay)
    }

    private fun cancelRefresh() {
        main.removeCallbacks(later)
        pending = false
    }

    // Phase changes bypass the throttle. Do not format each incoming snapshot on the main thread.
    private fun refresh() {
        if (LinkHub.carView !== changed) return
        val state = state()
        val notice = notice()
        val previous = shown
        val remaining = REFRESH_MS - (SystemClock.elapsedRealtime() - sentAt)
        if (previous == null || state != previous.state || notice != previous.notice) {
            cancelRefresh()
            invalidate()
        } else if (pending) {
            // The scheduled callback will take the newest snapshot.
            return
        } else if (remaining > 0) {
            schedule(remaining)
        } else if (content(state, notice) != previous) {
            cancelRefresh()
            invalidate()
        } else if (state == State.RECORDING) {
            // A silent link may send no callback when the readings expire. Check only local values.
            schedule(REFRESH_MS)
        }
    }

    private fun content(state: State, notice: Notice?): Content {
        val car = LinkHub.car ?: savedCar
        val title = "EVLiveCheck · ${car.name}"
        if (notice != null) return Content(title, state, notice)
        val s = if (state == State.RECORDING) LinkHub.last else null
        val hasSpeed = car.has(Pid.SPEED)
        val motion = s?.get(if (hasSpeed) Pid.SPEED else Pid.MOTOR_RPM)
        val soc = s?.dashSoc?.percent
        val at = if (soc == null && LinkHub.lastSoc != null && LinkHub.lastSocAt > 0L)
            clock.format(Date(LinkHub.lastSocAt)) else null
        return Content(title, state, null,
            CarRows.drive(state, soc, LinkHub.lastSoc, at, s?.powerKw, hasSpeed, motion),
            CarRows.tripVariants(state, LinkHub.tripKm, LinkHub.tripKwh, LinkHub.tripPer100))
    }

    private fun icon(id: Int, tint: CarColor) =
        CarIcon.Builder(IconCompat.createWithResource(carContext, id)).setTint(tint).build()

    private fun dial(state: State) = when (state) {
        State.STOPPED -> icon(R.drawable.ic_dial_stopped, CarColor.DEFAULT)
        State.WAITING -> icon(R.drawable.ic_dial_connecting, CarColor.YELLOW)
        State.RECORDING -> icon(R.drawable.ic_dial_live, CarColor.GREEN)
        State.NO_ANSWER -> icon(R.drawable.ic_dial_car_silent, CarColor.YELLOW)
    }

    private fun row(title: String, image: CarIcon, variants: List<String>): Row {
        val text = CarText.Builder(variants.first())
        if (carContext.carAppApiLevel >= 2) {
            for (i in 1 until variants.size) text.addVariant(variants[i])
        }
        return Row.Builder().setTitle(title).setImage(image).addText(text.build()).build()
    }

    private fun action(stop: Boolean): Action {
        val action = Action.Builder().setTitle(if (stop) "Stop" else "Start")
            .setOnClickListener { pressed(stop) }
        if (carContext.carAppApiLevel >= 4) action.setFlags(Action.FLAG_PRIMARY)
        return action.build()
    }

    override fun onGetTemplate(): Template {
        cancelRefresh()
        val c = content(state(), notice())
        shown = c
        sentAt = SystemClock.elapsedRealtime()
        if (c.notice != null) {
            val demo = c.notice == Notice.DEMO
            val message = MessageTemplate.Builder(c.notice.text).setTitle(c.title)
                .setHeaderAction(Action.APP_ICON)
                .setIcon(if (demo) icon(R.drawable.ic_dial_demo, CarColor.BLUE) else CarIcon.ERROR)
            if (!demo) message.addAction(action(stop = false))
            return message.build()
        }
        if (c.state == State.RECORDING) schedule(REFRESH_MS)
        val pane = Pane.Builder()
            .addRow(row("Drive", dial(c.state), c.drive))
            .addRow(row("This trip", icon(R.drawable.ic_car_trip, CarColor.BLUE), c.trip))
            .addAction(action(stop = c.state != State.STOPPED))
            .build()
        return PaneTemplate.Builder(pane).setTitle(c.title).setHeaderAction(Action.APP_ICON).build()
    }

    private fun pressed(stop: Boolean) {
        cancelRefresh()
        // An old button can still be visible while the host applies a phone-side state change.
        if (!LinkHub.demo && stop == LinkHub.recording) {
            if (stop) {
                problem = null
                LinkHub.stopFromNotification()
            } else {
                problem = when (LinkHub.startSaved()) {
                    LinkHub.CarStart.STARTED -> null
                    LinkHub.CarStart.NO_BLUETOOTH -> Notice.NO_BLUETOOTH
                    LinkHub.CarStart.NOT_ALLOWED -> Notice.NOT_ALLOWED
                    LinkHub.CarStart.BLUETOOTH_OFF -> Notice.BLUETOOTH_OFF
                    LinkHub.CarStart.NO_ADAPTER -> Notice.NO_ADAPTER
                    LinkHub.CarStart.OTHER_CAR -> Notice.OTHER_CAR
                    LinkHub.CarStart.DEMO -> Notice.DEMO
                    LinkHub.CarStart.REFUSED -> Notice.REFUSED
                }
            }
        }
        invalidate()
    }

    private companion object { const val REFRESH_MS = 5_000L }
}

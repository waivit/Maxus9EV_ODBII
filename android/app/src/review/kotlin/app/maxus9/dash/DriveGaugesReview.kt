package app.maxus9.dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import app.maxus9.dash.core.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.time.Duration
import java.util.Locale
import kotlin.math.abs

/** Use only the Drive tab and synthetic snapshots. Do not start Bluetooth. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DriveGaugesReview {
    @Test fun sharedNeedleAndWireClock() {
        val context = RuntimeEnvironment.getApplication()
        var scheduled: Runnable? = null
        var delay = 0L
        val host = object : View(context) {
            override fun postDelayed(action: Runnable, delayMillis: Long): Boolean {
                check(scheduled == null)
                scheduled = action
                delay = delayMillis
                return true
            }
            override fun removeCallbacks(action: Runnable): Boolean {
                if (scheduled === action) scheduled = null
                return true
            }
        }
        val motion = DriveMotion(host)
        var pulses = 0
        val strip = object : Runnable {
            override fun run() { pulses++; motion.wire(this) }
        }
        val needles = listOf(View(context), View(context))
        motion.wire(strip)
        repeat(4) { step ->
            val time = android.os.SystemClock.uptimeMillis()
            needles.forEachIndexed { i, v -> motion.needle(i, v, time) }
            check(delay == 32L)
            ShadowSystemClock.advanceBy(Duration.ofMillis(delay))
            checkNotNull(scheduled).also { scheduled = null }.run()
            check(pulses == (step + 1)/2)
        }
        check(delay == 64L)
        motion.stop()
        check(scheduled == null)
    }

    @Test fun signedReadingRounding() {
        fun verify(v: Double) {
            val old = if (abs(v) < Flow.NOTHING) "0.0" else String.format(Locale.US, "%.1f", v).replace('-', '−')
            check(signedDriveValue(v) == old) { "Rounding changed for $v" }
        }
        for (i in -4000..4000) verify(i * .025)
        for (v in listOf(.05, .15, 1.25, 10.35, 519.95, 999.95)) {
            for (near in listOf(Math.nextDown(v), v, Math.nextUp(v))) {
                verify(near)
                verify(-near)
            }
        }
        verify(-0.0)
    }
    @Test @Config(qualifiers = "w1280dp-h480dp-land-hdpi")
    fun box() = inspect("box", 1920, 720)

    @Test @Config(qualifiers = "w820dp-h411dp-land-xhdpi")
    fun phone() = inspect("phone", 1640, 822)

    @Test @Config(qualifiers = "w480dp-h360dp-land-hdpi")
    fun compact() = inspect("compact", 720, 540)

    private fun inspect(device: String, width: Int, height: Int) {
        val dir = File(checkNotNull(System.getProperty("review.dir"))).apply { mkdirs() }
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val a = controller.get()
        fun field(key: String) = a.javaClass.getDeclaredField(key).apply { isAccessible = true }
        val session = field("session").get(a) as ObdSession
        val car = field("car").get(a) as CarProfile
        val build = a.javaClass.getDeclaredMethod("build").apply { isAccessible = true }
        val bind = a.javaClass.getDeclaredMethod("onSnapshot", Snapshot::class.java).apply { isAccessible = true }
        fun root() = a.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup
        fun tree(v: View): List<View> = listOf(v) + if (v is ViewGroup)
            (0 until v.childCount).flatMap { tree(v.getChildAt(it)) } else emptyList()
        fun views() = tree(root())
        fun spoken() = views().mapNotNull { it.contentDescription }.joinToString()
        fun button(label: String) = views().filterIsInstance<Button>().singleOrNull {
            it.text == label || it.contentDescription == label
        }
        fun render(name: String, w: Int = width, h: Int = height) {
            val v = root()
            fun exact(n: Int) = View.MeasureSpec.makeMeasureSpec(n, View.MeasureSpec.EXACTLY)
            v.measure(exact(w), exact(h))
            v.layout(0, 0, w, h)
            val image = Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
            v.draw(Canvas(image))
            File(dir,"$device-$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) }
            check(session.board == Board.DRIVE && views().filterIsInstance<FlowWire>().size == 1)
        }
        var now = 10_000L
        fun show(amps: Double, volts: Double, rpm: Double, speed: Double? = null, stale: Boolean = false) {
            now += 1000
            val data = mutableMapOf(Pid.PACK_V to volts, Pid.CURRENT to amps, Pid.MOTOR_RPM to rpm,
                Pid.SOC to if (speed != null) 63.0 else 68.2,
                Pid.TEMP_LO to 31.5, Pid.TEMP_HI to 32.5, Pid.MOTOR_TEMP to 61.0)
            if (speed != null) data[Pid.SPEED] = speed else {
                data[Pid.DCDC_W] = 400.0
                data[Pid.REGEN] = 2.0
            }
            val profile = field("car").get(a) as CarProfile
            val at = if (stale) now - 80_000L else now
            bind.invoke(a, Snapshot(data.mapValues { Reading(it.value, at, null) }, emptyMap(), { now }, profile.dashFit))
        }
        field("board").set(a, Board.DRIVE.ordinal)
        field("statusText").set(a, "Reading from the car")
        field("statusColor").set(a, Palette.GREEN)
        build.invoke(a)
        check(button("Energy Flow")?.isSelected == true && car.id == "maxus9")
        show(106.0,400.5,4210.0)
        val sample = field("snapshot").get(a)
        val originalRoot = root()
        val header = originalRoot.getChildAt(0)
        val navigation = originalRoot.getChildAt(originalRoot.childCount - 1)
        button("Gauges")!!.performClick()
        check(root() === originalRoot && root().getChildAt(0) === header)
        check(root().getChildAt(root().childCount - 1) === navigation)
        check(field("snapshot").get(a) === sample && button("Gauges")?.isSelected == true)
        render("gauges")
        for (label in listOf("Gauges","Energy Flow")) {
            val tab = checkNotNull(button(label))
            if (device == "box") {
                check(tab.text == label && tab.layout.lineCount == 1 && tab.layout.getEllipsisCount(0) == 0)
            } else {
                check(tab.text.isEmpty() && tab.contentDescription == label && tab.tooltipText == label)
                check(tab.compoundDrawables[0] != null && tab.width >= 44 * a.resources.displayMetrics.density)
            }
        }
        check(views().filterIsInstance<DriveDial>().map { it.scale } == listOf(DriveDial.Scale.POWER, DriveDial.Scale.MOTOR))
        for (s in listOf("Speed No data","42.5 kW","106.0 A","4,210 rpm","72%","42.1 kW","0.4 kW","High","61 °C","31.5–32.5 °C")) {
            check(s in spoken()) { "$s absent in ${spoken()}" }
        }
        show(-70.0,404.0,3620.0)
        render("split")
        check("NET REGEN −28.3 kW" in spoken() && "−70.0 A" in spoken() && "Motor Regen" in spoken())
        // No incoming samples. Ticks must still expire fast and slow fields independently.
        val tick = field("ticker").get(a) as Runnable
        fun advance(ms: Long) {
            now += ms
            tick.run()
            a.window.decorView.removeCallbacks(tick)
        }
        advance(Snapshot.FAST_AGE)
        check("−28.3 kW" in spoken())
        advance(1)
        check("−28.3 kW" !in spoken() && "MOTOR --" in spoken() && "61 °C" in spoken())
        advance(Snapshot.SLOW_AGE - Snapshot.FAST_AGE)
        check("61 °C" !in spoken() && "72%" !in spoken() && "Speed No data" in spoken())
        show(-70.0,404.0,3620.0)
        check("−28.3 kW" in spoken() && "61 °C" in spoken())
        show(-17.2,407.5,0.0)
        render("charging")
        check("CHARGING −7.0 kW" in spoken() && "MOTOR 0 rpm" in spoken())
        show(0.0,400.5,0.0)
        check("POWER 0.0 kW" in spoken() && "0.0 A" in spoken())
        show(500.0,400.0,-10500.0)
        check("200.0 kW" in spoken() && "−10,500 rpm" in spoken())
        show(106.0,400.5,4210.0,stale=true)
        render("stale")
        check("POWER --" in spoken() && "MOTOR --" in spoken() && "Speed No data" in spoken())
        button("Energy Flow")!!.performClick()
        check(views().none { it is DriveDial } && views().any { it is MotorDial })
        show(106.0,400.5,4210.0)
        advance(Snapshot.FAST_AGE + 1)
        check("42.5 kW" !in spoken() && "106.0 A" !in spoken() && "61 °C" in spoken())
        show(106.0,400.5,4210.0)
        check("42.5 kW" in spoken())
        button("Gauges")!!.performClick()
        val aion = (field("cars").get(a) as List<*>).filterIsInstance<CarProfile>().single { it.id == "aionv" }
        field("car").set(a, aion)
        build.invoke(a)
        show(41.2,368.4,5230.0,62.0)
        render("aion")
        check("SPEED 62 km/h" in spoken() && "15.2 kW" in spoken() && "12 V No data" in spoken() &&
            "Regen, No data" in spoken()) { spoken() }
        show(0.0,368.4,0.0,0.0)
        check("SPEED 0 km/h" in spoken())
        show(41.2,368.4,5230.0,62.0,stale=true)
        check("SPEED --" in spoken())
        if (device == "phone") {
            show(41.2,368.4,5230.0,62.0)
            val latest = field("snapshot").get(a)
            for (q in listOf("w411dp-h820dp-port-xhdpi", "w360dp-h480dp-port-xhdpi")) {
                RuntimeEnvironment.setQualifiers(q)
                a.onConfigurationChanged(a.resources.configuration)
                check(button("Gauges") == null && button("Energy Flow") == null && views().none { it is DriveDial })
                check(views().any { it is MotorDial })
                check("62 km/h" in spoken() && field("snapshot").get(a) === latest)
            }
            RuntimeEnvironment.setQualifiers("w820dp-h411dp-land-xhdpi")
            a.onConfigurationChanged(a.resources.configuration)
            check(button("Gauges")?.isSelected == true && views().count { it is DriveDial } == 2)
            check("SPEED 62 km/h" in spoken() && field("snapshot").get(a) === latest)
        }
        controller.destroy()
    }
}

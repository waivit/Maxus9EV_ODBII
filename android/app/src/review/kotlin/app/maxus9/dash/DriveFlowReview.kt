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
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.time.Duration

/** Never start MainActivity's Bluetooth lifecycle. Render fixed pack readings and the motion strip separately. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DriveFlowReview {
    @Test @Config(qualifiers = "w1280dp-h480dp-land-hdpi")
    fun box() = exercise("box", 1920, 720)
    @Test @Config(qualifiers = "w411dp-h820dp-port-xhdpi")
    fun phone() = exercise("phone", 822, 1640)

    private fun exercise(device: String, w: Int, h: Int) {
        val dir = File(checkNotNull(System.getProperty("review.dir"))).apply { mkdirs() }
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val a = controller.get()
        fun field(key: String) = a.javaClass.getDeclaredField(key).apply { isAccessible = true }
        val car = field("car").get(a) as CarProfile
        field("board").set(a, Board.DRIVE.ordinal)
        field("statusText").set(a, "Reading from the car")
        field("statusColor").set(a, Palette.GREEN)
        a.javaClass.getDeclaredMethod("build").apply { isAccessible = true }.invoke(a)
        val bind = a.javaClass.getDeclaredMethod("onSnapshot", Snapshot::class.java).apply { isAccessible = true }
        val root = a.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup)
            (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
        val children = views(root)
        val wire = children.filterIsInstance<FlowWire>().single()
        fun flag(name: String) = wire.javaClass.getDeclaredField(name).apply { isAccessible = true }.getBoolean(wire)
        fun spoken() = children.mapNotNull { it.contentDescription }.joinToString()
        val image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        fun exact(n: Int) = View.MeasureSpec.makeMeasureSpec(n, View.MeasureSpec.EXACTLY)
        var now = 10_000L
        fun show(name: String, amps: Double, volts: Double, rpm: Double?, aux: Double? = 400.0,
                 age: Long = 0L, auxAge: Long = age) {
            val values = mapOf(Pid.CURRENT to amps, Pid.PACK_V to volts, Pid.MOTOR_RPM to rpm,
                Pid.SOC to if (name == "charge") 75.2 else 68.2, Pid.DCDC_W to aux,
                Pid.TEMP_LO to 31.5, Pid.TEMP_HI to 32.5, Pid.MOTOR_TEMP to 61.0, Pid.REGEN to 2.0)
            now += 1000
            val readings = values.mapNotNull { (key, v) ->
                val at = now - if (key == Pid.DCDC_W) auxAge else age
                v?.let { key to Reading(it, at, null) }
            }.toMap()
            bind.invoke(a, Snapshot(readings, emptyMap(), { now }, car.dashFit))
            root.measure(exact(w), exact(h))
            root.layout(0, 0, w, h)
            root.draw(canvas)
            File(dir, "$device-flow-$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }

        wire.onVisibilityAggregated(true)
        show("drive", 106.0, 400.5, 4210.0)
        val captions = children.filterIsInstance<MetricCaption>().map { it.contentDescription.toString() }
        check(captions == if (w > h) listOf("Speed", "Batt. temp", "Motor temp", "Regen")
            else listOf("Speed", "Regen", "Batt. temp", "Motor temp")) { captions }
        check("Speed, No data" in spoken()) { spoken() }
        check("42.5 kW" in spoken() && "106.0 A" in spoken() && "42.1 kW" in spoken() && "72%" in spoken()) { spoken() }
        check(flag("top") && flag("bottom") && !flag("reverse") && flag("scheduled"))
        val strip = Bitmap.createBitmap(wire.width, wire.height, Bitmap.Config.ARGB_8888)
        val surface = Canvas(strip)
        val samples = StringBuilder("wire_us\n")
        wire.draw(surface)
        val first = strip.copy(Bitmap.Config.ARGB_8888, false)
        repeat(330) { i ->
            ShadowSystemClock.advanceBy(Duration.ofMillis(64))
            val start = System.nanoTime()
            wire.draw(surface)
            val us = (System.nanoTime() - start) / 1000
            if (i == 3) check(!first.sameAs(strip))
            if (i >= 30) samples.appendLine(us)
        }
        File(dir, "$device-wire.csv").writeText(samples.toString())
        wire.onVisibilityAggregated(false)
        check(!flag("scheduled"))
        wire.onVisibilityAggregated(true)
        show("regen", -70.0, 404.0, 3620.0)
        check("−28.3 kW" in spoken() && "−70.0 A" in spoken() && "0.4 kW" in spoken()) { spoken() }
        check("Net to pack" in spoken() && flag("reverse") && flag("top") && flag("bottom"))
        wire.draw(surface)
        val split = strip.copy(Bitmap.Config.ARGB_8888, false)
        ShadowSystemClock.advanceBy(Duration.ofMillis(320))
        wire.draw(surface)
        check(!split.sameAs(strip) && flag("scheduled"))
        show("regen-zero", -70.0, 404.0, 3620.0, 0.0)
        check(flag("reverse") && flag("top") && !flag("bottom") && "12 V * 0.0 kW" in spoken())
        show("regen-missing", -70.0, 404.0, 3620.0, null)
        check(flag("top") && !flag("bottom") && "12 V * --" in spoken())
        show("regen-stale", -70.0, 404.0, 3620.0, auxAge = 80_000L)
        check(flag("top") && !flag("bottom") && "12 V * --" in spoken())
        wire.show(Flow.of(-28.3, .4, true), hasAux = false)
        check(flag("top") && !flag("bottom"))
        show("charge", -17.2, 407.5, 0.0)
        check(flag("reverse") && !flag("bottom") && "Charging" in spoken())
        show("unknown-source", -17.2, 407.5, null)
        check(!flag("bottom") && "Source unknown" in spoken() && "Charger" !in spoken())
        show("parked", 4.0, 400.0, 0.0)
        check("HVAC + other" in spoken())
        show("aux-missing", 12.0, 400.0, 1500.0, null)
        check(!flag("bottom") && "12 V * --" in spoken())
        show("idle", 0.0, 400.0, 0.0)
        check(!flag("scheduled"))
        show("expired", 106.0, 400.5, 4210.0, age = 80_000L)
        check(!flag("scheduled") && !flag("top") && !flag("bottom") && "106.0 A" !in spoken())
        wire.onVisibilityAggregated(false)
        controller.destroy()
    }
}

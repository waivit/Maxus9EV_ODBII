package app.maxus9.dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.maxus9.dash.core.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Every page with the invented car, which has few values, and the way there and back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OtherCarReview {
    @Test @Config(qualifiers = "w1280dp-h480dp-land-hdpi") fun box() = walk("car-box", 1920, 720)
    @Test @Config(qualifiers = "w411dp-h820dp-port-xhdpi") fun phone() = walk("car-phone", 822, 1640)

    private fun walk(device: String, w: Int, h: Int) {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val a = controller.get()
        fun field(key: String) = a.javaClass.getDeclaredField(key).apply { isAccessible = true }
        fun call(name: String, type: Class<*>, arg: Any) = a.javaClass.getDeclaredMethod(name, type).apply { isAccessible = true }.invoke(a, arg)
        fun root() = a.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup
        fun texts(v: View): List<String> = if (v is ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
            else listOfNotNull((v as? TextView)?.text?.toString(), v.contentDescription?.toString())
        fun tabs() = (root().getChildAt(root().childCount - 1) as ViewGroup)
        fun tab(name: String) = (0 until tabs().childCount).map { tabs().getChildAt(it) }.single { name in texts(it) }.performClick()
        val session = field("session").get(a) as ObdSession
        val prefs = a.getSharedPreferences("dash", 0)
        prefs.edit().putFloat("learnedKm", 50f).putFloat("learnedTurns", 225_000f).commit()

        assertEquals("maxus9", (field("car").get(a) as CarProfile).id)
        assertEquals(6, tabs().childCount)
        call("chooseCar", CarProfile::class.java, SMALL_CAR)
        assertEquals("testcar", prefs.getString("car", null))
        assertEquals("the distance learned with the first car stays", 50f, prefs.getFloat("learnedKm", 0f))
        assertEquals("the same tabs for every car", listOf("Overview", "Battery", "Drive", if (w < 1000) "Cons." else "Energy cons.", "Scan", "Settings"),
            (0 until tabs().childCount).map { texts(tabs().getChildAt(it)).first() })

        var now = 0L
        val elm = Elm327(SmallCarLink(), {}, { now }, { now += it }).also { it.init() }
        val live = LiveReader(elm, SMALL_CAR, { now })
        val dir = File(checkNotNull(System.getProperty("review.dir"))).apply { mkdirs() }
        fun save(name: String) {
            repeat(2) { live.cycle(session.board); now += 2000 }
            call("onSnapshot", Snapshot::class.java, live.snapshot())
            val image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            root().measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            root().layout(0, 0, w, h); root().draw(Canvas(image))
            File(dir, "$device-$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        save("overview")
        texts(root()).let { t ->
            assertTrue("$t", "63 %" in t && t.any { it.startsWith("SOH") } && "98.0 %" in t)
            for (tile in listOf("Cell Δ", "12 V", "Batt. temp")) assertTrue(tile, tile in t)
            assertTrue("$t", t.count { it == "No data" } >= 3)
        }
        tab("Drive"); save("drive")
        texts(root()).let { t -> for (tile in listOf("Regen", "Motor temp")) assertTrue(tile, tile in t); assertTrue("No data" in t) }
        tab("Battery"); save("battery")
        assertTrue("No module data for this car" in texts(root()))
        tab("Scan")
        assertTrue(texts(root()).any { "7E0" in it }); assertFalse(texts(root()).any { "7E5" in it })
        // Codes of some ECU are on the screen, but this car has no button to clear them.
        val maxus = Elm327(DemoLink(), {}, { now }, { now += it }).also { it.init() }
        field("scan").set(a, DtcReader(maxus, MAXUS9.ecus).scan())
        a.javaClass.getDeclaredMethod("build").apply { isAccessible = true }.invoke(a); save("scan")
        assertTrue(texts(root()).any { it.startsWith("Stored") }); assertFalse(texts(root()).any { it.startsWith("Clear") })
        tab("Settings"); save("link")
        for (p in Phase.values()) a.javaClass.getDeclaredMethod("onPhase", Phase::class.java, Int::class.java).apply { isAccessible = true }.invoke(a, p, 1)

        // A car nobody described yet looks the same too, and asks for nothing.
        call("chooseCar", CarProfile::class.java, (field("cars").get(a) as List<*>).first { (it as CarProfile).id == "other" }!!)
        for (name in listOf("Overview", "Battery", "Drive", if (w < 1000) "Cons." else "Energy cons.")) {
            tab(name)
            a.javaClass.getDeclaredMethod("showValues").apply { isAccessible = true }.invoke(a)
            val image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            root().measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            root().layout(0, 0, w, h); root().draw(Canvas(image))
            File(dir, "$device-other-${name.take(4).lowercase()}.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            texts(root()).let { t -> assertTrue("$t", t.any { "No data" in it }); assertFalse("$t", "--" in t) }
        }

        // Auto reset: with it a car starts again, without it the trip is still there.
        val maxus9 = (field("cars").get(a) as List<*>).first { (it as CarProfile).id == "maxus9" }!!
        call("chooseCar", CarProfile::class.java, maxus9)
        for (keep in listOf(false, true)) {
            field("autoReset").set(a, !keep)
            val trip = field("trip").get(a) as Trip
            for (t in 0..400) trip.add(t * 1000L, 12.0, 4500.0)
            call("chooseCar", CarProfile::class.java, SMALL_CAR)
            assertTrue("another car has its own trip", (field("trip").get(a) as Trip).total.millis < 60_000L)
            call("chooseCar", CarProfile::class.java, maxus9)
            assertEquals(if (keep) 400_000L else 0L, (field("trip").get(a) as Trip).total.millis)
        }
        call("chooseCar", CarProfile::class.java, SMALL_CAR)

        call("chooseCar", CarProfile::class.java, (field("cars").get(a) as List<*>).first { (it as CarProfile).id == "maxus9" }!!)
        assertNull("nothing of the other car is left", field("scan").get(a)); assertNull(field("snapshot").get(a))
        assertEquals(6, tabs().childCount)
        assertEquals(50.0, (field("scale").get(a) as TurnsPerKm).learnedKm, 0.0)
        controller.destroy()
    }
}

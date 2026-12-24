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

/** The pages of the trial car and every result of the field kit, with invented values. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KitReview {
    @Test @Config(qualifiers = "w411dp-h820dp-port-xhdpi") fun phone() = walk("kit-phone", 822, 1640)
    @Test @Config(qualifiers = "w1280dp-h480dp-land-hdpi") fun box() = walk("kit-box", 1920, 720)

    private fun walk(device: String, w: Int, h: Int) {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val a = controller.get()
        fun field(key: String) = a.javaClass.getDeclaredField(key).apply { isAccessible = true }
        fun call(name: String, vararg arg: Pair<Class<*>, Any?>) =
            a.javaClass.getDeclaredMethod(name, *arg.map { it.first }.toTypedArray()).apply { isAccessible = true }.invoke(a, *arg.map { it.second }.toTypedArray())
        fun root() = a.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        fun all(v: View): List<TextView> = if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else listOfNotNull(v as? TextView)
        // The numbers are drawn, not text views.
        fun spoken(v: View): List<String> = if (v is ViewGroup) (0 until v.childCount).flatMap { spoken(v.getChildAt(it)) } else listOfNotNull(v.contentDescription?.toString())
        fun has(part: String) = all(root()).any { part in it.text }
        fun view(start: String): View { var v: View = all(root()).last { it.text.startsWith(start) }; while (!v.hasOnClickListeners()) v = v.parent as View; return v }
        fun save(name: String, height: Int = h) {
            val image = Bitmap.createBitmap(w, height, Bitmap.Config.ARGB_8888)
            root().measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            root().layout(0, 0, w, height); root().draw(Canvas(image))
            File(File(checkNotNull(System.getProperty("review.dir"))).apply { mkdirs() }, "$device-$name.png").outputStream()
                .use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        val session = field("session").get(a) as ObdSession
        val aion = (field("cars").get(a) as List<*>).first { (it as CarProfile).id == "aionv" } as CarProfile
        call("chooseCar", CarProfile::class.java to aion)
        call("setStatus", String::class.java to "Reading from the car", Int::class.java to 0xff5de6bc.toInt())

        // The pages with an invented drive.
        val now = android.os.SystemClock.elapsedRealtime() + 100_000
        val v = mapOf(Pid.CURRENT to 41.2, Pid.PACK_V to 368.4, Pid.SOC to 63.0, Pid.CELL_MAX to 3.291, Pid.CELL_MIN to 3.286, Pid.TEMP_HI to 33.0,
            Pid.TEMP_LO to 31.0, Pid.AUX_12V to 13.8, Pid.MOTOR_RPM to 5230.0, Pid.SPEED to 62.0, Pid.MOTOR_TEMP to 58.0, Pid.TORQUE to 61.0)
        val s = Snapshot(v.mapValues { Reading(it.value, now, null) }, emptyMap(), { now }, aion.dashFit)
        val trip = Trip(Trip.metres(), true)
        for (t in 0..1500) trip.add(t * 1000L, listOf(11.0, 14.0, 8.0, 12.0, 10.0, 10.0)[t / 300], 62 * 1000.0 / 60)
        field("trip").set(a, trip)
        for ((i, tab) in listOf("Overview", "Battery", "Drive", if (w < 1000) "Cons." else "Energy").withIndex()) {
            if (i > 0) view(tab).performClick()
            call("onSnapshot", Snapshot::class.java to s)
            assertTrue("every page says it is a trial", has("trial"))
            save("${i + 1}-" + listOf("overview", "battery", "drive", "energy")[i])
        }
        if (w > 1000) assertTrue(has("road speed")); assertFalse("no 12 V page", all(root()).any { it.text == "12 V" })
        view("Drive").performClick()
        call("onSnapshot", Snapshot::class.java to s)
        val drive = spoken(root()).joinToString()
        assertTrue(drive, "Speed, 62 km/h" in drive && "12 V No data" in drive && "Regen, No data" in drive)
        val stopped = mapOf(Pid.SPEED to Reading(0.0, now, null))
        call("onSnapshot", Snapshot::class.java to Snapshot(stopped, emptyMap(), { now }))
        assertTrue("0 km/h" in spoken(root()))
        call("onSnapshot", Snapshot::class.java to Snapshot(stopped, emptyMap(), { now + 80_000 }))
        assertTrue("Speed, --" in spoken(root()).joinToString())
        view("Scan").performClick(); assertTrue(has("Vehicle control"))
        view("Settings").performClick(); repeat(5) { view("EVLiveCheck ").performClick() }; save("5-link", h * 2)
        view("Open the tools").performClick()
        assertTrue(has("Quick check")); assertFalse("parked is not ticked", view("Explore").isEnabled)
        field("kitText").set(a, "dash 63 %, 12 345 km, A/C on")

        // Without an adapter it says so instead of writing an empty file.
        view("Quick check").performClick()
        assertTrue(has("1 of 5")); assertTrue((field("files").get(a) as FieldFiles).list().isEmpty())
        save("6-no-adapter")
        val names = mapOf("7E2" to "A12_UAES_BMS", "7E3" to "VCU-UAES", "7E4" to "1510046CVN4200", "7E6" to "EVT_6D6_CCU_B")
        val most = aion.let { c -> Pid.values().filter { c[it] != null } }
        val files = field("files").get(a) as FieldFiles
        files.open("aionv-check-20261220-101500.jsonl"); files.write("{}"); files.close()
        for ((n, r) in listOf(
            "7-silent" to CheckResult(Verdict.SILENT, emptyMap(), emptyList(), emptyList(), 0, "A7"),
            "8-other" to CheckResult(Verdict.OTHER_CAR, mapOf("7E2" to "OTHER_BMS", "7E3" to ""), emptyList(), most, 2, ""),
            "9-partly" to CheckResult(Verdict.PARTLY, names, most - Pid.CURRENT - Pid.TORQUE, listOf(Pid.CURRENT, Pid.TORQUE), 14, ""),
            "10-complete" to CheckResult(Verdict.COMPLETE, names, most, emptyList(), 19, ""))) {
            call("showVerdict", CheckResult::class.java to r); call("build"); save(n)
        }
        assertTrue(has("5 of 5")); assertTrue(has("aionv-check-20261220-101500.jsonl")); assertTrue(has("Share"))

        // Leaving and coming back: one press on the tab goes back to the Settings page.
        view("Settings").performClick(); assertTrue(has("Car")); assertFalse(has("Quick check ·"))
        assertFalse(session.ready); assertNull(session.kit); assertNull(session.drive)

        // Other car: the same pages without values, the field kit finds values and watches a few of them.
        val other = (field("cars").get(a) as List<*>).first { (it as CarProfile).id == "other" } as CarProfile
        call("chooseCar", CarProfile::class.java to other)
        assertTrue("the same pages", all(root()).any { it.text == "Overview" }); assertTrue(has("No profile"))
        save("11-other-link", h * 2)
        File(a.filesDir, "explored-other.txt").writeText("#7E2:1100\n7E2 1102 2 0057\n7E2 1105 1 7E\n7E3 1444 2 364C\n" +
            "7E3 1450 20 0102030405060708\n7E3 1460 2\n")
        view("Open the tools").performClick()
        assertTrue(has("Found values (5)")); assertTrue(has("Forget the found list")); save("12-other-kit")
        view("Found values").performClick()
        view("  1102").performClick(); view("  1444").performClick()
        assertTrue(has("✓ 1102")); assertTrue(has("Watch 2")); save("13-found")
        view("Watch 2").performClick()
        assertTrue("no adapter, no watch", has("Cannot watch")); assertNull(session.watch)
        // The watch page with invented readings.
        val picks = (field("picks").get(a) as List<*>).map { it as Found }
        val w = Watch(picks)
        val at = android.os.SystemClock.elapsedRealtime()
        w.items[0].seen = Watch.Seen(intArrayOf(0x00, 0x57), 85, 87, 2, at)
        w.items[1].seen = Watch.Seen(intArrayOf(0x36, 0x4C), 13900, 13900, 0, 0)
        session.watch = w
        val page = Class.forName("app.maxus9.dash.MainActivity\$Page").enumConstants!!.first { (it as Enum<*>).name == "WATCH" }
        field("page").set(a, page); call("build")
        assertTrue(has("00 57")); assertTrue(has("unsigned 87 · signed 87 · ÷10 8.7")); assertTrue(has("changed 2×"))
        save("14-watch")
        view("Stop watching").performClick()
        assertNull(session.watch); assertNull(session.kit); assertTrue(has("Found values ·"))

        // Run D: an invented result with two systems, then reading again.
        val std = listOf(
            StdEcu("7E8", "VCU-TEST", listOf(0x01, 0x05, 0x06, 0x0D, 0x20, 0x42, 0x46, 0x5B), mapOf(
                0x01 to intArrayOf(0, 7, 0x65, 0), 0x05 to intArrayOf(0x5A), 0x06 to intArrayOf(0x80), 0x0D to intArrayOf(0),
                0x42 to intArrayOf(0x3A, 0x98), 0x46 to intArrayOf(0x41), 0x5B to intArrayOf(0xE6))),
            StdEcu("7E9", "", listOf(0x0D, 0x1C), mapOf(0x0D to intArrayOf(0))))
        field("stdResult").set(a, std)
        val obd = Class.forName("app.maxus9.dash.MainActivity\$Page").enumConstants!!.first { (it as Enum<*>).name == "OBD" }
        field("page").set(a, obd); call("build")
        assertTrue(has("Control module voltage  15.000 V")); assertTrue(has("PID 06  raw  (80)")); assertTrue(has("Keep reading"))
        save("15-obd")
        val again = StdWatch(StdWatch.of(std))
        for (it in again.items) it.data = std.first { e -> e.ask == it.ecu }.values[it.pid]
        again.items.single { it.pid == 0x0D && it.ecu == "7E0" }.data = intArrayOf(0x3E)
        session.watch = again; call("build")
        assertTrue(has("Speed  62 km/h")); assertTrue(has("Stop reading"))
        save("16-obd-reading")
        view("Stop reading").performClick(); assertNull(session.watch)
        controller.destroy()
    }
}

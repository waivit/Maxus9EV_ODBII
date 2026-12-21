package app.maxus9.dash

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The Settings page with invented adapters, and which adapter is used afterwards. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LinkReview {
    @Test @Config(qualifiers = "w1280dp-h480dp-land-hdpi") fun box() = walk("link-box", 1920, 1500)
    @Test @Config(qualifiers = "w640dp-h480dp-land-hdpi") fun half() = walk("link-half", 960, 1700)
    @Test @Config(qualifiers = "w411dp-h820dp-port-xhdpi") fun phone() = walk("link-phone", 822, 2600)

    private fun walk(device: String, w: Int, h: Int) {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE, true)
        val bt: BluetoothAdapter = app.getSystemService(BluetoothManager::class.java).adapter
        shadowOf(bt).setEnabled(true)
        val old = bt.getRemoteDevice("00:1D:A5:00:00:01").also { shadowOf(it).setName("OBDII") }
        shadowOf(bt).setBondedDevices(setOf(old, bt.getRemoteDevice("00:1D:A5:00:00:02").also { shadowOf(it).setName("My phone") }))
        // As left behind by 0.9.0, which knew only paired adapters.
        val prefs = app.getSharedPreferences("dash", 0)
        prefs.edit().putString("device", "00:1D:A5:00:00:01").putBoolean("reading", false).commit()

        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val a = controller.get()
        fun field(key: String) = a.javaClass.getDeclaredField(key).apply { isAccessible = true }
        fun root() = a.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        fun all(v: View): List<TextView> = if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else listOfNotNull(v as? TextView)
        fun press(start: String) {
            // The tabs listen on the box around the text.
            var v: View = all(root()).first { it.text.startsWith(start) }
            while (!v.hasOnClickListeners()) v = v.parent as View
            v.performClick()
        }
        fun has(part: String) = all(root()).any { part in it.text }
        fun chosen() = a.javaClass.getDeclaredMethod("chosenDevice", BluetoothAdapter::class.java).apply { isAccessible = true }.invoke(a, bt) as Dongle?
        fun save(name: String) {
            val image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            root().measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            root().layout(0, 0, w, h); root().draw(Canvas(image))
            File(File(checkNotNull(System.getProperty("review.dir"))).apply { mkdirs() }, "$device-$name.png").outputStream()
                .use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }

        assertFalse("the adapter of 0.9.0 stays, as Classic", chosen()!!.ble)
        press("Settings")
        assertTrue(has("✓ OBDII")); assertFalse(has("Anyone nearby"))
        save("1-classic")

        // Developer mode: hidden, five taps on the version open it, the choice stays.
        val hidden = listOf("Other car", "Latest commands", "Open the tools")
        for (h in hidden) assertFalse(h, has(h))
        repeat(4) { press("App ") }; assertFalse(has("Open the tools"))
        press("App "); for (h in hidden) assertTrue(h, has(h)); assertTrue(prefs.getBoolean("developer", false))
        save("4-developer")
        press("Turn off"); for (h in hidden) assertFalse(h, has(h)); assertFalse(prefs.getBoolean("developer", true))

        // An update: a dot on the gear and the first line of the page.
        val updater = field("updater").get(a)
        updater.javaClass.getDeclaredField("state").apply { isAccessible = true }.set(updater, Update.AVAILABLE)
        a.javaClass.getDeclaredMethod("build").apply { isAccessible = true }.invoke(a)
        assertTrue(all(root()).any { it.contentDescription == "Settings, update available" })
        save("5-update")
        updater.javaClass.getDeclaredField("state").apply { isAccessible = true }.set(updater, Update.IDLE)
        a.javaClass.getDeclaredMethod("build").apply { isAccessible = true }.invoke(a)

        val finder = field("finder\$delegate").get(a).let { (it as Lazy<*>).value as BleFinder }
        press("Find BLE adapters"); assertTrue(finder.looking)
        val seen = BleFinder::class.java.getDeclaredField("seen").apply { isAccessible = true }.get(finder) as MutableMap<String, BleFinder.Found>
        for ((i, f) in listOf("Earbuds" to -40, "vLinker MC-IOS" to -55, "TV" to -90).withIndex())
            seen["AA:BB:CC:00:00:0$i"] = BleFinder.Found("AA:BB:CC:00:00:0$i", f.first, f.second)
        assertEquals("likely adapters first", "vLinker MC-IOS", finder.found.first().name)
        a.javaClass.getDeclaredMethod("fillBle").apply { isAccessible = true }.invoke(a)
        assertFalse("seeing one is not choosing it", chosen()!!.ble)
        save("2-found")

        press("vLinker"); press("Settings")
        field("session").get(a).let { (it as ObdSession).stop() }
        assertFalse("the search ends", finder.looking)
        assertTrue(chosen()!!.ble); assertEquals("AA:BB:CC:00:00:01", chosen()!!.device.address)
        assertTrue(has("✓ vLinker MC-IOS")); assertTrue(has("Anyone nearby")); assertFalse(has("✓ OBDII"))
        save("3-ble")

        press("OBDII"); field("session").get(a).let { (it as ObdSession).stop() }
        assertFalse(chosen()!!.ble); assertEquals("00:1D:A5:00:00:01", chosen()!!.device.address)
        controller.destroy()
    }
}

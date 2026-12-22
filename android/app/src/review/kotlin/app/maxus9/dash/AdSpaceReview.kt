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
import java.io.File

/**
 * Pages with the space a banner takes (an empty box, never a real ad): the small one
 * (50 dp) and the largest one (120 dp). Pretend car only, no Bluetooth.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AdSpaceReview {
    @Test @Config(qualifiers = "w1280dp-h480dp-land-hdpi") fun box() = pages("box", 1920, 720)
    @Test @Config(qualifiers = "w640dp-h480dp-land-hdpi") fun half() = pages("half", 960, 720)
    @Test @Config(qualifiers = "w427dp-h480dp-port-hdpi") fun third() = pages("third", 640, 720)
    @Test @Config(qualifiers = "w411dp-h820dp-port-xhdpi") fun phone() = pages("phone", 822, 1640)

    @Test @Config(qualifiers = "w832dp-h384dp-land-xxhdpi") fun shortLandscape() {
        val a = Robolectric.buildActivity(MainActivity::class.java).create().get()
        check(a.resources.configuration.screenHeightDp < AdRule.SHORT_DP)
        check(AdRule.mode(false, false, null, 0, false, false, true) == AdMode.NONE)
    }

    private fun pages(device: String, w: Int, h: Int) {
        val dir = File(checkNotNull(System.getProperty("review.dir")), "adspace").apply { mkdirs() }
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val a = controller.get()
        val cls = a.javaClass
        fun field(key: String) = cls.getDeclaredField(key).apply { isAccessible = true }
        fun put(key: String, v: Any?) = field(key).set(a, v)
        val build = cls.getDeclaredMethod("build").apply { isAccessible = true }
        val bind = cls.getDeclaredMethod("onSnapshot", Snapshot::class.java).apply { isAccessible = true }
        val session = field("session").get(a) as ObdSession
        val car = field("car").get(a) as CarProfile
        val slot = (field("adSlot\$delegate").get(a) as Lazy<*>).value as AdSlot
        var now = 0L
        val elm = Elm327(DemoLink(), {}, { now }, { now += it })
        elm.init()
        val live = LiveReader(elm, car, { now }, session.extremes::add)
        put("statusText", "Reading from the car")
        put("statusColor", Palette.GREEN)
        val image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        fun exact(n: Int) = View.MeasureSpec.makeMeasureSpec(n, View.MeasureSpec.EXACTLY)
        val pages = checkNotNull(field("page").type.enumConstants)
        for (space in listOf(50, AdSlot.LARGE_MAX_DP)) {
            slot.previewDp = space
            for ((name, board, page) in listOf(Triple("overview", 0, "LIVE"), Triple("drive", 2, "LIVE"), Triple("settings", 0, "INFO"))) {
                put("board", board)
                put("page", pages.single { it.toString() == page })
                build.invoke(a)
                repeat(40) { now += 250; live.cycle(session.board) }
                bind.invoke(a, live.snapshot())
                val v = a.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
                v.measure(exact(w), exact(h)); v.layout(0, 0, w, h)
                check(slot.visibility == View.VISIBLE && slot.height >= (space * a.resources.displayMetrics.density).toInt())
                image.eraseColor(0); v.draw(Canvas(image))
                File(dir, "$device-$space-$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
        slot.previewDp = 0
        controller.destroy()
    }
}

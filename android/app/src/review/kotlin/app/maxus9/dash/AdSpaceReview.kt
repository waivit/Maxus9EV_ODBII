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

    // Width and height below exclude the system bars and cutout.
    @Test @Config(qualifiers = "w832dp-h384dp-land-xxhdpi")
    fun shortLandscape() = pages("landscape", 2253, 1062)

    @Test @Config(qualifiers = "w832dp-h384dp-land-xxhdpi")
    fun narrowAfterInsets() = pages("narrow", 2100, 1062)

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
        val landscape = device in listOf("box", "half", "landscape", "narrow")
        val fits = device == "box" || device == "landscape"
        val density = a.resources.displayMetrics.density
        fun dp(n: Int) = (n * density).toInt()
        val wanted = AdSlot::class.java.getDeclaredField("wanted").apply { isAccessible = true }
        val spaces = when {
            fits -> listOf(50)
            landscape -> listOf(0)
            else -> listOf(50, AdSlot.LARGE_MAX_DP)
        }
        for (space in spaces) {
            for ((name, board, page) in listOf(Triple("overview", 0, "LIVE"), Triple("drive", 2, "LIVE"), Triple("settings", 0, "INFO"))) {
                slot.previewDp = 0
                put("reading", false)
                put("board", board)
                put("page", pages.single { it.toString() == page })
                build.invoke(a)
                repeat(40) { now += 250; live.cycle(session.board) }
                bind.invoke(a, live.snapshot())
                val v = a.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
                fun layout() { v.measure(exact(w), exact(h)); v.layout(0, 0, w, h) }
                layout()
                val content = v as ViewGroup
                val body = content.getChildAt(2)
                val original = body.height
                if (landscape) {
                    check(wanted.get(slot) == if (fits) AdMode.SMALL else AdMode.NONE)
                    check(original == h - dp(46) - dp(52) - 2 * dp(4) - 2 * dp(1))
                }
                slot.previewDp = space
                layout()
                if (fits) {
                    check(slot.parent === content.getChildAt(0))
                    check(kotlin.math.abs(slot.left + slot.right - w) <= 1)
                    check(slot.width - slot.paddingLeft - slot.paddingRight >= dp(320))
                    check(slot.height == dp(50) && slot.top >= 0 && slot.bottom <= content.getChildAt(0).height)
                    check(body.height == original)
                } else if (landscape) {
                    check(slot.visibility == View.GONE && body.height == original)
                } else {
                    check(slot.parent === content && slot.top >= body.bottom)
                    check(slot.visibility == View.VISIBLE && slot.height >= dp(space))
                }
                image.eraseColor(0); v.draw(Canvas(image))
                File(dir, "$device-$space-$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
                if (name == "drive" && space == 50) {
                    put("reading", true)
                    val phase = cls.getDeclaredMethod("onPhase", Phase::class.java, Int::class.javaPrimitiveType)
                        .apply { isAccessible = true }
                    val offline = if (fits) AdMode.SMALL else AdMode.NONE
                    check(Flow.moving(live.snapshot()) == true)
                    bind.invoke(a, live.snapshot())
                    check(wanted.get(slot) == AdMode.NONE)
                    if (fits) check(slot.visibility == View.INVISIBLE)
                    phase.invoke(a, Phase.WAITING, 2)
                    check(wanted.get(slot) == offline)
                    if (fits) check(slot.visibility == View.VISIBLE)
                    phase.invoke(a, Phase.CONNECTING, 0)
                    cls.getDeclaredMethod("updateAds").apply { isAccessible = true }.invoke(a)
                    check(wanted.get(slot) == offline)
                    bind.invoke(a, live.snapshot())
                    check(wanted.get(slot) == AdMode.NONE)
                    if (fits) check(slot.visibility == View.INVISIBLE)
                }
            }
        }
        slot.previewDp = 0
        controller.destroy()
    }
}

package app.maxus9.dash

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Back inside the app (Android 13+ callback). Never starts Bluetooth. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class BackReview {
    @Test fun backReturnsToLiveThenLeaves() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val a = controller.get()
        fun field(key: String) = a.javaClass.getDeclaredField(key).apply { isAccessible = true }
        val build = a.javaClass.getDeclaredMethod("build").apply { isAccessible = true }
        val goBack = a.javaClass.getDeclaredMethod("goBack").apply { isAccessible = true }
        val pages = checkNotNull(field("page").type.enumConstants)
        fun page() = field("page").get(a).toString()
        fun registered() = field("backRegistered").getBoolean(a)

        build.invoke(a)
        check(page() == "LIVE" && !registered()) { "Live must leave Back to the system" }
        for (name in listOf("INFO", "DIAG")) {
            field("page").set(a, pages.single { it.toString() == name })
            build.invoke(a)
            check(registered()) { "$name must catch Back" }
            check(goBack.invoke(a) == true && page() == "LIVE" && !registered()) { "Back from $name" }
        }
        field("page").set(a, pages.single { it.toString() == "KIT" })
        build.invoke(a)
        check(goBack.invoke(a) == true && page() == "INFO" && registered())
        check(goBack.invoke(a) == true && page() == "LIVE" && !registered())
        check(goBack.invoke(a) == false)
        controller.destroy()
    }
}

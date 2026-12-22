package app.maxus9.dash

import java.net.HttpURLConnection
import java.net.URL

/** Where the GitHub build's updater stands. The Play build stays [IDLE]. */
enum class Update { IDLE, CHECKING, CURRENT, AVAILABLE, DOWNLOADING, INSTALLING }

/** How the app itself opens a web address. The ads SDK has its own. Nothing about the car is ever sent. */
internal object Net {
    fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 20_000
        // The default value would name the device model.
        setRequestProperty("User-Agent", "android-app")
    }
}

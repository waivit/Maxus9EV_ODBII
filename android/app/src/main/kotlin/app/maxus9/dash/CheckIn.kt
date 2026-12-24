package app.maxus9.dash

import android.content.SharedPreferences
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.concurrent.thread

/**
 * Counts how many devices use the app per day, without knowing which ones. Once
 * a day the app downloads one small file from this project's GitHub releases,
 * and GitHub counts downloads. No ID, no version and no car data is sent.
 * GitHub build only: the Play build never runs it (Play has its own statistics).
 * There is no switch from 0.24.0; who turned it off earlier keeps it off.
 */
class CheckIn(private val prefs: SharedPreferences, private val log: (String) -> Unit) {
    @Volatile private var running = false

    val enabled: Boolean
        get() = BuildConfig.FLAVOR != "play" && prefs.getBoolean("count_me", true)

    fun runIfDue() {
        val today = LocalDate.now(ZoneOffset.UTC).toString()
        if (!enabled || running || prefs.getString("counted_on", null) == today) return
        running = true
        thread(name = "check-in") {
            try {
                val c = Net.open(URL)
                try {
                    if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
                    c.inputStream.use { it.read() }
                } finally { c.disconnect() }
                prefs.edit().putString("counted_on", today).apply()
            } catch (e: IOException) {             // offline: tried again at the next start
                log("check-in: ${e.message}")
            } finally {
                running = false
            }
        }
    }

    private companion object {
        const val URL = "https://github.com/waivit/Maxus9EV_ODBII/releases/download/app-checkin/checkin.txt"
    }
}

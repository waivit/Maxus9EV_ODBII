package app.maxus9.dash

import android.content.Context
import app.maxus9.dash.core.Release

/**
 * Play build: Google Play installs updates, so this never checks, downloads or
 * installs anything. It has the same members as the GitHub build's updater.
 */
@Suppress("UNUSED_PARAMETER", "unused")
class Updater(app: Context, log: (String) -> Unit, onChange: () -> Unit) {
    /** False: there is no update button in this build. */
    val selfUpdate = false
    val state = Update.IDLE
    val release: Release? = null
    val percent = 0
    val problem = "Updates come from Google Play"
    val busy = false

    fun checkIfDue() = Unit
    fun check() = Unit
    fun install() = Unit
    fun onResume() = Unit
    fun close() = Unit
}

package app.maxus9.dash

import android.app.Activity
import android.content.Context
import android.os.SystemClock
import app.maxus9.dash.core.Release
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.InstallStateUpdatedListener
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.InstallStatus
import com.google.android.play.core.install.model.UpdateAvailability

/**
 * Play build: Google Play installs updates. This only asks Play on the device whether a
 * newer version is on the store, and lets Play download it in the background (In-App
 * Updates, flexible). The app itself sends nothing, and nothing about the car is involved.
 * It has the same members as the GitHub build's updater. Main thread only.
 */
class Updater(private val app: Context, private val log: (String) -> Unit, private val onChange: () -> Unit) {
    /** False: Play downloads and installs, not the app. */
    val selfUpdate = false
    var state = Update.IDLE; private set
    val release: Release? = null
    var percent = 0; private set
    var problem = FROM_PLAY; private set
    /** Play works in the background: nothing in the app has to wait for it. */
    val busy = false
    /** Play's version code of the new version, so the app asks once per version. Null = none. */
    var offered: String? = null; private set

    private val manager by lazy { AppUpdateManagerFactory.create(app) }
    private var info: AppUpdateInfo? = null
    private var checkedAt = 0L
    private var listening = false
    private val listener = InstallStateUpdatedListener { s ->
        when (s.installStatus()) {
            InstallStatus.DOWNLOADING -> {
                val total = s.totalBytesToDownload()
                percent = if (total > 0) (100 * s.bytesDownloaded() / total).toInt() else 0
                set(Update.DOWNLOADING)
            }
            InstallStatus.DOWNLOADED -> set(Update.INSTALLING)
            InstallStatus.FAILED, InstallStatus.CANCELED -> set(Update.AVAILABLE, "The download did not finish · try again")
            else -> Unit
        }
    }

    fun checkIfDue() {
        if (checkedAt == 0L || SystemClock.elapsedRealtime() - checkedAt > 6 * 3_600_000L) check()
    }

    fun check() {
        if (state == Update.CHECKING || state == Update.DOWNLOADING) return
        set(Update.CHECKING)
        manager.appUpdateInfo.addOnSuccessListener { i ->
            checkedAt = SystemClock.elapsedRealtime()
            info = i
            when {
                i.installStatus() == InstallStatus.DOWNLOADED -> set(Update.INSTALLING)
                i.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE && i.isUpdateTypeAllowed(AppUpdateType.FLEXIBLE) -> {
                    offered = i.availableVersionCode().toString()
                    set(Update.AVAILABLE)
                }
                else -> { offered = null; set(Update.CURRENT) }
            }
        }.addOnFailureListener { e ->
            // Not installed from Play (a test build), or Play is missing.
            log("update: ${e.message}")
            set(Update.IDLE, FROM_PLAY)
        }
    }

    /** Asks Play to download the new version. Call only from a button press. */
    fun start(activity: Activity) {
        val i = info ?: return
        if (state != Update.AVAILABLE) return
        if (!listening) { manager.registerListener(listener); listening = true }
        try {
            @Suppress("DEPRECATION")
            manager.startUpdateFlowForResult(i, activity, AppUpdateOptions.newBuilder(AppUpdateType.FLEXIBLE).build(), REQUEST)
        } catch (e: Exception) {
            log("update: ${e.message}")
            set(Update.AVAILABLE, "Google Play could not start the update · try again")
        }
    }

    /** Downloaded: Play installs it and opens the app again. */
    fun finish() { if (state == Update.INSTALLING) manager.completeUpdate() }

    /** The GitHub build's install; Play does it here through [start]. */
    fun install() = Unit
    fun onResume() = Unit
    fun close() { if (listening) { manager.unregisterListener(listener); listening = false } }

    private fun set(s: Update, why: String = "") { state = s; problem = why; onChange() }

    private companion object {
        const val FROM_PLAY = "Updates come from Google Play"
        const val REQUEST = 7
    }
}

package app.maxus9.dash

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.maxus9.dash.core.Release
import app.maxus9.dash.core.Releases
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import kotlin.concurrent.thread

/**
 * Finds, downloads and installs new versions from this project's GitHub
 * releases. It sends nothing about the car. Installing only starts from a
 * button press. Android itself refuses an APK signed with another key.
 * All state lives on the main thread.
 */
class Updater(private val app: Context, private val log: (String) -> Unit, private val onChange: () -> Unit) {
    /** This build installs its own updates from GitHub. */
    val selfUpdate = true
    private val main = Handler(Looper.getMainLooper())
    private var checkedAt = 0L
    private var closed = false

    var state = Update.IDLE; private set
    var release: Release? = null; private set
    var percent = 0; private set
    /** Why the last step failed, in plain words, or "". */
    var problem = ""; private set
    /** True while the app may be about to be replaced. */
    val busy get() = state == Update.DOWNLOADING || state == Update.INSTALLING
    /** The version on offer, so the app asks once per version. Null = none. */
    val offered: String? get() = if (state == Update.AVAILABLE) release?.version else null

    private val installed: PackageInfo get() = app.packageManager.getPackageInfo(app.packageName, 0)

    fun checkIfDue() {
        if (checkedAt == 0L || SystemClock.elapsedRealtime() - checkedAt > 6 * 3_600_000L) check()
    }

    fun check() {
        if (busy || state == Update.CHECKING) return
        set(Update.CHECKING)
        val current = installed.versionName ?: return
        work({
            val c = Net.open(Releases.LIST_URL)
            try {
                if (c.responseCode == 403 || c.responseCode == 429) throw IOException(LIMITED)
                if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
                Releases.newest(text(c), current)
            } finally { c.disconnect() }
        }, { r ->
            checkedAt = SystemClock.elapsedRealtime()
            release = r
            set(if (r == null) Update.CURRENT else Update.AVAILABLE)
        }, { e ->
            set(if (release == null) Update.IDLE else Update.AVAILABLE,
                if (e.message == LIMITED) "GitHub limits the number of checks for now, try again later"
                else "Could not check for updates · is this device online?")
        })
    }

    /** Call only from a button press, after install permission has been given. */
    fun install() {
        val r = release ?: return
        if (state != Update.AVAILABLE) return
        percent = 0
        set(Update.DOWNLOADING)
        work({ download(r) }, { file ->
            set(Update.INSTALLING)
            work({ commit(file) }, {}, { failed("Could not start the installation") })
        }, { failed("The download failed or the file is not valid · try again") })
    }

    /** The Play build's way in; here the app's own button does it (install permission first). */
    @Suppress("UNUSED_PARAMETER")
    fun start(activity: android.app.Activity) = Unit
    fun finish() = Unit

    /** The system dialog was left without an answer reaching the app. */
    fun onResume() { if (state == Update.INSTALLING && asked) failed("") }

    fun close() { closed = true; if (listener === result) listener = null }

    private fun failed(why: String) { asked = false; set(Update.AVAILABLE, why) }

    private fun set(s: Update, why: String = "") { state = s; problem = why; onChange() }

    private fun <T> work(job: () -> T, done: (T) -> Unit, fail: (Exception) -> Unit) {
        thread(name = "update") {
            try {
                val r = job()
                main.post { if (!closed) done(r) }
            } catch (e: Exception) {               // network, storage or installer trouble
                main.post { if (!closed) { log("update: ${e.message}"); fail(e) } }
            }
        }
    }

    private fun text(c: HttpURLConnection): String = c.inputStream.use { input ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16384)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > 4_000_000) throw IOException("release list is too large")
        }
        out.toString("UTF-8")
    }

    private fun download(r: Release): File {
        val file = File(app.cacheDir, "update.apk")
        val c = Net.open(r.url)
        try {
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            var shown = -1
            file.outputStream().use { out ->
                c.inputStream.use { input ->
                    Releases.copyVerified(input, out, r) { p ->
                        if (p != shown) { shown = p; main.post { if (!closed) { percent = p; onChange() } } }
                    }
                }
            }
        } finally { c.disconnect() }
        val info = app.packageManager.getPackageArchiveInfo(file.path, 0) ?: throw IOException("not an APK")
        if (info.packageName != app.packageName || info.versionName != r.version || code(info) <= code(installed))
            throw IOException("not a newer version of this app")
        return file
    }

    private fun commit(file: File) {
        listener = result
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(file.length())
            // Lets Android 12+ skip its dialog once this app installed itself before.
            if (Build.VERSION.SDK_INT >= 31)
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { s ->
                s.openWrite("app", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    s.fsync(out)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                val back = PendingIntent.getBroadcast(app, id, Intent(app, InstallReceiver::class.java), flags)
                s.commit(back.intentSender)
            }
        } catch (e: Exception) {
            try { installer.abandonSession(id) } catch (_: Exception) {}
            throw e
        }
    }

    private var asked = false
    private val result: (Int, String?) -> Unit = { status, message ->
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> asked = true
            PackageInstaller.STATUS_SUCCESS -> Unit
            else -> {
                log("update: install status $status $message")
                failed(if (status == PackageInstaller.STATUS_FAILURE_ABORTED) "Installation cancelled"
                    else "Installation failed · you can download it in a browser instead")
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun code(i: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= 28) i.longVersionCode else i.versionCode.toLong()

    companion object {
        private const val LIMITED = "rate limited"

        /** Called by [InstallReceiver] on the main thread. */
        @Volatile internal var listener: ((Int, String?) -> Unit)? = null
    }
}

/** Not exported: only this app's own PendingIntent can reach it. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        Updater.listener?.invoke(status, i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
        if (status != PackageInstaller.STATUS_PENDING_USER_ACTION) return
        @Suppress("DEPRECATION")
        val confirm = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
        c.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

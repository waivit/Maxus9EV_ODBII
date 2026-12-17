package app.maxus9.dash

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.os.Handler
import android.os.Looper

/** Looks for BLE adapters for [LOOK_MS], only when a button asks. Main thread only. */
@SuppressLint("MissingPermission")                 // checked by MainActivity before start()
class BleFinder(private val hints: List<String>, private val onChange: () -> Unit) {
    class Found(val address: String, val name: String, val rssi: Int)

    private val main = Handler(Looper.getMainLooper())
    private val seen = LinkedHashMap<String, Found>()
    private var adapter: BluetoothAdapter? = null
    private val end = Runnable { finish(if (seen.isEmpty()) NOTHING else "") }

    var looking = false; private set
    var note = ""; private set

    /** Likely OBD adapters first, then the nearest. */
    val found get() = seen.values.sortedWith(compareBy({ f -> hints.none { it in f.name.uppercase() } }, { -it.rssi }))

    fun start(bt: BluetoothAdapter) {
        if (looking) return
        seen.clear()
        val scanner = bt.bluetoothLeScanner
        if (scanner == null) { finish("This device cannot look for BLE adapters"); return }
        adapter = bt
        looking = true
        note = ""
        try {
            scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback)
            main.postDelayed(end, LOOK_MS)
            onChange()
        } catch (e: SecurityException) {
            finish(REFUSED)
        }
    }

    /** Also when the page is left. What was found stays. */
    fun stop() { if (looking) finish("") }

    /** The user did not give the permission. */
    fun refused() = finish(REFUSED)

    private fun finish(why: String) {
        main.removeCallbacks(end)
        if (looking) try { adapter?.bluetoothLeScanner?.stopScan(callback) } catch (_: RuntimeException) {}
        looking = false
        note = why
        onChange()
    }

    private val callback = object : ScanCallback() {
        override fun onScanResult(type: Int, r: ScanResult) {
            val name = r.scanRecord?.deviceName ?: r.device.name ?: return
            main.post {
                if (!looking || name.isBlank()) return@post
                val new = r.device.address !in seen
                seen[r.device.address] = Found(r.device.address, name, r.rssi)
                if (new) onChange()
            }
        }

        override fun onScanFailed(error: Int) { main.post { if (looking) finish("The search failed (error $error) · try again") } }
    }

    companion object {
        const val LOOK_MS = 10_000L
        const val REFUSED = "Android does not allow the app to look for BLE adapters · allow it in the app settings"
        const val NOTHING = "Nothing found · plug the adapter in and close other OBD apps. " +
            "On Android 11 or older, location must also be switched on"

        fun strength(rssi: Int) = if (rssi > -65) "strong" else if (rssi > -85) "medium" else "weak"
    }
}

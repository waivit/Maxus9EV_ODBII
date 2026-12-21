package app.maxus9.dash

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Looks for the BLE adapter the user chose, right before connecting to it. An address alone
 * does not tell Android what kind of address it is. It knows only for devices it saw lately,
 * and may have forgotten the adapter after the car was off.
 */
class BleSeek(private val app: Context, private val log: (String) -> Unit) {
    /** A device with the same name answered from another address in the last [find]. Never used by itself: it could be a stranger's. */
    @Volatile var elsewhere = false; private set

    /** Blocks up to [LOOK_MS]. Null = not seen, or the app may not look. */
    @SuppressLint("MissingPermission")             // checked first
    fun find(address: String, name: String?): BluetoothDevice? {
        elsewhere = false
        val permission = if (Build.VERSION.SDK_INT >= 31) Manifest.permission.BLUETOOTH_SCAN else Manifest.permission.ACCESS_FINE_LOCATION
        if (app.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) { log("BLE look: not allowed"); return null }
        val scanner = (app.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter?.bluetoothLeScanner ?: return null
        val done = CountDownLatch(1)
        var hit: BluetoothDevice? = null
        var namesake = false
        var error = 0
        val callback = object : ScanCallback() {
            override fun onScanResult(type: Int, r: ScanResult) {
                if (r.device.address == address) { hit = r.device; done.countDown() }
                else if (!name.isNullOrBlank() && r.scanRecord?.deviceName == name) namesake = true
            }
            override fun onScanFailed(code: Int) { error = code; done.countDown() }
        }
        val begun = SystemClock.elapsedRealtime()
        // No filter: Android takes the address in a filter for a public one, and would miss the others.
        try {
            scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback)
            done.await(LOOK_MS, TimeUnit.MILLISECONDS)
        } catch (e: RuntimeException) {            // Bluetooth went off, or the permission did
            log("BLE look: ${e.message}")
        } finally {
            try { scanner.stopScan(callback) } catch (_: RuntimeException) {}
        }
        elsewhere = hit == null && namesake
        log("BLE look: " + (if (hit != null) "found" else if (error != 0) "failed, error $error" else "not found") +
            String.format(Locale.US, " after %.1f s", (SystemClock.elapsedRealtime() - begun) / 1000.0) +
            if (elsewhere) ", same name at another address" else "")
        return hit
    }

    private companion object { const val LOOK_MS = 8_000L }
}

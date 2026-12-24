package app.maxus9.dash

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import app.maxus9.dash.core.Adapters
import app.maxus9.dash.core.Seen

/**
 * Classic Bluetooth inside the app: the paired devices, a search for unpaired ones, and
 * pairing with the usual ELM327 PINs. Only while the setup asks. Main thread only.
 */
@SuppressLint("MissingPermission")                 // checked by MainActivity before every call
class ClassicFinder(private val app: Context, private val log: (String) -> Unit, private val onChange: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val seen = LinkedHashMap<String, Seen>()
    private var adapter: BluetoothAdapter? = null
    private var registered = false

    var looking = false; private set
    /** The device being paired, and the PIN tried now. */
    var pairing: BluetoothDevice? = null; private set
    private var pin = 0
    private var paired: ((BluetoothDevice?) -> Unit)? = null

    val found: List<Seen> get() = seen.values.toList()

    fun start(bt: BluetoothAdapter) {
        adapter = bt
        register()
        seen.clear()
        for (d in bt.bondedDevices.orEmpty()) seen[d.address] = Seen(d.address, d.name ?: "", false, true, null)
        looking = try { bt.cancelDiscovery(); bt.startDiscovery() } catch (e: SecurityException) { false }
        if (looking) main.postDelayed(end, LOOK_MS)
        onChange()
    }

    fun stop() {
        main.removeCallbacks(end)
        if (looking) try { adapter?.cancelDiscovery() } catch (_: SecurityException) {}
        looking = false
        onChange()
    }

    /** Pairs [d] if needed; [done] gets the device, or null when every PIN failed. */
    fun pair(d: BluetoothDevice, done: (BluetoothDevice?) -> Unit) {
        stop()
        if (d.bondState == BluetoothDevice.BOND_BONDED) { done(d); return }
        register()
        pairing = d
        pin = 0
        paired = done
        if (!d.createBond()) finishPairing(null)
        onChange()
    }

    /** Lets go of the receivers. The setup calls it when it closes. */
    fun close() {
        stop()
        pairing = null
        paired = null
        if (registered) { try { app.unregisterReceiver(receiver) } catch (_: IllegalArgumentException) {}; registered = false }
    }

    private val end = Runnable { stop() }

    private fun finishPairing(d: BluetoothDevice?) {
        val done = paired
        pairing = null
        paired = null
        onChange()
        done?.invoke(d)
    }

    private fun register() {
        if (registered) return
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_PAIRING_REQUEST)
            // Ahead of the system's own PIN box, so the usual PIN can be given first.
            priority = IntentFilter.SYSTEM_HIGH_PRIORITY - 1
        }
        // Only system broadcasts are wanted here.
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        else app.registerReceiver(receiver, filter)
        registered = true
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val d = device(i)
            when (i.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    d ?: return
                    // A device without a name cannot be told apart, so it is left out.
                    val name = i.getStringExtra(BluetoothDevice.EXTRA_NAME) ?: d.name ?: return
                    val rssi = i.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE).toInt().takeIf { it != Short.MIN_VALUE.toInt() }
                    seen[d.address] = Seen(d.address, name, false, d.bondState == BluetoothDevice.BOND_BONDED, rssi)
                    onChange()
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> if (looking) { main.removeCallbacks(end); looking = false; onChange() }
                BluetoothDevice.ACTION_PAIRING_REQUEST -> {
                    if (d == null || d.address != pairing?.address) return
                    val variant = i.getIntExtra(BluetoothDevice.EXTRA_PAIRING_VARIANT, -1)
                    if (variant == BluetoothDevice.PAIRING_VARIANT_PIN) try {
                        // Android may still show its own box; the setup then says which PIN to type.
                        d.setPin(Adapters.PINS[pin].toByteArray())
                        log("pairing: PIN ${Adapters.PINS[pin]} offered")
                    } catch (e: SecurityException) { log("pairing: ${e.message}") }
                }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    if (d == null || d.address != pairing?.address) return
                    when (i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1)) {
                        BluetoothDevice.BOND_BONDED -> finishPairing(d)
                        BluetoothDevice.BOND_NONE -> if (++pin < Adapters.PINS.size && d.createBond()) onChange() else finishPairing(null)
                    }
                }
            }
        }
    }

    private fun device(i: Intent): BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33)
        i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
    else @Suppress("DEPRECATION") i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)

    /** The PIN to type if Android shows its own box. */
    val pinNow get() = Adapters.PINS[pin.coerceAtMost(Adapters.PINS.size - 1)]

    companion object { const val LOOK_MS = 12_000L }
}

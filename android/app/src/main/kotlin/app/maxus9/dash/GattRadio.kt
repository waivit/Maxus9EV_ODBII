package app.maxus9.dash

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import app.maxus9.dash.core.BleChannel
import app.maxus9.dash.core.BleChar
import app.maxus9.dash.core.BleEvents
import app.maxus9.dash.core.BleRadio
import app.maxus9.dash.core.BleService
import java.util.Locale
import java.util.UUID

/** [BleRadio] on Android's BluetoothGatt. The order of things is decided in [app.maxus9.dash.core.BleLink]. */
@SuppressLint("MissingPermission")                 // checked by MainActivity before a session starts
class GattRadio(private val app: Context, private val device: BluetoothDevice) : BleRadio {
    private var gatt: BluetoothGatt? = null
    private var closed = false

    @Synchronized override fun connect(events: BleEvents): Boolean {
        if (closed) return false
        gatt = device.connectGatt(app, false, Callback(events), BluetoothDevice.TRANSPORT_LE)
        return gatt != null
    }

    @Synchronized override fun requestMtu(size: Int) = gatt?.requestMtu(size) ?: false
    @Synchronized override fun discover() = gatt?.discoverServices() ?: false

    @Synchronized override fun services() = gatt?.services.orEmpty().map { s ->
        BleService(text(s.uuid), s.characteristics.map { c ->
            BleChar(text(c.uuid), c.properties and NOTIFIES != 0, c.properties and WRITES != 0)
        })
    }

    private fun find(ch: BleChannel, uuid: String) =
        gatt?.getService(UUID.fromString(ch.service))?.getCharacteristic(UUID.fromString(uuid))

    @Synchronized override fun listen(channel: BleChannel): Boolean {
        val g = gatt ?: return false
        val c = find(channel, channel.rx) ?: return false
        val switch = c.getDescriptor(SWITCH) ?: return false
        val on = if (c.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0)
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        if (!g.setCharacteristicNotification(c, true)) return false
        if (Build.VERSION.SDK_INT >= 33) return g.writeDescriptor(switch, on) == BluetoothStatusCodes.SUCCESS
        @Suppress("DEPRECATION")
        return switch.setValue(on) && g.writeDescriptor(switch)
    }

    @Synchronized override fun send(channel: BleChannel, part: ByteArray): Boolean {
        val g = gatt ?: return false
        val c = find(channel, channel.tx) ?: return false
        val type = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0)
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        if (Build.VERSION.SDK_INT >= 33) return g.writeCharacteristic(c, part, type) == BluetoothStatusCodes.SUCCESS
        c.writeType = type
        @Suppress("DEPRECATION")
        return c.setValue(part) && g.writeCharacteristic(c)
    }

    @Synchronized override fun close() {
        closed = true
        gatt?.let { it.disconnect(); it.close() }
        gatt = null
    }

    private class Callback(private val events: BleEvents) : BluetoothGattCallback() {
        private fun check(what: String, status: Int, ok: () -> Unit) {
            if (status == BluetoothGatt.GATT_SUCCESS) ok() else events.lost("BLE $what failed (status $status)")
        }

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, state: Int) = when {
            state == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS -> events.connected()
            state == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS ->
                events.lost("BLE connection lost (status $status)")
            else -> Unit
        }

        // A refusal only means small parts.
        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) =
            events.mtu(if (status == BluetoothGatt.GATT_SUCCESS) mtu else 23)

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = check("discovery", status, events::discovered)
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) = check("listening", status, events::listening)
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) = check("write", status, events::sent)

        // Android 13 and later call this one, earlier versions the one below.
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) = events.received(value)

        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) c.value?.let { events.received(it.copyOf()) }
        }
    }

    private companion object {
        const val NOTIFIES = BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE
        const val WRITES = BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
        /** The standard descriptor that turns notifications on. */
        val SWITCH: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        fun text(id: UUID) = id.toString().uppercase(Locale.ROOT)
    }
}

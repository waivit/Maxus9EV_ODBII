package app.maxus9.dash.core

import java.util.Locale

/**
 * One device found by a search. [ble] = used as BLE. [paired] = already bonded (Classic).
 * [rssi] = null when Android gave no signal strength (paired, not seen). [classic] = the
 * Classic address of the same adapter when it was seen both ways: tried if BLE fails.
 */
class Seen(val address: String, val name: String, val ble: Boolean, val paired: Boolean, val rssi: Int?,
    val classic: String? = null)

/** One list from the Classic and the BLE search, so the user never has to know which kind theirs is. */
object Adapters {
    /** Names that OBD adapters are often sold with. Upper case. */
    val HINTS = listOf("OBD", "ELM", "VLINK", "V-LINK", "VEEPEAK", "VGATE", "ICAR", "KONNWEI", "OBDLINK", "OBDII")

    fun likely(name: String) = name.uppercase(Locale.ROOT).let { n -> HINTS.any { it in n } }

    /**
     * BLE wins when a device shows up both ways (the owner's choice, 2026-12-24), and keeps
     * the Classic address as a fallback. A dual adapter often has two addresses: then the
     * same name counts as the same adapter. Order: likely adapters first, then paired, then
     * the strongest signal.
     */
    fun merge(classic: List<Seen>, ble: List<Seen>): List<Seen> {
        val out = LinkedHashMap<String, Seen>()
        for (s in classic) out[s.address] = out[s.address]?.let { if (it.rssi == null) s else it } ?: s
        for (b in ble) {
            if (b.name.isBlank()) continue
            val twin = out[b.address] ?: out.values.firstOrNull { it.name.equals(b.name, ignoreCase = true) }
            if (twin != null) {
                if (twin.ble) continue                // the same BLE adapter under a second address
                out.remove(twin.address)
                out[b.address] = Seen(b.address, b.name, true, twin.paired, b.rssi ?: twin.rssi, twin.address)
            } else out[b.address] = b
        }
        return out.values.filter { it.name.isNotBlank() }
            .sortedWith(compareBy({ !likely(it.name) }, { !it.paired }, { -(it.rssi ?: -200) }))
    }

    /** What a row says: the name and how near it is, never "Classic" or "BLE". */
    fun label(s: Seen) = s.name + when {
        s.paired && s.rssi == null -> " · paired"
        s.rssi == null -> ""
        else -> " · " + strength(s.rssi) + " signal"
    }

    fun strength(rssi: Int) = if (rssi > -65) "strong" else if (rssi > -85) "medium" else "weak"

    /** PINs ELM327 adapters ship with, tried in this order. */
    val PINS = listOf("1234", "0000")
}

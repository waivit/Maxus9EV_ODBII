package app.maxus9.dash.core

import java.util.Locale

/**
 * One device found by a search. [ble] = seen only as BLE. [paired] = already bonded
 * (Classic). [rssi] = null when Android gave no signal strength (paired, not seen).
 */
class Seen(val address: String, val name: String, val ble: Boolean, val paired: Boolean, val rssi: Int?)

/** One list from the Classic and the BLE search, so the user never has to know which kind theirs is. */
object Adapters {
    /** Names that OBD adapters are often sold with. Upper case. */
    val HINTS = listOf("OBD", "ELM", "VLINK", "V-LINK", "VEEPEAK", "VGATE", "ICAR", "KONNWEI", "OBDLINK", "OBDII")

    fun likely(name: String) = name.uppercase(Locale.ROOT).let { n -> HINTS.any { it in n } }

    /**
     * Classic wins when a device shows up both ways (a dual adapter pairs fine). A dual
     * adapter often has two addresses: then the same name is kept once, as Classic.
     * Order: likely adapters first, then paired, then the strongest signal.
     */
    fun merge(classic: List<Seen>, ble: List<Seen>): List<Seen> {
        val out = LinkedHashMap<String, Seen>()
        for (s in classic) out[s.address] = out[s.address]?.let { if (it.rssi == null) s else it } ?: s
        val names = out.values.map { it.name.uppercase(Locale.ROOT) }.toSet()
        for (s in ble) if (s.address !in out && s.name.uppercase(Locale.ROOT) !in names) out[s.address] = s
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

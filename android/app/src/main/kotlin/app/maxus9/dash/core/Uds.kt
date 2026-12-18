package app.maxus9.dash.core

/** One complete ISO-TP message, from one ECU. */
class IsoTpMsg(val id: String, val data: IntArray)

/** Result of one Service 22 request. [nrc] is null unless the ECU refused. */
class UdsResult(val did: String?, val data: IntArray, val nrc: Int?)

/** ELM327 text replies -> messages. Ported from firmware/poc6_report/main/uds.c. */
object Uds {
    private class Assembly(val id: String, val total: Int, first: List<Int>) {
        val data = first.toMutableList()
        var nextSn = 1
        var dead = false
        val done get() = !dead && data.size >= total
    }

    /** The three ECUs this app talks to answer on request id + 8. */
    fun replyId(ecu: String) = "%03X".format(ecu.toInt(16) + 8)

    private fun isHex(c: Char) = c in '0'..'9' || c in 'A'..'F' || c in 'a'..'f'

    private fun bytes(s: String, max: Int): List<Int> =
        (0 until minOf(max, s.length / 2)).map { s.substring(2 * it, 2 * it + 2).toInt(16) }

    /**
     * Collects every complete message, in order of first frame. [idLen] is 3
     * (11-bit id) or 8 (29-bit). Messages with a lost frame, unfinished
     * messages and responsePending (7F xx 78) are dropped.
     */
    fun collect(raw: String, idLen: Int = 3): List<IsoTpMsg> {
        if (idLen != 3 && idLen != 8) return emptyList()
        val all = mutableListOf<Assembly>()
        for (token in raw.split(Regex("\\s+"))) {
            if (token.isEmpty() || !token.all(::isHex)) continue
            // A token may hold several frames back to back: walk it by PCI.
            var pos = 0
            while (token.length - pos >= idLen + 2) {
                val id = token.substring(pos, pos + idLen)
                val rest = token.substring(pos + idLen)
                val pci = rest[0].digitToInt(16)
                val low = rest[1].digitToInt(16)
                val frame = rest.take(if (pci == 0) 2 + 2 * low else 16)
                pos += idLen + frame.length
                when (pci) {
                    0 -> all += Assembly(id, low, bytes(frame.drop(2), low))
                    1 -> if (frame.length >= 4) {
                        val total = (low shl 8) or frame.substring(2, 4).toInt(16)
                        all += Assembly(id, total, bytes(frame.drop(4), minOf(total, 6)))
                    }
                    2 -> all.lastOrNull { it.id == id && !it.dead && !it.done }?.let { a ->
                        if (low != a.nextSn) {
                            a.dead = true                     // lost a frame
                        } else {
                            a.data += bytes(frame.drop(2), minOf(7, a.total - a.data.size))
                            a.nextSn = (a.nextSn + 1) and 0xF
                        }
                    }
                }
            }
        }
        return all.filter { it.done && it.data.isNotEmpty() }
            .filterNot { it.data.size >= 3 && it.data[0] == 0x7F && it.data[2] == 0x78 }
            .map { IsoTpMsg(it.id, it.data.toIntArray()) }
    }

    /** First final answer to a Service 22 request, or null if there is none. */
    fun parse22(raw: String, idLen: Int = 3): UdsResult? {
        val m = collect(raw, idLen).firstOrNull() ?: return null
        val d = m.data
        return when {
            d[0] == 0x7F && d.size >= 3 -> UdsResult(null, IntArray(0), d[2])
            d[0] == 0x62 && d.size >= 3 ->
                UdsResult("%02X%02X".format(d[1], d[2]), d.copyOfRange(3, d.size), null)
            else -> null
        }
    }

    /**
     * Answer to one service 22 request for several DIDs, split by the length each one had
     * when it was asked alone. Null unless every DID is there, in order, and nothing is left.
     */
    fun parseMany(raw: String, expected: List<Pair<String, Int>>, idLen: Int = 3): Map<String, IntArray>? {
        val d = collect(raw, idLen).firstOrNull()?.data ?: return null
        if (d.isEmpty() || d[0] != 0x62) return null
        val out = LinkedHashMap<String, IntArray>()
        var pos = 1
        for ((did, len) in expected) {
            if (pos + 2 + len > d.size || "%02X%02X".format(d[pos], d[pos + 1]) != did) return null
            out[did] = d.copyOfRange(pos + 2, pos + 2 + len)
            pos += 2 + len
        }
        return if (pos == d.size) out else null
    }

    /** Two DTC bytes -> "P0A80" form. */
    fun dtc(hi: Int, lo: Int): String =
        "${"PCBU"[hi shr 6]}${(hi shr 4) and 3}%X%02X".format(hi and 0xF, lo)
}

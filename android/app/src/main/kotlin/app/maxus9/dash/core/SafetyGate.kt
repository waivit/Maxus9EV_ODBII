package app.maxus9.dash.core

/**
 * Read-only allowlist, ported from firmware/poc6_report/main/safety.c.
 * Fail-closed: anything not listed is refused. Every command to the adapter
 * passes [allowed] inside [Elm327.command]. Policy: docs/inspection-safety.md.
 */
object SafetyGate {
    private const val CMD_MAX = 40
    private const val REQ_MAX = 8
    private const val VIN_LEN = 17

    /** AT commands that only configure how the adapter reads. */
    private val AT_ALLOWED = setOf(
        "Z", "I", "RV", "DPN", "E", "L", "S", "H", "AT", "ST", "SP",
        "SH", "CRA", "CF", "CM", "CSM", "MA",
    )

    fun allowed(cmd: String): Boolean {
        if (cmd.length > CMD_MAX) return false
        val sb = StringBuilder(cmd.length)
        for (ch in cmd) {
            val c = if (ch in 'a'..'z') ch - 32 else ch
            // Refusing everything else also refuses CR/LF, which could smuggle
            // a second command.
            if (c !in '0'..'9' && c !in 'A'..'Z' && c != ' ') return false
            sb.append(c)
        }
        val s = sb.toString().trimStart(' ')
        if (s.isEmpty()) return false          // empty line repeats the last command
        if (s.startsWith("AT")) return atAllowed(s.substring(2))
        val bytes = parseHex(s) ?: return false
        return requestAllowed(bytes)
    }

    private fun atAllowed(s: String): Boolean {
        val name = s.takeWhile { it in 'A'..'Z' }
        if (name !in AT_ALLOWED) return false
        var arg = s.substring(name.length)
        if (arg.startsWith(" ")) arg = arg.substring(1)
        return arg.length <= 8 && arg.all { it in '0'..'9' || it in 'A'..'F' }
    }

    private fun parseHex(s: String): IntArray? {
        val h = s.replace(" ", "")
        if (h.length % 2 != 0 || h.length / 2 > REQ_MAX) return null
        if (!h.all { it in '0'..'9' || it in 'A'..'F' }) return null
        return IntArray(h.length / 2) { h.substring(2 * it, 2 * it + 2).toInt(16) }
    }

    private fun requestAllowed(b: IntArray): Boolean {
        if (b.isEmpty()) return false
        return when (b[0]) {
            0x03, 0x07, 0x0A -> b.size == 1                       // OBD DTC reads
            0x19 -> (b.size == 3 && (b[1] == 0x01 || b[1] == 0x02)) ||
                (b.size == 2 && b[1] == 0x0A)                     // UDS DTC reads
            0x01 -> b.size >= 2                                   // OBD current data
            0x09 -> b.size >= 2 && b[1] != 0x02                   // never the VIN
            0x22 -> b.size >= 3 && b.size % 2 == 1 &&
                (1 until b.size step 2).none { b[it] == 0xF1 && b[it + 1] == 0x90 }
            else -> false
        }
    }

    private fun isVinChar(v: Int): Boolean {
        val c = v.toChar()
        return c in '0'..'9' || (c in 'A'..'Z' && c != 'I' && c != 'O' && c != 'Q')
    }

    /** Masks any run of 17+ VIN-alphabet bytes in place. Returns bytes masked. */
    fun scrubVin(d: IntArray): Int {
        var masked = 0
        var i = 0
        while (i < d.size) {
            var j = i
            while (j < d.size && isVinChar(d[j])) j++
            if (j - i >= VIN_LEN) {
                d.fill('*'.code, i, j)
                masked += j - i
            }
            i = if (j == i) i + 1 else j
        }
        return masked
    }
}

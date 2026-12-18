package app.maxus9.dash.core

/**
 * Read-only allowlist, ported from firmware/poc6_report/main/safety.c. One
 * addition: 19 04 and 19 06 read what an ECU stored with one given code.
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
                (b.size == 6 && (b[1] == 0x04 || b[1] == 0x06)) ||
                (b.size == 2 && b[1] == 0x0A)                     // UDS DTC reads
            0x01 -> b.size >= 2                                   // OBD current data
            0x09 -> b.size >= 2 && b[1] != 0x02                   // never the VIN
            // Never the VIN (F190) or the serial number (F18C), alone or among others.
            0x22 -> b.size >= 3 && b.size % 2 == 1 &&
                (1 until b.size step 2).none { b[it] == 0xF1 && (b[it + 1] == 0x90 || b[it + 1] == 0x8C) }
            else -> false
        }
    }

    private fun isVinChar(v: Int): Boolean {
        val c = v.toChar()
        return c in '0'..'9' || (c in 'A'..'Z' && c != 'I' && c != 'O' && c != 'Q')
    }

    /**
     * The same for raw 11-bit frames ("7EC10145904..."), where a VIN is cut into
     * pieces by the frame headers. Works on incomplete replies too.
     */
    fun scrubFrames(text: String): String {
        val at = mutableListOf<Int>()               // text position of every payload byte
        for (m in HEX.findAll(text)) {
            // Several frames may be stuck together: walk them like Uds.collect does.
            var pos = m.range.first
            while (m.range.last + 1 - pos >= 7) {
                val long = text[pos + 3] != '0'
                val end = minOf(m.range.last + 1, pos + 3 + if (long) 16 else 2 + 2 * text[pos + 4].digitToInt(16))
                for (i in pos + (if (text[pos + 3] == '1') 7 else 5) until end - 1 step 2) at += i
                pos = maxOf(end, pos + 5)
            }
        }
        val before = IntArray(at.size) { text.substring(at[it], at[it] + 2).toInt(16) }
        val after = before.copyOf()
        if (scrubVin(after) == 0) return text
        val out = StringBuilder(text)
        for (i in at.indices) if (after[i] != before[i]) { out.setCharAt(at[i], '*'); out.setCharAt(at[i] + 1, '*') }
        return out.toString()
    }

    private val HEX = Regex("\\b[0-9A-F]{7,}\\b")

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

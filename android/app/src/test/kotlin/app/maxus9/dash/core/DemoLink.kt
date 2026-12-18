package app.maxus9.dash.core

/** A pretend ELM327 + car for the tests. */
open class DemoLink : Link {
    private var out = ""
    private var header = ""
    private var tick = 0
    /** Diag is used with the car standing still. Tests may also park it. */
    var parked = false
    /** Answers one request for several DIDs (H18). Otherwise it refuses: incorrect length. */
    var several = false
    private val codes = CODES.toMutableList()
    val sent = mutableListOf<String>()

    override fun write(s: String) {
        val cmd = s.trim()
        sent += cmd
        if (sent.size > 500) sent.removeAt(0)
        out += reply(cmd) + "\r\r>"
    }

    override fun poll(): String = out.also { out = "" }
    override fun close() {}

    protected open fun reply(cmd: String): String {
        if (cmd == "ATZ") return "ELM327 v1.5"
        if (cmd.startsWith("ATSH ")) header = cmd.drop(5)
        if (cmd == "ATRV") return "%.1fV".format(java.util.Locale.US, 13.9 + 0.1 * kotlin.math.sin(tick / 3.0))
        if (cmd.startsWith("AT")) return "OK"
        if (cmd.startsWith("19 02 ")) {
            parked = true
            val mask = cmd.drop(6).toInt(16)
            if (header == "7E4") return codeList(codes.filter { it.takeLast(2).toInt(16) and mask != 0 })
        }
        if (cmd.startsWith("19 04 ") && header == "7E4") {
            val code = cmd.substring(6, 14).replace(" ", "")
            val known = CODES.firstOrNull { it.startsWith(code) } ?: return "7EC037F1931"
            return frames("7EC", "5904${known}0101B0210018")       // an invented record
        }
        if (cmd.startsWith("19 06 ") && header == "7E4") return "7EC037F1912"
        if (cmd.startsWith("14 ") && header == "7E4") {
            val group = cmd.drop(3).replace(" ", "")
            return if (codes.removeAll { group == "FFFFFF" || it.startsWith(group) }) "7EC0154" else "7EC037F1431"
        }
        if (!cmd.startsWith("22 ") || header.isEmpty()) return "NO DATA"
        val did = cmd.drop(3).replace(" ", "")
        if (did.length > 4) {
            val rx = "%03X".format(header.toInt(16) + 8)
            if (!several) return "${rx}037F2213"
            val all = did.chunked(4).map { d -> d + ((if (header == "7E4") ccu(d) else data(d)) ?: return "${rx}037F2231") }
            return frames(rx, "62" + all.joinToString(""))
        }
        val data = (if (header == "7E4") ccu(did) else data(did)) ?: return "NO DATA"
        val rx = "%03X".format(header.toInt(16) + 8)
        return frames(rx, "62$did$data")
    }

    /** The CCU reuses DID numbers that mean battery modules on the BMS. */
    protected open fun ccu(did: String): String? {
        val amps = (27 + 3 * kotlin.math.sin(tick / 4.0)).toInt()
        return when (did) {
            "B021" -> { tick++; "0071" }
            "B022" -> "%04X".format(amps)
            "B023" -> "%04X".format((14.125 * amps).toInt() + 4)
            "B025" -> "0034"
            "B026" -> "0050"
            "B019" -> "00000000"
            else -> null
        }
    }

    protected open fun data(did: String): String? = when (did) {
        // Drive / regen sweep so every state of the screen can be checked.
        "B043" -> { tick++; "%04X".format(((1000 + 90 * kotlin.math.sin(tick / 6.0)) / 0.025).toInt()) }
        "B042" -> "0648"
        "B402" -> if (parked) "7FFF" else "%04X".format((32767 + 4200 + 900 * kotlin.math.sin(tick / 9.0)).toInt())
        "B046" -> "01FC"
        "B061" -> "24C2"
        "B058" -> "0E8D67"
        "B059" -> "0E8525"
        "B056" -> "8A06"
        "B057" -> "890B"
        "0112" -> "0E"
        "B401" -> "%04X".format(if (parked) 32767 else (32767 + 120 * kotlin.math.sin(tick / 6.0)).toInt())
        "B405" -> "58"
        "B480" -> "01"
        "B024" -> "8B"
        "F194" -> "MIFAMCU520".map { "%02X".format(it.code) }.joinToString("")
        "B045" -> "3FFF"
        "E101" -> "010B08"
        in MAXUS9.modules!!.dids -> MAXUS9.modules!!.dids.indexOf(did).let { "%04X%04X8B8AA0".format(5446 + it % 3, 5442 - it % 4) }
        else -> null
    }

    companion object {
        private val CODES = listOf("1D65012E", "1D831C50", "1FC10328", "1FEF8750",
            "D5631628", "E0014250", "E0024250", "E0054150")

        /** CCU reply to 19 02 FF, as ISO-TP frames. */
        fun codeList(codes: List<String>) = frames("7EC", "5902FF" + codes.joinToString(""))

        private fun frames(rx: String, msg: String): String {
            val size = msg.length / 2
            if (size <= 7) return "%s%02X%s".format(rx, size, msg)
            val rest = msg.drop(12).chunked(14).mapIndexed { i, s -> "%s2%X%s".format(rx, (i + 1) % 16, s.padEnd(14, 'A')) }
            return (listOf("%s1%03X%s".format(rx, size, msg.take(12))) + rest).joinToString("\r")
        }

        /** The 8 codes read at the car on 2026-11-27, rebuilt as frames from the screenshot. */
        const val DTC_CCU = "7EC10235902FF1D6501\r7EC212E1D831C501FC1\r7EC2203281FEF8750D5\r" +
            "7EC23631628E0014250\r7EC24E0024250E00541\r7EC2550AAAAAAAAAAAA"
    }
}

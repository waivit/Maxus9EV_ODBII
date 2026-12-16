package app.maxus9.dash.core

/** A pretend ELM327 + car for demo mode and tests. Nothing here touches Bluetooth. */
open class DemoLink : Link {
    private var out = ""
    private var header = ""
    private var tick = 0
    private var parked = false                  // Diag is used with the car standing still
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
        if (cmd.startsWith("AT")) return "OK"
        if (cmd.startsWith("19 02 ")) {
            parked = true
            val mask = cmd.drop(6).toInt(16)
            if (header == "7E4") return codeList(codes.filter { it.takeLast(2).toInt(16) and mask != 0 })
        }
        if (cmd.startsWith("14 ") && header == "7E4") {
            val group = cmd.drop(3).replace(" ", "")
            return if (codes.removeAll { group == "FFFFFF" || it.startsWith(group) }) "7EC0154" else "7EC037F1431"
        }
        if (!cmd.startsWith("22 ")) return "NO DATA"
        val did = cmd.drop(3).replace(" ", "")
        val data = data(did) ?: return "NO DATA"
        val rx = "%03X".format(header.toInt(16) + 8)
        return frames(rx, "62$did$data")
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
        "E101" -> "010B08"
        in Module.DIDS -> Module.DIDS.indexOf(did).let { "%04X%04X8B8AA0".format(5446 + it % 3, 5442 - it % 4) }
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

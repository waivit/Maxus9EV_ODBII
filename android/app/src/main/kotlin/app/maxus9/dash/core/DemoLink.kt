package app.maxus9.dash.core

/** A pretend ELM327 + car for demo mode and tests. Nothing here touches Bluetooth. */
open class DemoLink : Link {
    private var out = ""
    private var header = ""
    private var tick = 0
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
        if (cmd == "19 02 FF" && header == "7E4") return DTC_CCU
        if (!cmd.startsWith("22 ")) return "NO DATA"
        val did = cmd.drop(3).replace(" ", "")
        val data = data(did) ?: return "NO DATA"
        val rx = "%03X".format(header.toInt(16) + 8)
        return "%s%02X62%s%s".format(rx, 3 + data.length / 2, did, data)
    }

    protected open fun data(did: String): String? = when (did) {
        // Drive / regen sweep so every state of the screen can be checked.
        "B043" -> { tick++; "%04X".format(((1000 + 90 * kotlin.math.sin(tick / 6.0)) / 0.025).toInt()) }
        "B042" -> "0648"
        "B402" -> "%04X".format((32767 + 4200 + 900 * kotlin.math.sin(tick / 9.0)).toInt())
        "B046" -> "01FC"
        "B061" -> "24C2"
        "B058" -> "0E8D67"
        "B059" -> "0E8525"
        "B056" -> "8A06"
        "B057" -> "890B"
        "0112" -> "0E"
        else -> null
    }

    companion object {
        /** The 8 codes read at the car on 2026-11-27, rebuilt as frames from the screenshot. */
        const val DTC_CCU = "7EC10235902FF1D6501\r7EC212E1D831C501FC1\r7EC2203281FEF8750D5\r" +
            "7EC23631628E0014250\r7EC24E0024250E00541\r7EC2550AAAAAAAAAAAA"
    }
}

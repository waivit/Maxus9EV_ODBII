package app.maxus9.dash.core

/**
 * What an ECU stored with one code. [data] is the part after the code and its
 * status. Its layout is not documented, so it is shown as bytes, not decoded.
 */
class FreezeReply(val request: String, val answer: Answer, val nrc: Int?, val data: IntArray, val raw: String)

/** Reads the stored records of one code: 19 04 (snapshot) and 19 06 (extended data). */
class FreezeReader(private val elm: Elm327) {
    fun read(ecu: String, dtc: Dtc): List<FreezeReply> {
        val code = dtc.bytes ?: return emptyList()
        return elm.patiently { listOf(0x04, 0x06).map { one(ecu, it, code) } }
    }

    private fun one(ecu: String, sub: Int, code: String): FreezeReply {
        val req = "19 %02X %s FF".format(sub, code)
        val text = elm.request(ecu, req, 8000)
        val rx = Uds.replyId(ecu)
        val raw = text?.let(SafetyGate::scrubFrames) ?: "[timeout]"
        fun reply(a: Answer, nrc: Int? = null, data: IntArray = IntArray(0)) = FreezeReply(req, a, nrc, data, raw)
        val d = Uds.collect(text.orEmpty()).filter { it.id == rx }.map { it.data }
            .firstOrNull { it[0] == 0x59 || (it.size >= 3 && it[0] == 0x7F && it[1] == 0x19) }
        return when {
            d == null && "BUFFER FULL" in text.orEmpty() -> reply(Answer.TOO_LONG)
            d == null -> reply(if (text.orEmpty().split(' ').any { it.startsWith(rx) }) Answer.INCOMPLETE else Answer.NONE)
            d[0] == 0x7F -> reply(Answer.REFUSED, nrc = d[2])
            // 59, sub-function, three code bytes, status, then the records.
            d.size < 6 || d[1] != sub || "%02X %02X %02X".format(d[2], d[3], d[4]) != code -> reply(Answer.INCOMPLETE)
            else -> reply(Answer.OK, data = d.copyOfRange(6, d.size).also { SafetyGate.scrubVin(it) })
        }
    }
}

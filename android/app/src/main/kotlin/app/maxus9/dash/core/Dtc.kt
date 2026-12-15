package app.maxus9.dash.core

/**
 * One trouble code. [status] is the UDS status byte and [bytes] the three code
 * bytes as sent by the ECU ("1D 65 01"); both are null for plain OBD codes.
 */
class Dtc(val code: String, val status: Int?, val bytes: String? = null) {
    /** False when the only bits set say the ECU has not finished testing. */
    val isProblem get() = status == null || (status and FAILURE_BITS) != 0

    /** Plain words for the failure bits, per ISO 14229-1. */
    fun describe(): String = status?.let { s ->
        BITS.filter { s and it.first != 0 }.joinToString(" · ") { it.second }
            .ifEmpty { "ยังทดสอบไม่เสร็จ" } + " (สถานะ %02X)".format(s)
    } ?: "รหัส OBD มาตรฐาน"

    private companion object {
        // testFailed, failedThisCycle, pending, confirmed, failedSinceClear, warning lamp
        const val FAILURE_BITS = 0xAF
        val BITS = listOf(
            0x80 to "สั่งไฟเตือน", 0x01 to "กำลังเกิดอยู่", 0x02 to "เกิดในรอบนี้",
            0x08 to "ยืนยันแล้ว", 0x04 to "รอยืนยัน", 0x20 to "เคยเกิดตั้งแต่ล้างรหัสครั้งล่าสุด",
        )
    }
}

enum class Answer { OK, REFUSED, INCOMPLETE, NONE }

/** Outcome of one request. [raw] is always kept, above all when nothing decoded. */
class DtcReply(
    val name: String, val ecu: String, val request: String,
    val answer: Answer, val codes: List<Dtc>, val nrc: Int?, val raw: String,
)

class DtcScan(val replies: List<DtcReply>, internal val elm: Elm327, internal val at: Long) {
    private val codes = replies.flatMap { it.codes }
    val problems get() = codes.filter { it.isProblem }.map { it.code }.distinct().size
    val untested get() = codes.filterNot { it.isProblem }.map { it.code }.distinct().size
    val answered get() = replies.any { it.answer != Answer.NONE }
    /** ECUs whose codes are unknown: the scan cannot call these clean. */
    val unread get() = replies.filter { it.ecu != FUNCTIONAL && it.answer != Answer.OK }
    /** ECUs whose whole list was read and that recorded a problem. */
    val clearable get() = replies.filter { r ->
        r.ecu != FUNCTIONAL && r.answer == Answer.OK && r.codes.any { it.isProblem }
    }

    companion object { const val FUNCTIONAL = "7DF" }
}

/** Reads trouble codes, only when asked. Every request is on the read-only list. */
class DtcReader(private val elm: Elm327) {
    fun scan(progress: (String) -> Unit = {}): DtcScan {
        val out = mutableListOf<DtcReply>()
        elm.patiently {
            for ((name, ecu) in ECUS) {
                progress(name)
                out += uds(name, ecu)
            }
            for ((name, mode) in OBD) {
                progress(name)
                out += obd(name, mode)
            }
        }
        return DtcScan(out, elm, elm.now())
    }

    private fun uds(name: String, ecu: String): DtcReply {
        val req = "19 02 FF"
        val text = elm.request(ecu, req, TIMEOUT)
        val rx = "%03X".format(ecu.toInt(16) + 8)
        val m = Uds.collect(text.orEmpty()).firstOrNull {
            it.id == rx && (it.data[0] == 0x59 || (it.data[0] == 0x7F && it.data.getOrNull(1) == 0x19))
        }
        fun reply(a: Answer, codes: List<Dtc> = emptyList(), nrc: Int? = null) =
            DtcReply(name, ecu, req, a, codes, nrc, text ?: "[timeout]")
        val d = m?.data ?: return reply(if (text != null && hasFrame(text, rx)) Answer.INCOMPLETE else Answer.NONE)
        if (d[0] == 0x7F) return if (d.size >= 3) reply(Answer.REFUSED, nrc = d[2]) else reply(Answer.INCOMPLETE)
        if (d.size < 3 || d[1] != 0x02) return reply(Answer.INCOMPLETE)
        val codes = (3..d.size - 4 step 4).map { i ->
            Dtc("${Uds.dtc(d[i], d[i + 1])}-%02X".format(d[i + 2]), d[i + 3],
                "%02X %02X %02X".format(d[i], d[i + 1], d[i + 2]))
        }
        return reply(if ((d.size - 3) % 4 == 0) Answer.OK else Answer.INCOMPLETE, codes)
    }

    private fun obd(name: String, mode: Int): DtcReply {
        val req = "%02X".format(mode)
        val text = elm.request(DtcScan.FUNCTIONAL, req, TIMEOUT)
        val msgs = Uds.collect(text.orEmpty())
        val good = msgs.filter { it.data[0] == mode + 0x40 }
        val refused = msgs.firstOrNull { it.data.size >= 3 && it.data[0] == 0x7F && it.data[1] == mode }
        val codes = good.flatMap { m ->
            val d = m.data
            // CAN replies carry a count after the service byte; accept one without it.
            val start = if (d.size >= 2 && d.size == 2 + 2 * d[1]) 2 else 1
            (start..d.size - 2 step 2).filter { d[it] != 0 || d[it + 1] != 0 }
                .map { Dtc(Uds.dtc(d[it], d[it + 1]), null) }
        }
        val a = when {
            good.isNotEmpty() -> Answer.OK
            refused != null -> Answer.REFUSED
            text != null && hasFrame(text, "7E") -> Answer.INCOMPLETE
            else -> Answer.NONE
        }
        return DtcReply(name, DtcScan.FUNCTIONAL, req, a, codes, refused?.data?.get(2), text ?: "[timeout]")
    }

    private fun hasFrame(text: String, idPrefix: String) =
        text.split(' ').any { t -> t.length >= 5 && t.startsWith(idPrefix) && t.all { it in '0'..'9' || it in 'A'..'F' } }

    companion object {
        private const val TIMEOUT = 8_000L
        val ECUS = listOf("แบตเตอรี่ (BMS)" to "7E5", "มอเตอร์ (IMCU)" to "7E3", "ควบคุมกลาง (CCU)" to "7E4")
        val OBD = listOf("OBD รหัสที่บันทึกไว้" to 0x03, "OBD รหัสที่รอยืนยัน" to 0x07, "OBD รหัสถาวร" to 0x0A)
    }
}

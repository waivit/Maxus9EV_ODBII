package app.maxus9.dash.core

/** Is the fault there now? UNKNOWN = the ECU has not tested it in this cycle. */
enum class Exist(val text: String) { YES("Yes"), NO("No"), UNKNOWN("Unknown") }

/**
 * One trouble code. [status] is the UDS status byte and [bytes] the three code
 * bytes as sent by the ECU ("1D 65 01"); both are null for plain OBD codes.
 */
class Dtc(val code: String, val status: Int?, val bytes: String? = null) {
    /** False when the only bits set say the ECU has not finished testing. */
    val isProblem get() = status == null || (status and FAILURE_BITS) != 0

    /** Failing now, in this or the previous cycle, or asking for a warning lamp. */
    val isRecent get() = isProblem && (status == null || (status and RECENT_BITS) != 0)

    val exist get() = when {
        status == null -> Exist.UNKNOWN
        status and 0x01 != 0 -> Exist.YES               // the latest test failed
        status and 0x40 != 0 -> Exist.UNKNOWN           // not tested in this cycle
        else -> Exist.NO
    }

    /** Sorting key: failing now first, then failed in this cycle, then the rest. */
    val urgency get() = when {
        exist == Exist.YES -> 0
        status != null && status and 0x02 != 0 -> 1
        else -> 2
    }

    companion object {
        // testFailed, failedThisCycle, pending, confirmed, failedSinceClear, warning lamp
        const val FAILURE_BITS = 0xAF
        // testFailed, failedThisCycle, pending, warning lamp
        private const val RECENT_BITS = 0x87
    }
}

/** [TOO_LONG]: the adapter said its buffer overflowed. */
enum class Answer { OK, REFUSED, INCOMPLETE, TOO_LONG, NONE }

/**
 * Outcome of one request. [raw] is always kept, above all when nothing decoded.
 * [announced] is how many codes the ECU said it would send, if the reply was long.
 */
class DtcReply(
    val name: String, val ecu: String, val request: String,
    val answer: Answer, val codes: List<Dtc>, val nrc: Int?, val raw: String,
    val announced: Int? = null,
)

/** The groups of the code table, in the order shown. */
enum class Group(val title: String) { RECENT("Recent"), HISTORY("History"), UNTESTED("Not tested yet") }

/** One line of the code table. The same code from two ECUs makes two lines. */
class DtcRow(val no: Int, val group: Group, val reply: DtcReply, val dtc: Dtc) {
    /** "Motor (IMCU)" -> "IMCU"; the plain OBD requests name no ECU. */
    val ecu get() = if ('(' in reply.name) reply.name.substringAfter('(').substringBefore(')') else "OBD"
}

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

    /** Every code, grouped, most urgent first, numbered from 1 across the groups. */
    fun rows(): List<DtcRow> = replies.flatMap { r -> r.codes.map { r to it } }
        .map { (r, c) -> Triple(if (c.isRecent) Group.RECENT else if (c.isProblem) Group.HISTORY else Group.UNTESTED, r, c) }
        .sortedWith(compareBy({ it.first }, { it.third.urgency }))
        .mapIndexed { i, (g, r, c) -> DtcRow(i + 1, g, r, c) }

    companion object { const val FUNCTIONAL = "7DF" }
}

/** Reads trouble codes, only when asked. Every request is on the read-only list. */
class DtcReader(private val elm: Elm327) {
    fun scan(progress: (String) -> Unit = {}): DtcScan {
        val out = mutableListOf<DtcReply>()
        elm.patiently {
            for ((name, ecu) in ECUS) {
                progress(name)
                val r = uds(name, ecu)
                out += r
                // The ECU may still be sending what the adapter dropped, and that
                // would spoil the next reply. Seen at the car on 2026-12-16.
                if (r.answer == Answer.INCOMPLETE || r.answer == Answer.TOO_LONG) elm.pause(DRAIN)
            }
            for ((name, mode) in OBD) {
                progress(name)
                out += obd(name, mode)
            }
        }
        return DtcScan(out, elm, elm.now())
    }

    private fun uds(name: String, ecu: String): DtcReply {
        // Only codes with a failure bit. Mask FF also returns every code not tested
        // yet (IMCU: 265), far more than the adapter can hold.
        val req = "19 02 %02X".format(Dtc.FAILURE_BITS)
        val text = elm.request(ecu, req, TIMEOUT)
        val rx = Uds.replyId(ecu)
        val m = Uds.collect(text.orEmpty()).firstOrNull {
            it.id == rx && (it.data[0] == 0x59 || (it.data[0] == 0x7F && it.data.getOrNull(1) == 0x19))
        }
        fun reply(a: Answer, codes: List<Dtc> = emptyList(), nrc: Int? = null) =
            DtcReply(name, ecu, req, a, codes, nrc, text ?: "[timeout]", announced(text.orEmpty(), rx))
        val d = m?.data ?: return reply(when {
            text == null || !hasFrame(text, rx) -> Answer.NONE
            "BUFFER FULL" in text -> Answer.TOO_LONG
            else -> Answer.INCOMPLETE
        })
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

    /** Code count from the first frame of a long reply: "7EB 1427 59 02 FF ..." -> 265. */
    private fun announced(text: String, rx: String): Int? =
        text.split(' ').firstOrNull { it.length >= 11 && it.startsWith(rx + "1") && it.startsWith("5902", 7) }
            ?.substring(4, 7)?.toIntOrNull(16)?.let { (it - 3) / 4 }

    private fun hasFrame(text: String, idPrefix: String) =
        text.split(' ').any { t -> t.length >= 5 && t.startsWith(idPrefix) && t.all { it in '0'..'9' || it in 'A'..'F' } }

    companion object {
        private const val TIMEOUT = 8_000L
        private const val DRAIN = 3_000L
        val ECUS = listOf("Battery (BMS)" to "7E5", "Motor (IMCU)" to "7E3", "Charger and DC-DC (CCU)" to "7E4")
        val OBD = listOf("OBD stored codes" to 0x03, "OBD pending codes" to 0x07, "OBD permanent codes" to 0x0A)
    }
}

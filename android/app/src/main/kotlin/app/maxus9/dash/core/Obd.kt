package app.maxus9.dash.core

import org.json.JSONArray
import org.json.JSONObject

/*
 * Standard OBD (SAE J1979, service 01): the questions every car with OBD must
 * understand, with a meaning fixed by the standard. Read only: service 01 and 09 0A
 * (the name of the ECU), through [Elm327.request] and so through [SafetyGate].
 * CAN with 11-bit addresses only, the protocol the app sets. Formulas: note 21.
 */

/** One PID the app can turn into a value. [decode] gets the bytes after "41 pid". */
class StdPid(val pid: Int, val name: String, val unit: String, val bytes: Int, val decode: (IntArray) -> String)

object Obd {
    private fun pct(a: Int) = "%.0f".format(java.util.Locale.US, a * 100 / 255.0)
    private fun word(d: IntArray) = (d[0] shl 8) or d[1]
    private fun temp(d: IntArray) = "${d[0] - 40}"

    private val FUELS = mapOf(1 to "petrol", 4 to "diesel", 8 to "electric")

    /** The first set: what can matter in an electric car, and the usual basics. */
    val KNOWN: Map<Int, StdPid> = listOf(
        StdPid(0x01, "Warning lamp, codes", "", 4) { d -> (if (d[0] and 0x80 != 0) "lamp on" else "lamp off") + " · ${d[0] and 0x7F} codes" },
        StdPid(0x04, "Load", "%", 1) { pct(it[0]) },
        StdPid(0x05, "Coolant", "°C", 1, ::temp),
        StdPid(0x0C, "Engine or motor speed", "rpm", 2) { "%.0f".format(java.util.Locale.US, word(it) / 4.0) },
        StdPid(0x0D, "Speed", "km/h", 1) { "${it[0]}" },
        StdPid(0x0F, "Intake air", "°C", 1, ::temp),
        StdPid(0x11, "Throttle", "%", 1) { pct(it[0]) },
        StdPid(0x1C, "OBD standard", "", 1) { "type ${it[0]}" },
        StdPid(0x1F, "Time since start", "s", 2) { "${word(it)}" },
        StdPid(0x21, "Distance with the lamp on", "km", 2) { "${word(it)}" },
        StdPid(0x2F, "Fuel level", "%", 1) { pct(it[0]) },
        StdPid(0x31, "Distance since codes were cleared", "km", 2) { "${word(it)}" },
        StdPid(0x33, "Air pressure", "kPa", 1) { "${it[0]}" },
        StdPid(0x42, "Control module voltage", "V", 2) { "%.3f".format(java.util.Locale.US, word(it) / 1000.0) },
        StdPid(0x46, "Outside air", "°C", 1, ::temp),
        StdPid(0x49, "Accelerator pedal D", "%", 1) { pct(it[0]) },
        StdPid(0x4A, "Accelerator pedal E", "%", 1) { pct(it[0]) },
        StdPid(0x4D, "Time with the lamp on", "min", 2) { "${word(it)}" },
        StdPid(0x4E, "Time since codes were cleared", "min", 2) { "${word(it)}" },
        StdPid(0x51, "Fuel type", "", 1) { FUELS[it[0]] ?: "type ${it[0]}" },
        StdPid(0x5B, "Hybrid or EV battery remaining", "%", 1) { pct(it[0]) },
        StdPid(0x5C, "Oil", "°C", 1, ::temp),
        StdPid(0xA6, "Odometer", "km", 4) { d ->
            "%.1f".format(java.util.Locale.US, ((d[0].toLong() shl 24) or (d[1].toLong() shl 16) or (d[2].toLong() shl 8) or d[3].toLong()) / 10.0)
        },
    ).associateBy { it.pid }

    /** PIDs that only say which others exist: 00, 20, 40 … E0. */
    fun isMap(pid: Int) = pid % 0x20 == 0

    /** The PIDs a "which are supported" reply for [base] names: bit 7 of the first byte is base + 1. */
    fun supported(base: Int, d: IntArray): List<Int> =
        (0 until minOf(32, 8 * d.size)).filter { i -> d[i / 8] and (0x80 shr (i % 8)) != 0 }.map { base + 1 + it }

    /** Value text with its unit, or null if the reply is too short. */
    fun text(pid: Int, d: IntArray): String? {
        val p = KNOWN[pid] ?: return null
        if (d.size < p.bytes) return null
        return p.decode(d).let { if (p.unit.isEmpty()) it else "$it ${p.unit}" }
    }

    fun hex(d: IntArray) = d.joinToString(" ") { "%02X".format(it) }

    /** Replies to "01 pid" by the ECU that sent them: the bytes after "41 pid". */
    fun replies(raw: String?, pid: Int): Map<String, IntArray> =
        Uds.collect(raw.orEmpty()).filter { it.data.size >= 2 && it.data[0] == 0x41 && it.data[1] == pid }
            .associate { it.id to it.data.copyOfRange(2, it.data.size) }
}

/** What one ECU answered. [reply] is its address, 7E8 for example. */
class StdEcu(val reply: String, val name: String, val supported: List<Int>, val values: Map<Int, IntArray>) {
    /** Where to ask it alone, or null if it answers outside 7E8 to 7EF. */
    val ask get() = reply.toIntOrNull(16)?.takeIf { it in 0x7E8..0x7EF }?.let { "%03X".format(it - 8) }
}

/**
 * Finds which ECUs answer standard OBD and asks each of them for every PID it says it
 * has, once. Under a minute and a few dozen requests.
 */
class StdCheck(private val elm: Elm327, private val out: KitLog) {
    fun run(step: (String) -> Unit = {}): List<StdEcu> {
        val maps = LinkedHashMap<String, MutableList<Int>>()
        // Everyone at once, waiting long enough for the slow ones.
        elm.patiently {
            var base = 0
            while (base <= 0xE0) {
                step("Asking which standard values exist: ${"%02X".format(base)}…")
                val got = Obd.replies(elm.request(DtcScan.FUNCTIONAL, "01 %02X".format(base), TIMEOUT), base)
                for ((ecu, d) in got) maps.getOrPut(ecu) { mutableListOf() } += Obd.supported(base, d)
                // The last bit says whether the next group exists.
                if (got.values.none { Obd.supported(base, it).contains(base + 0x20) }) break
                base += 0x20
            }
        }
        val result = maps.entries.sortedBy { it.key }.map { (reply, all) ->
            val wanted = all.filterNot(Obd::isMap).distinct().sorted().take(MAX_PIDS)
            val ask = StdEcu(reply, "", emptyList(), emptyMap()).ask
            if (ask == null) return@map StdEcu(reply, "", all, emptyMap())
            step("$reply: its name…")
            val name = name(ask, reply)
            val values = LinkedHashMap<Int, IntArray>()
            for (pid in wanted) {
                step("$reply: ${Obd.KNOWN[pid]?.name ?: "PID %02X".format(pid)}…")
                Obd.replies(elm.request(ask, "01 %02X".format(pid)), pid)[reply]?.let { d ->
                    values[pid] = d
                    out.mark("obd", "ecu" to reply, "pid" to "%02X".format(pid), "name" to Obd.KNOWN[pid]?.name,
                        "value" to Obd.text(pid, d), "raw" to Obd.hex(d))
                }
            }
            StdEcu(reply, name, all, values)
        }
        out.mark("obdresult", "ecus" to JSONObject(result.associate { e ->
            e.reply to JSONObject().put("name", e.name).put("supported", JSONArray(e.supported.map { "%02X".format(it) }))
                .put("answered", e.values.size)
        } as Map<*, *>))
        return result
    }

    /** Service 09, info type 0A: the ECU's name as text. Never 09 02, the VIN. */
    private fun name(ask: String, reply: String): String {
        val m = Uds.collect(elm.request(ask, "09 0A").orEmpty())
            .firstOrNull { it.id == reply && it.data.size > 3 && it.data[0] == 0x49 && it.data[1] == 0x0A } ?: return ""
        val d = m.data.copyOfRange(3, m.data.size)
        SafetyGate.scrubVin(d)
        return d.filter { it in 0x20..0x7E }.map { it.toChar() }.joinToString("").trim()
    }

    companion object {
        private const val TIMEOUT = 8_000L
        /** No ECU is asked for more than this many PIDs. */
        const val MAX_PIDS = 64
    }
}

/** Reads standard PIDs again and again while the page is open, every [EVERY] ms. */
class StdWatch(chosen: List<Pair<String, Int>>) : Watcher {
    init { require(chosen.size in 1..MAX && chosen.all { (ecu, pid) -> ecu.matches(Regex("7E[0-7]")) && !Obd.isMap(pid) }) { "1 to $MAX PIDs" } }

    class Item(val ecu: String, val pid: Int) {
        @Volatile var data: IntArray? = null; internal set
    }

    val items = chosen.map { (e, p) -> Item(e, p) }
    override val every = EVERY

    override fun round(elm: Elm327): Int {
        var answered = 0
        for (it in items) {
            val d = Obd.replies(elm.request(it.ecu, "01 %02X".format(it.pid)), it.pid)[Uds.replyId(it.ecu)] ?: continue
            it.data = d
            answered++
        }
        return answered
    }

    companion object {
        const val MAX = 8
        const val EVERY = 2_000L

        /** The values worth reading again: known ones that answered, the first [MAX]. */
        fun of(ecus: List<StdEcu>): List<Pair<String, Int>> = ecus.flatMap { e ->
            val ask = e.ask ?: return@flatMap emptyList()
            e.values.keys.filter { it in Obd.KNOWN }.map { ask to it }
        }.take(MAX)
    }
}

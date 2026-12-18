package app.maxus9.dash.core

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/*
 * Collects raw answers in the car so that they can be worked out at a desk. Nothing
 * here writes to the car: only service 22 on 7E0 to 7E7, through [Elm327.request]
 * and so through [SafetyGate]. The file format is in docs/field-kit.md.
 */

/**
 * The file of one run: one JSON object per line, so a file that was cut off is still
 * readable up to there. It gets every command of the link through [tap].
 */
class KitLog(private val wall: () -> Long = System::currentTimeMillis, private val write: (String) -> Unit) {
    private var ecu = ""
    var lines = 0; private set
    /** While exploring, "there is no such DID" is only counted, or the file would be mostly that. */
    @Volatile var quiet = false

    @Synchronized fun mark(type: String, vararg facts: Pair<String, Any?>) {
        val o = JSONObject().put("t", wall()).put("type", type)
        for ((k, v) in facts) o.put(k, v ?: JSONObject.NULL)
        write(o.toString())
        lines++
    }

    /** [line] is what [Elm327] logs: "command -> reply", with VIN-like data already masked. */
    fun tap(line: String) {
        val at = line.indexOf(" -> ")
        if (at < 0) { mark("note", "text" to line); return }
        val cmd = line.substring(0, at); val raw = line.substring(at + 4)
        if (cmd.startsWith("ATSH ")) { ecu = cmd.drop(5); return }
        // Read properly: the same digits can also stand inside a real value.
        if (quiet && (raw == "NO DATA" || Uds.parse22(raw)?.nrc in setOf(0x11, 0x12, 0x31))) return
        if (cmd.startsWith("AT")) mark("adapter", "cmd" to cmd, "raw" to raw)
        else mark("read", "ecu" to ecu, "cmd" to cmd, "raw" to raw)
    }
}

/** An address worth recording although nobody is sure what it means. */
class Extra(val ecu: String, val did: String, val about: String)

private fun ask22(did: String) = "22 ${did.take(2)} ${did.drop(2)}"

/** Null = the ECU said nothing at all. Otherwise its reply, which may be a refusal. */
private fun Elm327.answer(ecu: String, did: String): UdsResult? =
    request(ecu, ask22(did))?.let { text ->
        Uds.collect(text).firstOrNull { it.id == Uds.replyId(ecu) }?.let { Uds.parse22(text) }
    }

/** Names only: never the VIN (F190) or the serial number (F18C). */
private val NAMES = listOf("F197", "F194", "F187", "F195")

/** An ECU may ignore the one question and answer the next, so one silence proves nothing. */
private fun Elm327.alive(ecu: String, car: CarProfile): Boolean =
    (NAMES.take(2) + Pid.values().mapNotNull { car[it] }.filter { it.ecu == ecu }.take(1).map { it.did }).any { answer(ecu, it) != null }

/** Printable part of a name, with anything VIN-like masked. */
private fun text(d: IntArray): String {
    SafetyGate.scrubVin(d)
    return d.filter { it in 0x20..0x7E }.map { it.toChar() }.joinToString("").trim()
}

/** What [QuickCheck] concludes, and so what to do next. [NO_ADAPTER] is decided before it can start. */
enum class Verdict { NO_ADAPTER, SILENT, OTHER_CAR, PARTLY, COMPLETE }

class CheckResult(
    val verdict: Verdict,
    /** ECU to its name, "" if it answers but gives none. */
    val ecus: Map<String, String>,
    val good: List<Pid>, val missing: List<Pid>, val extras: Int,
    /** What the adapter found when the usual protocol was silent, or "". */
    val protocol: String,
    /** ECU to how many DIDs were asked in one request, and whether all came back. H18. */
    val several: Map<String, List<Pair<Int, Boolean>>> = emptyMap(),
)

/** A few minutes are enough to know where things stand: the adapter, the protocol, the ECUs, the values. */
class QuickCheck(private val elm: Elm327, private val car: CarProfile, private val out: KitLog) {
    fun run(step: (String) -> Unit = {}): CheckResult {
        step("Asking the adapter…")
        for (c in listOf("ATI", "ATRV", "ATDPN")) elm.command(c)
        val ecus = LinkedHashMap<String, String>()
        for (e in ECUS) {
            step("Looking for systems: $e…")
            if (!elm.alive(e, car)) continue
            ecus[e] = NAMES.firstNotNullOfOrNull { did ->
                elm.answer(e, did)?.takeIf { it.did == did }?.let { text(it.data) }?.ifEmpty { null }
            }.orEmpty()
        }
        var protocol = ""
        if (ecus.isEmpty()) protocol = search(step)
        val good = mutableListOf<Pid>(); val missing = mutableListOf<Pid>()
        var extras = 0
        val same = if (ecus.isEmpty()) null else car.recognises(elm)
        if (ecus.isNotEmpty()) {
            for (p in Pid.values()) {
                val at = car[p] ?: continue
                step("Reading ${p.name}…")
                val d = elm.read22(at.ecu, at.did)
                if (d != null) sizes.getOrPut(at.ecu) { LinkedHashMap() }[at.did] = d.size
                val v = d?.let(at::decode)
                out.mark("value", "name" to p.name, "ecu" to at.ecu, "did" to at.did, "value" to v)
                (if (v == null) missing else good).add(p)
            }
            for (m in car.modules?.dids.orEmpty()) elm.answer(car.modules!!.ecu, m)
            for (x in car.extras) {
                step("Reading ${x.ecu} ${x.did}…")
                if (elm.answer(x.ecu, x.did)?.did == x.did) extras++
            }
        }
        val several = if (ecus.isEmpty() || same == false) emptyMap() else several(step)
        val verdict = when {
            ecus.isEmpty() -> Verdict.SILENT
            same == false || same == null && good.isEmpty() -> Verdict.OTHER_CAR
            missing.isEmpty() -> Verdict.COMPLETE
            else -> Verdict.PARTLY
        }
        out.mark("result", "verdict" to verdict.name, "ecus" to JSONObject(ecus as Map<*, *>), "named" to same,
            "good" to good.joinToString(" "), "missing" to missing.joinToString(" "), "extras" to extras, "protocol" to protocol)
        return CheckResult(verdict, ecus, good, missing, extras, protocol, several)
    }

    /** Length of each value that answered when asked alone, by ECU and DID. */
    private val sizes = LinkedHashMap<String, LinkedHashMap<String, Int>>()

    /**
     * Asks each ECU for 2 and then 3 of its values in one request (H18). If the car takes
     * that, a later version can read the dashboard with fewer requests. Reads only.
     */
    private fun several(step: (String) -> Unit): Map<String, List<Pair<Int, Boolean>>> {
        val result = LinkedHashMap<String, List<Pair<Int, Boolean>>>()
        for ((ecu, known) in sizes) {
            val dids = known.entries.filterNot { it.key.startsWith("F1") }.map { it.key to it.value }
            val tries = SEVERAL.filter { it <= dids.size }.map { n ->
                step("Several values in one request: $ecu, $n…")
                val ask = dids.take(n)
                val text = elm.request(ecu, "22 " + ask.joinToString(" ") { "${it.first.take(2)} ${it.first.drop(2)}" })
                val got = text?.let { Uds.parseMany(it, ask) }
                out.mark("several", "ecu" to ecu, "dids" to ask.joinToString(" ") { it.first }, "n" to n, "answered" to (got != null))
                n to (got != null)
            }
            if (tries.isNotEmpty()) result[ecu] = tries
        }
        return result
    }

    /** The adapter tries every protocol with the one question every car with OBD must answer. */
    private fun search(step: (String) -> Unit): String {
        step("Silent · letting the adapter look for another protocol…")
        elm.command("ATSP0")
        val reply = elm.request(DtcScan.FUNCTIONAL, "01 00", 15_000)
        val found = elm.command("ATDPN").orEmpty()
        elm.command("ATSP6")                       // what the rest of the app expects
        return if (reply != null && Regex("41 ?00").containsMatchIn(reply)) found else ""
    }

    companion object {
        val ECUS = (0..7).map { "7E$it" }
        /** 3 DIDs make 7 bytes, all one CAN frame can carry. [SafetyGate] refuses more. */
        private val SEVERAL = listOf(2, 3)
    }
}

/** Why [Explorer] came back. */
enum class Pause { FINISHED, STOPPED, MOVING, TIME, SILENT }

/** Tells the app whether the car stands still. Null = it cannot be read. */
class Standstill(private val elm: Elm327, private val car: CarProfile, private val sameCar: Boolean) {
    fun check(): Boolean? {
        if (!sameCar) return null                  // the address would mean something else
        val p = listOf(Pid.SPEED, Pid.MOTOR_RPM).firstOrNull { car.has(it) } ?: return null
        val at = car[p] ?: return null
        val v = elm.read22(at.ecu, at.did)?.let(at::decode) ?: return null
        return abs(v) <= if (p == Pid.SPEED) 0.5 else 5.0
    }
}

/**
 * Asks one ECU after the other for every DID and notes which exist. The likely ranges
 * come first. [done] holds the finished blocks, so a later run goes on where this stopped.
 */
class Explorer(
    private val elm: Elm327, private val car: CarProfile, private val out: KitLog,
    private val still: Standstill, private val done: Set<String>, private val stop: AtomicBoolean,
    private val save: (block: String, found: List<String>) -> Unit,
) {
    var found = 0; private set
    var blocks = 0; private set

    fun run(step: (String) -> Unit = {}): Pause {
        val end = elm.now() + WITHOUT_SPEED
        out.quiet = true
        try {
            val ecus = QuickCheck.ECUS.filter { elm.alive(it, car) }
            if (ecus.isEmpty()) return finish(Pause.SILENT)
            val plan = plan(ecus)
            val todo = plan.filter { it.id !in done }
            out.mark("plan", "ecus" to ecus.joinToString(" "), "blocks" to plan.size, "done" to plan.size - todo.size)
            for (b in todo) {
                // Between two blocks, about every 5 seconds.
                when (still.check()) {
                    false -> return finish(Pause.MOVING)
                    null -> if (elm.now() > end) return finish(Pause.TIME)
                    true -> Unit
                }
                val likely = plan.count { it.likely }
                val ready = plan.count { it.likely && it.id in done } + blocks
                step("${b.ecu} ${b.name} · $found found" + if (b.likely) " · likely part $ready of $likely" else " · the rest, stop whenever you like")
                if (!block(b)) return finish(if (stop.get()) Pause.STOPPED else Pause.SILENT)
            }
            return finish(Pause.FINISHED)
        } finally { out.quiet = false }
    }

    private fun finish(p: Pause) = p.also { out.mark("pause", "why" to p.name, "blocks" to blocks, "found" to found) }

    /** False when it was stopped or the ECU went silent. Then the block is asked again next time. */
    private fun block(b: Block): Boolean {
        val here = mutableListOf<String>()
        var silent = 0
        for (n in b.from until b.from + SIZE) {
            if (stop.get()) return false
            val did = "%04X".format(n)
            val r = elm.answer(b.ecu, did)
            if (r == null) {
                // Some DIDs never answer. A whole row of them means the car went to sleep.
                if (++silent % SILENT_ROW == 0 && !elm.alive(b.ecu, car)) return false
                continue
            }
            silent = 0
            if (r.did == did) here += "${b.ecu} $did ${r.data.size} ${first(r.data)}"
        }
        found += here.size
        blocks++
        // "DID:bytes:hex", so the shared file holds the list, not only the count.
        out.mark("block", "id" to b.id, "found" to here.size,
            "dids" to JSONArray(here.map { it.split(' ').drop(1).joinToString(":") }))
        save(b.id, here)
        return true
    }

    /** The first bytes of a reply as hex, with anything VIN-like masked first. */
    private fun first(d: IntArray): String {
        val c = d.copyOf()
        SafetyGate.scrubVin(c)
        return c.take(FIRST).joinToString("") { "%02X".format(it) }
    }

    class Block(val ecu: String, val from: Int, val likely: Boolean) {
        val id get() = "$ecu:%04X".format(from)
        val name get() = "%04X–%04X".format(from, from + SIZE - 1)
    }

    /** Where this car is known to keep values, where cars usually do, then everything else. */
    internal fun plan(ecus: List<String>): List<Block> {
        val known = (Pid.values().mapNotNull { car[it] }.map { it.ecu to it.did } + car.extras.map { it.ecu to it.did } +
            car.modules?.let { m -> m.dids.map { m.ecu to it } }.orEmpty()).map { (e, d) -> e to d.take(2).toInt(16) }.toSet()
        val usual = USUAL + known.map { it.second }
        fun blocks(highs: List<Int>, likely: Boolean) = highs.flatMap { h -> ecus.flatMap { e ->
            (0 until 256 step SIZE).map { Block(e, (h shl 8) + it, likely) } } }
        // F0 to FF is identification: VIN, serial numbers, keys. Never swept.
        val all = (0x00..0xEF).toList()
        val first = blocks(usual.distinct().filter { it in all }, true).sortedByDescending { (it.ecu to (it.from shr 8)) in known }
        return first + blocks(all - usual.toSet(), false)
    }

    companion object {
        const val SIZE = 64
        const val WITHOUT_SPEED = 300_000L
        /** Bytes of each reply kept for the list on the screen. */
        const val FIRST = 8
        private const val SILENT_ROW = 8
        private val USUAL = listOf(0x11, 0x14, 0x20, 0x10, 0x12, 0x13, 0x21, 0x22, 0x23, 0x01, 0x02, 0x03, 0x05)
    }
}

/**
 * Runs beside the live values: the live reading lands in the file by itself, this adds a
 * few of the uncertain addresses and of those [Explorer] found, in turn.
 */
class DriveLog(private val car: CarProfile, found: List<String>) {
    private val shown = Pid.values().mapNotNull { car[it] }.map { it.ecu to it.did }.toSet()
    /** Long replies would hold up the live values. */
    private val list = (car.extras.map { it.ecu to it.did } + found.mapNotNull { f ->
        Found.parse(f)?.takeIf { it.bytes <= 4 }?.let { it.ecu to it.did }
    }).distinct().filter { it !in shown }
    private val slow = shown.toList()
    private var next = 0
    private var nextSlow = 0

    val size get() = list.size

    fun round(elm: Elm327) {
        if (list.isNotEmpty()) repeat(minOf(PER_ROUND, list.size)) {
            val (ecu, did) = list[next++ % list.size]
            elm.request(ecu, ask22(did))
        }
        // The page on the screen does not read every value of the profile.
        if (slow.isNotEmpty()) { val (ecu, did) = slow[nextSlow++ % slow.size]; elm.request(ecu, ask22(did)) }
    }

    private companion object { const val PER_ROUND = 4 }
}

/**
 * One line of the list [Explorer] keeps: "ECU DID bytes hex". Lines from 0.11.0 and
 * 0.12.0 have no hex.
 */
class Found(val ecu: String, val did: String, val bytes: Int, val hex: String) {
    companion object {
        private val ECU = Regex("7E[0-7]")
        private val DID = Regex("[0-9A-F]{4}")
        private val HEX = Regex("[0-9A-F*]*")

        fun parse(line: String): Found? {
            val p = line.split(' ')
            if (p.size !in 3..4 || !ECU.matches(p[0]) || !DID.matches(p[1])) return null
            val bytes = p[2].toIntOrNull()?.takeIf { it > 0 } ?: return null
            val hex = p.getOrNull(3).orEmpty().takeIf { HEX.matches(it) } ?: return null
            return Found(p[0], p[1], bytes, hex)
        }
    }
}

/**
 * Reads a few of the DIDs [Explorer] found, once a second, so they can be compared with
 * the dash while something changes. Only service 22, only found DIDs, never F0xx-FFxx.
 * The worker calls [round]; the screen reads [items].
 */
/** Something the session reads instead of the live values, every [every] ms. */
interface Watcher {
    val every: Long
    /** Asks once. Returns how many answered. */
    fun round(elm: Elm327): Int
}

class Watch(chosen: List<Found>) : Watcher {
    init { require(chosen.size in 1..MAX && chosen.none { it.did.startsWith("F") }) { "watch 1 to $MAX found values" } }

    /** What the screen shows of one DID. Replaced as a whole, so the screen never sees half of it. */
    class Seen(val data: IntArray?, val low: Long?, val high: Long?, val changes: Int, val changedAt: Long)

    class Item(val found: Found) {
        @Volatile var seen = Seen(null, null, null, 0, 0); internal set
    }

    val items = chosen.map(::Item)
    override val every = EVERY

    /** Asks each DID once. Returns how many answered. */
    override fun round(elm: Elm327): Int {
        var answered = 0
        for (it in items) {
            val f = it.found
            val r = elm.request(f.ecu, "22 ${f.did.take(2)} ${f.did.drop(2)}")?.let(Uds::parse22)
            val d = r?.takeIf { x -> x.did == f.did && x.nrc == null }?.data ?: continue
            answered++
            val old = it.seen
            val n = unsigned(d)
            val changed = old.data != null && !old.data.contentEquals(d)
            it.seen = Seen(d,
                n?.let { v -> minOf(v, old.low ?: v) }, n?.let { v -> maxOf(v, old.high ?: v) },
                old.changes + if (changed) 1 else 0, if (changed) elm.now() else old.changedAt)
        }
        return answered
    }

    companion object {
        const val MAX = 4
        const val EVERY = 1_000L

        /** Big-endian, for 1 to 4 bytes. Null for longer replies. */
        fun unsigned(d: IntArray): Long? = if (d.size !in 1..4) null else d.fold(0L) { a, b -> (a shl 8) or b.toLong() }

        fun signed(d: IntArray): Long? = unsigned(d)?.let { v -> val bits = 8 * d.size; if (v >= 1L shl (bits - 1)) v - (1L shl bits) else v }
    }
}

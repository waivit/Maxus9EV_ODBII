package app.maxus9.dash.core

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Where one car keeps one value, and how the bytes become a number. */
class Spec(
    val ecu: String, val did: String, val bytes: Int,
    val scale: Double, val offset: Double, val min: Double, val max: Double,
    /** The byte after the value is a cell number. */
    private val cellNumber: Boolean,
    /** Names for the values 0, 1, 2…, or empty. */
    val labels: List<String>,
    /** Checked in the car. Otherwise only a likely meaning. */
    val confirmed: Boolean, val source: String,
) {
    /** Null when the reply is short or outside the physical range. */
    fun decode(d: IntArray): Double? {
        if (d.size < bytes) return null
        var raw = 0L
        for (i in 0 until bytes) raw = (raw shl 8) or d[i].toLong()
        return (raw * scale + offset).takeIf { it in min..max }
    }

    fun cell(d: IntArray): Int? = if (cellNumber) d.getOrNull(bytes) else null
}

class Ecu(val id: String, val name: String, val about: String)

/** One DID per battery module: two voltages of 2 bytes, then two temperatures of 1 byte. */
class Modules(
    val ecu: String, val dids: List<String>, private val volts: Line, private val temps: Line, val confirmed: Boolean,
) {
    class Line(scale: Double, private val offset: Double, private val min: Double, private val max: Double) {
        // 1 / 0.0005 is exactly 2000, while 0.0005 itself is not exact and would round half a mV the wrong way.
        private val per = 1 / scale
        fun at(raw: Int) = (raw / per + offset).takeIf { it in min..max }
    }

    fun decode(d: IntArray): Module? {
        if (d.size < 6) return null
        fun volt(i: Int) = volts.at((d[i] shl 8) or d[i + 1])
        return Module(volt(0) ?: return null, volt(2) ?: return null, temps.at(d[4]) ?: return null, temps.at(d[5]) ?: return null)
    }
}

/** Raw charge to the number on the dash: scale x raw + offset, compared with a dash from..to. */
class DashFit(val scale: Double, val offset: Double, val from: Double, val to: Double)

/**
 * Everything the app knows about one car: which ECUs to ask, where the values are
 * and what trouble codes mean. Data only, read from assets/cars (docs/car-profiles.md).
 *
 * A profile can only make the app read. It names DIDs for service 22 on 7E0 to 7E7,
 * never the VIN, and every request still passes [SafetyGate]. It cannot allow
 * clearing codes: [DtcClearer.allowed] decides that.
 */
class CarProfile private constructor(
    val id: String, val name: String, val also: String,
    val ecus: List<Ecu>, private val specs: Map<Pid, Spec>, val modules: Modules?, val dashFit: DashFit?,
    /** Null for a [generic] profile: it cannot recognise any model. */
    private val identEcu: String?, private val identDid: String?, private val identText: String?,
    val codeSource: String, private val meanings: Map<String, String>,
    /** Nothing in it was checked in a car yet. The screen says so on every page. */
    val trial: Boolean,
    /** Addresses the field kit records although their meaning is open. */
    val extras: List<Extra>,
    /** "Other car": no values and no model, only the field kit and the scan. */
    val generic: Boolean = false,
) {
    operator fun get(p: Pid): Spec? = specs[p]

    /** The voltage at the OBD plug comes from the adapter, so every car has it. */
    fun has(vararg pids: Pid) = pids.all { it == Pid.OBD_12V || it in specs }

    fun count(confirmed: Boolean) = specs.values.count { it.confirmed == confirmed }

    /** Looked up by ECU and code: the same code means something else in another ECU. */
    fun meaning(ecu: String, code: String): String? = meanings["$ecu $code"]

    /** Null = the car did not answer. */
    fun recognises(elm: Elm327): Boolean? {
        val ecu = identEcu ?: return null
        return elm.read22(ecu, identDid!!)?.let { d -> identText!! in d.map { it.toChar() }.joinToString("") }
    }

    companion object {
        private const val FORMAT = 1
        private val ID = Regex("[a-z0-9]{2,20}")
        private val ECU = Regex("7E[0-7]")             // replies on id + 8, see [Uds.replyId]
        private val DID = Regex("[0-9A-F]{4}")
        private val CODE = Regex("7E[0-7] [PCBU][0-3][0-9A-F]{3}(-[0-9A-F]{2})?")

        /** Throws [IllegalArgumentException] for anything that is not a complete, safe profile. */
        fun parse(text: String): CarProfile = try { read(JSONObject(text)) }
            catch (e: JSONException) { throw IllegalArgumentException("not a car profile: ${e.message}", e) }

        private fun read(o: JSONObject): CarProfile {
            require(o.getInt("format") == FORMAT) { "unknown format" }
            val id = o.getString("id").also { require(ID.matches(it)) { "bad id $it" } }
            val ecus = o.getJSONArray("ecus").objects().map { Ecu(ecu(it), it.getString("name"), it.getString("about")) }
            require(ecus.isNotEmpty() && ecus.distinctBy { it.id }.size == ecus.size) { "bad list of ECUs" }
            val generic = o.optBoolean("generic")
            if (generic) {
                // A car nobody described yet: nothing that could be mistaken for a known value.
                for (k in listOf("values", "identify", "modules", "dashSoc", "codes", "extras"))
                    require(!o.has(k)) { "a generic profile has no $k" }
                return CarProfile(id, o.getString("name"), o.optString("also"), ecus, emptyMap(), null, null,
                    null, null, null, "", emptyMap(), false, emptyList(), true)
            }
            val values = o.getJSONObject("values")
            val specs = values.keys().asSequence().associate { key ->
                val pid = Pid.values().firstOrNull { it.name == key && it != Pid.OBD_12V }
                requireNotNull(pid) { "unknown value $key" } to spec(key, values.getJSONObject(key))
            }
            // Without these there is nothing to show on the first page and no trip.
            for (p in listOf(Pid.CURRENT, Pid.PACK_V, Pid.SOC)) require(p in specs) { "$p is missing" }
            val ident = o.getJSONObject("identify")
            val codes = o.optJSONObject("codes")
            val meanings = codes?.getJSONObject("meanings")?.let { m -> m.keys().asSequence().associateWith { m.getString(it) } }.orEmpty()
            for (k in meanings.keys) require(CODE.matches(k)) { "bad code $k" }
            return CarProfile(id, o.getString("name"), o.optString("also"), ecus, specs,
                o.optJSONObject("modules")?.let(::modules), o.optJSONObject("dashSoc")?.let {
                    DashFit(it.getDouble("scale"), it.getDouble("offset"), it.getDouble("from"), it.getDouble("to"))
                }, ecu(ident, "ecu"), did(ident.getString("did")),
                ident.getString("contains").also { require(it.length >= 3) { "identify: the text is too short" } },
                codes?.getString("source").orEmpty(), meanings, o.optBoolean("trial"),
                o.optJSONArray("extras")?.objects().orEmpty().map { Extra(ecu(it, "ecu"), did(it.getString("did")), it.optString("about")) })
        }

        private fun spec(key: String, o: JSONObject): Spec {
            val s = Spec(ecu(o, "ecu"), did(o.getString("did")), o.getInt("bytes"), o.getDouble("scale"), o.optDouble("offset", 0.0),
                o.getDouble("min"), o.getDouble("max"), o.optBoolean("cellNumber"),
                o.optJSONArray("labels")?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty(),
                o.getBoolean("confirmed"), o.optString("source"))
            require(s.bytes in 1..4 && s.scale != 0.0 && s.min < s.max) { "$key: bad numbers" }
            require(s.labels.isEmpty() || s.min >= 0 && s.max <= s.labels.size - 1) { "$key: a label is missing" }
            require(key != Pid.REGEN.name || s.labels.isNotEmpty()) { "$key needs labels" }
            return s
        }

        private fun modules(o: JSONObject): Modules {
            fun line(key: String) = o.getJSONObject(key).let {
                Modules.Line(it.getDouble("scale"), it.getDouble("offset"), it.getDouble("min"), it.getDouble("max"))
            }
            val dids = o.getJSONArray("dids").let { a -> List(a.length()) { did(a.getString(it)) } }
            require(dids.size in 1..48) { "modules: bad number of DIDs" }
            return Modules(ecu(o, "ecu"), dids, line("volts"), line("temps"), o.getBoolean("confirmed"))
        }

        private fun ecu(o: JSONObject, key: String = "id") =
            o.getString(key).also { require(ECU.matches(it)) { "ECU $it is outside 7E0 to 7E7" } }

        private fun did(s: String) = s.also {
            require(DID.matches(it)) { "bad DID $it" }
            require(it != "F190" && it != "F18C") { "the VIN and the serial number are never read" }
        }

        private fun JSONArray.objects() = List(length()) { getJSONObject(it) }
    }
}

/** Is the car on the plug the one that was chosen? ASKING = not answered yet. */
enum class Identity { ASKING, SAME, OTHER, UNKNOWN }

/** Asks the car once per connection which model it is. */
class CarCheck(private val elm: Elm327, private val car: CarProfile) {
    var result = Identity.ASKING; private set
    private var tries = 0

    /** Call before a round of reading. */
    fun ask(): Identity {
        if (result == Identity.ASKING) car.recognises(elm)?.let { result = if (it) Identity.SAME else Identity.OTHER }
        return result
    }

    /** The round got values, so the car is awake. If it still gives no name, stop asking. */
    fun answered() { if (result == Identity.ASKING && ++tries >= TRIES) result = Identity.UNKNOWN }

    private companion object { const val TRIES = 3 }
}

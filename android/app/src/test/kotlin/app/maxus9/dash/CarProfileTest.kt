package app.maxus9.dash

import app.maxus9.dash.core.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

/** The MAXUS 9 profile says what the code said before 0.9.0, and a bad profile is refused. */
class CarProfileTest {
    private class Old(val pid: Pid, val ecu: String, val did: String, val bytes: Int,
        val scale: Double, val offset: Double, val min: Double, val max: Double)

    /** Copied from Live.kt of 0.8.2. */
    private val old = listOf(
        Old(Pid.CURRENT, "7E5", "B043", 2, 0.025, -1000.0, -1000.0, 1000.0),
        Old(Pid.PACK_V, "7E5", "B042", 2, 0.25, 0.0, 100.0, 600.0),
        Old(Pid.SOC, "7E5", "B046", 2, 0.1, 0.0, 0.0, 100.0),
        Old(Pid.SOH, "7E5", "B061", 2, 0.01, 0.0, 0.0, 110.0),
        Old(Pid.CELL_MAX, "7E5", "B058", 2, 0.001, 0.0, 1.0, 5.0),
        Old(Pid.CELL_MIN, "7E5", "B059", 2, 0.001, 0.0, 1.0, 5.0),
        Old(Pid.TEMP_HI, "7E5", "B056", 1, 0.5, -40.0, -39.5, 87.0),
        Old(Pid.TEMP_LO, "7E5", "B057", 1, 0.5, -40.0, -39.5, 87.0),
        Old(Pid.MOTOR_RPM, "7E3", "B402", 2, 1.0, -32767.0, -25000.0, 25000.0),
        Old(Pid.AUX_12V, "7E3", "0112", 1, 1.0, 0.0, 1.0, 20.0),
        Old(Pid.TORQUE, "7E3", "B401", 2, 1.0, -32767.0, -5000.0, 5000.0),
        Old(Pid.MOTOR_TEMP, "7E3", "B405", 1, 1.0, -40.0, -39.0, 200.0),
        Old(Pid.REGEN, "7E3", "B480", 1, 1.0, 0.0, 0.0, 2.0),
        Old(Pid.ODOMETER, "7E3", "E101", 3, 1.0, 0.0, 0.0, 2_000_000.0),
        Old(Pid.DCDC_V, "7E4", "B021", 2, 0.125, 0.0, 0.0, 31.875),
        Old(Pid.DCDC_A, "7E4", "B022", 2, 1.0, 0.0, 0.0, 255.0),
        Old(Pid.DCDC_W, "7E4", "B023", 2, 1.0, 0.0, 0.0, 4095.0),
        Old(Pid.DCDC_LOAD, "7E4", "B025", 2, 0.25, 0.0, 0.0, 127.75),
        Old(Pid.DCDC_TEMP, "7E4", "B026", 2, 1.0, -40.0, -40.0, 213.0),
        Old(Pid.DCDC_FLAGS, "7E4", "B019", 4, 1.0, 0.0, 0.0, 4294967295.0),
        Old(Pid.IMCU_12V, "7E3", "B024", 1, 0.1, 0.0, 5.0, 20.0),
        Old(Pid.INSULATION, "7E5", "B045", 2, 0.5, 0.0, 0.0, 8191.5),
    )

    /** Copied from DtcInfo.kt of 0.8.2. */
    private val meanings = mapOf(
        "7E4 P1D65-01" to "DC-DC output below 3 V, or a B+/B− connection fault",
        "7E4 P1FC1-03" to "AC charging stopped: abnormal control signal from the charger",
        "7E4 U1563-16" to "12 V supply below 9 V",
        "7E5 P1E48-00" to "12 V supply below 9 V for more than 2 seconds",
        "7E5 U1563-16" to "12 V supply below 9 V",
        "7E3 U1563-16" to "12 V supply below 9 V",
        "7E3 P3191-00" to "The power-supply chip in the unit failed its self-test",
        "7E3 P3194-16" to "The unit reset itself",
        "7E3 P316D-00" to "Motor power limited",
        "7E3 P1DC0-00" to "Rotor angle not plausible",
        "7E3 P1C73-00" to "Drive blocked: high torque while hardly turning",
        "7E3 P1623-96" to "Traction motor fault",
        "7E3 U1269-87" to "Lost communication with the driver-assistance unit",
        "7E3 U1782-87" to "Missing data from the driver-assistance unit",
    )

    @Test fun maxusIsUnchanged() {
        assertEquals(Pid.values().toSet() - Pid.OBD_12V - Pid.SPEED, old.map { it.pid }.toSet())
        for (o in old) {
            val s = MAXUS9[o.pid]!!
            assertEquals("${o.pid}", listOf(o.ecu, o.did, o.bytes), listOf(s.ecu, s.did, s.bytes))
            assertArrayEquals("${o.pid}", doubleArrayOf(o.scale, o.offset, o.min, o.max), doubleArrayOf(s.scale, s.offset, s.min, s.max), 0.0)
        }
        for ((k, text) in meanings) assertEquals(text, MAXUS9.meaning(k.take(3), k.drop(4)))
        assertEquals(listOf("Battery (BMS)" to "7E5", "Motor (IMCU)" to "7E3", "Charger and DC-DC (CCU)" to "7E4"), MAXUS9.ecus.map { it.name to it.id })
        assertEquals(listOf("Low", "Medium", "High"), MAXUS9[Pid.REGEN]!!.labels)
        assertEquals(listOf("B001", "B009", "B011", "B019", "B021", "B029", "B0A3", "B0AB", "B0B3", "B0BB", "B0C3", "B0CB"), MAXUS9.modules!!.dids)
        assertEquals(22, MAXUS9.count(true) + MAXUS9.count(false))
        assertFalse("H7 is still open", MAXUS9.modules!!.confirmed)
    }

    @Test fun modulesShowTheSameNumbers() {
        fun shown(v: Double) = String.format(Locale.US, "%.3f", v)
        for (raw in 1000..8000) {
            val m = MAXUS9.modules!!.decode(intArrayOf(raw shr 8, raw and 255, raw shr 8, raw and 255, 0x8B, 0x8A))!!
            assertEquals("$raw", shown(raw / 2000.0 + 1.0), shown(m.v1))
        }
        for (raw in 0..255) {
            val t = (raw * 0.5 - 40).takeIf { it in -39.5..87.0 }
            assertEquals(t, MAXUS9.modules!!.decode(intArrayOf(0x14, 0x50, 0x14, 0x50, raw, 0x8A))?.t1)
        }
    }

    /** [change] breaks one thing in a good profile. */
    private fun refused(why: String, change: JSONObject.() -> Unit) {
        val o = JSONObject(SMALL_CAR_TEXT); o.change()
        assertThrows(why, IllegalArgumentException::class.java) { CarProfile.parse(o.toString()) }
    }
    private fun JSONObject.value(key: String) = getJSONObject("values").getJSONObject(key)

    @Test fun badProfilesAreRefused() {
        assertThrows(IllegalArgumentException::class.java) { CarProfile.parse("{") }
        refused("the VIN as a value") { value("SOC").put("did", "F190") }
        refused("the VIN as the name") { getJSONObject("identify").put("did", "F190") }
        for (ecu in listOf("7DF", "720", "7E8", "123", "7e0", "7E0 ", "")) refused("ECU $ecu") { value("SOC").put("ecu", ecu) }
        refused("ECU in the list") { getJSONArray("ecus").getJSONObject(0).put("id", "710") }
        for (did in listOf("111", "111A 1404", "111G", "14FFFFFF")) refused("DID $did") { value("SOC").put("did", did) }
        refused("a newer format") { put("format", 2) }
        refused("an unknown value") { getJSONObject("values").put("COLOUR", value("SOC")) }
        refused("the serial number") { value("SOC").put("did", "F18C") }
        refused("the VIN as an extra") { put("extras", org.json.JSONArray().put(JSONObject().put("ecu", "7E0").put("did", "F190"))) }
        refused("the voltage of the adapter") { getJSONObject("values").put("OBD_12V", value("SOC")) }
        refused("no current") { getJSONObject("values").remove("CURRENT") }
        refused("no way to recognise the car") { remove("identify") }
        refused("a name that fits every car") { getJSONObject("identify").put("contains", "") }
        refused("no status") { value("SOC").remove("confirmed") }
        refused("no range") { value("SOC").put("min", 100).put("max", 0) }
        refused("too long") { value("SOC").put("bytes", 8) }
        refused("regen without names") { getJSONObject("values").put("REGEN", value("SOC")) }
        refused("a path as id") { put("id", "../x") }
    }

    @Test fun anOtherCarHasNoValuesAndNoModel() {
        assertTrue(OTHER.generic); assertFalse(OTHER.trial)
        assertTrue(Pid.values().none { it != Pid.OBD_12V && OTHER.has(it) })
        assertEquals((0..7).map { "7E$it" }, OTHER.ecus.map { it.id })
        assertNull(OTHER.recognises(Rig(DemoLink(), OTHER).elm))
        assertFalse(MAXUS9.generic); assertFalse(AIONV.generic)
        val o = JSONObject(java.io.File("src/main/assets/cars/other.json").readText())
        for (k in listOf("values", "identify", "extras")) {
            val bad = JSONObject(o.toString()).put(k, JSONObject(SMALL_CAR_TEXT).get(k.takeIf { it != "extras" } ?: "values"))
            assertThrows(k, IllegalArgumentException::class.java) { CarProfile.parse(bad.toString()) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            CarProfile.parse(JSONObject(o.toString()).put("ecus", org.json.JSONArray().put(JSONObject().put("id", "7DF").put("name", "x").put("about", "x"))).toString())
        }
    }

    private class Rig(val link: DemoLink, car: CarProfile) {
        var now = 0L
        val elm = Elm327(link, {}, { now }, { now += it }).also { it.init() }
        val live = LiveReader(elm, car, { now })
    }

    @Test fun anotherCarReadsItsOwnAddresses() {
        val r = Rig(SmallCarLink(), SMALL_CAR)
        for (b in Board.values()) repeat(3) { assertTrue("$b", r.live.cycle(b) > 0 || b == Board.TEST); r.now += 2000 }
        r.live.cycle(Board.MAIN)                     // its own values are 30 s old by now
        val s = r.live.snapshot()
        assertEquals(400.0, s[Pid.PACK_V]!!, 1e-9); assertEquals(4.0, s.powerKw!!, 1e-9)
        assertEquals("no fit: the raw value is shown as it is", 63, s.dashSoc!!.percent); assertTrue(s.dashSoc!!.compared)
        assertNull(s[Pid.CELL_MAX]); assertNull(s.module(0)); assertNull(s[Pid.ODOMETER])
        val asked = r.link.sent.filter { it.startsWith("22") }.toSet()
        assertEquals(setOf("22 14 04", "22 14 01", "22 11 10", "22 11 1A", "22 11 1E"), asked)
        assertTrue(r.link.sent.filter { it.startsWith("ATSH") }.toSet() == setOf("ATSH 7E0", "ATSH 7E1"))
        assertEquals(listOf("7E0", "7E1", "7DF", "7DF", "7DF"), DtcReader(r.elm, SMALL_CAR.ecus).scan().replies.map { it.ecu })
    }

    @Test fun theCarIsRecognisedOnce() {
        val same = Rig(DemoLink(), MAXUS9); val check = CarCheck(same.elm, MAXUS9)
        repeat(5) { assertEquals(Identity.SAME, check.ask()); check.answered() }
        assertEquals(1, same.link.sent.count { it == "22 F1 94" })
        assertEquals(Identity.SAME, CarCheck(Rig(SmallCarLink(), SMALL_CAR).elm, SMALL_CAR).ask())

        val mg = Rig(object : DemoLink() {
            override fun data(did: String) = if (did == "F194") "4D47344D4355" else super.data(did)      // "MG4MCU"
        }, MAXUS9)
        assertEquals(Identity.OTHER, CarCheck(mg.elm, MAXUS9).ask())
    }

    @Test fun aCarWithoutANameIsAskedThreeTimes() {
        val r = Rig(object : DemoLink() {
            override fun data(did: String) = if (did == "F194") null else super.data(did)
        }, MAXUS9)
        val check = CarCheck(r.elm, MAXUS9)
        // Asleep: nothing is decided, however long it takes.
        repeat(10) { assertEquals(Identity.ASKING, check.ask()) }
        r.link.sent.clear()
        repeat(6) { check.ask(); check.answered() }
        assertEquals(Identity.UNKNOWN, check.result)
        assertEquals(3, r.link.sent.count { it == "22 F1 94" })
    }

    @Test fun onlyMaxusMayBeCleared() {
        assertTrue(DtcClearer.allowed(MAXUS9)); assertFalse(DtcClearer.allowed(SMALL_CAR))
        val r = Rig(DemoLink(), MAXUS9)
        val scan = DtcReader(r.elm, MAXUS9.ecus).scan()
        val permit = ClearPermit.issue(scan, "7E4", null)!!
        r.link.sent.clear()
        val report = DtcClearer(r.elm, SMALL_CAR) { r.now += it }.run(listOf(permit))
        assertEquals(ClearResult.NOT_SENT, report.steps.single().result)
        assertTrue("nothing at all was sent", r.link.sent.isEmpty())
    }

    @Test fun anotherModelIsOnlyAskedTheStandardQuestions() {
        val r = Rig(DemoLink(), MAXUS9); r.link.sent.clear()
        val scan = DtcReader(r.elm, emptyList()).scan()
        assertEquals(listOf("03", "07", "0A"), r.link.sent.filterNot { it.startsWith("AT") })
        assertTrue(scan.clearable.isEmpty())
    }
}

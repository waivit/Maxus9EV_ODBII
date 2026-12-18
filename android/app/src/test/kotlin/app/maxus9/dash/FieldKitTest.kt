package app.maxus9.dash

import app.maxus9.dash.core.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/** The field kit on pretend cars. Nothing here proves an address of the Aion V. */
class FieldKitTest {
    private fun frames(rx: String, hex: String): String {
        val n = hex.length / 2
        if (n <= 7) return "%s%02X%s".format(rx, n, hex)
        val rest = hex.drop(12).chunked(14).mapIndexed { i, s -> "%s2%X%s".format(rx, (i + 1) % 16, s.padEnd(14, 'A')) }
        return (listOf("%s1%03X%s".format(rx, n, hex.take(12))) + rest).joinToString("\r")
    }

    /** [dids] is "ECU DID" to data. An ECU listed in [ecus] refuses what it does not know, others stay silent. */
    private open inner class Car(val ecus: Set<String>, val dids: Map<String, String>) : DemoLink() {
        var ecu = ""
        val asked = mutableListOf<String>()
        override fun reply(cmd: String): String {
            if (cmd.startsWith("ATSH ")) ecu = cmd.drop(5)
            if (cmd == "ATDPN") return "6"
            if (!cmd.startsWith("22 ")) return if (cmd == "01 00") "NO DATA" else super.reply(cmd)
            val did = cmd.drop(3).replace(" ", "")
            asked += "$ecu $did"
            if (ecu !in ecus) return "NO DATA"
            val rx = "%03X".format(ecu.toInt(16) + 8)
            return dids["$ecu $did"]?.let { frames(rx, "62$did$it") } ?: "${rx}037F2231"
        }
    }

    private fun hex(s: String) = s.map { "%02X".format(it.code) }.joinToString("")

    /** Values from the two public sources, see note 20. */
    private val aion = mapOf(
        "7E2 F197" to hex("A12_UAES_BMS"), "7E3 F197" to hex("VCU-UAES"), "7E4 F187" to hex("1510046CVN4200"), "7E6 F197" to hex("EVT_6D6_CCU_B"),
        "7E2 1404" to "1F4E", "7E2 1401" to "0DFF", "7E2 111A" to "0057", "7E2 2020" to "2002", "7E2 2022" to "2000",
        "7E2 2024" to "47", "7E2 2026" to "3F", "7E2 1000" to "84", "7E4 1110" to "7FFF", "7E3 1477" to "0000", "7E3 144D" to "0066",
        "7E4 1408" to "044C", "7E2 111E" to "005D", "7E2 1002" to "2710", "7E2 1151" to "2087".repeat(112) + "1388".repeat(38))
    private val systems = setOf("7E2", "7E3", "7E4", "7E6")

    private inner class Rig(val car: DemoLink, latency: Long = 0) {
        var now = 0L
        val lines = mutableListOf<String>()
        val kit = KitLog({ now }) { lines += it }
        val elm = Elm327(object : Link {
            override fun write(s: String) { now += latency; car.write(s) }
            override fun poll() = car.poll()
            override fun close() {}
        }, { kit.tap(it) }, { now }, { now += it }).also { it.init() }
        fun json() = lines.map(::JSONObject)
        fun check(p: CarProfile) = QuickCheck(elm, p, kit).run()
    }

    // ---- the Aion V profile ----
    @Test fun aionSamplesDecode() {
        val r = Rig(Car(systems, aion)); val live = LiveReader(r.elm, AIONV, { r.now })
        for (b in listOf(Board.DRIVE, Board.BATTERY, Board.MAIN)) live.cycle(b)
        val s = live.snapshot()
        assertEquals(1.4, s[Pid.CURRENT]!!, 1e-6); assertEquals(358.3, s[Pid.PACK_V]!!, 1e-6); assertEquals(87.0, s[Pid.SOC]!!, 0.0)
        assertEquals(3.194, s[Pid.CELL_MAX]!!, 1e-9); assertEquals(3.192, s[Pid.CELL_MIN]!!, 1e-9); assertEquals(2.0, s.spreadMv!!, 1e-6)
        assertEquals(31.0, s[Pid.TEMP_HI]!!, 0.0); assertEquals(23.0, s[Pid.TEMP_LO]!!, 0.0); assertEquals(62.0, s[Pid.MOTOR_TEMP]!!, 0.0)
        assertEquals(13.2, s[Pid.AUX_12V]!!, 1e-9); assertEquals(0.0, s[Pid.MOTOR_RPM]!!, 0.0); assertNull("torque is not shown", s[Pid.TORQUE])
        assertEquals(93.15, AIONV[Pid.SPEED]!!.decode(intArrayOf(0x48, 0xC6))!!, 0.05)
        assertEquals("the raw value is the dash value", 87, s.dashSoc!!.percent)
    }

    @Test fun nothingOfTheAionIsCalledConfirmed() {
        assertTrue(AIONV.trial); assertEquals(0, AIONV.count(true)); assertFalse(MAXUS9.trial)
        assertFalse(DtcClearer.allowed(AIONV))
        assertFalse("the sources disagree about the health", AIONV.has(Pid.SOH))
    }

    @Test fun theTripUsesTheRoadSpeed() {
        val trip = Trip(Trip.metres(), bySpeed = true)
        // 30 minutes at 60 km/h with 12 kW: 30 km, 6 kWh, 20 kWh/100 km.
        for (t in 0..1800 step 2) trip.add(t * 1000L, 12.0, 60 * 1000.0 / 60)
        assertEquals(30.0, trip.km(trip.total)!!, 0.01); assertEquals(20.0, trip.per100(trip.total)!!, 0.01)
        // The same through readings of the car.
        val moving = aion + ("7E3 1477" to "2EE0") + ("7E2 1404" to "2084")      // 60 km/h, 32.4 A
        val r = Rig(Car(systems, moving)); val live = LiveReader(r.elm, AIONV, { r.now }); val real = Trip(Trip.metres(), true)
        repeat(901) { live.cycle(Board.TRIP); real.add(live.snapshot()); r.now += 2000 }
        assertEquals(30.0, real.km(real.total)!!, 0.05)
        assertEquals(358.3 * 32.4 / 1000 * 0.5, real.total.kwh, 0.02)
    }

    // ---- A: quick check ----
    @Test fun quickCheckKnowsWhereItStands() {
        val complete = Rig(Car(systems, aion)).check(AIONV)
        assertEquals(Verdict.COMPLETE, complete.verdict)
        assertEquals(mapOf("7E2" to "A12_UAES_BMS", "7E3" to "VCU-UAES", "7E4" to "1510046CVN4200", "7E6" to "EVT_6D6_CCU_B"), complete.ecus)
        assertEquals(3, complete.extras)

        val partly = Rig(Car(systems, aion - "7E2 1404" - "7E3 1477")).check(AIONV)
        assertEquals(Verdict.PARTLY, partly.verdict); assertEquals(listOf(Pid.CURRENT, Pid.SPEED), partly.missing)

        val other = Rig(Car(systems, aion + ("7E2 F197" to hex("OTHERBMS")))).check(AIONV)
        assertEquals(Verdict.OTHER_CAR, other.verdict); assertEquals("OTHERBMS", other.ecus["7E2"])
        val stranger = Rig(Car(setOf("7E0"), emptyMap())).check(AIONV)
        assertEquals("answers, but nothing fits", Verdict.OTHER_CAR, stranger.verdict); assertEquals(mapOf("7E0" to ""), stranger.ecus)

        val silent = Rig(Car(emptySet(), emptyMap()))
        val s = silent.check(AIONV)
        assertEquals(Verdict.SILENT, s.verdict); assertEquals("", s.protocol)
        assertEquals("back on the usual protocol", "ATSP6", silent.car.sent.last { it.startsWith("ATSP") })
        val long = Rig(object : Car(emptySet(), emptyMap()) {
            override fun reply(cmd: String) = when (cmd) { "01 00" -> "SEARCHING...\r18DAF110064100BE3FA813"; "ATDPN" -> "A7"; else -> super.reply(cmd) }
        }).check(AIONV)
        assertEquals(Verdict.SILENT, long.verdict); assertEquals("A7", long.protocol)
        assertEquals(Verdict.COMPLETE, Rig(DemoLink()).check(MAXUS9).verdict)
    }

    @Test fun theFileHoldsWhatTheDeskNeeds() {
        val r = Rig(Car(systems, aion)); r.lines.clear(); r.check(AIONV)
        val reads = r.json().filter { it.getString("type") == "read" }
        assertTrue(reads.any { it.getString("ecu") == "7E2" && it.getString("cmd") == "22 14 04" && it.getString("raw") == "7EA0562" + "14041F4E" })
        val cells = reads.single { it.getString("cmd") == "22 11 51" }.getString("raw")
        val d = Uds.parse22(cells)!!.data
        assertEquals(300, d.size); assertEquals(3327, ((d[222] shl 8) or d[223]) - 5000)
        val result = r.json().last { it.getString("type") == "result" }
        assertEquals("COMPLETE", result.getString("verdict")); assertEquals("A12_UAES_BMS", result.getJSONObject("ecus").getString("7E2"))
    }

    @Test fun aReplyTooLongForTheAdapterIsKeptAndDoesNoHarm() {
        val r = Rig(object : Car(systems, aion) {
            override fun reply(cmd: String) = super.reply(cmd).let { if (cmd == "22 11 51") it.take(400) + "\rBUFFER FULL" else it }
        })
        assertEquals(2, r.check(AIONV).extras)
        assertTrue(r.lines.any { "BUFFER FULL" in it })
    }

    // ---- H18: several values in one request ----
    @Test fun quickCheckAsksForSeveralValuesInOneRequest() {
        val refused = Rig(DemoLink()).check(MAXUS9)
        assertEquals(Verdict.COMPLETE, refused.verdict)
        assertEquals(listOf(2 to false, 3 to false), refused.several["7E5"])

        val taken = Rig(DemoLink().also { it.several = true })
        val r = taken.check(MAXUS9)
        assertEquals(Verdict.COMPLETE, r.verdict)
        for (ecu in listOf("7E3", "7E4", "7E5")) assertEquals(ecu, listOf(2 to true, 3 to true), r.several[ecu])
        assertTrue(taken.car.sent.contains("22 B0 43 B0 42"))
        val marks = taken.json().filter { it.getString("type") == "several" }
        assertEquals(6, marks.size); assertTrue(marks.all { it.getBoolean("answered") })

        // Asked for 3, it answers 2: no for 3, still yes for 2.
        val three = Rig(object : DemoLink() {
            init { several = true }
            override fun reply(cmd: String) = super.reply(if (cmd.length == 3 + 3 * 6 - 1) cmd.dropLast(6) else cmd)
        }).check(MAXUS9)
        assertEquals(listOf(2 to true, 3 to false), three.several["7E5"])

        for (rig in listOf(taken)) {
            assertTrue(rig.car.sent.all(SafetyGate::allowed))
            assertTrue(rig.car.sent.none { "F1 90" in it || "F1 8C" in it })
        }
        assertTrue("another car is not asked", Rig(Car(systems, aion + ("7E2 F197" to hex("OTHERBMS")))).check(AIONV).several.isEmpty())
    }

    @Test fun aReplyWithSeveralValuesIsSplitByTheirLengths() {
        val ask = listOf("B043" to 2, "B058" to 3)
        val both = Uds.parseMany(frames("7ED", "62B0439C40B0580E8D67"), ask)
        assertEquals(listOf("B043", "B058"), both?.keys?.toList())
        assertArrayEquals(intArrayOf(0x0E, 0x8D, 0x67), both!!["B058"])
        assertNull("one DID is missing", Uds.parseMany(frames("7ED", "62B0439C40"), ask))
        assertNull("in another order", Uds.parseMany(frames("7ED", "62B0580E8D67B0439C40"), ask))
        assertNull("something left over", Uds.parseMany(frames("7ED", "62B0439C40B0580E8D6700"), ask))
        assertNull("a refusal", Uds.parseMany("7ED037F2213", ask))
    }

    @Test fun theVinIsNeitherAskedNorKept() {
        val vin = hex("LXXXXXXXXXX123456")
        val r = Rig(Car(systems, aion + ("7E2 F197" to vin) + ("7E2 1234" to vin)))
        r.check(AIONV); explorer(r, AIONV, mutableSetOf()).run()
        assertTrue((r.car as Car).asked.none { it.endsWith("F190") || it.endsWith("F18C") })
        assertTrue(r.lines.none { "LXXXXXXXXXX123456" in it || vin.take(12) in it })
        for (bad in listOf("F190", "F18C")) assertTrue(explorer(r, AIONV, mutableSetOf()).plan(systems.toList()).none { bad.toInt(16) in it.from until it.from + Explorer.SIZE })
    }

    // ---- B: explore ----
    private val found = mutableListOf<String>()
    private fun explorer(r: Rig, car: CarProfile, done: MutableSet<String>, stop: AtomicBoolean = AtomicBoolean(), same: Boolean = true, each: (String) -> Unit = {}) =
        Explorer(r.elm, car, r.kit, Standstill(r.elm, car, same), done.toSet(), stop) { b, f -> done += b; found += f; each(b) }

    @Test fun exploreFindsWhatIsThere() {
        val small = aion + ("7E3 1444" to "364C")
        val r = Rig(Car(systems, small))
        val done = mutableSetOf<String>(); val stop = AtomicBoolean()
        explorer(r, AIONV, done, stop) { if (done.size == 13 * 4 * 4) stop.set(true) }.run()
        val expected = small.filterKeys { it.substring(4, 5) != "F" }.map { (k, v) -> "$k ${v.length / 2} ${v.take(2 * Explorer.FIRST)}" }.toSet()
        assertEquals(expected, found.toSet()); assertEquals("nothing twice", found.size, found.distinct().size)
        assertTrue("refusals are only counted", r.json().none { "7F2231" in it.optString("raw") })
        val listed = r.json().filter { it.getString("type") == "block" }.flatMap { b -> (0 until b.getJSONArray("dids").length()).map { b.getJSONArray("dids").getString(it) } }
        assertTrue("the shared file has the list", "1444:2:364C" in listed && listed.size == found.size)
        assertTrue("the known ranges come first", (r.car as Car).asked.filterNot { it.substring(4, 6) == "F1" || it.endsWith("1477") }.first().startsWith("7E2 1"))
    }

    @Test fun exploreGoesOnWhereItStopped() {
        val car = Car(systems, aion); val done = mutableSetOf<String>(); val stop = AtomicBoolean()
        val first = explorer(Rig(car), AIONV, done, stop) { if (done.size == 5) stop.set(true) }
        assertEquals(Pause.STOPPED, first.run()); assertEquals(5, first.blocks)
        val before = car.asked.toSet(); car.asked.clear(); stop.set(false)
        // A new connection, as after closing the app.
        explorer(Rig(car), AIONV, done, stop) { if (done.size == 9) stop.set(true) }.run()
        val again = car.asked.toSet().intersect(before).filterNot { it.substring(4, 6) == "F1" || it.endsWith("1477") }
        assertTrue("$again", again.isEmpty())
    }

    @Test fun exploreStopsWhenTheCarMoves() {
        var speed = "0000"
        val car = object : Car(systems, aion) { override fun reply(cmd: String) = if (cmd == "22 14 77" && ecu == "7E3") "7EB05621477$speed" else super.reply(cmd) }
        val r = Rig(car); val done = mutableSetOf<String>()
        assertEquals(Pause.MOVING, explorer(r, AIONV, done) { if (done.size == 3) speed = "03FF" }.run())
        assertEquals(3, done.size)
    }

    @Test fun exploreAsksAgainWhenItCannotSeeTheSpeed() {
        val r = Rig(Car(systems, aion), latency = 60)
        assertEquals(Pause.TIME, explorer(r, AIONV, mutableSetOf(), same = false).run())
        assertTrue("${r.now}", r.now in 300_000L..330_000L)
    }

    @Test fun exploreNoticesASleepingCar() {
        val awake = mutableSetOf<String>().apply { addAll(systems) }
        val r = Rig(Car(awake, aion)); val done = mutableSetOf<String>()
        assertEquals(Pause.SILENT, explorer(r, AIONV, done) { if (done.size == 2) awake.clear() }.run())
        assertEquals("the unfinished range is asked again", 2, done.size)
        assertEquals(Pause.SILENT, explorer(r, AIONV, done).run())
    }

    @Test fun aLostLinkKeepsWhatWasRead() {
        val r = Rig(object : Car(systems, aion) {
            override fun write(s: String) { if (asked.size > 300) throw IOException("gone"); super.write(s) }
        })
        val done = mutableSetOf<String>()
        assertThrows(IOException::class.java) { explorer(r, AIONV, done).run() }
        assertEquals(4, done.size); assertTrue(r.json().count { it.getString("type") == "block" } == 4)
    }

    @Test fun theListKeepsTheFirstBytesWithoutAVin() {
        val vin = hex("LXXXXXXXXXX123456")
        val r = Rig(Car(systems, aion + ("7E2 1234" to vin)))
        val done = mutableSetOf<String>(); val stop = AtomicBoolean()
        explorer(r, AIONV, done, stop) { if ("7E2:1200" in done) stop.set(true) }.run()
        val line = found.single { it.startsWith("7E2 1234") }
        assertEquals("7E2 1234 17 " + "2A".repeat(Explorer.FIRST), line)
    }

    @Test fun foundLinesOldAndNew() {
        val old = Found.parse("7E3 1444 2")!!; assertEquals("", old.hex); assertEquals(2, old.bytes)
        val new = Found.parse("7E2 1151 300 2087208720872087")!!; assertEquals(300, new.bytes); assertEquals("2087208720872087", new.hex)
        for (bad in listOf("rubbish", "7E8 1444 2", "7E3 14G4 2", "7E3 1444 0", "7E3 1444 2 xyz", "#7E2:1400")) assertNull(bad, Found.parse(bad))
    }

    // ---- watch ----
    @Test fun watchReadsOnlyWhatWasChosen() {
        val car = Car(systems, aion); val r = Rig(car)
        val w = Watch(listOf(Found("7E2", "111A", 2, ""), Found("7E3", "144D", 2, ""), Found("7E2", "9999", 2, "")))
        car.asked.clear()
        repeat(3) { assertEquals(2, w.round(r.elm)) }
        assertEquals(listOf("7E2 111A", "7E3 144D", "7E2 9999"), car.asked.distinct())
        assertEquals(9, car.asked.size)
        assertArrayEquals(intArrayOf(0x00, 0x57), w.items[0].seen.data)
        assertEquals(87L, w.items[0].seen.low); assertEquals(0, w.items[0].seen.changes)
        assertNull("a refusal is no value", w.items[2].seen.data)
        assertTrue(r.car.sent.all(SafetyGate::allowed))
    }

    @Test fun watchNoticesAChange() {
        var soc = "0057"
        val car = object : Car(systems, aion) { override fun reply(cmd: String) = if (cmd == "22 11 1A") "7EA0562111A$soc" else super.reply(cmd) }
        val r = Rig(car)
        val w = Watch(listOf(Found("7E2", "111A", 2, "")))
        w.round(r.elm); soc = "0058"; r.now = 5_000; w.round(r.elm); w.round(r.elm)
        val s = w.items[0].seen
        assertEquals(1, s.changes); assertEquals(5_000L, s.changedAt); assertEquals(87L, s.low); assertEquals(88L, s.high)
    }

    @Test fun watchKeepsToItsLimits() {
        val f = Found("7E2", "111A", 2, "")
        assertThrows(IllegalArgumentException::class.java) { Watch(emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { Watch(List(Watch.MAX + 1) { f }) }
        assertThrows(IllegalArgumentException::class.java) { Watch(listOf(Found("7E2", "F18C", 16, ""))) }
        assertEquals(-1L, Watch.signed(intArrayOf(0xFF, 0xFF))); assertEquals(65535L, Watch.unsigned(intArrayOf(0xFF, 0xFF)))
        assertNull(Watch.unsigned(IntArray(5)))
    }

    @Test fun theGateRefusesTheSerialNumber() {
        for (bad in listOf("22 F1 8C", "22 F1 90", "22 B0 43 F1 8C", "22 F1 8C B0 43")) assertFalse(bad, SafetyGate.allowed(bad))
        assertTrue(SafetyGate.allowed("22 F1 97")); assertTrue(SafetyGate.allowed("22 B0 43 B0 42"))
    }

    // ---- other car ----
    @Test fun anOtherCarIsAskedOnlyForNames() {
        val car = Car(systems, aion); val r = Rig(car)
        val result = r.check(OTHER)
        assertEquals(Verdict.OTHER_CAR, result.verdict); assertEquals(systems, result.ecus.keys)
        assertTrue(car.asked.all { it.substring(4, 6) == "F1" })
        assertTrue(r.car.sent.all(SafetyGate::allowed))
    }

    // ---- C: drive log ----
    @Test fun driveLogTakesTurns() {
        val car = Car(systems, aion); val r = Rig(car)
        val log = DriveLog(AIONV, listOf("7E3 1444 2", "7E2 1151 300", "7E2 1401 2", "rubbish"))
        assertEquals("one found address is new, short and not shown anyway", AIONV.extras.size + 1, log.size)
        car.asked.clear(); repeat(12) { log.round(r.elm) }
        assertTrue("7E3 1444" in car.asked); assertTrue("7E2 111E" in car.asked); assertTrue("7E2 111A" in car.asked)
        assertEquals(60, car.asked.size)
        assertTrue(r.car.sent.all(SafetyGate::allowed))
    }
}

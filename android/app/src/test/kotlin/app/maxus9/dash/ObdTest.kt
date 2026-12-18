package app.maxus9.dash

import app.maxus9.dash.core.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Standard OBD on a pretend car. The formulas follow the examples of SAE J1979, see note 21. */
class ObdTest {
    private fun frames(rx: String, hex: String): String {
        val n = hex.length / 2
        if (n <= 7) return "%s%02X%s".format(rx, n, hex)
        val rest = hex.drop(12).chunked(14).mapIndexed { i, s -> "%s2%X%s".format(rx, (i + 1) % 16, s.padEnd(14, '0')) }
        return (listOf("%s1%03X%s".format(rx, n, hex.take(12))) + rest).joinToString("\r")
    }

    /** Two ECUs: 7E8 with most values, 7E9 with the speed only. Silent to standard OBD if [quiet]. */
    private inner class StdCar(val quiet: Boolean = false) : DemoLink() {
        var header = ""
        val asked = mutableListOf<String>()
        private val e8 = mapOf(0x01 to "00076500", 0x04 to "33", 0x05 to "5A", 0x06 to "80", 0x0C to "1AF8", 0x0D to "00",
            0x31 to "0102", 0x42 to "3A98", 0x46 to "41", 0x5B to "E6")

        override fun reply(cmd: String): String {
            if (cmd.startsWith("ATSH ")) header = cmd.drop(5)
            if (cmd.startsWith("AT")) return super.reply(cmd)
            asked += "$header $cmd"
            if (quiet) return "NO DATA"
            if (cmd == "09 0A" && header == "7E0") return frames("7E8", "490A01" + "VCU-TEST".map { "%02X".format(it.code) }.joinToString("").padEnd(40, '0'))
            if (!cmd.startsWith("01 ")) return "NO DATA"
            val pid = cmd.drop(3).toInt(16)
            return when (header) {
                "7DF" -> when (pid) {
                    0x00 -> frames("7E8", "41009C180001") + "\r" + frames("7E9", "410000080000")
                    0x20 -> frames("7E8", "412000008001")
                    0x40 -> frames("7E8", "414044000020")
                    else -> "NO DATA"
                }
                "7E0" -> e8[pid]?.let { frames("7E8", "41%02X$it".format(pid)) } ?: "NO DATA"
                "7E1" -> if (pid == 0x0D) frames("7E9", "410D3E") else "NO DATA"
                else -> "NO DATA"
            }
        }
    }

    private class Rig(val car: DemoLink) {
        var now = 0L
        val lines = mutableListOf<String>()
        val kit = KitLog({ now }) { lines += it }
        val elm = Elm327(car, { kit.tap(it) }, { now }, { now += it }).also { it.init() }
    }

    @Test fun supportedBitsFollowTheStandard() {
        assertEquals(listOf(0x01, 0x03, 0x04, 0x05, 0x06, 0x07, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x13, 0x15, 0x1C, 0x1F, 0x20),
            Obd.supported(0x00, intArrayOf(0xBE, 0x1F, 0xA8, 0x13)))
        assertEquals(listOf(0x42, 0x46, 0x5B), Obd.supported(0x40, intArrayOf(0x44, 0x00, 0x00, 0x20)))
        assertTrue(Obd.isMap(0x20)); assertFalse(Obd.isMap(0x21))
    }

    @Test fun formulas() {
        fun t(pid: Int, vararg b: Int) = Obd.text(pid, b)
        assertEquals("1726 rpm", t(0x0C, 0x1A, 0xF8))
        assertEquals("83 °C", t(0x05, 0x7B))
        assertEquals("-40 °C", t(0x46, 0x00))
        assertEquals("15.000 V", t(0x42, 0x3A, 0x98))
        assertEquals("62 km/h", t(0x0D, 0x3E))
        assertEquals("100 %", t(0x5B, 0xFF))
        assertEquals("4320.0 km", t(0xA6, 0x00, 0x00, 0xA8, 0xC0))
        assertEquals("lamp on · 3 codes", t(0x01, 0x83, 0, 0, 0))
        assertEquals("electric", t(0x51, 0x08)); assertEquals("type 23", t(0x51, 23))
        assertEquals("258 km", t(0x31, 0x01, 0x02))
        assertNull("too short", t(0x0C, 0x1A)); assertNull("unknown", t(0x06, 0x80))
    }

    @Test fun runDFindsEveryEcuAndAsksEachAlone() {
        val car = StdCar(); val r = Rig(car)
        val result = StdCheck(r.elm, r.kit).run()
        assertEquals(listOf("7E8", "7E9"), result.map { it.reply })
        val e8 = result[0]
        assertEquals("VCU-TEST", e8.name)
        assertEquals(listOf(0x01, 0x04, 0x05, 0x06, 0x0C, 0x0D, 0x31, 0x42, 0x46, 0x5B), e8.values.keys.toList())
        assertEquals("15.000 V", Obd.text(0x42, e8.values[0x42]!!))
        assertEquals(listOf(0x0D), result[1].values.keys.toList()); assertEquals("", result[1].name)
        // Three functional questions, then each ECU on its own address.
        assertEquals(listOf("7DF 01 00", "7DF 01 20", "7DF 01 40"), car.asked.filter { it.startsWith("7DF") })
        assertEquals(3 + 1 + 10 + 1 + 1, car.asked.size)
        assertTrue(car.sent.all(SafetyGate::allowed)); assertTrue(car.sent.none { it.startsWith("09 02") })
        val obd = r.lines.map(::JSONObject).filter { it.getString("type") == "obd" }
        assertEquals(11, obd.size)
        assertTrue(obd.any { it.getString("pid") == "06" && it.isNull("value") && it.getString("raw") == "80" })
        assertEquals("1", r.lines.map(::JSONObject).single { it.getString("type") == "obdresult" }.getJSONObject("ecus").getJSONObject("7E9").getInt("answered").toString())
    }

    @Test fun aCarWithoutStandardObdSaysSo() {
        val car = StdCar(quiet = true); val r = Rig(car)
        assertTrue(StdCheck(r.elm, r.kit).run().isEmpty())
        assertEquals(listOf("7DF 01 00"), car.asked)
    }

    @Test fun keepReadingAsksTheKnownOnesOnly() {
        val car = StdCar(); val r = Rig(car)
        val result = StdCheck(r.elm, r.kit).run()
        val chosen = StdWatch.of(result)
        assertEquals("unknown 06 left out, at most 8", StdWatch.MAX, chosen.size)
        assertTrue(chosen.none { it.second == 0x06 })
        val w = StdWatch(chosen); car.asked.clear()
        assertEquals(8, w.round(r.elm))
        assertEquals(8, car.asked.size); assertTrue(car.asked.all { it.startsWith("7E0 01 ") })
        assertArrayEquals(intArrayOf(0x1A, 0xF8), w.items.single { it.pid == 0x0C }.data)
        assertThrows(IllegalArgumentException::class.java) { StdWatch(listOf("7DF" to 0x0D)) }
        assertThrows(IllegalArgumentException::class.java) { StdWatch(listOf("7E0" to 0x20)) }
        assertEquals(listOf("7E1" to 0x0D), StdWatch.of(listOf(result[1])))
    }

    @Test fun theGateLetsStandardOBDThroughButNeverTheVin() {
        for (ok in listOf("01 00", "01 0D", "09 0A")) assertTrue(ok, SafetyGate.allowed(ok))
        assertFalse(SafetyGate.allowed("09 02"))
    }
}

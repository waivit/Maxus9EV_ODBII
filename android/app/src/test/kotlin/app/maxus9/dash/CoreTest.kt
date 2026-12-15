package app.maxus9.dash

import app.maxus9.dash.core.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

/** Regression guard on captured and synthetic bytes. Not a vehicle test. */
class CoreTest {
    private fun hex(d: IntArray) = d.joinToString("") { "%02X".format(it) }

    // ---- SafetyGate: the same cases as safety.c ----
    @Test fun allowedCommands() = listOf(
        "ATZ", "ATE0", "ATL0", "ATS0", "ATH1", "ATAT2", "ATST96", "ATSP6", "ATSP0",
        "ATSH 7E5", "ATCRA 7ED", "ATCF 7E8", "ATCM 7F8", "ATCSM1", "ATMA", "ATDPN",
        "ATRV", "ATI", "atsh 7e5", "ATSH7E5", "01 0C", "0100", "22 B0 61", "22 B0 61 B0 62",
        "09 04", "09 00", "03", "07", "0A", "19 02 FF", "19 01 FF", "19 0A", "ATSH 7DF", "ATCRA",
    ).forEach { assertTrue("should pass: $it", SafetyGate.allowed(it)) }

    @Test fun blockedCommands() = listOf(
        "04", "14 FF FF FF", "10 03", "11 01", "27 01", "2E B4 80 02", "2F 01 02 03",
        "31 01 FF 00", "3E 00", "28 03 01", "85 02", "34 00 44",
        "03 00", "07 01", "0A 00", "19 02", "19 02 FF 00", "19 04 0A 80 00 FF",
        "19 06 0A 80 00 FF", "19 14", "14 FF FF", "04 00", "14 1D 65 01",
        "22 F1 90", "22 B0 61 F1 90", "09 02",
        "ATWM 11", "ATSW 20", "ATPP FF OFF", "ATPP FF SV", "ATSD 01", "ATD", "ATBRD 10",
        "ATSHE40", "", "   ", "22", "22 B0", "01", "ZZ", "22 B0 61\r04", "ATZ;04", "ATSP6\r10 03",
        "22 B0 61\n14 FF FF FF", "1 4 F F F F F F", "AT", "ATSH 123456789", "١٤",
    ).forEach { assertFalse("should block: $it", SafetyGate.allowed(it)) }

    @Test fun vinScrub() {
        // A synthetic VIN, never a real one.
        val d = IntArray(4) { 1 } + "ABCDEFGHJ12345678".map { it.code } + IntArray(3)
        assertEquals(17, SafetyGate.scrubVin(d))
        assertEquals(1, d[3]); assertEquals('*'.code, d[4]); assertEquals('*'.code, d[20]); assertEquals(0, d[21])
        assertEquals(0, SafetyGate.scrubVin("ABCDEFGHJ1234567".map { it.code }.toIntArray()))
        assertEquals(0, SafetyGate.scrubVin(intArrayOf(0, 0xF1, 0xD7, 0x24, 0xD6, 0x9C)))
        assertEquals(0, SafetyGate.scrubVin("ABCDEFGHIJ1234567".map { it.code }.toIntArray()))
    }

    // ---- Uds: the same vectors as uds.c ----
    private fun positive(raw: String, did: String, data: String, idLen: Int = 3) {
        val r = Uds.parse22(raw, idLen)
        assertNotNull(raw, r); assertEquals(did, r!!.did); assertEquals(data, hex(r.data)); assertNull(r.nrc)
    }

    @Test fun udsPositive() {
        positive("7ED0562B0612512", "B061", "2512")
        positive("7ED0662B0630001FD", "B063", "0001FD")
        positive("7ED100A62B0A31547157ED21548C8CA0AAAAAA", "B0A3", "154715548C8CA0")
        positive("7ED100A62B0A3154715 7ED21548C8CA0AAAAAA", "B0A3", "154715548C8CA0")
        positive("7ED100A62B0C3154E15 7ED21538C8CA4AAAAAA", "B0C3", "154E15538C8CA4")
        positive("SEARCHING... 7ED0562B0612512", "B061", "2512")
        positive("7ED037F2278 7ED0562B0612512", "B061", "2512")
        positive("18DAF1100562B0612512", "B061", "2512", 8)
        positive("18DAF110100A62B0A3154715 18DAF11021548C8CA0AAAAAA", "B0A3", "154715548C8CA0", 8)
    }

    @Test fun udsNegativeAndBroken() {
        assertEquals(0x31, Uds.parse22("7ED037F2231")!!.nrc)
        assertEquals(0x31, Uds.parse22("18DAF110037F2231", 8)!!.nrc)
        assertNull(Uds.parse22("7ED100A62B0A3154715"))
        assertNull(Uds.parse22("7ED100A62B0A3154715 7ED22548C8CA0AAAAAA"))
        for (s in listOf("NO DATA", "", "CAN ERROR", "?", "7ED", "7ED1", "STOPPED", "7ED0562B0"))
            assertNull(s, Uds.parse22(s))
    }

    @Test fun dtcMessages() {
        assertEquals("P0133", Uds.dtc(0x01, 0x33)); assertEquals("P0A80", Uds.dtc(0x0A, 0x80))
        assertEquals("C0123", Uds.dtc(0x41, 0x23)); assertEquals("B0123", Uds.dtc(0x81, 0x23))
        assertEquals("U0123", Uds.dtc(0xC1, 0x23)); assertEquals("U3FFF", Uds.dtc(0xFF, 0xFF))
        val two = Uds.collect("7E80443010133 7EA024300")
        assertEquals(listOf("7E8", "7EA"), two.map { it.id }); assertEquals("43010133", hex(two[0].data))
        assertEquals("5902FF0A80002FC1234509",
            hex(Uds.collect("7ED100B5902FF0A8000 7ED212FC1234509AAAA").single().data))
        assertEquals("7F1911", hex(Uds.collect("7ED037F1978 7ED037F1911").single().data))
        val mix = Uds.collect("7E81008430301010202 7E91008430304040505 7E8210333AAAAAAAAAA 7E9210644AAAAAAAAAA")
        assertEquals(listOf("4303010102020333", "4303040405050644"), mix.map { hex(it.data) })
    }

    // ---- Elm327 + LiveReader ----
    private class Rig(val link: DemoLink) {
        var now = 0L
        val log = mutableListOf<String>()
        val elm = Elm327(link, { log += it }, { now }, { now += it })
        val live = LiveReader(elm) { now }
    }

    @Test fun liveValues() {
        val r = Rig(DemoLink())
        r.elm.init()
        repeat(LiveReader.SLOW.size) { assertTrue(r.live.cycle() > 0) }
        val s = r.live.snapshot()
        assertEquals(402.0, s[Pid.PACK_V]!!, 1e-6)
        assertEquals(50.8, s[Pid.SOC]!!, 1e-6)
        assertEquals(94.1, s[Pid.SOH]!!, 1e-6)
        assertEquals(8.0, s.spreadMv!!, 1e-6)
        assertEquals(28.5, s.temps!!.first, 1e-6); assertEquals(29.0, s.temps!!.second, 1e-6)
        assertEquals(s[Pid.PACK_V]!! * s[Pid.CURRENT]!! / 1000, s.powerKw!!, 1e-9)
        assertTrue(r.link.sent.all(SafetyGate::allowed))
        // Values must disappear, not freeze, once reading stops.
        r.now += 6_000
        assertNull(r.live.snapshot()[Pid.CURRENT]); assertNull(r.live.snapshot().powerKw)
        assertNotNull(r.live.snapshot()[Pid.SOC])
        r.now += 30_000
        assertNull(r.live.snapshot()[Pid.SOC])
        assertNull("an old copy must go stale too", s[Pid.SOC])
    }

    @Test fun currentSign() {
        // Captured 2026-07-16 (note 04): 9C92 = +2.05 A while discharging.
        assertEquals(2.05, Pid.CURRENT.decode(intArrayOf(0x9C, 0x92))!!, 1e-6)
        assertEquals(0.0, Pid.MOTOR_RPM.decode(intArrayOf(0x7F, 0xFF))!!, 0.0)
        assertNull(Pid.PACK_V.decode(intArrayOf(0xFF, 0xFE)))
        assertNull(Pid.PACK_V.decode(intArrayOf(0x06)))
    }

    @Test fun blockedCommandIsNeverWritten() {
        val r = Rig(DemoLink())
        for (c in listOf("14 FF FF FF", "04", "10 03", "22 F1 90"))
            assertThrows(BlockedCommandException::class.java) { r.elm.command(c) }
        assertTrue(r.link.sent.isEmpty())
    }

    @Test fun carAsleep() {
        val r = Rig(object : DemoLink() { override fun data(did: String): String? = null })
        r.elm.init()
        assertEquals(0, r.live.cycle())
    }

    @Test fun wrongDidIsRejected() {
        val r = Rig(object : DemoLink() {
            override fun reply(cmd: String) = if (cmd.startsWith("22")) "7ED0562B0612512" else "OK"
        })
        assertNull(r.elm.read22("7E5", "B042"))
        assertNotNull(r.elm.read22("7E5", "B061"))
    }

    @Test fun headerFailureStopsTheRequest() {
        val r = Rig(object : DemoLink() {
            override fun reply(cmd: String) = if (cmd.startsWith("ATSH")) "?" else super.reply(cmd)
        })
        assertNull(r.elm.read22("7E3", "B402"))
        assertEquals(listOf("ATSH 7E3"), r.link.sent)
    }

    @Test fun deadLinkIsReported() {
        val r = Rig(object : DemoLink() { override fun poll() = "" })
        assertNull(r.elm.command("ATI")); assertNull(r.elm.command("ATI"))
        assertThrows(IOException::class.java) { r.elm.command("ATI") }
    }
}

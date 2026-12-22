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
        "19 04 1D 65 01 FF", "19 06 1D 65 01 FF",              // app only, not in safety.c
    ).forEach { assertTrue("should pass: $it", SafetyGate.allowed(it)) }

    @Test fun blockedCommands() = listOf(
        "04", "14 FF FF FF", "10 03", "11 01", "27 01", "2E B4 80 02", "2F 01 02 03",
        "31 01 FF 00", "3E 00", "28 03 01", "85 02", "34 00 44",
        "03 00", "07 01", "0A 00", "19 02", "19 02 FF 00", "19 04 0A 80 00",
        "19 06 0A 80 00", "19 04", "19 04 0A 80 00 FF 00", "19 05 0A 80 00 FF", "19 18 0A 80 00 FF", "19 14", "14 FF FF", "04 00", "14 1D 65 01",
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
        val live = LiveReader(elm, MAXUS9, { now })
    }

    @Test fun liveValues() {
        val r = Rig(DemoLink())
        r.elm.init()
        assertTrue(r.live.cycle() > 0)               // the first round reads everything
        val s = r.live.snapshot()
        assertEquals(402.0, s[Pid.PACK_V]!!, 1e-6)
        assertEquals(50.8, s[Pid.SOC]!!, 1e-6)
        assertEquals(94.1, s[Pid.SOH]!!, 1e-6)
        assertEquals(8.0, s.spreadMv!!, 1e-6)
        assertEquals(28.5, s.temps!!.first, 1e-6); assertEquals(29.0, s.temps!!.second, 1e-6)
        assertEquals(s[Pid.PACK_V]!! * s[Pid.CURRENT]!! / 1000, s.powerKw!!, 1e-9)
        assertTrue(r.link.sent.all(SafetyGate::allowed))
        // Values must disappear, not freeze, once reading stops.
        // Each value may miss 2.5 of its reads: power is read at least every 5 s, the charge every 30 s.
        r.now += 13_000
        assertNull(r.live.snapshot()[Pid.CURRENT]); assertNull(r.live.snapshot().powerKw)
        assertNotNull(r.live.snapshot()[Pid.SOC])
        r.now += 63_000
        assertNull(r.live.snapshot()[Pid.SOC])
        assertNull("an old copy must go stale too", s[Pid.SOC])
    }

    @Test fun eachBoardReadsOnlyItsOwnValues() {
        fun dids(b: Board, cycles: Int): Pair<Set<String>, Snapshot> {
            val r = Rig(DemoLink()); r.elm.init()
            repeat(cycles) { assertTrue(r.live.cycle(b) > 0) }
            assertTrue(r.link.sent.all(SafetyGate::allowed))
            return r.link.sent.filter { it.startsWith("22") }.map { it.drop(3).replace(" ", "") }.toSet() to r.live.snapshot()
        }
        val trip = setOf("B043", "B042", "B402", "E101")      // counted on every board
        val (bat, s) = dids(Board.BATTERY, 4)
        assertEquals(MAXUS9.modules!!.dids.toSet() + setOf("B058", "B059") + trip, bat)
        assertEquals(0x67, s.cellNumber(Pid.CELL_MAX)); assertEquals(0x25, s.cellNumber(Pid.CELL_MIN))
        assertTrue(MAXUS9.modules!!.dids.indices.all { s.module(it) != null })
        val (drive, d) = dids(Board.DRIVE, 3)
        assertEquals("no torque", setOf("B043", "B042", "B402", "B480", "B405", "E101", "B046", "B056", "B057", "B023"), drive)
        assertEquals(1.0, d[Pid.REGEN]!!, 0.0); assertEquals(48.0, d[Pid.MOTOR_TEMP]!!, 0.0)
        assertEquals(68360.0, d[Pid.ODOMETER]!!, 0.0)
        assertEquals(trip, dids(Board.IDLE, 3).first); assertEquals(trip, dids(Board.TRIP, 3).first)
    }

    @Test fun moduleDecoding() {
        // Captured at the car (notes 11): B001 = 3.600 / 3.607 V, 33.5 / 33.0 C with the MG formulas.
        val m = MAXUS9.modules!!.decode(intArrayOf(0x14, 0x50, 0x14, 0x5E, 0x93, 0x92, 0xA6))!!
        assertEquals(3.600, m.v1, 1e-9); assertEquals(3.607, m.v2, 1e-9)
        assertEquals(33.5, m.t1, 1e-9); assertEquals(33.0, m.t2, 1e-9)
        assertNull(MAXUS9.modules!!.decode(intArrayOf(0x14, 0x50, 0x14, 0x5E, 0x93)))
        assertNull(MAXUS9.modules!!.decode(IntArray(7) { 0xFF })); assertNull(MAXUS9.modules!!.decode(IntArray(7)))
        val r = Rig(DemoLink()); r.elm.init(); repeat(4) { r.live.cycle(Board.BATTERY) }
        assertEquals(7.0, m.spreadMv, 1e-9)
        val s = r.live.snapshot(); r.now += Snapshot.MODULE_AGE + 1
        assertNull("old values must disappear", s.module(0))
    }

    @Test fun currentSign() {
        // Captured 2026-07-16 (note 04): 9C92 = +2.05 A while discharging.
        assertEquals(2.05, MAXUS9[Pid.CURRENT]!!.decode(intArrayOf(0x9C, 0x92))!!, 1e-6)
        assertEquals(0.0, MAXUS9[Pid.MOTOR_RPM]!!.decode(intArrayOf(0x7F, 0xFF))!!, 0.0)
        assertNull(MAXUS9[Pid.PACK_V]!!.decode(intArrayOf(0xFF, 0xFE)))
        assertNull(MAXUS9[Pid.PACK_V]!!.decode(intArrayOf(0x06)))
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

    // ---- DTC scan ----
    @Test fun scanAsksOnlyForProblems() {
        val r = Rig(DemoLink()); r.elm.init()
        val s = DtcReader(r.elm, MAXUS9.ecus).scan()
        assertEquals(3, r.link.sent.count { it == "19 02 AF" }); assertFalse("19 02 FF" in r.link.sent)
        assertEquals(listOf("P1D65-01", "P1FC1-03", "U1563-16"), s.replies[2].codes.map { it.code })
        assertEquals(0, s.untested)
    }

    /** Raw replies to "19 02 FF" photographed at the car on 2026-12-16. */
    @Test fun repliesTooLongForTheAdapter() {
        val bms = "7ED10DB5902FFC19887 7ED21401F8100501E9C 7ED2200501EC200401E 7ED23AA00501EAB0050"
        val imcu = "7EB14275902FF1A0000 7EB21501B4100501B42 7EB2200501BC100501B 7EB241BC000501B0800 " +
            "7EB233200501BC20050 7EB2D501BA90150 BUFFER FULL"
        val ccu = "7EB277700501C780050 7EC101F5902FF1D6501 7EC212E1D831C501FC1 7EC2203281FEF8750E0"
        val s = scanWith { hdr, _ -> when (hdr) { "7E5" -> bms; "7E3" -> imcu; "7E4" -> ccu; else -> null } }
        assertEquals(listOf(Answer.INCOMPLETE, Answer.TOO_LONG, Answer.INCOMPLETE), s.replies.take(3).map { it.answer })
        assertEquals(listOf(54, 265, 7), s.replies.take(3).map { it.announced })
        assertTrue(s.clearable.isEmpty())
        assertTrue("waits for each ECU to finish", s.at >= 9_000)
    }

    /** An ECU that ignores the mask still must not turn untested codes into problems. */
    @Test fun scanSeparatesProblemsFromUntested() {
        val r = Rig(object : DemoLink() {
            override fun reply(cmd: String) = super.reply(if (cmd == "19 02 AF") "19 02 FF" else cmd)
        })
        r.elm.init()
        val s = DtcReader(r.elm, MAXUS9.ecus).scan()
        val ccu = s.replies.single { it.ecu == "7E4" }
        assertEquals(listOf("P1D65-01", "P1D83-1C", "P1FC1-03", "P1FEF-87", "U1563-16", "U2001-42", "U2002-42", "U2005-41"),
            ccu.codes.map { it.code })
        assertEquals(listOf(0x2E, 0x50, 0x28, 0x50, 0x28, 0x50, 0x50, 0x50), ccu.codes.map { it.status })
        assertEquals(listOf("P1D65-01", "P1FC1-03", "U1563-16"), ccu.codes.filter { it.isProblem }.map { it.code })
        assertEquals(3, s.problems); assertEquals(5, s.untested)
        assertEquals(listOf("7E5", "7E3"), s.unread.map { it.ecu })
        assertEquals("NO DATA", s.replies.first().raw)
        assertTrue(r.link.sent.all(SafetyGate::allowed))
        assertTrue(r.link.sent.none { it.startsWith("04") || it.startsWith("14") })
        assertEquals(listOf("ATAT2", "ATST 96"), r.link.sent.takeLast(2))
        assertTrue(r.live.cycle() > 0)               // live reading resumes
    }

    private fun scanWith(reply: (String, String) -> String?): DtcScan {
        val r = Rig(object : DemoLink() {
            var hdr = ""
            override fun reply(cmd: String): String {
                if (cmd.startsWith("ATSH ")) hdr = cmd.drop(5)
                return if (cmd.startsWith("AT")) "OK" else reply(hdr, cmd) ?: "NO DATA"
            }
        })
        return DtcReader(r.elm, MAXUS9.ecus).scan()
    }

    @Test fun scanOutcomes() {
        val s = scanWith { hdr, cmd -> when {
            hdr == "7E5" -> "7ED037F1978\r7ED037F1911"           // refused after pending
            hdr == "7E3" -> "7EB100B5902FF0A8000"                // list cut short
            hdr == "7E4" -> "7EC035902FF"                        // answered, no codes
            cmd == "03" -> "7E80443010133\r7EA024300"
            else -> null
        } }
        assertEquals(listOf(Answer.REFUSED, Answer.INCOMPLETE, Answer.OK, Answer.OK, Answer.NONE, Answer.NONE),
            s.replies.map { it.answer })
        assertEquals(0x11, s.replies[0].nrc)
        assertTrue(s.replies[2].codes.isEmpty())
        assertEquals(listOf("P0133"), s.replies[3].codes.map { it.code })
        assertEquals(1, s.problems)
    }

    @Test fun onlyPendingOrWrongEcuIsNotAnAnswer() {
        val s = scanWith { hdr, _ -> when (hdr) { "7E5" -> "7ED037F1978"; "7E3" -> "7EC035902FF"; else -> null } }
        assertEquals(Answer.INCOMPLETE, s.replies[0].answer)
        assertEquals(Answer.NONE, s.replies[1].answer)
        assertFalse(scanWith { _, _ -> null }.answered)
    }

    @Test fun statusBits() {
        for (st in listOf(0x50, 0x10, 0x40, 0x00)) assertFalse(Dtc("X", st).isProblem)
        for (st in listOf(0x2E, 0x28, 0x01, 0x04, 0x80, 0x51)) assertTrue(Dtc("X", st).isProblem)
    }

    // ---- clearing codes ----
    /** A connected rig with a finished scan. [answer] overrides the reply to "14 ...". */
    private class ClearRig(rpm: String? = "7FFF", answer: String? = null, ecus: Set<String> = setOf("7E4")) {
        var rpmData = rpm
        var badHeader = ""
        var mute = false                        // ECUs stop answering 19
        var ident: String? = "4D4946414D4355353230"     // "MIFAMCU520"
        val r = Rig(object : DemoLink() {
            var hdr = ""
            override fun data(did: String) = when (did) { "B402" -> rpmData; "F194" -> ident; else -> super.data(did) }
            override fun reply(cmd: String): String {
                if (cmd.startsWith("ATSH ")) { if (cmd.drop(5) == badHeader) return "?"; hdr = cmd.drop(5) }
                if (cmd.startsWith("14") && answer != null) return answer
                if (cmd == "19 02 AF" && mute) return "NO DATA"
                if (cmd == "19 02 AF" && hdr == "7E4") return super.reply("19 02 FF")
                if (cmd == "19 02 AF" && hdr != "7E4" && hdr in ecus)
                    return codeList(listOf("0A800028")).replace("7EC", "%03X".format(hdr.toInt(16) + 8))
                return super.reply(cmd)
            }
        })
        val scan = r.elm.init().let { DtcReader(r.elm, MAXUS9.ecus).scan() }
        fun code(c: String) = scan.replies.flatMap { it.codes }.single { it.code == c }
        fun permit(c: String?, ecu: String = "7E4") = ClearPermit.issue(scan, ecu, c?.let(::code))
        fun run(vararg p: ClearPermit?) = DtcClearer(r.elm, MAXUS9) { r.now += it }.run(p.map { it!! })
        val sent get() = r.link.sent.filter { it.startsWith("14") || it.startsWith("04") }
    }

    @Test fun demoListMatchesTheCar() {
        val r = Rig(DemoLink()); r.elm.init()
        assertEquals(DemoLink.DTC_CCU.replace('\r', ' '), r.elm.request("7E4", "19 02 FF"))
    }

    @Test fun clearsOneCodeOnce() {
        val t = ClearRig()
        val before = t.r.link.sent.size
        val rep = t.run(t.permit("P1FC1-03"))
        assertEquals(listOf("14 1F C1 03"), t.sent)
        val log = t.r.link.sent.drop(before)
        // Motor check first, and the header set again right before the write.
        assertTrue(log.indexOf("22 B4 02") in 0 until log.indexOf("14 1F C1 03"))
        assertEquals("ATSH 7E4", log[log.indexOf("14 1F C1 03") - 1])
        assertEquals(ClearResult.ACCEPTED, rep.steps.single().result)
        assertEquals(Fate.GONE, rep.fate("7E4", t.code("P1FC1-03")))
        assertEquals(Fate.STILL, rep.fate("7E4", t.code("U1563-16")))
        assertEquals(7, rep.after!!.replies[2].codes.size)
        assertTrue(t.r.live.cycle() > 0)
    }

    @Test fun clearsAllInOneEcu() {
        val t = ClearRig()
        val rep = t.run(t.permit(null))
        assertEquals(listOf("14 FF FF FF"), t.sent)
        assertTrue(rep.after!!.replies[2].codes.isEmpty())
        assertEquals(Answer.OK, rep.after!!.replies[2].answer)
        assertEquals(Fate.GONE, rep.fate("7E4", t.code("P1D65-01")))
    }

    @Test fun permitNeedsAFreshCompleteScan() {
        val t = ClearRig()
        assertNull(t.permit(null, "7E5")); assertNull(t.permit(null, "7DF")); assertNull(t.permit(null, "7E0"))
        assertNull("status 50 is not a problem", t.permit("P1FEF-87"))
        assertNull(ClearPermit.issue(t.scan, "7E4", Dtc("P1FC1-03", 0x28, "1F C1 03")))
        assertNull(ClearPermit.issue(ClearRig().scan, "7E4", t.code("P1FC1-03")))
        t.r.now += ClearPermit.SCAN_AGE + 1
        assertNull(t.permit("P1FC1-03"))
    }

    @Test fun permitWorksOnceAndOnlyHere() {
        val t = ClearRig()
        val p = t.permit("P1FC1-03")
        t.run(p)
        val again = t.run(p)
        assertEquals(ClearResult.NOT_SENT, again.steps.single().result); assertNull(again.after)
        assertEquals(Fate.NOT_SENT, again.fate("7E4", t.code("P1FC1-03")))
        assertEquals(1, t.sent.size)
        val late = ClearRig(); val q = late.permit(null); late.r.now += ClearPermit.LIFE + 1
        assertEquals(ClearResult.NOT_SENT, late.run(q).steps.single().result)
        val other = ClearRig()                                  // a new connection
        assertEquals(ClearResult.NOT_SENT, other.run(ClearRig().permit(null)).steps.single().result)
        assertTrue(late.sent.isEmpty() && other.sent.isEmpty())
    }

    @Test fun nothingIsSentUnlessTheCarStandsStill() {
        for (rpm in listOf("7FFE", "8004", "7FFA"))          // parked: -1, +5, -5 rpm
            assertEquals(ClearResult.ACCEPTED, ClearRig(rpm).let { it.run(it.permit(null)) }.steps.single().result)
        for (rpm in listOf("8005", "7FF9", "8451", null)) {
            val t = ClearRig(rpm)
            val rep = t.run(t.permit(null))
            assertEquals(ClearResult.NOT_SENT, rep.steps.single().result)
            assertTrue(t.sent.isEmpty())
        }
        val t = ClearRig(); t.badHeader = "7E4"
        assertEquals(ClearResult.NOT_SENT, t.run(t.permit(null)).steps.single().result)
        assertTrue(t.sent.isEmpty())
    }

    @Test fun onlyAMaxus9IsCleared() {
        fun ascii(s: String) = s.map { "%02X".format(it.code) }.joinToString("")
        for (id in listOf(ascii("EH32MCU520"), null)) {
            val t = ClearRig(); t.ident = id
            val rep = t.run(t.permit(null))
            assertEquals(ClearResult.NOT_SENT, rep.steps.single().result); assertNull(rep.after)
            assertTrue(t.sent.isEmpty())
        }
        val t = ClearRig()
        t.run(t.permit("P1FC1-03"))
        assertEquals(1, t.r.link.sent.count { it == "22 F1 94" })
    }

    @Test fun onlyAClearYesCounts() {
        for ((answer, want) in listOf(
            "7EC037F1431" to ClearResult.REFUSED, "7EC037F1478\r7EC037F147F" to ClearResult.REFUSED,
            "7EC037F1478\r7EC0154" to ClearResult.ACCEPTED, "7EC037F1478" to ClearResult.UNKNOWN,
            "NO DATA" to ClearResult.UNKNOWN, "?" to ClearResult.UNKNOWN, "7ED0154" to ClearResult.UNKNOWN,
        )) {
            val t = ClearRig(answer = answer)
            val rep = t.run(t.permit("P1FC1-03"))
            assertEquals(answer, want, rep.steps.single().result)
            assertEquals(1, t.sent.size)
            assertEquals("the code is still there", Fate.STILL, rep.fate("7E4", t.code("P1FC1-03")))
        }
    }

    @Test fun unreadableRescanIsNotSuccess() {
        val t = ClearRig()
        val p = t.permit("P1FC1-03"); t.mute = true
        val rep = t.run(p)
        assertEquals(ClearResult.ACCEPTED, rep.steps.single().result)
        assertEquals(Fate.UNKNOWN, rep.fate("7E4", t.code("P1FC1-03")))
    }

    @Test fun untestedAfterClearingCountsAsGone() {
        val t = ClearRig()
        val old = t.code("P1FC1-03")
        val after = DtcScan(listOf(DtcReply("", "7E4", "", Answer.OK, listOf(Dtc("P1FC1-03", 0x50)), null, "")), t.r.elm, 0)
        val step = ClearStep("7E4", "", ClearResult.ACCEPTED, null, "")
        assertEquals(Fate.GONE, ClearReport(listOf(step), after).fate("7E4", old))
    }

    @Test fun clearAllStopsAtTheFirstFailure() {
        val t = ClearRig(answer = "7ED037F1422", ecus = setOf("7E5", "7E4"))
        assertEquals(listOf("7E5", "7E4"), t.scan.clearable.map { it.ecu })
        val rep = t.run(t.permit(null, "7E5"), t.permit(null, "7E4"))
        assertEquals(1, t.sent.size); assertEquals(1, rep.steps.size)
        assertEquals(Fate.NOT_SENT, rep.fate("7E4", t.code("P1D65-01")))
    }

    // ---- app updates ----
    private val sha = "ab".repeat(32)
    private fun rel(v: String, draft: Boolean = false, name: String = "maxus9-dash-$v.apk", digest: String = "sha256:$sha",
        host: String = "https://github.com/waivit/Maxus9EV_ODBII", size: Long = 678565) =
        """{"tag_name":"app-v$v","draft":$draft,"prerelease":true,"assets":[{"name":"$name","state":"uploaded",
        "size":$size,"digest":"$digest","browser_download_url":"$host/releases/download/app-v$v/$name"}]}"""
    private fun newest(current: String, vararg r: String) = Releases.newest(r.joinToString(",", "[", "]"), current)

    @Test fun updatePicksTheNewest() {
        val r = newest("0.4.0", rel("0.9.0"), rel("0.10.0"), rel("0.4.1"))!!
        assertEquals("0.10.0", r.version); assertEquals(sha, r.sha256); assertEquals(678565, r.size)
        assertNull("same version", newest("0.4.0", rel("0.4.0"), rel("0.3.1")))
        assertNull(newest("0.4.0"))
    }

    @Test fun updateSkipsAnythingUnusual() {
        for (bad in listOf(rel("0.5.0", draft = true), rel("0.5.0", name = "other.apk"), rel("0.5.0", digest = "null"),
            rel("0.5.0", host = "https://github.com/someone/else"), rel("0.5.0", size = 0), rel("0.5.0", size = 60_000_000),
            rel("0.5"), """{"tag_name":"fw-v9.0.0","draft":false,"assets":[]}""", "{}", "7"))
            assertEquals(bad, "0.4.1", newest("0.4.0", bad, rel("0.4.1"))?.version)
        assertThrows(IOException::class.java) { Releases.newest("<html>", "0.4.0") }
    }

    @Test fun updateFollowsTheRepositoryMove() {
        // Before and after the move to meritrise/EVLiveCheck (from 0.20.2).
        val moved = "https://github.com/meritrise/EVLiveCheck"
        assertEquals("$moved/releases/download/app-v0.21.0/maxus9-dash-0.21.0.apk",
            newest("0.20.2", rel("0.21.0", host = moved))?.url)
        assertEquals("0.21.0", newest("0.20.2", rel("0.21.0"))?.version)
        for (host in listOf("https://github.com/meritrise/Other", "https://github.com/someone/EVLiveCheck",
            "https://github.com/meritrise/EVLiveCheck.evil", "http://github.com/meritrise/EVLiveCheck"))
            assertNull(host, newest("0.20.2", rel("0.21.0", host = host)))
    }

    @Test fun downloadMustMatchExactly() {
        val data = ByteArray(40_000) { it.toByte() }
        val good = java.security.MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
        fun copy(size: Long, sha: String) = java.io.ByteArrayOutputStream()
            .also { Releases.copyVerified(data.inputStream(), it, Release("1.0.0", "", size, sha)) }.toByteArray()
        assertArrayEquals(data, copy(40_000, good))
        assertThrows(IOException::class.java) { copy(40_000, sha) }
        assertThrows(IOException::class.java) { copy(39_999, good) }
        assertThrows(IOException::class.java) { copy(40_001, good) }
    }

    /** Raw replies to "19 02 AF" photographed at the car on 2026-12-16; the last 7EB frame was cut off. */
    @Test fun recentAndHistory() {
        val s = scanWith { hdr, _ -> when (hdr) {
            "7E5" -> "7ED100B5902FFD56316 7ED21201E480020AAAA"
            "7E3" -> "7EB10275902FF162396 7EB2120D2698720D782 7EB228720D563166C1C 7EB2373006C3191006C " +
                "7EB24316D006C319416 7EB256C1DC0006CAAAA"
            "7E4" -> "7EC100B5902FF1D6501 7EC212E1FC10328AAAA"
            else -> null
        } }
        assertTrue(s.unread.isEmpty()); assertEquals(12, s.problems)
        val all = s.replies.flatMap { r -> r.codes.map { r.ecu to it } }
        assertEquals(listOf("U1563-16", "P1C73-00", "P3191-00", "P316D-00", "P3194-16", "P1DC0-00", "P1D65-01"),
            all.filter { it.second.isRecent }.map { it.second.code })
        assertEquals(listOf("U1563-16", "P1E48-00", "P1623-96", "U1269-87", "U1782-87", "P1FC1-03"),
            all.filterNot { it.second.isRecent }.map { it.second.code })
        assertEquals("P1D65-01", all.map { it.second }.filter { it.isRecent }.minByOrNull { it.urgency }!!.code)
        for ((st, want) in listOf(0x2E to Exist.NO, 0x28 to Exist.NO, 0x20 to Exist.NO, 0x6C to Exist.UNKNOWN,
            0x2F to Exist.YES, 0x41 to Exist.YES)) assertEquals(want, Dtc("X", st).exist)
        assertFalse("not tested is neither", Dtc("X", 0x50).isRecent)
        assertTrue(Dtc("X", null).isRecent)
        val rows = s.rows()                             // the table: 13 lines for 12 different codes
        assertEquals((1..13).toList(), rows.map { it.no })
        assertEquals(List(7) { Group.RECENT } + List(6) { Group.HISTORY }, rows.map { it.group })
        assertEquals("P1D65-01 CCU", rows[0].run { "${dtc.code} $ecu" })
        assertEquals(setOf("IMCU", "BMS"), rows.filter { it.dtc.code == "U1563-16" }.map { it.ecu }.toSet())
        // The buttons act on the reply and code of the line itself.
        assertTrue(rows.all { r -> r.reply.codes.any { it === r.dtc } })
    }

    // ---- trip ----
    /** Feeds one sample per second. [turnsPerKm] is what the pretend car really does. */
    private class Road(val scale: TurnsPerKm, val turnsPerKm: Double = 4500.0, start: Double = 1000.4) {
        val trip = Trip(scale)
        var now = 0L; var odo = start
        fun drive(seconds: Int, kw: Double, rpm: Double, readOdo: Boolean = true) = repeat(seconds) {
            trip.add(now, kw, rpm); now += 1000
            odo += rpm / 60 / turnsPerKm
            if (readOdo && it % 3 == 0) scale.odometer(Math.floor(odo))
        }
    }

    @Test fun distanceIsLearnedFromTheOdometer() {
        val saved = mutableListOf<Double>()
        val r = Road(TurnsPerKm { km, _ -> saved += km })
        r.drive(300, 15.0, 4500.0)                       // 60 km/h, 5 km: one end is missing
        assertNull(r.trip.per100(r.trip.total))
        r.drive(120, 15.0, 4500.0)
        assertTrue(saved.size >= 5)
        assertEquals(4500.0, r.scale.value!!, 4500 * 0.02)
        assertEquals(7.0, r.trip.km(r.trip.total)!!, 0.15)
        assertEquals("the first bar is worked out afterwards", 25.0, r.trip.per100(r.trip.finished(5, 8)[0])!!, 0.6)
    }

    @Test fun aGapTeachesNothing() {
        val r = Road(TurnsPerKm())
        repeat(8) { r.drive(50, 15.0, 4500.0); r.now += 60_000; r.odo += 1 }
        assertEquals(0.0, r.scale.learnedKm, 0.0)
        val jump = TurnsPerKm()
        for (km in 1..20) { jump.turned(100.0); jump.odometer(km.toDouble()) }
        assertEquals("100 turns cannot be a km", 0.0, jump.learnedKm, 0.0)
    }

    @Test fun tripCountsDrivingOnly() {
        val r = Road(TurnsPerKm(50.0, 225_000.0))
        fun bars() = r.trip.finished(5, 8)
        assertEquals(0, bars().size); assertNull(r.trip.per100(r.trip.total))
        r.drive(300, 12.0, 4500.0)
        assertEquals("a bar that still fills is not shown", 0, bars().size)
        r.drive(1, 12.0, 4500.0)                         // 5 km on 1 kWh
        assertEquals(20.0, r.trip.per100(bars().single())!!, 0.1)
        r.drive(300, 1.0, -1.0)                          // parked with the A/C on
        val parked = bars()[1]
        assertNull(r.trip.per100(parked)); assertEquals(1.0 / 12, parked.kwh, 0.01)
        val before = r.trip.total.kwh
        r.drive(300, -7.0, 0.0)                          // charging is not counted
        assertEquals(before, r.trip.total.kwh, 0.001)
        r.drive(300, -10.0, 4500.0)                      // regen downhill is
        assertTrue(r.trip.per100(bars()[3])!! < -10)
        r.now += 600_000; r.drive(301, 12.0, 4500.0)     // another app for 10 minutes leaves no hole
        assertEquals(listOf(0, 1, 2, 3, 4), bars().map { it.index }); assertTrue(bars().all { it.millis in 299_000L..301_000L })
        r.drive(1200, 12.0, 4500.0)
        assertEquals(8, bars().size); assertEquals(1, bars()[0].index)
    }

    @Test fun oneSetOfReadingsMakesEveryBarWidth() {
        val r = Road(TurnsPerKm(50.0, 225_000.0))
        for (m in 0 until 20) r.drive(60, 5.0 + m, 3000.0 + 100 * m)
        r.drive(1, 5.0, 3000.0)
        fun bars(step: Int) = r.trip.finished(step, 100)
        assertEquals(listOf(20, 4, 2), Trip.STEPS.map { bars(it).size })
        for (step in Trip.STEPS) {
            assertEquals(r.trip.total.kwh, bars(step).sumOf { it.kwh }, 1e-9)
            assertEquals(r.trip.total.turns, bars(step).sumOf { it.turns }, 1e-6)
        }
        assertEquals(bars(1).subList(5, 10).sumOf { it.kwh }, bars(5)[1].kwh, 1e-9)
        assertEquals(listOf(18, 19), r.trip.finished(1, 2).map { it.index })
    }

    @Test fun aTripGoesOnAfterTheAppWasClosed() {
        val scale = TurnsPerKm(50.0, 225_000.0)
        val r = Road(scale); r.drive(421, 12.0, 4500.0)
        val again = Trip.restore(r.trip.save(), scale)
        assertEquals(r.trip.total.kwh, again.total.kwh, 0.0); assertEquals(r.trip.total.millis, again.total.millis)
        assertEquals(r.trip.finished(1, 9).map { it.kwh }, again.finished(1, 9).map { it.kwh })
        // The clock of the device may have started again. The next reading counts nothing by itself.
        again.add(5_000, 12.0, 4500.0); assertEquals(r.trip.total.millis, again.total.millis)
        for (t in 1..180) again.add(5_000 + t * 1000L, 12.0, 4500.0)
        assertEquals(2, again.finished(5, 8).size); assertEquals(20.0, again.per100(again.finished(5, 8)[1])!!, 0.1)
        assertFalse("only numbers are kept", Regex("[A-Z]{3}").containsMatchIn(r.trip.save()))
    }

    @Test fun aDamagedTripFileStartsANewTrip() {
        val scale = TurnsPerKm(50.0, 225_000.0)
        val good = Road(scale).also { it.drive(200, 12.0, 4500.0) }.trip.save()
        for (bad in listOf(null, "", "x", "trip 1 turns", "trip 1 turns\n0 a 1 1", "trip 1 turns\n0 NaN 1 1", "trip 1 turns\n0 1.0 1.0", "trip 1 turns\n\n",
            good.dropLast(9) + " 1 2 3 4", good.replace("turns", "metres")))
            assertEquals("$bad", 0L, Trip.restore(bad, scale).total.millis)
        assertEquals("metres are not turns", 0L, Trip.restore(good, Trip.metres(), true).total.millis)
    }

    @Test fun aLongTripKeepsADayOfMinutes() {
        val r = Trip(TurnsPerKm(50.0, 225_000.0))
        for (t in 0..(26 * 360)) r.add(t * 10_000L, 6.0, 3000.0)
        assertEquals(6.0 * 26, r.total.kwh, 1e-6)
        assertEquals(24 * 60 + 2, r.save().trim().lines().size)
        assertEquals(1.0, r.finished(10, 12).last().kwh, 1e-6)
    }

    @Test fun tripTakesEachReadingOnce() {
        val r = Rig(DemoLink()); r.elm.init()
        val trip = Trip(TurnsPerKm(50.0, 225_000.0))
        repeat(20) { r.live.cycle(Board.TRIP); r.now += 500; repeat(3) { trip.add(r.live.snapshot()) } }
        assertTrue(trip.total.millis in 9_000L..15_000L); assertTrue(trip.total.turns > 0)
    }

    @Test fun cellsAreReadEverySixSecondsAndModulesEveryThirty() {
        val r = Rig(DemoLink()); r.elm.init()
        repeat(40) { r.live.cycle(Board.BATTERY); r.now += 1000 }
        assertEquals(7, r.link.sent.count { it == "22 B0 58" })
        for (did in MAXUS9.modules!!.dids) assertEquals(did, 2, r.link.sent.count { it == "22 ${did.take(2)} ${did.drop(2)}" })
    }

    /** Raw value and dash side by side at the car: 2026-07-17, 2026-08-14, 2026-12-16. */
    @Test fun chargeAsOnTheDash() {
        for ((raw, dash) in listOf(45.2 to 49, 47.7 to 51, 48.2 to 52, 75.2 to 80)) {
            assertEquals(dash, DashSoc(raw, MAXUS9.dashFit).percent); assertTrue(DashSoc(raw, MAXUS9.dashFit).compared)
        }
        for (raw in listOf(0.0, 20.0, 44.9, 76.1, 100.0)) assertFalse(DashSoc(raw, MAXUS9.dashFit).compared)
        assertEquals(100, DashSoc(100.0, MAXUS9.dashFit).percent)
    }

    @Test fun tableKeepsUntestedLast() {
        val s = scanWith { hdr, cmd -> when {
            hdr == "7E4" -> "7EC100B5902FF1D6501 7EC21501FC10328AAAA"
            cmd == "03" -> "7E80443010133"
            else -> null
        } }
        assertEquals(listOf("P0133 OBD RECENT", "P1FC1-03 CCU HISTORY", "P1D65-01 CCU UNTESTED"),
            s.rows().map { "${it.dtc.code} ${it.ecu} ${it.group}" })
        assertTrue(scanWith { _, _ -> null }.rows().isEmpty())
    }

    // ---- 12 V test board, stored records, meanings ----
    @Test fun testBoard() {
        val r = Rig(DemoLink()); r.elm.init()
        val ex = Extremes { r.now }
        val live = LiveReader(r.elm, MAXUS9, { r.now }, ex::add)
        repeat(3) { assertTrue(live.cycle(Board.TEST) > 0) }
        val s = live.snapshot()
        assertEquals(14.125, s[Pid.DCDC_V]!!, 1e-9); assertEquals(13.9, s[Pid.IMCU_12V]!!, 1e-9)
        assertEquals(0.225, s.wiringDrop!!, 1e-9); assertEquals(true, s.dcdcAddsUp)
        assertEquals(0.0, s[Pid.DCDC_FLAGS]!!, 0.0); assertEquals(40.0, s[Pid.DCDC_TEMP]!!, 0.0)
        assertEquals(13.0, s[Pid.DCDC_LOAD]!!, 0.0); assertEquals(8191.5, s[Pid.INSULATION]!!, 0.0)
        assertTrue(s[Pid.OBD_12V]!! in 13.7..14.1); assertNotNull(ex[Pid.OBD_12V]); assertNull(ex[Pid.DCDC_A])
        assertTrue(r.link.sent.all(SafetyGate::allowed))
        val sent = r.link.sent.size; live.cycle(Board.MAIN)
        assertFalse("other boards never ask for it", "ATRV" in r.link.sent.drop(sent))
        r.now += 6_000
        assertNull("stale", s.wiringDrop); assertNull(s.dcdcAddsUp); assertNull(s[Pid.OBD_12V])
    }

    /** Our own scans of 2026-08-21 and 2026-08-24: raw B021, B022, B023. */
    @Test fun dcdcScansAddUp() {
        for ((v, a, w) in listOf(Triple(113, 28, 400), Triple(113, 30, 427), Triple(114, 29, 418), Triple(114, 24, 344), Triple(113, 27, 397))) {
            val r = Rig(object : DemoLink() {
                override fun ccu(did: String) = when (did) { "B021" -> "%04X".format(v); "B022" -> "%04X".format(a); "B023" -> "%04X".format(w); else -> null }
            }); r.elm.init(); r.live.cycle(Board.TEST)
            assertEquals(true, r.live.snapshot().dcdcAddsUp)
        }
        val bad = Rig(object : DemoLink() { override fun ccu(did: String) = if (did == "B023") "0320" else super.ccu(did) })
        bad.elm.init(); bad.live.cycle(Board.TEST)
        assertEquals(false, bad.live.snapshot().dcdcAddsUp)
    }

    @Test fun supplyIsWatchedWhileTheCarIsSilent() {
        var volts = "12.4V"
        val r = Rig(object : DemoLink() {
            override fun data(did: String): String? = null
            override fun ccu(did: String): String? = null
            override fun reply(cmd: String) = if (cmd == "ATRV") volts else super.reply(cmd)
        }); r.elm.init()
        val ex = Extremes { r.now }
        val live = LiveReader(r.elm, MAXUS9, { r.now }, ex::add)
        assertEquals("the car itself is silent", 0, live.cycle(Board.TEST))
        assertEquals(12.4, live.snapshot()[Pid.OBD_12V]!!, 0.0)
        r.now = 5000; volts = "8.7V"; live.cycle(Board.TEST); volts = "14.1"; live.cycle(Board.TEST)
        assertEquals(8.7, ex[Pid.OBD_12V]!!.low, 0.0); assertEquals(14.1, ex[Pid.OBD_12V]!!.high, 0.0)
        assertTrue(ex[Pid.OBD_12V]!!.lowAt >= 5000)
        for (bad in listOf("?", "", "OK", "0.0V", "45.1V")) { volts = bad; assertNull(bad, r.elm.supplyVolts()) }
        ex.reset(); assertNull(ex[Pid.OBD_12V])
    }

    private fun freeze(reply: (String) -> String): Pair<List<FreezeReply>, List<String>> {
        val log = mutableListOf<String>()
        val elm = Elm327(object : DemoLink() {
            override fun reply(cmd: String) = if (cmd.startsWith("19 0")) reply(cmd) else super.reply(cmd)
        }, { log += it }, { 0 }, {})
        return FreezeReader(elm).read("7E4", Dtc("P1D65-01", 0x2E, "1D 65 01")) to log
    }

    @Test fun storedRecords() {
        val (l, _) = freeze { if (it == "19 04 1D 65 01 FF") "7EC100C59041D65012E\r7EC210101B0210018AA" else "7EC037F1912" }
        assertEquals(listOf("19 04 1D 65 01 FF", "19 06 1D 65 01 FF"), l.map { it.request })
        assertEquals(Answer.OK, l[0].answer); assertEquals("0101B0210018", hex(l[0].data))
        assertEquals(Answer.REFUSED, l[1].answer); assertEquals(0x12, l[1].nrc)
        val (none, _) = freeze { if (it.startsWith("19 04")) "7EC0659041D65012E" else "NO DATA" }
        assertEquals(Answer.OK, none[0].answer); assertEquals(0, none[0].data.size); assertEquals(Answer.NONE, none[1].answer)
        // Another code's record, another ECU, and cut or overflowing replies are not accepted.
        assertEquals(Answer.INCOMPLETE, freeze { "7EC0659041FC10328" }.first[0].answer)
        assertEquals(Answer.NONE, freeze { "7ED0659041D65012E" }.first[0].answer)
        assertEquals(Answer.INCOMPLETE, freeze { "7EC101459041D65012E" }.first[0].answer)
        assertEquals(Answer.TOO_LONG, freeze { "7EC144059041D65012E BUFFER FULL" }.first[0].answer)
    }

    @Test fun vinNeverLeavesAStoredRecord() {
        // Synthetic VIN "ABCDEFGHJ12345678" spread over frames; also in a reply that was cut short.
        val vin = "ABCDEFGHJ12345678".map { "%02X".format(it.code) }
        val body = "59041D65012E" + "01" + vin.joinToString("") + "00"
        val total = body.length / 2
        val frames = listOf("7EC1%03X%s".format(total, body.take(12))) +
            body.drop(12).chunked(14).mapIndexed { i, c -> "7EC2%X%s".format(i + 1, c) }
        for (reply in listOf(frames.joinToString("\r"), frames.joinToString("\r").replace("7EC1019", "7EC1039"))) {
            val (l, log) = freeze { reply }
            val shown = l[0].raw + hex(l[0].data) + log.joinToString()
            for (piece in vin.windowed(3)) assertFalse(piece.joinToString(""), piece.joinToString("") in shown)
            assertTrue("**" in l[0].raw); assertTrue("7EC10" in l[0].raw)
        }
        val glued = SafetyGate.scrubFrames(frames.joinToString(""))
        for (piece in vin.windowed(3)) assertFalse(piece.joinToString("") in glued)
        val plain = "7EC100B5902FF1D6501 7EC212E1FC10328AAAA"
        assertEquals(plain, SafetyGate.scrubFrames(plain)); assertEquals("NO DATA", SafetyGate.scrubFrames("NO DATA"))
    }

    @Test fun meaningsDependOnTheEcu() {
        for (k in listOf("7E4 P1D65-01", "7E4 P1FC1-03", "7E5 U1563-16", "7E5 P1E48-00", "7E3 U1563-16", "7E3 P1C73-00", "7E3 P3191-00",
            "7E3 P316D-00", "7E3 P3194-16", "7E3 P1DC0-00", "7E3 P1623-96", "7E3 U1269-87", "7E3 U1782-87"))
            assertNotNull(k, MAXUS9.meaning(k.take(3), k.drop(4)))
        assertNull(MAXUS9.meaning("7E5", "P1DC0-00")); assertNull(MAXUS9.meaning("7E3", "P1DC0-01"))
    }

    @Test fun deadLinkIsReported() {
        val r = Rig(object : DemoLink() { override fun poll() = "" })
        assertNull(r.elm.command("ATI")); assertNull(r.elm.command("ATI"))
        assertThrows(IOException::class.java) { r.elm.command("ATI") }
    }
}

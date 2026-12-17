package app.maxus9.dash

import app.maxus9.dash.core.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import kotlin.concurrent.thread

/** The BLE link on a pretend radio. It proves the order of things, not that a real adapter works. */
class BleLinkTest {
    private fun id(short: String) = "0000$short-0000-1000-8000-00805F9B34FB"
    private val vgate = "E7810A71-73AE-499D-8C15-FAA9AEF0C3F2"
    private fun service(uuid: String, vararg chars: BleChar) = BleService(uuid, chars.toList())
    private val rx = BleChar(id("2AF0"), true, false)
    private val tx = BleChar(id("2AF1"), false, true)
    private val good = listOf(service(id("1800"), BleChar(id("2A00"), false, true)), service(id("18F0"), rx, tx))

    /** A radio with the pretend car behind it. [size] is what it can send at once. */
    private open inner class Radio(val list: List<BleService> = good, val size: Int = 23, val car: DemoLink = DemoLink()) : BleRadio {
        lateinit var events: BleEvents
        val sent = mutableListOf<String>()
        var channel: BleChannel? = null
        var closes = 0
        private val line = StringBuilder()

        override fun connect(events: BleEvents): Boolean { this.events = events; events.connected(); return true }
        override fun requestMtu(size: Int): Boolean { events.mtu(this.size); return true }
        override fun discover(): Boolean { events.discovered(); return true }
        override fun services() = list
        override fun listen(channel: BleChannel): Boolean { this.channel = channel; events.listening(); return true }
        override fun send(channel: BleChannel, part: ByteArray): Boolean {
            assertTrue("too long for one packet", part.size <= size - 3)
            val text = String(part, Charsets.US_ASCII)
            sent += text
            events.sent()
            line.append(text)
            if (text.endsWith("\r")) {
                car.write(line.toString()); line.setLength(0)
                car.poll().toByteArray(Charsets.ISO_8859_1).toList().chunked(size - 3).forEach { events.received(it.toByteArray()) }
            }
            return true
        }
        override fun close() { closes++ }
    }

    private fun fails(type: Class<out Throwable> = IOException::class.java, what: () -> Unit) = assertThrows(type, what)

    @Test fun channelsAreChosenByWhatTheyCanDo() {
        fun picked(vararg s: BleService) = BleUart.pick(s.toList())?.let { listOf(it.service, it.rx, it.tx).map(BleUart::name) }
        assertEquals(listOf("18F0", "2AF0", "2AF1"), BleUart.pick(good)!!.let { listOf(it.service, it.rx, it.tx).map(BleUart::name) })
        assertEquals("the numbers the other way round", listOf("18F0", "2AF1", "2AF0"),
            picked(service(id("18F0"), BleChar(id("2AF0"), false, true), BleChar(id("2AF1"), true, false))))
        assertEquals(listOf("FFF0", "FFF1", "FFF2"), picked(service(id("FFF0"), BleChar(id("FFF2"), false, true), BleChar(id("FFF1"), true, false))))
        assertEquals("one for both", listOf("FFE0", "FFE1", "FFE1"), picked(service(id("FFE0"), BleChar(id("FFE1"), true, true))))
        assertEquals("the second can do both, the first only send", listOf("FFF0", "FFF1", "FFF2"),
            picked(service(id("FFF0"), BleChar(id("FFF1"), true, true), BleChar(id("FFF2"), false, true))))
        val both = BleChar("BEF8D6C9-9C21-4C9E-B632-BD58C1009F9F", true, true)
        assertEquals(listOf(vgate, both.uuid, both.uuid), picked(service(vgate, both)))
        assertNull("only sends", picked(service(id("FFF0"), BleChar(id("FFF1"), true, false))))
        assertNull(picked(service(id("1800"), BleChar(id("2A00"), true, true)), service(id("ABCD"), BleChar(id("0001"), true, true))))
        assertNull(picked())
    }

    @Test fun nothingIsSentToAnUnknownDevice() {
        val r = Radio(listOf(service(id("1800")), service(id("FE59"), BleChar(id("0001"), true, true))))
        val e = fails(UnknownAdapterException::class.java) { BleLink(r).open() } as UnknownAdapterException
        assertEquals(listOf("1800", "FE59"), e.services)
        assertTrue(r.sent.isEmpty()); assertNull(r.channel); assertTrue(r.closes > 0)
    }

    /** The same car over both links gives the same commands and the same values. */
    @Test fun smallPacketsChangeNothing() {
        fun values(link: Link, sent: () -> List<String>): Pair<List<String>, List<Any?>> {
            var now = 0L
            val elm = Elm327(link, {}, { now }, { now += it }); elm.init()
            val live = LiveReader(elm, MAXUS9, { now })
            for (b in Board.values()) repeat(3) { live.cycle(b); now += 2000 }
            live.cycle(Board.BATTERY); live.cycle(Board.BATTERY)
            val s = live.snapshot()
            val scan = DtcReader(elm, MAXUS9.ecus).scan()
            return sent() to Pid.values().map { s[it] } + (0..11).map { s.module(it)?.v1 } + scan.rows().map { it.dtc.code } + scan.replies.map { it.raw }
        }
        val classic = DemoLink().let { l -> values(l) { l.sent.toList() } }
        for (size in listOf(23, 50, 247)) {
            val r = Radio(size = size)
            val ble = values(BleLink(r).open()) { r.car.sent.toList() }
            assertEquals("$size", classic, ble)
        }
        assertTrue("one of the replies needs more than one packet", classic.second.filterIsInstance<String>().any { it.length > 40 })
    }

    @Test fun longCommandsGoOutInOrder() {
        val r = Radio(); val link = BleLink(r).open()
        link.write("22 F1 94 1234567890 ABCDEFGHIJ\r")
        assertEquals(listOf("22 F1 94 1234567890 ", "ABCDEFGHIJ\r"), r.sent)
    }

    @Test fun aRefusedMtuIsNoProblem() {
        val r = object : Radio() { override fun requestMtu(size: Int) = false }
        BleLink(r).open().write("ATZ\r")
        assertEquals(listOf("ATZ\r"), r.sent)
    }

    @Test fun everyFailedStepClosesTheRadio() {
        val why = "BLE connection lost (status 133)"
        val broken = listOf(
            object : Radio() { override fun connect(events: BleEvents) = false },
            object : Radio() { override fun connect(events: BleEvents): Boolean { events.lost(why); return true } },
            object : Radio() { override fun discover() = false },
            object : Radio() { override fun discover(): Boolean { events.lost(why); return true } },
            object : Radio() { override fun listen(channel: BleChannel) = false },
            object : Radio() { override fun listen(channel: BleChannel): Boolean { events.lost(why); return true } })
        for (r in broken) { fails { BleLink(r).open() }; assertTrue(r.closes > 0); assertTrue(r.sent.isEmpty()) }
    }

    @Test fun aLinkThatDropsNeverSendsAgain() {
        for (how in listOf<(BleEvents) -> Boolean>({ it.lost("gone"); true }, { false })) {
            var broken = false
            val r = object : Radio() {
                override fun send(channel: BleChannel, part: ByteArray): Boolean {
                    if (!broken) return super.send(channel, part)
                    sent += "lost"
                    return how(events)
                }
            }
            val elm = Elm327(BleLink(r).open()); elm.init()
            broken = true
            fails { elm.command("22 B0 46") }
            broken = false
            val before = r.sent.size
            fails { elm.command("22 B0 46") }
            assertEquals("one try, and nothing after it", before, r.sent.size)
            assertEquals(1, r.sent.count { it == "lost" }); assertTrue(r.closes > 0)
        }
    }

    @Test fun whatArrivedBeforeTheDropIsStillRead() {
        val r = Radio(); val link = BleLink(r).open()
        r.events.received("OK\r>".toByteArray()); r.events.lost("gone")
        assertEquals("OK\r>", link.poll())
        fails { link.poll() }
    }

    /** Stop is pressed while the adapter does not answer: the worker must come back at once. */
    @Test(timeout = 5_000) fun closingEndsAConnectionThatHangs() {
        val r = object : Radio() { override fun connect(events: BleEvents): Boolean { this.events = events; return true } }
        val link = BleLink(r)
        thread { Thread.sleep(200); link.close() }
        fails { link.open() }
        assertTrue(r.sent.isEmpty())
    }
}

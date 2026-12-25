package app.maxus9.dash

import app.maxus9.dash.core.*
import org.junit.Assert.*
import org.junit.Test

/** The first-start setup (0.22.0): where a problem is fixed, the adapter list and the car question. */
class SetupTest {
    @Test fun everyProblemHasItsStep() {
        assertEquals(Step.ALLOW, Fix.step(Problem.NOT_ALLOWED))
        assertEquals(Step.BLUETOOTH, Fix.step(Problem.BLUETOOTH_OFF))
        assertEquals(Step.FIND, Fix.step(Problem.NO_ADAPTER))
        assertEquals(Step.FIND, Fix.step(Problem.BAD_ADAPTER))
        assertEquals(Step.CAR, Fix.step(Problem.OTHER_CAR))
    }

    @Test fun theStepsComeInOrder() {
        assertEquals(Step.ALLOW, Fix.next(false, false, false, false, false))
        assertEquals(Step.BLUETOOTH, Fix.next(true, false, true, true, true))
        assertEquals(Step.FIND, Fix.next(true, true, false, false, false))
        assertEquals(Step.CONNECT, Fix.next(true, true, true, false, false))
        assertEquals(Step.CAR, Fix.next(true, true, true, true, false))
        assertEquals(Step.DONE, Fix.next(true, true, true, true, true))
    }

    @Test fun onlyANewUserGetsTheSetupByItself() {
        assertTrue(Fix.firstStart(setupDone = false, adapterSaved = false))
        assertFalse("someone who used the app before", Fix.firstStart(setupDone = false, adapterSaved = true))
        assertFalse(Fix.firstStart(setupDone = true, adapterSaved = false))
        assertFalse("a reconnect while driving keeps the page", Fix.opens(userAction = false))
        assertTrue(Fix.opens(userAction = true))
        assertFalse(Fix.toSystemPage(1)); assertTrue(Fix.toSystemPage(2))
    }

    @Test fun theStatusIsOneWord() {
        assertEquals(Chip.LIVE, Fix.link("Reading from the car"))
        assertEquals(Chip.LIVE, Fix.link("Reading, but the car did not say its model · values may be wrong"))
        assertEquals(Chip.LIVE, Fix.link("ELM327 connected · no profile for this car yet"))
        assertEquals(Chip.DEMO, Fix.link(Demo.STATUS))
        // 0.25.0 (owner): connecting has its own state; the wait between tries does not.
        assertEquals(Chip.CONNECTING, Fix.link("Connecting to the ELM327…"))
        for (t in listOf("ELM327 connected, but the car is silent · switch the car to READY",
                "No ELM327 chosen · ${Fix.TAP}", "Stopped · the ELM327 is free for other apps", "Cannot connect · trying again in 5 s"))
            assertEquals(t, Chip.DISCONNECTED, Fix.link(t))
    }

    @Test fun theDialShowsSevenStates() {
        // 0.25.0 (owner chose the dial): one picture per situation, the actions stay as before.
        assertEquals(Dial.LIVE, Fix.dial("Reading from the car"))
        assertEquals(Dial.UNCERTAIN, Fix.dial("Reading, but the car did not say its model · values may be wrong"))
        assertEquals(Dial.UNCERTAIN, Fix.dial("ELM327 connected · no profile for this car yet"))
        assertEquals(Dial.CONNECTING, Fix.dial("Connecting to the ELM327…"))
        assertEquals(Dial.STOPPED, Fix.dial("Stopped · the ELM327 is free for other apps"))
        assertEquals(Dial.CAR_SILENT, Fix.dial("ELM327 connected, but the car is silent · switch the car to READY"))
        assertEquals(Dial.DEMO, Fix.dial(Demo.STATUS))
        for (t in listOf("Cannot connect · trying again in 5 s", "Cannot connect · trying again in 12 s",
                "Adapter not found, but one with its name is near · ${Fix.TAP}", "Bluetooth is off · ${Fix.TAP}",
                "Bluetooth is not allowed yet · ${Fix.TAP}", "No ELM327 chosen · ${Fix.TAP}",
                "This device has no Bluetooth the app can use", "The app does not know this BLE adapter · ${Fix.TAP}",
                "This BLE device does not answer like an ELM327 · ${Fix.TAP}", "This is not a MAXUS 9 · ${Fix.TAP}"))
            assertEquals(t, Dial.ERROR, Fix.dial(t))
        // Uncertain readings still read (Stop); a silent car and a stop are reconnected by a tap.
        assertEquals(Chip.LIVE, Dial.UNCERTAIN.chip)
        for (d in listOf(Dial.STOPPED, Dial.CAR_SILENT, Dial.ERROR)) assertEquals(d.name, Chip.DISCONNECTED, d.chip)
        assertEquals(Chip.CONNECTING, Dial.CONNECTING.chip)
        assertEquals(Chip.DEMO, Dial.DEMO.chip)
    }

    @Test fun oneListForBothKinds() {
        val classic = listOf(
            Seen("AA", "Galaxy Buds", false, true, null),
            Seen("BB", "OBDII", false, true, null),
            Seen("BB", "OBDII", false, true, -60),        // paired and seen again: the signal is kept
            Seen("CC", "Living room TV", false, false, -40),
        )
        val ble = listOf(
            Seen("BB", "OBDII", true, false, -55),        // the same device as BLE: BLE wins (0.24.0)
            Seen("DD", "OBDII", true, false, -50),        // its second BLE address: shown once
            Seen("EE", "IOS-Vlink", true, false, -70),
            Seen("FF", "", true, false, -30),
        )
        val list = Adapters.merge(classic, ble)
        assertEquals(listOf("BB", "EE", "AA", "CC"), list.map { it.address })
        assertTrue("used as BLE first", list.first().ble)
        assertEquals("its Classic side is the fallback", "BB", list.first().classic)
        assertTrue(list.first().paired)
        assertEquals(-55, list.first().rssi)
        assertNull("only BLE: nothing to fall back to", list.single { it.address == "EE" }.classic)
        assertNull("only Classic", list.single { it.address == "AA" }.classic)
        assertTrue(list.single { it.address == "EE" }.ble)
        assertEquals("OBDII · strong signal", Adapters.label(list[0]))
        assertEquals("Galaxy Buds · paired", Adapters.label(list[2]))
        // A dual adapter with two addresses: one row, BLE, with the Classic address kept.
        val dual = Adapters.merge(listOf(Seen("C1", "Vgate iCar Pro", false, false, -70)),
            listOf(Seen("B1", "Vgate iCar Pro", true, false, -60)))
        assertEquals(1, dual.size); assertEquals("B1", dual[0].address); assertEquals("C1", dual[0].classic)
        assertTrue(listOf("Vgate iCar Pro", "Veepeak", "KONNWEI KW902", "OBDLink MX").all(Adapters::likely))
        assertEquals(listOf("1234", "0000"), Adapters.PINS)
    }

    private class Rig(link: DemoLink) {
        var now = 0L
        val link = link
        val elm = Elm327(link, {}, { now }, { now += it }).also { it.init() }
    }

    @Test fun theCarSaysWhichModelItIs() {
        val cars = listOf(AIONV, MAXUS9, OTHER)
        val maxus = Rig(DemoLink())
        val found = CarFinder(cars).find(maxus.elm)
        assertSame(MAXUS9, (found as CarFind.Found).car)
        // Only each profile's own identify read is sent, and every one passes the gate.
        val asked = maxus.link.sent.filter { !it.startsWith("AT") }
        assertEquals(listOf("22 F1 97", "22 F1 94"), asked)
        assertTrue(maxus.link.sent.all(SafetyGate::allowed))

        val mg = Rig(object : DemoLink() {
            override fun data(did: String) = if (did == "F194") "4D47344D4355" else super.data(did)      // "MG4MCU"
        })
        assertSame(CarFind.Unknown, CarFinder(cars).find(mg.elm))

        val asleep = Rig(object : DemoLink() { override fun data(did: String): String? = null })
        assertSame(CarFind.Silent, CarFinder(cars).find(asleep.elm))
        assertSame("no profile with a model", CarFind.Silent, CarFinder(listOf(OTHER)).find(Rig(DemoLink()).elm))
    }
}

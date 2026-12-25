package app.maxus9.dash

import app.maxus9.dash.core.CarRows
import app.maxus9.dash.core.CarRows.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.26.0: the words of the car screen (Android Auto). */
class CarRowsTest {
    @Test fun theChargeSaysHowOldItIs() {
        assertEquals("78 %", CarRows.charge(78, 77, "08:12"))
        assertEquals("the last one seen, with its time", "77 % at 08:12", CarRows.charge(null, 77, "08:12"))
        assertEquals(CarRows.NO_DATA, CarRows.charge(null, null, null))
    }

    @Test fun powerAndRegen() {
        assertEquals("20.3 kW", CarRows.power(20.31))
        assertEquals("12.0 kW regen", CarRows.power(-12.0))
        assertEquals("no minus sign for a tiny negative", "0.0 kW", CarRows.power(-0.01))
        assertEquals(CarRows.NO_DATA, CarRows.power(null))
    }

    @Test fun theTripSaysWhatIsNotKnownYet() {
        assertEquals("12.4 km · 2.1 kWh · 17.0 kWh/100 km", CarRows.trip(12.4, 2.1, 17.0))
        assertEquals("0.2 km · 0.1 kWh · kWh/100 km after 0.3 km", CarRows.trip(0.2, 0.1, null))
        assertEquals("Distance learning · 1.5 kWh", CarRows.trip(null, 1.5, null))
    }

    @Test fun statusInTheWordsOfTheNotification() {
        assertEquals("Stopped · press Start", CarRows.status(recording = false, everAnswered = false, answering = false, phoneShown = false))
        assertEquals("Waiting for the car", CarRows.status(recording = true, everAnswered = false, answering = false, phoneShown = false))
        assertEquals("No answer · stops by itself after 5 minutes", CarRows.status(recording = true, everAnswered = true, answering = false, phoneShown = false))
        assertEquals("No answer", CarRows.status(recording = true, everAnswered = true, answering = false, phoneShown = true))
        assertEquals("Recording this trip", CarRows.status(recording = true, everAnswered = true, answering = true, phoneShown = false))
    }

    // Option A "Overview" chosen by the owner: a Drive row and a This trip row.
    @Test fun theStateOfTheLink() {
        assertEquals(State.STOPPED, CarRows.state(recording = false, everAnswered = true, answering = true))
        assertEquals(State.WAITING, CarRows.state(recording = true, everAnswered = false, answering = false))
        assertEquals(State.NO_ANSWER, CarRows.state(recording = true, everAnswered = true, answering = false))
        assertEquals(State.RECORDING, CarRows.state(recording = true, everAnswered = true, answering = true))
    }

    @Test fun theDriveRowLongestFirstThenShorter() {
        assertEquals("Recording · Charge 72% · Out 42.5 kW · 4,210 rpm",
            CarRows.drive(State.RECORDING, 72, 72, null, 42.5, hasSpeed = false, motion = 4210.0).first())
        assertEquals(listOf("Recording · Charge 72% at 08:12 · Regen 18.4 kW · 54 km/h",
                "Recording · 72% at 08:12 · Regen 18.4 kW", "Recording · 72% at 08:12 · Regen"),
            CarRows.drive(State.RECORDING, null, 72, "08:12", -18.4, hasSpeed = true, motion = 54.0))
        assertEquals("no answer: no power or speed, only the charge with its time",
            listOf("No answer · Charge 72% at 08:12", "No answer · 72% at 08:12"),
            CarRows.drive(State.NO_ANSWER, 80, 72, "08:12", 10.0, hasSpeed = false, motion = 100.0))
        assertEquals(listOf("Waiting for the car", "Waiting"), CarRows.drive(State.WAITING, null, null, null, null, false, null))
        assertEquals(listOf("Stopped"), CarRows.drive(State.STOPPED, null, null, null, null, false, null))
        assertEquals("a saved charge never without its time", listOf("Stopped"),
            CarRows.drive(State.STOPPED, null, 72, null, null, false, null))
    }

    @Test fun theTripRowKeepsTotalsWhenTheCarIsSilent() {
        assertEquals(listOf("42.5 km · 7.4 kWh · 17.4 kWh/100 km", "42.5 km · 17.4 kWh/100 km"),
            CarRows.tripVariants(State.RECORDING, 42.5, 7.4, 17.4))
        assertEquals(listOf("42.5 km · 7.4 kWh · 17.4 kWh/100 km", "42.5 km · 17.4 kWh/100 km"),
            CarRows.tripVariants(State.NO_ANSWER, 42.5, 7.4, 17.4))
        assertEquals(listOf("Distance learning · 1.5 kWh", "Distance learning"), CarRows.tripVariants(State.RECORDING, null, 1.5, null))
        assertEquals(listOf(CarRows.NO_DATA), CarRows.tripVariants(State.STOPPED, 42.5, 7.4, 17.4))
        assertEquals(listOf(CarRows.NO_DATA), CarRows.tripVariants(State.WAITING, null, null, null))
    }

    @Test fun phoneMessagesAreTwoShortLines() {
        for (n in CarRows.Notice.values()) {
            val lines = n.text.split("\n")
            assertEquals(n.name, 2, lines.size)
            assertTrue(n.name, lines[1].startsWith("When parked"))
        }
    }
}

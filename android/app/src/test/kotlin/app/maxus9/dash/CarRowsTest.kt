package app.maxus9.dash

import app.maxus9.dash.core.CarRows
import org.junit.Assert.assertEquals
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
}

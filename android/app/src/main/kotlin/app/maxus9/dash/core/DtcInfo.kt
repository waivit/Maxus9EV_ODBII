package app.maxus9.dash.core

/**
 * Meanings of the codes read on this car, each looked up in SAIC's MG4 DTC
 * manual (docs/findings/17-dtc-meanings.md). Looked up by ECU *and* code: the
 * same code means something else in another ECU.
 */
object DtcInfo {
    const val SOURCE = "Meanings come from SAIC's MG4 manual, not from a MAXUS 9 manual · have a workshop confirm them"

    fun meaning(ecu: String, code: String): String? = MEANINGS["$ecu $code"]

    private const val LOW_12V = "12 V supply below 9 V"
    private val MEANINGS = mapOf(
        "7E4 P1D65-01" to "DC-DC output below 3 V, or a B+/B− connection fault",
        "7E4 P1FC1-03" to "AC charging stopped: abnormal control signal from the charger",
        "7E4 U1563-16" to LOW_12V,
        "7E5 P1E48-00" to "12 V supply below 9 V for more than 2 seconds",
        "7E5 U1563-16" to LOW_12V,
        "7E3 U1563-16" to LOW_12V,
        "7E3 P3191-00" to "The power-supply chip in the unit failed its self-test",
        "7E3 P3194-16" to "The unit reset itself",
        "7E3 P316D-00" to "Motor power limited",
        "7E3 P1DC0-00" to "Rotor angle not plausible",
        "7E3 P1C73-00" to "Drive blocked: high torque while hardly turning",
        "7E3 P1623-96" to "Traction motor fault",
        "7E3 U1269-87" to "Lost communication with the driver-assistance unit",
        "7E3 U1782-87" to "Missing data from the driver-assistance unit",
    )
}

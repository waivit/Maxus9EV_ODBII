package app.maxus9.dash.core

import java.util.Locale

/**
 * The words of the car screen (Android Auto), apart from Android so they can be tested.
 * Every value comes from readings the app has anyway; nothing here asks the car.
 */
object CarRows {
    const val NO_DATA = "No data"

    enum class State(val label: String) {
        STOPPED("Stopped"), WAITING("Waiting for the car"), RECORDING("Recording"), NO_ANSWER("No answer")
    }

    enum class Notice(val text: String) {
        NO_BLUETOOTH("Bluetooth unavailable.\nWhen parked, check your phone."),
        NOT_ALLOWED("Bluetooth permission needed.\nWhen parked, allow it in the phone app."),
        BLUETOOTH_OFF("Bluetooth is off.\nWhen parked, enable it on your phone."),
        NO_ADAPTER("No adapter selected.\nWhen parked, choose one in the phone app."),
        OTHER_CAR("Car profile needed.\nWhen parked, choose a car in the phone app."),
        REFUSED("Could not start.\nWhen parked, tap Connect in the phone app."),
        DEMO("Demo runs on your phone only.\nWhen parked, stop it in the phone app.")
    }

    fun state(recording: Boolean, everAnswered: Boolean, answering: Boolean) = when {
        !recording -> State.STOPPED
        !everAnswered -> State.WAITING
        !answering -> State.NO_ANSWER
        else -> State.RECORDING
    }

    /** A saved charge is meaningful only with its observation time. */
    fun charge(now: Int?, last: Int?, lastAt: String?, compact: Boolean = false): String {
        val unit = if (compact) "%" else " %"
        return when {
            now != null -> "$now$unit"
            last != null && !lastAt.isNullOrBlank() -> "$last$unit at $lastAt"
            else -> NO_DATA
        }
    }

    private const val REGEN_LIMIT = -0.05

    private fun direction(kw: Double?) = when {
        kw == null -> null
        kw < REGEN_LIMIT -> "Regen"
        kw >= 0.05 -> "Out"
        else -> null
    }

    /** Direction comes first on the car display so the host cannot cut it off after the value. */
    fun power(kw: Double?, directionFirst: Boolean = false): String {
        if (kw == null) return NO_DATA
        val direction = direction(kw)
        val regen = kw < REGEN_LIMIT
        val value = String.format(Locale.US, "%.1f kW", if (regen) -kw else maxOf(kw, 0.0))
        return when {
            directionFirst && direction != null -> "$direction $value"
            regen -> "$value regen"
            else -> value
        }
    }

    /** Preferred text first. The car may stop answering before the charge itself expires. */
    fun drive(state: State, now: Int?, last: Int?, lastAt: String?, kw: Double?,
              hasSpeed: Boolean, motion: Double?): List<String> {
        if (state == State.WAITING) return listOf(state.label, "Waiting")
        val live = state == State.RECORDING
        val soc = charge(if (live) now else null, last, lastAt, compact = true)
        val status = state.label
        if (!live) return if (soc == NO_DATA) listOf(status)
            else listOf("$status · Charge $soc", "$status · $soc")

        val output = if (kw == null) "No power data" else power(kw, directionFirst = true)
        val movement = when {
            motion == null -> if (hasSpeed) "Speed unavailable" else "RPM unavailable"
            hasSpeed -> String.format(Locale.US, "%.0f km/h", motion)
            else -> String.format(Locale.US, "%,.0f rpm", motion)
        }
        val battery = if (soc == NO_DATA) "No charge data" else "Charge $soc"
        val short = if (soc == NO_DATA) status else "$status · $soc"
        return listOfNotNull(
            "$status · $battery · $output · $movement",
            "$short · $output",
            direction(kw)?.let { "$short · $it" }
        )
    }

    /** Distance, energy and average of this trip; parts that are not known yet say so. */
    fun trip(km: Double?, kwh: Double?, per100: Double?): String {
        val distance = km?.let { String.format(Locale.US, "%.1f km", it) } ?: "Distance learning"
        val energy = kwh?.let { String.format(Locale.US, "%.1f kWh", it) }
        val rate = per100?.let { String.format(Locale.US, "%.1f kWh/100 km", it) }
            ?: if (km != null) "kWh/100 km after 0.3 km" else null
        return listOfNotNull(distance, energy, rate).joinToString(" · ")
    }

    fun tripVariants(state: State, km: Double?, kwh: Double?, per100: Double?): List<String> {
        if (state == State.STOPPED || state == State.WAITING) return listOf(NO_DATA)
        if (state == State.NO_ANSWER && km == null && kwh == null && per100 == null) return listOf(NO_DATA)
        val full = trip(km, kwh, per100)
        val short = when {
            km == null -> "Distance learning"
            per100 == null -> "Average after 0.3 km"
            else -> trip(km, null, per100)
        }
        return listOf(full, short).distinct()
    }

    /** Longer status wording for callers that have a separate status row. */
    fun status(recording: Boolean, everAnswered: Boolean, answering: Boolean, phoneShown: Boolean): String =
        when (val s = state(recording, everAnswered, answering)) {
            State.STOPPED -> "Stopped · press Start"
            State.WAITING -> s.label
            State.NO_ANSWER -> if (phoneShown) s.label else "No answer · stops by itself after 5 minutes"
            State.RECORDING -> "Recording this trip"
        }
}

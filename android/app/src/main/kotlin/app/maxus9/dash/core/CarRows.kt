package app.maxus9.dash.core

import java.util.Locale

/**
 * The words of the car screen (Android Auto), apart from Android so they can be tested.
 * Every value comes from readings the app has anyway; nothing here asks the car.
 */
object CarRows {
    const val NO_DATA = "No data"

    /** The charge now, else the last one seen with its time ("78 % at 08:12"), else no data. */
    fun charge(now: Int?, last: Int?, lastAt: String?): String = when {
        now != null -> "$now %"
        last != null && lastAt != null -> "$last % at $lastAt"
        else -> NO_DATA
    }

    /** Power out of the pack, or regen into it while braking. */
    fun power(kw: Double?): String = when {
        kw == null -> NO_DATA
        kw < -0.05 -> String.format(Locale.US, "%.1f kW regen", -kw)
        else -> String.format(Locale.US, "%.1f kW", maxOf(kw, 0.0))
    }

    /** Distance, energy and average of this trip; parts that are not known yet say so. */
    fun trip(km: Double?, kwh: Double?, per100: Double?): String {
        val distance = km?.let { String.format(Locale.US, "%.1f km", it) } ?: "Distance learning"
        val energy = kwh?.let { String.format(Locale.US, "%.1f kWh", it) }
        val rate = per100?.let { String.format(Locale.US, "%.1f kWh/100 km", it) }
            ?: if (km != null) "kWh/100 km after 0.3 km" else null
        return listOfNotNull(distance, energy, rate).joinToString(" · ")
    }

    /** What the link is doing, in the words of the recording notification. */
    fun status(recording: Boolean, everAnswered: Boolean, answering: Boolean, phoneShown: Boolean): String = when {
        !recording -> "Stopped · press Start"
        !everAnswered -> "Waiting for the car"
        !answering -> if (phoneShown) "No answer" else "No answer · stops by itself after 5 minutes"
        else -> "Recording this trip"
    }
}

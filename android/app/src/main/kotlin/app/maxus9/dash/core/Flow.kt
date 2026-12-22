package app.maxus9.dash.core

import kotlin.math.abs

/**
 * Where the energy goes, worked out from readings the app has anyway.
 *
 * The motor, the A/C and the heater have no value of their own yet, so while the car
 * moves they stay one number ([rest]). With a motor that stands still, the motor is out.
 */
class Flow private constructor(
    val kind: Kind,
    /** Into or out of the pack in kW, never negative. Null = not known. */
    val battery: Double?,
    /** What the DC/DC gives the 12 V side. */
    val aux: Double?,
    /** Out of the pack and not for the 12 V side. Null while power comes in. */
    val rest: Double?,
) {
    /** [INCOMING]: power comes in, but nothing says whether the car moves. */
    enum class Kind { UNKNOWN, IDLE, DRIVING, STANDING, REGEN, CHARGING, INCOMING }

    companion object {
        /** Smaller than this is shown as 0.0. */
        const val NOTHING = 0.05
        private const val STILL_RPM = 5.0           // a parked motor was seen at -1
        private const val STILL_KMH = 0.5

        fun of(s: Snapshot?) = of(s?.powerKw, s?.get(Pid.DCDC_W)?.let { it / 1000 }, moving(s))

        /** From a fresh motor speed, else road speed. Null = not known (no link, stale or missing). */
        fun moving(s: Snapshot?): Boolean? =
            s?.get(Pid.MOTOR_RPM)?.let { abs(it) > STILL_RPM } ?: s?.get(Pid.SPEED)?.let { it > STILL_KMH }

        /** [kw] + = out of the pack. [moving] null = not known. */
        fun of(kw: Double?, aux: Double?, moving: Boolean?): Flow {
            val kind = when {
                kw == null -> Kind.UNKNOWN
                abs(kw) < NOTHING -> Kind.IDLE
                kw > 0 -> if (moving == false) Kind.STANDING else Kind.DRIVING
                moving == null -> Kind.INCOMING
                else -> if (moving) Kind.REGEN else Kind.CHARGING
            }
            val out = kind == Kind.DRIVING || kind == Kind.STANDING
            return Flow(kind, kw?.let { abs(it) }, aux, if (out && aux != null) maxOf(0.0, kw!! - aux) else null)
        }
    }
}

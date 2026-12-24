package app.maxus9.dash.core

import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

/**
 * Sample values for people without a car or an adapter. Every number is made up here,
 * from a 10 minute loop: parked, city with stops, highway, slowing down with regen,
 * parked again. Nothing comes from a car or a file, and nothing is sent anywhere.
 * Only values [car] has are given, each inside its profile's range.
 */
class Demo(private val car: CarProfile) {
    /** Road speed in km/h, [s] seconds into the loop. */
    fun speed(s: Double): Double {
        val t = ((s % LOOP_S) + LOOP_S) % LOOP_S
        return when {
            t < 40 -> 0.0
            t < 280 -> 42 * max(0.0, sin(2 * PI * (t - 40) / 60))   // stop and go
            t < 300 -> 100 * (t - 280) / 20
            t < 480 -> 100 + 6 * sin(2 * PI * (t - 300) / 45)
            t < 540 -> 100 * (540 - t) / 60
            else -> 0.0
        }
    }

    /** Power out of the pack in kW, + = driving, - = regen. A 2.9 t van, roughly. */
    fun powerKw(s: Double): Double {
        val v = speed(s) / 3.6
        val a = (speed(s + 0.5) - speed(s - 0.5)) / 3.6           // m/s per second
        val wheels = (0.012 * MASS * 9.81 * v + 0.5 * 1.2 * 0.95 * v * v * v + MASS * a * v) / 1000
        val drive = if (wheels >= 0) wheels / 0.9 else wheels * 0.7  // losses one way, partial recovery the other
        return 0.8 + drive                                          // the 12 V side and the cabin
    }

    /** Distance driven since the start of the loop, km. */
    fun km(s: Double): Double {
        var d = 0.0
        var t = 0.0
        while (t < s % LOOP_S) { d += speed(t) / 3600; t += 1.0 }
        return d
    }

    /** Every value at [s] seconds, before ranges are applied. */
    fun values(s: Double): Map<Pid, Double> {
        val v = speed(s)
        val kw = powerKw(s)
        val volts = 402.0 - kw * 0.12
        val amps = kw * 1000 / volts
        val rpm = v * RPM_PER_KMH
        val loop = (s % LOOP_S) / LOOP_S
        val cellHi = 3.732 - amps * 0.00004
        val dcdcA = 24 + 4 * sin(s / 7)
        val all = mapOf(
            Pid.CURRENT to amps, Pid.PACK_V to volts, Pid.SOC to 78.0 - 1.2 * loop, Pid.SOH to 94.1,
            Pid.CELL_MAX to cellHi, Pid.CELL_MIN to cellHi - 0.011, Pid.TEMP_HI to 31.0 + 2 * loop, Pid.TEMP_LO to 28.5 + 2 * loop,
            Pid.MOTOR_RPM to rpm, Pid.AUX_12V to 14.0,
            Pid.TORQUE to if (rpm > 50) (kw * 1000 / (rpm * 2 * PI / 60)).coerceIn(-300.0, 400.0) else 0.0,
            Pid.MOTOR_TEMP to 46 + 0.12 * v, Pid.REGEN to 1.0, Pid.ODOMETER to (23_456 + km(s)).toLong().toDouble(),
            Pid.SPEED to v,
            Pid.DCDC_V to 14.1, Pid.DCDC_A to dcdcA, Pid.DCDC_W to 14.1 * dcdcA, Pid.DCDC_LOAD to 22.0,
            Pid.DCDC_TEMP to 41.0, Pid.DCDC_FLAGS to 0.0, Pid.IMCU_12V to 13.9, Pid.INSULATION to 4_000.0,
            Pid.OBD_12V to 13.9,
        )
        return all.filterKeys { car.has(it) }.mapValues { (p, x) -> car[p]?.let { x.coerceIn(it.min, it.max) } ?: x }
    }

    /** A snapshot like one from the car, read at [now]. [startedAt] = when the demo began, same clock. */
    fun snapshot(now: Long, startedAt: Long, clock: () -> Long): Snapshot {
        val s = (now - startedAt) / 1000.0
        val values = values(s).mapValues { (p, x) ->
            Reading(x, now, when (p) { Pid.CELL_MAX -> 37; Pid.CELL_MIN -> 12; else -> null })
        }
        val cells = values[Pid.CELL_MAX]?.value ?: 3.73
        val modules = car.modules?.dids?.indices?.associate { i ->
            i to (Module(cells - 0.004 * (i % 3), cells - 0.009 - 0.002 * (i % 4), 28.5 + i % 3, 29.5 + i % 2) to now)
        }.orEmpty()
        return Snapshot(values, modules, clock, car.dashFit)
    }

    companion object {
        const val LOOP_S = 600.0
        private const val MASS = 2_900.0
        const val RPM_PER_KMH = 70.0
        /** The trip turns motor turns into km with this, so the demo shows a distance at once. */
        const val TURNS_PER_KM = RPM_PER_KMH * 60
        const val STATUS = "DEMO · sample data, not from a car"
    }
}

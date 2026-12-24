package app.maxus9.dash.core

/** What [CarFinder] learned. */
sealed class CarFind {
    class Found(val car: CarProfile) : CarFind()
    /** Some car answered, but no profile knows it. */
    object Unknown : CarFind()
    /** Nothing answered: the car is off, or it has none of the addresses asked. */
    object Silent : CarFind()
}

/**
 * Asks the car which model it is, using only each profile's own identify request
 * ([CarProfile.recognises]). Those are service 22 reads that [SafetyGate] already allows;
 * nothing new is sent. Run only when the user asks: the setup, or "Find my car".
 */
class CarFinder(private val cars: List<CarProfile>) {
    fun find(elm: Elm327): CarFind {
        var answered = false
        for (c in cars.filter { !it.generic }) {
            val same = c.recognises(elm) ?: continue
            answered = true
            if (same) return CarFind.Found(c)
        }
        return if (answered) CarFind.Unknown else CarFind.Silent
    }
}

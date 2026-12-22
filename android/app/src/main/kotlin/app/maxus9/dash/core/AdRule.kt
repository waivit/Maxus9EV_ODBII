package app.maxus9.dash.core

/** Which banner may show. */
enum class AdMode { NONE, SMALL, LARGE }

/**
 * Banner size from what the app knows about the car. When it is not known whether
 * the car moves, it counts as moving: only the small banner, and none on Drive.
 */
object AdRule {
    /** How long the car must stand still before the large banner shows. */
    const val STILL_MS = 10_000L

    /** Below this screen height (dp) a banner would squeeze the pages: no ads. */
    const val SHORT_DP = 400

    /** Below this screen height (dp), for example the car box, the large banner hides values: small only. */
    const val LOW_DP = 600

    /**
     * [reading] = the user's Read/Stop choice. [onDrive] = the Drive page is shown.
     * [moving] = [Flow.moving] of the latest snapshot, null if not known.
     * [stillForMs] = how long [moving] has been false without a break.
     * [blocked] = a clear confirmation or a field kit run is on screen.
     * [removed] = the user bought "Remove ads".
     * [shortScreen] = the screen is lower than [SHORT_DP], for example a phone in landscape.
     * [lowScreen] = the screen is lower than [LOW_DP]: the large banner becomes the small one.
     */
    fun mode(reading: Boolean, onDrive: Boolean, moving: Boolean?, stillForMs: Long, blocked: Boolean,
             removed: Boolean = false, shortScreen: Boolean = false, lowScreen: Boolean = false): AdMode = when {
        removed || blocked || shortScreen -> AdMode.NONE
        !reading || (moving == false && stillForMs >= STILL_MS) -> if (lowScreen) AdMode.SMALL else AdMode.LARGE
        onDrive -> AdMode.NONE
        else -> AdMode.SMALL
    }
}

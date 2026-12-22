package app.maxus9.dash.core

/** Which banner may show. */
enum class AdMode { NONE, SMALL, LARGE }

/**
 * A disconnected Drive screen may show the small landscape banner. Missing or
 * stale speed readings on an active link do not establish that the car is parked.
 */
object AdRule {
    /** How long the car must stand still before the large banner shows. */
    const val STILL_MS = 10_000L

    /** Minimum height for a separate banner row in portrait. */
    const val SHORT_DP = 400

    /** Below this screen height (dp), for example the car box, the large banner hides values: small only. */
    const val LOW_DP = 600

    /**
     * [reading] = the user's Read/Stop choice. [onDrive] = the Drive page is shown.
     * [moving] = [Flow.moving] of the latest snapshot, null if not known.
     * [stillForMs] = how long [moving] has been false without a break.
     * [blocked] = a clear confirmation or a field kit run is on screen.
     * [removed] = the user bought "Remove ads".
     * [shortScreen] = too short for a separate banner row.
     * [lowScreen] = the screen is lower than [LOW_DP]: the large banner becomes the small one.
     * [headerFits] = null for the portrait row, otherwise whether the landscape
     * header can hold the full banner and both control groups after system insets.
     * [disconnected] = no active ELM327 link, including connection retries.
     */
    fun mode(reading: Boolean, onDrive: Boolean, moving: Boolean?, stillForMs: Long, blocked: Boolean,
             removed: Boolean = false, shortScreen: Boolean = false, lowScreen: Boolean = false,
             headerFits: Boolean? = null, disconnected: Boolean = false): AdMode = when {
        removed || blocked || headerFits == false || (headerFits == null && shortScreen) -> AdMode.NONE
        !reading || (moving == false && stillForMs >= STILL_MS) ->
            if (headerFits == true || lowScreen) AdMode.SMALL else AdMode.LARGE
        onDrive && headerFits == true && disconnected && moving == null -> AdMode.SMALL
        onDrive -> AdMode.NONE
        else -> AdMode.SMALL
    }
}

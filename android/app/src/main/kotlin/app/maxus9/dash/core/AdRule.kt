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

    /**
     * [reading] = the user's Read/Stop choice. [onDrive] = the Drive page is shown.
     * [moving] = [Flow.moving] of the latest snapshot, null if not known.
     * [stillForMs] = how long [moving] has been false without a break.
     * [blocked] = a clear confirmation or a field kit run is on screen.
     * [removed] = the user bought "Remove ads".
     */
    fun mode(reading: Boolean, onDrive: Boolean, moving: Boolean?, stillForMs: Long, blocked: Boolean,
             removed: Boolean = false): AdMode = when {
        removed || blocked -> AdMode.NONE
        !reading -> AdMode.LARGE
        moving == false && stillForMs >= STILL_MS -> AdMode.LARGE
        onDrive -> AdMode.NONE
        else -> AdMode.SMALL
    }
}

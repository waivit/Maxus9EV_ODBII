package app.maxus9.dash.core

/**
 * When to connect again after a lost link, and when to stop trying. A BLE device that never
 * spoke like an ELM327 is most likely something else, so the app leaves it alone after a few
 * tries. One that did ([proven]) is only asleep with its car.
 */
class Retry(private val ble: Boolean, var proven: Boolean = false) {
    private var failures = 0
    private var mute = 0                            // BLE links that never spoke like an ELM327

    /** The adapter answered like an ELM327. */
    fun answered() { proven = true; mute = 0 }

    /** The car answered too. */
    fun live() { failures = 0 }

    /** After a lost link. [linked] = there was one, [answered] = the ELM327 spoke on it. True = stop trying. */
    fun givesUp(linked: Boolean, answered: Boolean): Boolean {
        mute = if (ble && linked && !answered && !proven) mute + 1 else 0
        return mute >= MUTE
    }

    /** Seconds until the next try. */
    fun pause() = BACKOFF[minOf(failures++, BACKOFF.size - 1)].let { if (ble) minOf(it, BLE_MOST) else it }

    private companion object {
        val BACKOFF = intArrayOf(5, 10, 20, 30)
        const val BLE_MOST = 10                     // looking for the adapter takes time as well
        const val MUTE = 3
    }
}

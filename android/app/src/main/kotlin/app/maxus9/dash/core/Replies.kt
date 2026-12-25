package app.maxus9.dash.core

/**
 * Whether the car really answers, for the recording's "waiting" state and its 5-minute stop.
 * A snapshot keeps the last value of each reading, so its mere presence proves nothing: only a
 * reading newer than the one before counts as a reply. Times are on one clock (elapsedRealtime).
 */
class Replies(private val quietMs: Long = QUIET_MS) {
    private var started = 0L
    private var lastReply: Long? = null
    private var lastReadAt: Long? = null

    /** A new link: nothing has answered on it yet. */
    fun start(now: Long) { started = now; lastReply = null; lastReadAt = null }

    /** A snapshot came. [readAt] is when its current was read. True if it is a new reply. */
    fun snapshot(readAt: Long?, now: Long): Boolean {
        if (readAt == null || readAt == lastReadAt) return false
        lastReadAt = readAt
        lastReply = now
        return true
    }

    /** The reader reported a round with values (LIVE and alike). */
    fun answered(now: Long) { lastReply = now }

    /** Something answered since [start]. */
    val everAnswered get() = lastReply != null

    /** Answered within the last [recentMs]. */
    fun answering(now: Long, recentMs: Long = RECENT_MS) = lastReply?.let { now - it < recentMs } ?: false

    /** Silent for [quietMs] since the last reply, or since the start if nothing ever answered. */
    fun quiet(now: Long) = now - (lastReply ?: started) > quietMs

    companion object {
        const val QUIET_MS = 5 * 60_000L
        const val RECENT_MS = 15_000L
    }
}

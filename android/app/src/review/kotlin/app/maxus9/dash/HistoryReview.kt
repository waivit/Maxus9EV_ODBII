package app.maxus9.dash

import app.maxus9.dash.core.EnergyLog
import app.maxus9.dash.core.TripRecord
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/** 0.25.0: copies of trips left behind by an app that ended become trips by the rule of EnergyLog (review risk 3). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class HistoryReview {
    private fun trip(id: Long, minutes: Long, kwh: Double) =
        TripRecord(id, "aion", id, id + minutes * 60_000, kwh, 0.0, 0.0, 1.0, null, null, null, null, null, null)

    /** id to done of every row, as the writer thread left them. */
    private fun rows(store: HistoryStore): Map<Long, Int> =
        store.readableDatabase.rawQuery("SELECT id, done FROM trips", null).use { c ->
            buildMap { while (c.moveToNext()) put(c.getLong(0), c.getInt(1)) }
        }

    /** The writes run on their own thread: waits up to 5 s for [expected]. */
    private fun settle(store: HistoryStore, expected: Map<Long, Int>): Map<Long, Int> {
        val until = System.currentTimeMillis() + 5_000
        var got = rows(store)
        while (got != expected && System.currentTimeMillis() < until) { Thread.sleep(20); got = rows(store) }
        return got
    }

    @Test fun leftoversBecomeTripsOrGo() {
        val told = AtomicInteger()
        val store = HistoryStore(RuntimeEnvironment.getApplication(), {}) { told.incrementAndGet() }
        val now = 10_000_000_000L
        val old = now - 2 * EnergyLog.BREAK_MS
        store.save(trip(old, 20, 2.0), done = false)            // a real trip; the app ended
        store.save(trip(old + 1, 0, 0.001), done = false)       // under a minute and no energy: no trip
        store.save(trip(old + 2, 0, 0.5), done = false)         // short, but energy: kept
        store.save(trip(now - 300_000, 4, 0.3), done = false)   // ended a minute ago: left over all the same
        store.save(trip(old + 4, 0, 0.0), done = true)          // finished rows are not touched
        store.finishLeftovers()
        val expected = mapOf(old to 1, old + 2 to 1, now - 300_000 to 1, old + 4 to 1)
        assertEquals(expected, settle(store, expected))
        assertEquals("History shows them, newest first", listOf(now - 300_000, old + 4, old + 2, old),
            store.trips("aion").map { it.id })
        val until = System.currentTimeMillis() + 5_000
        while (told.get() < 2 && System.currentTimeMillis() < until) Thread.sleep(10)
        assertEquals("a History on screen is told twice: the finished save and the leftovers", 2, told.get())
        store.close()
    }
}

package app.maxus9.dash

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import app.maxus9.dash.core.EnergyLog
import app.maxus9.dash.core.TripRecord
import java.util.concurrent.Executors

/**
 * The energy history, one row per trip, in the app's private storage only. Writes go to one
 * background thread, so neither the adapter nor the screen waits for the disk.
 */
class HistoryStore(context: Context, private val log: (String) -> Unit, private val changed: () -> Unit = {}) :
    SQLiteOpenHelper(context, "history.db", null, 2) {
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "history").apply { isDaemon = true } }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE trips (id INTEGER PRIMARY KEY, car TEXT NOT NULL, start INTEGER NOT NULL, " +
            "finish INTEGER NOT NULL, kwh_out REAL NOT NULL, kwh_back REAL NOT NULL, turns REAL NOT NULL, km REAL, " +
            "soc_start REAL, soc_end REAL, temp_min REAL, temp_max REAL, soh REAL, soh_at INTEGER, soc_end_at INTEGER, " +
            "done INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE INDEX trips_car_start ON trips (car, start)")
    }

    // Version 1 only lived on test builds before 0.25.0 was released: start it again.
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        db.execSQL("DROP TABLE IF EXISTS trips")
        onCreate(db)
    }

    /**
     * Saves or replaces one trip (same id = same trip, saved again as it grows). [done] false =
     * a copy of a trip still going, kept only in case the app ends; History shows finished ones.
     * [changed] is called on the writer thread once a finished trip is written.
     */
    fun save(r: TripRecord, done: Boolean) = writer.execute {
        try {
            writableDatabase.insertWithOnConflict("trips", null, ContentValues().apply {
                put("id", r.id); put("car", r.car); put("start", r.start); put("finish", r.end)
                put("kwh_out", r.kwhOut); put("kwh_back", r.kwhBack); put("turns", r.turns); put("km", r.km)
                put("soc_start", r.socStart); put("soc_end", r.socEnd)
                put("temp_min", r.tempMin); put("temp_max", r.tempMax); put("soh", r.soh); put("soh_at", r.sohAt)
                put("soc_end_at", r.socEndAt); put("done", if (done) 1 else 0)
            }, SQLiteDatabase.CONFLICT_REPLACE)
            if (done) changed()
        } catch (e: RuntimeException) { log("history: ${e.message}") }
    }

    /** A trip [EnergyLog] dropped as too short: its in-between copy goes. */
    fun delete(id: Long) = writer.execute {
        try { writableDatabase.delete("trips", "id = ? AND done = 0", arrayOf(id.toString())) }
        catch (e: RuntimeException) { log("history: ${e.message}") }
    }

    /**
     * Copies of trips that never finished because the app ended during them. Called as the app
     * starts, before a trip of its own goes, so every copy is left over, however recent: it
     * becomes a trip by the rule of [EnergyLog.close], or goes when too short to be one
     * (review risk 3).
     */
    fun finishLeftovers() = writer.execute {
        try {
            val db = writableDatabase
            db.beginTransaction()
            try {
                db.execSQL("DELETE FROM trips WHERE done = 0 AND finish - start < ? AND kwh_out + kwh_back < ?",
                    arrayOf<Any>(EnergyLog.MIN_MS, EnergyLog.MIN_KWH))
                db.execSQL("UPDATE trips SET done = 1 WHERE done = 0")
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
            changed()
        } catch (e: RuntimeException) { log("history: ${e.message}") }
    }

    /** Finished trips of one car since [from] (wall clock), newest first; all of them by default. */
    fun trips(car: String, from: Long = 0L): List<TripRecord> = tripsOrNull(car, from).orEmpty()

    /** Like [trips], but null when the database could not be read (so an export can say so). */
    fun tripsOrNull(car: String, from: Long = 0L): List<TripRecord>? = try {
        val c = readableDatabase.query("trips", null, "car = ? AND start >= ? AND done = 1", arrayOf(car, from.toString()),
            null, null, "start DESC", null)
        try { generateSequence { if (c.moveToNext()) row(c) else null }.toList() } finally { c.close() }
    } catch (e: RuntimeException) { log("history: ${e.message}"); null }

    private fun row(c: Cursor): TripRecord {
        fun d(name: String) = c.getColumnIndexOrThrow(name).let { if (c.isNull(it)) null else c.getDouble(it) }
        fun l(name: String) = c.getColumnIndexOrThrow(name).let { if (c.isNull(it)) null else c.getLong(it) }
        return TripRecord(l("id")!!, c.getString(c.getColumnIndexOrThrow("car")), l("start")!!, l("finish")!!,
            d("kwh_out")!!, d("kwh_back")!!, d("turns")!!, d("km"), d("soc_start"), d("soc_end"),
            d("temp_min"), d("temp_max"), d("soh"), l("soh_at"), l("soc_end_at"))
    }
}

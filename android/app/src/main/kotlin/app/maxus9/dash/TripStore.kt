package app.maxus9.dash

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Keeps the trip of each car in the app's private storage: energy, motor turns and time, nothing else. */
class TripStore(private val dir: File, private val log: (String) -> Unit) {
    private fun file(car: String) = File(dir, "trip-$car.txt")

    fun load(car: String): String? = try { file(car).readText() } catch (_: IOException) { null }

    /** The old copy stays until the new one is complete: the box may lose power with the car. */
    fun save(car: String, text: String) {
        val new = File(dir, "trip-$car.new")
        try {
            FileOutputStream(new).use { it.write(text.toByteArray()); it.fd.sync() }
            Files.move(new.toPath(), file(car).toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } catch (e: IOException) {
            log("trip: ${e.message}")
        }
    }
}

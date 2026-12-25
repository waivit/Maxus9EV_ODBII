package app.maxus9.dash

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.Writer

/** Writes one CSV file where the box's file manager can reach it. Main thread only. */
class Recorder(private val app: Context, private val log: (String) -> Unit) {
    private var out: Writer? = null
    var place = ""; private set
    var rows = 0; private set
    val active get() = out != null
    /** A line or the closing could not be written since [start]: the file is not complete. */
    var failed = false; private set

    fun start(name: String, header: String): Boolean {
        stop()
        return try {
            rows = 0
            failed = false
            out = open(name).bufferedWriter()
            write(header)
        } catch (e: Exception) {                   // storage differs between boxes
            log("record: ${e.message}")
            stop()
            false
        }
    }

    fun row(line: String) { if (active && write(line)) rows++ }

    fun stop() {
        try { out?.close() } catch (e: IOException) { log("record: ${e.message}"); failed = true }
        out = null
    }

    /** Flushed every time, so a power cut loses one line at most. */
    private fun write(line: String): Boolean = try {
        out?.run { write(line + "\n"); flush() }
        active
    } catch (e: IOException) {
        log("record: ${e.message}")
        failed = true
        stop()
        false
    }

    private fun open(name: String): OutputStream {
        if (Build.VERSION.SDK_INT < 29) {
            val f = File(folder(app), name)
            place = f.path
            return f.outputStream()
        }
        place = "$FOLDER/$name"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "text/csv")
            put(MediaStore.Downloads.RELATIVE_PATH, FOLDER)
        }
        val uri = app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("no file created")
        return app.contentResolver.openOutputStream(uri) ?: throw IOException("file not writable")
    }

    companion object {
        const val FOLDER = "Download/EVDash"

        /** Where [start] puts its files, to say so before anything is written. */
        fun folder(app: Context): String =
            if (Build.VERSION.SDK_INT < 29) (app.getExternalFilesDir("log") ?: app.filesDir).path else FOLDER
    }
}

package app.maxus9.dash

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.io.Writer

/**
 * The files of the field kit. They are written in the app's private storage, line by
 * line, so nothing is lost when the link drops or the app is closed. A copy goes to
 * Download/EVDash when a run ends or the file is shared.
 */
class FieldFiles(private val app: Context, private val log: (String) -> Unit) {
    private val dir get() = File(app.filesDir, "field").apply { mkdirs() }
    private var out: Writer? = null

    fun list(): List<File> = dir.listFiles { f -> f.name.endsWith(".jsonl") }.orEmpty().sortedByDescending { it.lastModified() }.take(12)

    fun open(name: String): File = File(dir, name).also { synchronized(this) { out = it.bufferedWriter() } }

    /** From the worker thread. A full disk must not stop the reading. */
    @Synchronized fun write(line: String) {
        try { out?.run { write(line); write("\n"); flush() } } catch (e: IOException) { log("field kit: ${e.message}"); close() }
    }

    @Synchronized fun close() {
        try { out?.close() } catch (_: IOException) {}
        out = null
    }

    /** Null where the app has no right to write to Download: Android 9 and older. */
    fun publish(f: File): Uri? {
        if (Build.VERSION.SDK_INT < 29) return null
        val all = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val r = app.contentResolver
        return try {
            // The same file again replaces the copy instead of adding "name (1)".
            val old = r.query(all, arrayOf(MediaStore.Downloads._ID), "${MediaStore.Downloads.DISPLAY_NAME}=?", arrayOf(f.name), null)
                ?.use { if (it.moveToFirst()) ContentUris.withAppendedId(all, it.getLong(0)) else null }
            val uri = old ?: r.insert(all, ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, f.name)
                put(MediaStore.Downloads.MIME_TYPE, TYPE)
                put(MediaStore.Downloads.RELATIVE_PATH, Recorder.FOLDER)
            }) ?: throw IOException("no file created")
            (r.openOutputStream(uri, "wt") ?: throw IOException("file not writable")).use { to -> f.inputStream().use { it.copyTo(to) } }
            uri
        } catch (e: Exception) {                   // storage differs between devices
            log("field kit: ${e.message}")
            null
        }
    }

    /** Opens Android's share menu. Without a public copy the text itself is shared, if it is short enough. */
    fun share(f: File): Intent? {
        val send = Intent(Intent.ACTION_SEND).setType(TYPE).putExtra(Intent.EXTRA_SUBJECT, f.name)
        val uri = publish(f)
        when {
            uri != null -> send.putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            f.length() < 200_000 -> send.putExtra(Intent.EXTRA_TEXT, f.readText())
            else -> return null
        }
        return Intent.createChooser(send, f.name)
    }

    private companion object { const val TYPE = "text/plain" }
}

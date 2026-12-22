package app.maxus9.dash.core

import org.json.JSONArray
import org.json.JSONException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** A published version of this app that can be downloaded and checked. */
class Release(val version: String, val url: String, val size: Long, val sha256: String)

/** Picks and checks updates. No Android classes, so the rules can be unit tested. */
object Releases {
    /**
     * Where releases may come from. The project is moving to meritrise/EVLiveCheck
     * (from 0.20.2). The list is still asked for under the old name: GitHub
     * redirects it after the move, but then reports downloads under the new one.
     */
    private val REPOS = listOf("waivit/Maxus9EV_ODBII", "meritrise/EVLiveCheck")
    const val LIST_URL = "https://api.github.com/repos/waivit/Maxus9EV_ODBII/releases?per_page=100"
    private const val MAX_SIZE = 50_000_000L
    private val TAG = Regex("app-v(\\d{1,4}\\.\\d{1,4}\\.\\d{1,4})")
    private val DIGEST = Regex("sha256:([0-9a-f]{64})")

    /** The newest release above [current], or null. Anything unusual is skipped. */
    fun newest(json: String, current: String): Release? {
        val list = try { JSONArray(json) } catch (e: JSONException) { throw IOException("bad release list", e) }
        var best: Release? = null
        for (i in 0 until list.length()) {
            val r = list.optJSONObject(i) ?: continue
            if (r.optBoolean("draft", true)) continue
            val version = TAG.matchEntire(r.optString("tag_name"))?.groupValues?.get(1) ?: continue
            if (compare(version, best?.version ?: current) <= 0) continue
            best = apk(r.optJSONArray("assets") ?: continue, version) ?: continue
        }
        return best
    }

    private fun apk(assets: JSONArray, version: String): Release? {
        val name = "maxus9-dash-$version.apk"
        val urls = REPOS.map { "https://github.com/$it/releases/download/app-v$version/$name" }
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val sha = DIGEST.matchEntire(a.optString("digest"))?.groupValues?.get(1) ?: continue
            val size = a.optLong("size")
            val url = a.optString("browser_download_url")
            if (a.optString("name") == name && a.optString("state") == "uploaded" &&
                url in urls && size in 1..MAX_SIZE) return Release(version, url, size, sha)
        }
        return null
    }

    /** Numeric, so 0.10.0 is newer than 0.9.0. */
    fun compare(a: String, b: String): Int {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        return 0
    }

    /** Copies the download and throws unless size and SHA-256 both match. */
    fun copyVerified(from: InputStream, to: OutputStream, r: Release, progress: (Int) -> Unit = {}) {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(16384)
        var total = 0L
        while (true) {
            val n = from.read(buf)
            if (n < 0) break
            total += n
            if (total > r.size) throw IOException("download is larger than announced")
            md.update(buf, 0, n)
            to.write(buf, 0, n)
            progress((total * 100 / r.size).toInt())
        }
        if (total != r.size) throw IOException("download is incomplete")
        if (md.digest().joinToString("") { "%02x".format(it) } != r.sha256) throw IOException("SHA-256 does not match")
    }
}

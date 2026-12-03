package com.pasq96.headunit.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import android.util.LruCache
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Cover by artist + title for sessions that carry none (Bluetooth sinks without AVRCP cover art, some players): one iTunes Search
 * request per track, memory + disk cache, no key. Only artist and title leave the device.
 */
internal object CoverLookup {
    private val mem = LruCache<String, Bitmap>(24)
    private val miss = HashSet<String>()

    suspend fun find(ctx: Context, artist: String, title: String, album: String = ""): Bitmap? = withContext(Dispatchers.IO) {
        val key = "${artist.lowercase()}|${title.lowercase()}|${album.lowercase()}"
        mem.get(key)?.let { return@withContext it }
        if (synchronized(miss) { key in miss }) return@withContext null
        val file = File(ctx.cacheDir, "covers/${key.hashCode()}.jpg")
        if (file.exists()) BitmapFactory.decodeFile(file.path)?.let { mem.put(key, it); return@withContext it }
        val res = runCatching { download(artist, title, album) }
        // a network failure is retried later; only a clean "nothing found" is remembered
        res.onFailure { Log.w("HUMedia", "cover lookup: $it") }
        val bmp = res.getOrNull()
        if (bmp != null) {
            mem.put(key, bmp)
            runCatching { file.parentFile?.mkdirs(); file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) } }
        } else if (res.isSuccess) synchronized(miss) { miss.add(key) }
        bmp
    }

    private fun norm(s: String) = s.lowercase().replace(Regex("\\(.*?\\)|\\[.*?]"), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    /** Among the title matches, the release whose name matches the session's album wins; otherwise the first match. */
    private fun download(artist: String, title: String, album: String): Bitmap? {
        val q = URLEncoder.encode("$artist $title", "UTF-8")
        val results = JSONObject(get("https://itunes.apple.com/search?media=music&entity=song&limit=15&term=$q")).optJSONArray("results") ?: return null
        val t = norm(title)
        val a = norm(album)
        val hits = (0 until results.length()).map { results.getJSONObject(it) }.filter { r ->
            val tn = norm(r.optString("trackName"))
            t.isNotEmpty() && tn.isNotEmpty() && (tn.contains(t) || t.contains(tn)) && r.optString("artworkUrl100").isNotEmpty()
        }
        val best = hits.firstOrNull { a.isNotEmpty() && norm(it.optString("collectionName")).let { c -> c.contains(a) || a.contains(c) } } ?: hits.firstOrNull() ?: return null
        val conn = open(best.optString("artworkUrl100").replace("100x100", "600x600"))
        return conn.inputStream.use { BitmapFactory.decodeStream(it) }
    }

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 5_000; readTimeout = 5_000 }

    private fun get(url: String): String = open(url).inputStream.bufferedReader().use { it.readText() }
}

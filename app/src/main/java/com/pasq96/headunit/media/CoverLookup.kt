package com.pasq96.headunit.media

import java.net.URI
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import android.util.LruCache
import java.io.File
import java.net.HttpURLConnection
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

    private val bracketed = Regex("\\(.*?\\)|\\[.*?]")
    private val nonWord = Regex("[^\\p{L}\\p{N}]+")

    private fun norm(s: String) = s.lowercase().replace(bracketed, "").replace(nonWord, " ").trim()

    private fun same(a: String, b: String) = a.isNotEmpty() && b.isNotEmpty() && (a.contains(b) || b.contains(a))

    /** Match order: title, then artist (both required), then album (preferred); a release with another artist is never used. */
    private fun download(artist: String, title: String, album: String): Bitmap? {
        val q = URLEncoder.encode("$artist $title", "UTF-8")
        val results = JSONObject(get("https://itunes.apple.com/search?media=music&entity=song&limit=25&term=$q")).optJSONArray("results") ?: return null
        val t = norm(title); val ar = norm(artist); val al = norm(album)
        val hits = (0 until results.length()).map { results.getJSONObject(it) }.filter { r ->
            same(norm(r.optString("trackName")), t) && same(norm(r.optString("artistName")), ar) && r.optString("artworkUrl100").isNotEmpty()
        }
        val best = hits.firstOrNull { same(norm(it.optString("collectionName")), al) } ?: hits.firstOrNull() ?: return null
        val conn = open(best.optString("artworkUrl100").replace("100x100", "600x600"))
        return conn.inputStream.use { BitmapFactory.decodeStream(it) }
    }

    private fun open(url: String): HttpURLConnection =
        (URI.create(url).toURL().openConnection() as HttpURLConnection).apply { connectTimeout = 5_000; readTimeout = 5_000 }

    private fun get(url: String): String = open(url).inputStream.bufferedReader().use { it.readText() }
}

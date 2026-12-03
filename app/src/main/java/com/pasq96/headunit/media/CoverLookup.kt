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

    suspend fun find(ctx: Context, artist: String, title: String): Bitmap? = withContext(Dispatchers.IO) {
        val key = "${artist.lowercase()}|${title.lowercase()}"
        mem.get(key)?.let { return@withContext it }
        if (synchronized(miss) { key in miss }) return@withContext null
        val file = File(ctx.cacheDir, "covers/${key.hashCode()}.jpg")
        if (file.exists()) BitmapFactory.decodeFile(file.path)?.let { mem.put(key, it); return@withContext it }
        val res = runCatching { download(artist, title) }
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

    private fun download(artist: String, title: String): Bitmap? {
        val q = URLEncoder.encode("$artist $title", "UTF-8")
        val results = JSONObject(get("https://itunes.apple.com/search?media=music&entity=song&limit=5&term=$q")).optJSONArray("results") ?: return null
        val t = norm(title)
        for (i in 0 until results.length()) {
            val r = results.getJSONObject(i)
            val tn = norm(r.optString("trackName"))
            if (t.isEmpty() || tn.isEmpty() || !(tn.contains(t) || t.contains(tn))) continue
            val art = r.optString("artworkUrl100").takeIf { it.isNotEmpty() } ?: continue
            val conn = open(art.replace("100x100", "600x600"))
            return conn.inputStream.use { BitmapFactory.decodeStream(it) }
        }
        return null
    }

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 5_000; readTimeout = 5_000 }

    private fun get(url: String): String = open(url).inputStream.bufferedReader().use { it.readText() }
}

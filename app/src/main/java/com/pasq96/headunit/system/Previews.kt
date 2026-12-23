package com.pasq96.headunit.system

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import java.io.File

/** Still previews of other apps: full-screen capture over the internal adb channel while the app is in front. */
object Previews {
    @Volatile private var retryAt = 0L

    /** Closes the kept adb session (screen off, low memory); the next capture reopens it. */
    @Synchronized
    fun release() { session?.let { runCatching { it.close() } }; session = null; retryAt = 0L }

    /** Halved on decode to keep the bitmap small. */
    @Synchronized
    fun capture(ctx: Context): Bitmap? {
        if (SystemClock.elapsedRealtime() < retryAt) return null   // adb unreachable: do not hammer the port scan every tick
        // one adb session is kept between shots (a fresh RSA handshake per shot is costly on this CPU); reopened once if it went stale
        var refused = false
        repeat(2) {
            val s = session ?: runCatching { InternalAdb.open(ctx) }
                .onFailure { refused = (it as? InternalAdb.AdbException)?.fail == InternalAdb.Fail.AUTH }
                .getOrNull()?.also { session = it }
                // a refused or unanswered prompt is not asked again until the screen has been off
                ?: run { retryAt = if (refused) Long.MAX_VALUE else SystemClock.elapsedRealtime() + RETRY_MS; return null }
            val png = runCatching { s.exec("screencap -p") }.getOrNull()
            if (png != null && png.isNotEmpty()) return BitmapFactory.decodeByteArray(png, 0, png.size, BitmapFactory.Options().apply { inSampleSize = 2 })
            runCatching { s.close() }; session = null
        }
        return null
    }

    @Volatile private var session: InternalAdb.Session? = null
    private const val RETRY_MS = 30_000L

    private fun file(ctx: Context, pkg: String) = File(ctx.cacheDir, "preview_$pkg.jpg")

    fun save(ctx: Context, pkg: String, b: Bitmap) {
        runCatching { file(ctx, pkg).outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 75, it) } }
    }

    fun load(ctx: Context, pkg: String): Bitmap? = file(ctx, pkg).takeIf { it.exists() }?.let { runCatching { BitmapFactory.decodeFile(it.path) }.getOrNull() }
}

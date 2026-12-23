package com.pasq96.headunit.files

import android.content.Context
import android.media.MediaScannerConnection
import android.webkit.MimeTypeMap
import com.pasq96.headunit.R
import java.io.File
import java.io.IOException
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

/** Blocking file operations: call from Dispatchers.IO. Each returns 0 on success or a string resource describing the failure. */
object FileOps {
    private const val BUF = 64 * 1024
    private const val MAX_RESULTS = 300
    private const val MAX_SCAN = 500

    fun mime(f: File): String = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"

    /** Bytes copied so far against [total]; [onPercent] fires only when the whole percentage changes. */
    private class Progress(val total: Long, val onPercent: (Int) -> Unit) {
        private var done = 0L
        private var last = -1
        fun add(n: Int) {
            done += n
            val p = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else 100
            if (p != last) { last = p; onPercent(p) }
        }
    }

    /** Copy ([move] = false) or move [srcs] into [dstDir]; cancellable between chunks, [onPercent] reports the copy progress (0..100). */
    suspend fun paste(ctx: Context, srcs: List<File>, dstDir: File, move: Boolean, onPercent: (Int) -> Unit = {}): Int {
        if (!dstDir.isDirectory || !dstDir.canWrite()) return R.string.files_err_readonly
        for (s in srcs) {
            if (s.isDirectory && (dstDir.path == s.path || dstDir.path.startsWith(s.path + "/"))) return R.string.files_err_into_self
            if (move && s.parentFile?.path == dstDir.path) return R.string.files_err_same
        }
        val total = srcs.sumOf { size(it) }
        if (total > dstDir.usableSpace) return R.string.files_err_nospace
        val prog = Progress(total, onPercent)
        val touched = ArrayList<String>()
        try {
            for (s in srcs) {
                val t = free(dstDir, s.name)
                if (move && s.renameTo(t)) { touched += s.path; touched += t.path; continue }
                copyTree(s, t, prog)
                touched += t.path
                if (move) { if (!s.deleteRecursively()) return R.string.files_err; touched += s.path }
            }
        } catch (e: IOException) {
            return R.string.files_err
        } finally {
            rescan(ctx, touched)
        }
        return 0
    }

    fun delete(ctx: Context, files: List<File>): Int {
        val touched = ArrayList<String>()
        var ok = true
        files.forEach { f ->
            val paths = leaves(f)
            if (f.deleteRecursively()) touched += paths else ok = false
        }
        rescan(ctx, touched)
        return if (ok) 0 else R.string.files_err
    }

    fun rename(ctx: Context, f: File, name: String): Int {
        val n = name.trim()
        if (n.isEmpty() || n.contains('/') || n == "." || n == "..") return R.string.files_err_name
        val t = File(f.parentFile, n)
        if (t.exists()) return R.string.files_err_exists
        if (!f.renameTo(t)) return R.string.files_err
        rescan(ctx, listOf(f.path, t.path))
        return 0
    }

    fun mkdir(parent: File, name: String): Int {
        val n = name.trim()
        if (n.isEmpty() || n.contains('/') || n == "." || n == "..") return R.string.files_err_name
        if (!parent.canWrite()) return R.string.files_err_readonly
        val t = File(parent, n)
        if (t.exists()) return R.string.files_err_exists
        return if (t.mkdir()) 0 else R.string.files_err
    }

    /** Case-insensitive name search below [root], hidden entries skipped; stops at [MAX_RESULTS]. */
    suspend fun search(root: File, query: String): List<File> {
        val q = query.trim().lowercase()
        val out = ArrayList<File>()
        if (q.isEmpty()) return out
        suspend fun go(d: File) {
            coroutineContext.ensureActive()
            for (f in d.listFiles().orEmpty()) {
                if (out.size >= MAX_RESULTS) return
                if (f.name.startsWith('.')) continue
                if (f.name.lowercase().contains(q)) out += f
                if (f.isDirectory) go(f)
            }
        }
        go(root)
        return out
    }

    // ---- helpers ----

    private fun size(f: File): Long = if (f.isDirectory) f.listFiles().orEmpty().sumOf { size(it) } else f.length()

    /** "name", then "name (1).ext", "name (2).ext"... */
    private fun free(dir: File, name: String): File {
        var t = File(dir, name)
        var i = 1
        val dot = name.lastIndexOf('.').takeIf { it > 0 }
        while (t.exists()) {
            t = File(dir, if (dot == null) "$name ($i)" else name.substring(0, dot) + " ($i)" + name.substring(dot))
            i++
        }
        return t
    }

    private suspend fun copyTree(src: File, dst: File, prog: Progress) {
        coroutineContext.ensureActive()
        if (src.isDirectory) {
            if (!dst.mkdirs() && !dst.isDirectory) throw IOException("mkdir ${dst.path}")
            for (c in src.listFiles().orEmpty()) copyTree(c, File(dst, c.name), prog)
        } else {
            try {
                src.inputStream().use { i ->
                    dst.outputStream().use { o ->
                        val b = ByteArray(BUF)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = i.read(b)
                            if (n < 0) break
                            o.write(b, 0, n)
                            prog.add(n)
                        }
                    }
                }
            } catch (e: Throwable) {   // cancel, stick pulled out, disk full
                dst.delete()   // never leave a half-written copy behind
                throw e
            }
        }
    }

    private fun leaves(f: File): List<String> =
        if (f.isDirectory) f.walkTopDown().filter { it.isFile }.take(MAX_SCAN).map { it.path }.toList() else listOf(f.path)

    /** Files only: scanning a path that no longer exists drops it from MediaStore. */
    private fun rescan(ctx: Context, paths: List<String>) {
        val l = paths.flatMap { p -> File(p).let { if (it.isDirectory) leaves(it) else listOf(p) } }.take(MAX_SCAN)
        if (l.isNotEmpty()) runCatching { MediaScannerConnection.scanFile(ctx, l.toTypedArray(), null, null) }
    }
}

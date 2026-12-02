package com.pasq96.headunit.media

import java.io.File

/** Synchronised lyrics from a sidecar .lrc file ("[mm:ss.xx]text" lines). */
class Lrc(private val times: LongArray, private val lines: List<String>) {
    /** The line to show at [pos] ms, "" before the first one. */
    fun lineAt(pos: Long): String {
        var lo = 0; var hi = times.size - 1; var best = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (times[mid] <= pos) { best = mid; lo = mid + 1 } else hi = mid - 1
        }
        return if (best >= 0) lines[best] else ""
    }

    companion object {
        private val TAG = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")

        /** Blocking read; null when there is no usable .lrc next to [audio]. */
        fun forFile(audio: String): Lrc? {
            if (audio.isEmpty()) return null
            val f = File(audio.substringBeforeLast('.') + ".lrc")
            if (!f.isFile || f.length() > 512 * 1024) return null
            val entries = ArrayList<Pair<Long, String>>()
            runCatching {
                f.forEachLine { raw ->
                    val tags = TAG.findAll(raw).toList()
                    if (tags.isEmpty()) return@forEachLine
                    val text = raw.substring(tags.last().range.last + 1).trim()
                    for (m in tags) {
                        val frac = m.groupValues[3].padEnd(3, '0').take(3).toLong()
                        entries += (m.groupValues[1].toLong() * 60 + m.groupValues[2].toLong()) * 1000 + frac to text
                    }
                }
            }
            if (entries.isEmpty()) return null
            entries.sortBy { it.first }
            return Lrc(LongArray(entries.size) { entries[it].first }, entries.map { it.second })
        }
    }
}

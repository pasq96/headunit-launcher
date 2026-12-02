package com.pasq96.headunit.media

import android.content.Context

/** Last session snapshot: track uri, position and play modes. */
class MusicResume(val uri: String, val pos: Long, val shuffle: Boolean, val repeat: Int)

/** Small persistent state of the local player (SharedPreferences): favourites, recents, resume point, autoplay. */
class MusicStore(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("music", Context.MODE_PRIVATE)

    private fun list(key: String): List<String> = sp.getString(key, "")?.split('\n')?.filter { it.isNotEmpty() }.orEmpty()
    private fun put(key: String, l: List<String>) = sp.edit().putString(key, l.joinToString("\n")).apply()

    // uris are percent-encoded, so '\n' never occurs inside one
    fun favourites(): List<String> = list(FAV)
    fun recents(): List<String> = list(REC)

    /** Returns the new favourite state of [uri]. */
    fun toggleFavourite(uri: String): Boolean {
        val l = favourites()
        val on = uri !in l
        put(FAV, if (on) l + uri else l - uri)
        return on
    }

    fun addRecent(uri: String) = put(REC, (listOf(uri) + (recents() - uri)).take(MAX_RECENTS))

    var autoplay: Boolean
        get() = sp.getBoolean(AUTOPLAY, false)
        set(v) { sp.edit().putBoolean(AUTOPLAY, v).apply() }

    fun saveResume(r: MusicResume) {
        sp.edit().putString(LAST, r.uri).putLong(POS, r.pos).putBoolean(SHUFFLE, r.shuffle).putInt(REPEAT, r.repeat).apply()
    }

    fun resume(): MusicResume? = sp.getString(LAST, null)?.takeIf { it.isNotEmpty() }
        ?.let { MusicResume(it, sp.getLong(POS, 0), sp.getBoolean(SHUFFLE, false), sp.getInt(REPEAT, REPEAT_OFF)) }

    private companion object {
        const val FAV = "fav"; const val REC = "rec"; const val LAST = "last"; const val POS = "pos"
        const val SHUFFLE = "shuffle"; const val REPEAT = "repeat"; const val AUTOPLAY = "autoplay"
        const val MAX_RECENTS = 50
    }
}

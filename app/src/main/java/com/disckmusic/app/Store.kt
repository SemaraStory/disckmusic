package com.disckmusic.app

import android.content.Context
import org.json.JSONArray

/** Penyimpanan lokal: suka, riwayat, proxy pribadi, bahasa. */
object Store {
    private fun prefs(context: Context) =
        context.getSharedPreferences("disckmusic", Context.MODE_PRIVATE)

    fun proxy(context: Context): String = prefs(context).getString("proxy", "") ?: ""

    fun setProxy(context: Context, value: String) {
        prefs(context).edit().putString("proxy", value.trim()).apply()
    }

    fun language(context: Context): String = prefs(context).getString("lang", "id") ?: "id"

    fun setLanguage(context: Context, value: String) {
        prefs(context).edit().putString("lang", value).apply()
    }

    private fun loadSongs(context: Context, key: String): List<Song> {
        val raw = prefs(context).getString(key, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { Song.fromJson(it) }
            }.filter { it.id.isNotEmpty() }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun saveSongs(context: Context, key: String, songs: List<Song>) {
        val arr = JSONArray()
        songs.forEach { arr.put(it.toJson()) }
        prefs(context).edit().putString(key, arr.toString()).apply()
    }

    fun liked(context: Context): List<Song> = loadSongs(context, "liked")

    fun isLiked(context: Context, song: Song): Boolean =
        liked(context).any { it.id == song.id }

    fun toggleLike(context: Context, song: Song): Boolean {
        val current = liked(context)
        return if (current.any { it.id == song.id }) {
            saveSongs(context, "liked", current.filter { it.id != song.id })
            false
        } else {
            saveSongs(context, "liked", listOf(song) + current)
            true
        }
    }

    fun history(context: Context): List<Song> = loadSongs(context, "history")

    fun addHistory(context: Context, song: Song) {
        val next = (listOf(song) + history(context).filter { it.id != song.id }).take(100)
        saveSongs(context, "history", next)
    }
}

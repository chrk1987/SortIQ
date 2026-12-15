package com.storiq.app.data.audio

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

/**
 * Song details the user typed in (title, artist, album/film), kept in StorIQ only: the song file
 * and the phone's media library are not changed. A null field keeps the cleaned tag.
 *
 * Held in Compose state, so every list, the player and the car screen show an edit straight away.
 */
object SongTags {
  data class Tags(val title: String?, val artist: String?, val album: String?)

  private var prefs: SharedPreferences? = null
  private var tags by mutableStateOf<Map<String, Tags>>(emptyMap())

  fun init(context: Context) {
    if (prefs != null) return
    val p = context.applicationContext.getSharedPreferences("storiq_song_tags", Context.MODE_PRIVATE)
    prefs = p
    tags = p.all.mapNotNull { (id, v) ->
      runCatching {
        val o = JSONObject(v as String)
        id to Tags(o.optString("t").ifEmpty { null }, if (o.has("a")) o.getString("a") else null, if (o.has("al")) o.getString("al") else null)
      }.getOrNull()
    }.toMap()
  }

  fun of(id: String): Tags? = tags[id]

  /** Saves the user's details for a song; all-null clears them. */
  fun set(id: String, t: Tags?) {
    val clear = t == null || (t.title == null && t.artist == null && t.album == null)
    tags = if (clear) tags - id else tags + (id to t!!)
    prefs?.edit()?.apply {
      if (clear) remove(id) else putString(id, JSONObject().apply {
        t!!.title?.let { put("t", it) }
        t.artist?.let { put("a", it) }
        t.album?.let { put("al", it) }
      }.toString())
    }?.apply()
  }
}

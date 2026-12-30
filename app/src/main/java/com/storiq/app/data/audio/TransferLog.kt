package com.storiq.app.data.audio

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** What was sent and received over Wi-Fi or Quick Share, newest first (the last 300). Kept on the phone. */
object TransferLog {
  private const val PREFS = "storiq_transfers"
  private const val KEY = "log"
  private const val MAX = 300

  /** [sent] false = received; [uri] where a received file was saved (empty when not known). */
  data class Entry(val at: Long, val sent: Boolean, val name: String, val bytes: Long, val uri: String, val mime: String)

  private val lock = Any()

  fun add(context: Context, e: Entry) = synchronized(lock) {
    val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val old = runCatching { JSONArray(sp.getString(KEY, "[]")) }.getOrDefault(JSONArray())
    val out = JSONArray().put(JSONObject().put("t", e.at).put("s", e.sent).put("n", e.name).put("b", e.bytes).put("u", e.uri).put("m", e.mime))
    for (i in 0 until minOf(old.length(), MAX - 1)) out.put(old.get(i))
    sp.edit().putString(KEY, out.toString()).apply()
  }

  fun all(context: Context): List<Entry> = synchronized(lock) {
    val a = runCatching { JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]")) }.getOrDefault(JSONArray())
    (0 until a.length()).mapNotNull { i ->
      a.optJSONObject(i)?.let { o -> Entry(o.optLong("t"), o.optBoolean("s"), o.optString("n"), o.optLong("b"), o.optString("u"), o.optString("m")) }
    }
  }

  fun clear(context: Context) = synchronized(lock) {
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
  }
}

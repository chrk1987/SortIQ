package com.storiq.app.data

import android.content.Context
import org.json.JSONObject

/**
 * Space used on the phone, one reading a day (the latest of the day), kept for about six months,
 * to show how storage fills up over the weeks. Stays on the phone.
 */
object StorageTrend {
  private const val PREFS = "storiq_storage_trend"
  private const val KEEP_DAYS = 190
  private const val DAY_MS = 24L * 60 * 60 * 1000

  data class Point(val day: Long, val usedBytes: Long, val totalBytes: Long)

  private fun today() = (System.currentTimeMillis() + java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis())) / DAY_MS

  fun record(context: Context, totalBytes: Long, freeBytes: Long) {
    if (totalBytes <= 0) return
    val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val o = runCatching { JSONObject(sp.getString("days", "{}")!!) }.getOrDefault(JSONObject())
    val day = today()
    o.put(day.toString(), "${totalBytes - freeBytes}/$totalBytes")
    val old = o.keys().asSequence().filter { (it.toLongOrNull() ?: 0) < day - KEEP_DAYS }.toList()
    old.forEach { o.remove(it) }
    sp.edit().putString("days", o.toString()).apply()
  }

  fun history(context: Context): List<Point> {
    val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val o = runCatching { JSONObject(sp.getString("days", "{}")!!) }.getOrDefault(JSONObject())
    return o.keys().asSequence().mapNotNull { k ->
      val (u, t) = o.getString(k).split('/').let { (it.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null) to (it.getOrNull(1)?.toLongOrNull() ?: 0L) }
      k.toLongOrNull()?.let { Point(it, u, t) }
    }.sortedBy { it.day }.toList()
  }

  /** Midnight (local) of [day] in millis, for dates on the chart. */
  fun dayMillis(day: Long): Long = day * DAY_MS - java.util.TimeZone.getDefault().getOffset(day * DAY_MS)
}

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

  /**
   * Days until the phone is full at the pace of the last 30 days (a straight line through the daily
   * readings), or null when space isn't filling up, there are too few days yet, or it's over 6 months away.
   */
  fun daysUntilFull(context: Context): Int? = forecast(history(context))

  internal fun forecast(points: List<Point>): Int? {
    val last = points.lastOrNull() ?: return null
    val recent = points.filter { it.day > last.day - 30 }
    if (recent.size < 7 || last.day - recent.first().day < 7) return null
    val n = recent.size.toDouble()
    val mx = recent.sumOf { it.day.toDouble() } / n
    val my = recent.sumOf { it.usedBytes.toDouble() } / n
    val sxx = recent.sumOf { (it.day - mx) * (it.day - mx) }
    if (sxx <= 0) return null
    val perDay = recent.sumOf { (it.day - mx) * (it.usedBytes - my) } / sxx
    if (perDay < MIN_FILL_PER_DAY) return null
    val free = (last.totalBytes - last.usedBytes).coerceAtLeast(0)
    val days = (free / perDay).toInt()
    return days.takeIf { it <= 180 }
  }

  /** "5 days", "3 weeks", "2 months". */
  fun describeDays(days: Int): String = when {
    days < 14 -> "$days ${if (days == 1) "day" else "days"}"
    days < 60 -> "${(days + 3) / 7} weeks"
    else -> "${(days + 15) / 30} months"
  }

  /** Under 20 MB a day is noise (app updates, caches), not a trend. */
  private const val MIN_FILL_PER_DAY = 20.0 * 1024 * 1024

  /** Midnight (local) of [day] in millis, for dates on the chart. */
  fun dayMillis(day: Long): Long = day * DAY_MS - java.util.TimeZone.getDefault().getOffset(day * DAY_MS)
}

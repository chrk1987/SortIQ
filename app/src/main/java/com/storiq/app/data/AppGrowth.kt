package com.storiq.app.data

import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Process
import android.os.storage.StorageManager
import android.util.Log
import org.json.JSONObject

/**
 * How much space each app uses (app + data + cache), one reading a day for about five weeks, to spot
 * apps that are quickly filling the phone (a chat app's media, an offline map, a game's downloads).
 * Needs Usage access; stays on the phone.
 */
object AppGrowth {
  private const val PREFS = "storiq_app_growth"
  private const val KEEP_DAYS = 35
  private const val DAY_MS = 24L * 60 * 60 * 1000
  /** An app counts as growing fast from this much extra space… */
  private const val MIN_GROWTH = 300L * 1024 * 1024
  /** …or when it has doubled and gained at least this much. */
  private const val MIN_DOUBLED = 150L * 1024 * 1024

  data class Growing(val packageName: String, val label: String, val nowBytes: Long, val grewBytes: Long, val days: Int)

  private fun today() = (System.currentTimeMillis() + java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis())) / DAY_MS

  /** Takes today's reading once a day. Blocking: call off the main thread. */
  fun record(context: Context) {
    if (!AppCaches.hasUsageAccess(context)) return
    val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val day = today()
    if (sp.getLong("last", -1) == day) return
    val pm = context.packageManager
    val ssm = context.getSystemService(StorageStatsManager::class.java) ?: return
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val packages = pm.queryIntentActivities(launcher, 0).map { it.activityInfo.packageName }.distinct()
    val o = runCatching { JSONObject(sp.getString("apps", "{}")!!) }.getOrDefault(JSONObject())
    packages.forEach { pkg ->
      runCatching {
        val s = ssm.queryStatsForPackage(StorageManager.UUID_DEFAULT, pkg, Process.myUserHandle())
        val days = o.optJSONObject(pkg) ?: JSONObject().also { o.put(pkg, it) }
        days.put(day.toString(), s.appBytes + s.dataBytes + s.cacheBytes)
        days.keys().asSequence().filter { (it.toLongOrNull() ?: 0) < day - KEEP_DAYS }.toList().forEach { days.remove(it) }
      }.onFailure { Log.w(TAG, "No stats for $pkg: ${it.message}") }
    }
    // Apps no longer installed drop out.
    o.keys().asSequence().filter { it !in packages }.toList().forEach { o.remove(it) }
    sp.edit().putString("apps", o.toString()).putLong("last", day).apply()
  }

  /** Apps that grew a lot since the oldest reading of the last five weeks, fastest first. */
  fun growing(context: Context): List<Growing> {
    val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val o = runCatching { JSONObject(sp.getString("apps", "{}")!!) }.getOrDefault(JSONObject())
    val pm = context.packageManager
    return o.keys().asSequence().mapNotNull { pkg ->
      val d = o.getJSONObject(pkg)
      val readings = d.keys().asSequence().mapNotNull { k -> k.toLongOrNull()?.let { it to d.getLong(k) } }.sortedBy { it.first }.toList()
      if (readings.size < 2) return@mapNotNull null
      val (firstDay, firstBytes) = readings.first()
      val (lastDay, lastBytes) = readings.last()
      val grew = lastBytes - firstBytes
      if (!isFast(firstBytes, lastBytes)) return@mapNotNull null
      val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
      Growing(pkg, label, lastBytes, grew, (lastDay - firstDay).toInt().coerceAtLeast(1))
    }.sortedByDescending { it.grewBytes }.toList()
  }

  internal fun isFast(before: Long, now: Long): Boolean {
    val grew = now - before
    return grew >= MIN_GROWTH || (grew >= MIN_DOUBLED && now >= 2 * before)
  }

  /** Days of readings so far (to explain an empty list in the first days). */
  fun daysRecorded(context: Context): Int {
    val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val o = runCatching { JSONObject(sp.getString("apps", "{}")!!) }.getOrDefault(JSONObject())
    return o.keys().asSequence().map { o.getJSONObject(it).length() }.maxOrNull() ?: 0
  }

  private const val TAG = "StorIQGrowth"
}

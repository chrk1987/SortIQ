package com.storiq.app.data

import android.content.Context
import androidx.core.content.edit

/**
 * Where each video was left, so it opens again at that point. Positions in the first or last
 * few seconds are not kept (nothing to resume / it was finished). Keeps the most recent 200.
 */
object VideoResume {
  private const val PREFS = "storiq_video_resume"
  private const val KEEP = 200
  private const val EDGE_MS = 5_000L

  /** The saved position for [key], or 0 when the video should start from the beginning. */
  fun position(context: Context, key: String, durationMs: Long): Long {
    val saved = prefs(context).getString(key, null)?.substringBefore('|')?.toLongOrNull() ?: return 0L
    return if (saved < EDGE_MS || (durationMs > 0 && saved > durationMs - EDGE_MS)) 0L else saved
  }

  fun save(context: Context, key: String, positionMs: Long, durationMs: Long) {
    val finished = durationMs > 0 && positionMs > durationMs - EDGE_MS
    if (positionMs < EDGE_MS || finished) { clear(context, key); return }
    val p = prefs(context)
    p.edit { putString(key, "$positionMs|${System.currentTimeMillis()}") }
    if (p.all.size > KEEP) {
      val oldest = p.all.entries
        .sortedBy { (it.value as? String)?.substringAfter('|')?.toLongOrNull() ?: 0L }
        .take(p.all.size - KEEP)
      p.edit { oldest.forEach { remove(it.key) } }
    }
  }

  fun clear(context: Context, key: String) = prefs(context).edit { remove(key) }

  private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

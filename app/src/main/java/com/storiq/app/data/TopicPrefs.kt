package com.storiq.app.data

import android.content.Context

/**
 * What StorIQ has learnt from the user about forwards: topics they always keep (never suggested
 * again) and how many pictures of each topic they have cleared (those topics are shown first).
 * Kept on the phone only.
 */
class TopicPrefs(context: Context) {
  private val prefs = context.getSharedPreferences("storiq_topics", Context.MODE_PRIVATE)

  fun keptTopics(): Set<String> = prefs.getStringSet(KEPT, emptySet()).orEmpty().toSet()

  fun setKept(topic: String, kept: Boolean) {
    val now = keptTopics().let { if (kept) it + topic else it - topic }
    prefs.edit().putStringSet(KEPT, now).apply()
  }

  fun clearedCounts(): Map<String, Int> =
    PhotoTopics.Topic.entries.associate { it.label to prefs.getInt(CLEARED + it.label, 0) }.filterValues { it > 0 }

  fun addCleared(byTopic: Map<String, Int>) {
    if (byTopic.isEmpty()) return
    val e = prefs.edit()
    byTopic.forEach { (t, n) -> e.putInt(CLEARED + t, prefs.getInt(CLEARED + t, 0) + n) }
    e.apply()
  }

  private companion object {
    const val KEPT = "kept_topics"
    const val CLEARED = "cleared_"
  }
}

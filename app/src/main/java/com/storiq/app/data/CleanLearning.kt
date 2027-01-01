package com.storiq.app.data

import android.content.Context

/**
 * Notices what you always clear and offers to do it for you. After you clear the same kind of
 * files in three separate clean-ups (at least five at a time), Home asks once whether the weekly
 * auto-clean should take care of them. Only kinds that are never personal originals can be
 * learned, only files older than a month are touched, and they go to the Bin (kept 30 days).
 */
object CleanLearning {
  private const val PREFS = "storiq_learning"
  private const val SESSIONS_TO_ASK = 3
  private const val MIN_PER_SESSION = 5
  private const val MIN_AGE_MS = 30L * 24 * 3600_000

  /** The kinds StorIQ may learn, with the words Home and Settings use for them. */
  val LABELS = linkedMapOf(
    "wa_wishes" to "WhatsApp wishes & memes",
    "wa_stickers" to "WhatsApp stickers & GIFs",
    "wa_batch" to "WhatsApp batch forwards",
    "wa_clips" to "WhatsApp forwarded clips",
    "wa_repeats" to "WhatsApp pictures that came more than once",
    "screenshots" to "Old screenshots",
    "one_time" to "One-time screenshots (OTPs, payments)",
    "forwards" to "Forwards by topic",
    "memes" to "Memes",
    "copies" to "Extra copies of the same photo",
    "other_apps" to "Telegram, Instagram & other apps' media",
  )

  /** Which learnable kind [item] is, or null. */
  internal fun kindOf(item: FileItem): String? = when (item.category) {
    FileCategory.WHATSAPP_MEDIA -> when (item.bucket) {
      WhatsAppBucket.WISHES_MEMES -> "wa_wishes"
      WhatsAppBucket.STICKERS_GIFS -> "wa_stickers"
      WhatsAppBucket.BATCH -> "wa_batch"
      WhatsAppBucket.SHORT_VIDEOS -> "wa_clips"
      WhatsAppBucket.REPEATS -> "wa_repeats"
      else -> null
    }
    FileCategory.SCREENSHOT -> "screenshots"
    FileCategory.ONE_TIME_SHOT -> "one_time"
    FileCategory.PRODUCT_PHOTO -> "forwards"
    FileCategory.MEME_TEXT -> "memes"
    FileCategory.DUPLICATE -> if (item.isOriginal) null else "copies"
    FileCategory.OTHER_APPS_MEDIA -> if (item.isImage || item.isVideo) "other_apps" else null
    else -> null
  }

  /** Kinds cleared in bulk in this clean-up. */
  internal fun kindsCleared(removed: List<FileItem>): Set<String> =
    removed.mapNotNull { kindOf(it) }.groupingBy { it }.eachCount().filter { it.value >= MIN_PER_SESSION }.keys

  private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  /** Call after a clean-up with the files that were removed. */
  fun record(context: Context, removed: List<FileItem>) {
    val kinds = kindsCleared(removed)
    if (kinds.isEmpty()) return
    val p = prefs(context)
    p.edit().apply { kinds.forEach { putInt("n_$it", p.getInt("n_$it", 0) + 1) } }.apply()
  }

  /** A kind worth offering now (cleared often, not asked before, not on), or null. */
  fun suggestion(context: Context): String? {
    val p = prefs(context)
    val on = rules(context)
    return LABELS.keys.firstOrNull { p.getInt("n_$it", 0) >= SESSIONS_TO_ASK && it !in on && !p.getBoolean("asked_$it", false) }
  }

  /** Don't offer [kind] again. */
  fun dismiss(context: Context, kind: String) = prefs(context).edit().putBoolean("asked_$kind", true).apply()

  /** Kinds the weekly auto-clean takes care of. */
  fun rules(context: Context): Set<String> = prefs(context).getStringSet("rules", emptySet()).orEmpty().toSet()

  fun setRule(context: Context, kind: String, on: Boolean) {
    val next = rules(context).let { if (on) it + kind else it - kind }
    prefs(context).edit().putStringSet("rules", next).putBoolean("asked_$kind", true).apply()
  }

  /** Files the weekly auto-clean moves to the Bin because of a learned kind. */
  internal fun cleanable(item: FileItem, rules: Set<String>, now: Long = System.currentTimeMillis()): Boolean =
    rules.isNotEmpty() && item.dateMillis > 0 && now - item.dateMillis > MIN_AGE_MS &&
      kindOf(item)?.let { it in rules } == true
}

package com.storiq.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * The photo checks learn from you. Tap "Not blurry" (or not dark, grainy, tilted, hazy) on photos
 * that are fine, and delete the ones that really are bad: from then on each check moves its line so
 * photos like the ones you kept aren't suggested again, while still catching ones like those you
 * deleted. It needs a few choices (3+) before it moves, and never moves more than halfway or so.
 * Everything stays on the phone.
 */
object PhotoTuning {
  /** A check with a measured value: [lowerIsWorse] for sharpness, brightness and contrast. */
  enum class Check(val category: FileCategory, val label: String, val default: Double, val lowerIsWorse: Boolean, val floor: Double, val ceiling: Double) {
    BLURRY(FileCategory.BLURRY, "blurry", 150.0, true, 60.0, 150.0),
    DARK(FileCategory.DARK_PHOTO, "dark", 14.0, true, 6.0, 14.0),
    HAZY(FileCategory.HAZY_PHOTO, "hazy", 45.0, true, 20.0, 45.0),
    GRAINY(FileCategory.GRAINY_PHOTO, "grainy", 6.0, false, 6.0, 14.0),
    TILTED(FileCategory.TILTED_PHOTO, "tilted", 2.0, false, 2.0, 6.0);

    companion object { fun of(c: FileCategory): Check? = entries.firstOrNull { it.category == c } }
  }

  private const val PREFS = "storiq_photo_tuning"
  private const val MIN_CHOICES = 3
  private const val KEEP_VALUES = 200
  private val lock = Any()

  private fun read(context: Context, check: Check): JSONObject =
    runCatching { JSONObject(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(check.name, "{}")!!) }.getOrDefault(JSONObject())

  private fun write(context: Context, check: Check, o: JSONObject) =
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(check.name, o.toString()).apply()

  private fun JSONObject.values(key: String): List<Double> = optJSONArray(key)?.let { a -> (0 until a.length()).map { a.optDouble(it) }.filter { !it.isNaN() } } ?: emptyList()
  private fun JSONObject.addValues(key: String, add: List<Double>) {
    val all = (values(key) + add).takeLast(KEEP_VALUES)
    put(key, JSONArray(all))
  }

  /** "Not blurry" on these: they're kept out of that check, and the check learns from them. */
  fun notThis(context: Context, items: List<FileItem>) = synchronized(lock) {
    items.groupBy { Check.of(it.category) }.forEach { (check, list) ->
      check ?: return@forEach
      val o = read(context, check)
      o.addValues("fine", list.map { it.measure }.filter { !it.isNaN() })
      val kept = o.optJSONArray("kept") ?: JSONArray()
      list.forEach { kept.put(it.id) }
      o.put("kept", JSONArray((0 until kept.length()).map { kept.optString(it) }.distinct().takeLast(2000)))
      write(context, check, o)
    }
  }

  /** Photos deleted from a check: they really were bad. */
  fun deleted(context: Context, items: List<FileItem>) = synchronized(lock) {
    items.filter { !it.measure.isNaN() }.groupBy { Check.of(it.category) }.forEach { (check, list) ->
      check ?: return@forEach
      val o = read(context, check)
      o.addValues("bad", list.map { it.measure })
      write(context, check, o)
    }
  }

  fun keptIds(context: Context, check: Check): Set<String> = synchronized(lock) {
    read(context, check).optJSONArray("kept")?.let { a -> (0 until a.length()).map { a.optString(it) }.toHashSet() } ?: emptySet()
  }

  /** The line the check uses now, learned from [fine] and [bad] values. */
  internal fun learn(check: Check, fine: List<Double>, bad: List<Double>): Double {
    if (fine.size < MIN_CHOICES) return check.default
    fun pct(v: List<Double>, p: Double): Double { val s = v.sorted(); return s[((s.size - 1) * p).toInt().coerceIn(0, s.size - 1)] }
    return if (check.lowerIsWorse) {
      // Move below most photos you said were fine, but stay above most you deleted.
      var t = minOf(check.default, pct(fine, 0.2))
      if (bad.size >= MIN_CHOICES) t = maxOf(t, minOf(check.default, pct(bad, 0.8) * 1.02))
      t.coerceIn(check.floor, check.ceiling)
    } else {
      var t = maxOf(check.default, pct(fine, 0.8))
      if (bad.size >= MIN_CHOICES) t = minOf(t, maxOf(check.default, pct(bad, 0.2) * 0.98))
      t.coerceIn(check.floor, check.ceiling)
    }
  }

  fun threshold(context: Context, check: Check): Double = synchronized(lock) {
    val o = read(context, check)
    learn(check, o.values("fine"), o.values("bad"))
  }

  /** Checks that have moved: (label, from, to), to show the user. */
  fun changes(context: Context): List<Triple<String, Double, Double>> =
    Check.entries.mapNotNull { c -> threshold(context, c).takeIf { kotlin.math.abs(it - c.default) > 1e-6 }?.let { Triple(c.label, c.default, it) } }

  fun reset(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
}

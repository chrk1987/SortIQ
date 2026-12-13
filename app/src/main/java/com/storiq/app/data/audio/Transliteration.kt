package com.storiq.app.data.audio

import android.os.Build

/**
 * Text in another script (Telugu, Hindi, Tamil, Kannada…) written in plain English letters, so
 * anyone can sing along: "ప్రియురాలి" → "priyurali", "तुम ही हो" → "tum hi ho". Works offline
 * (Android's own ICU), Android 10 and later.
 */
object Transliteration {
  private var anyLatin: android.icu.text.Transliterator? = null
  private var latinAscii: android.icu.text.Transliterator? = null
  private val lock = Any()
  private val joinMark = Regex("(?<=[A-Za-z])'(?=[A-Za-z])")

  /** True when [text] has letters outside the Latin alphabet. */
  fun hasNonLatin(text: String): Boolean = text.any { it.isLetter() && it.code > 0x24F }

  /** [text] in English letters, or null when it is already Latin or the phone can't convert. */
  fun toLatin(text: String): String? {
    if (!hasNonLatin(text)) return null
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
    return runCatching {
      synchronized(lock) {
        val a = anyLatin ?: android.icu.text.Transliterator.getInstance("Any-Latin").also { anyLatin = it }
        val b = latinAscii ?: android.icu.text.Transliterator.getInstance("Latin-ASCII").also { latinAscii = it }
        text.split(' ').joinToString(" ") { word -> latinWord(a, b, word) }
      }
    }.getOrNull()?.replace(Regex("\\s+"), " ")?.trim()?.ifBlank { null }
  }

  /**
   * One word, spelt the way people type song lyrics: చ/च → "ch", శ ష/श ष → "sh". Hindi drops the
   * unspoken final "a" of a bare consonant (तुम → "tum", not "tuma") and says a final ं as "n"
   * (हैं → "hain"); Telugu and the other southern scripts keep both ("andam").
   */
  private fun latinWord(a: android.icu.text.Transliterator, b: android.icu.text.Transliterator, word: String): String {
    if (word.isEmpty()) return word
    val indic = word.any { it.code in 0x0900..0x0DFF }
    val devanagari = word.any { it.code in 0x0900..0x097F }
    var w = a.transliterate(word)
    if (indic) {
      w = w.replace("ch", "\u0001").replace("c", "ch").replace("\u0001", "chh")
        .replace("ś", "sh").replace("ṣ", "sh").replace("Ś", "Sh").replace("Ṣ", "Sh")
      // The nasal dot: "m" before p / b / m, otherwise "n" (at the end only for Hindi).
      w = Regex("[ṁṃ](.?)").replace(w) { m ->
        val next = m.groupValues[1]
        val sound = when {
          next.isEmpty() -> if (devanagari) "n" else "m"
          next[0] in "pbmPBM" -> "m"
          next[0].isLetter() && next[0].lowercaseChar() !in "aāiīuūeēoōr̥" -> "n"
          else -> "m"
        }
        sound + next
      }
    }
    // ICU marks ambiguous letter joins with an apostrophe ("ceppam'ma"); singers just read "cheppamma".
    w = b.transliterate(w).replace(joinMark, "")
    val last = word.lastOrNull { it.isLetter() || it.code in 0x0900..0x097F }?.code
    val bareDevanagari = last != null && (last in 0x0915..0x0939 || last in 0x0958..0x095F)
    if (bareDevanagari && w.endsWith("a") && w.length > 2) w = w.dropLast(1)
    return w
  }
}

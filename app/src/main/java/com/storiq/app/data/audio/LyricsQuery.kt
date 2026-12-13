package com.storiq.app.data.audio

/**
 * Turns a song's tags into the forms online lyrics are usually listed under, for every language.
 * Film songs (Hindi, Telugu, Tamil…) are often tagged "Tum Hi Ho - Aashiqui 2", "Kesariya (From
 * "Brahmastra")" or with every singer and composer as the artist; the lyrics are listed as plain
 * "Tum Hi Ho" by "Arijit Singh".
 */
internal object LyricsQuery {
  private val fromOrFeat = Regex("""\s*[\[(]\s*(?:from|feat\.?|ft\.?|featuring)\b[^\])]*[\])]""", RegexOption.IGNORE_CASE)
  private val featTail = Regex("""\s+(?:feat\.?|ft\.?|featuring)\s+.*$""", RegexOption.IGNORE_CASE)
  private val bracketed = Regex("""\s*[\[(][^\])]*[\])]""")
  private val artistSplit = Regex("""\s*(?:,|&|/|;|\+|\s(?:feat\.?|ft\.?|featuring|x|and|with)\s)\s*""", RegexOption.IGNORE_CASE)
  private val year = Regex("""\s*[\[(]?\s*(?:19|20)\d{2}\s*[\])]?\s*$""")
  private val spaces = Regex("""\s{2,}""")

  private fun tidy(s: String) = s.replace(spaces, " ").trim().trim('-', '–', '|', ':', ' ')

  /**
   * Title forms to try, best first: as tagged, without "(From …)" / "feat.", without anything after
   * " - " or in brackets, and the Latin spelling of a title in another script ([latin]).
   */
  fun titleVariants(title: String, latin: String? = null): List<String> {
    val t = tidy(title)
    val noFrom = tidy(t.replace(fromOrFeat, "").replace(featTail, ""))
    val core = tidy(noFrom.split(" - ", " – ", " | ").first().replace(bracketed, ""))
    val forms = LinkedHashSet<String>()
    forms += t
    latin?.let { forms += tidy(it) }
    forms += noFrom
    forms += core
    return forms.filter { it.length >= 2 }.take(4).ifEmpty { listOf(title.trim()) }
  }

  /** Artist forms to try: the main artist alone first, then the full list; "" when unknown. */
  fun artistVariants(artist: String): List<String> {
    val full = tidy(artist)
    if (full.isBlank() || full.equals("<unknown>", true)) return listOf("")
    val first = tidy(full.split(artistSplit).firstOrNull { it.isNotBlank() } ?: full)
    return listOf(first, full).distinct()
  }

  /** The plain title alone: no "(From …)", "feat.", " - Film" or brackets. */
  fun coreTitle(title: String): String =
    tidy(tidy(title.replace(fromOrFeat, "").replace(featTail, "")).split(" - ", " – ", " | ").first().replace(bracketed, ""))
      .ifBlank { title.trim() }

  /** First word worth searching on ("Priya Ragale" → "Priya"); null when the title is too short. */
  fun keyWord(title: String): String? =
    coreTitle(title).split(Regex("\\s+")).firstOrNull { w -> w.count { it.isLetter() } >= 3 }

  /**
   * How a title sounds, for Indian songs spelled many ways in English letters: "Priya Raagale",
   * "Priya Ragale" and "Priya Ragaaley" all become "priyaragale".
   */
  fun soundKey(title: String): String {
    var s = coreTitle(title).lowercase().filter { it in 'a'..'z' || it == ' ' }
    s = s.split(' ').filter { it.isNotEmpty() }.joinToString(" ") { w -> if (w.length > 3 && w.endsWith("ey")) w.dropLast(1) else w }
    s = s.replace(" ", "")
    listOf(
      "aa" to "a", "ee" to "i", "ii" to "i", "oo" to "u", "uu" to "u", "ou" to "u",
      "th" to "t", "dh" to "d", "bh" to "b", "kh" to "k", "gh" to "g", "ph" to "f", "sh" to "s", "ch" to "c",
      "w" to "v", "z" to "j", "q" to "k", "y" to "i"
    ).forEach { (from, to) -> s = s.replace(from, to) }
    // Doubled letters ("Ammaye" / "Amaye") sound the same.
    return s.fold(StringBuilder()) { b, c -> if (b.isEmpty() || b.last() != c) b.append(c) else b }.toString()
  }

  /** Same song name, allowing a small spelling difference. */
  fun soundsAlike(a: String, b: String): Boolean {
    val x = soundKey(a)
    val y = soundKey(b)
    if (x.length < 3 || y.length < 3) return x == y && x.isNotEmpty()
    if (x == y) return true
    val limit = if (minOf(x.length, y.length) >= 8) 2 else 1
    return distance(x, y) <= limit
  }

  private fun distance(a: String, b: String): Int {
    var prev = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
      val cur = IntArray(b.length + 1)
      cur[0] = i
      for (j in 1..b.length) {
        cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
      }
      prev = cur
    }
    return prev[b.length]
  }

  /** Album / film name without a trailing year: "Billa(2009)" → "Billa". */
  fun cleanAlbum(album: String): String {
    val a = tidy(album.replace(year, ""))
    return if (a.equals("<unknown>", true) || a.equals("Audio", true) || a.startsWith("WhatsApp", true)) "" else a
  }
}

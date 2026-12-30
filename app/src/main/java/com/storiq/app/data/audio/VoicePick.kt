package com.storiq.app.data.audio

import com.storiq.app.data.FileItem

/**
 * Finds the song someone said ("play Samajavaragamana from Ala Vaikunthapurramuloo"): words are
 * matched against the title, film and singer, titles in Telugu, Hindi or Tamil letters are also
 * compared in English letters, and words like "play" or "song" are ignored. Partial words count
 * (the recogniser often splits film names).
 */
object VoicePick {
  private val FILLER = setOf(
    "play", "plays", "playing", "song", "songs", "the", "a", "an", "from", "movie", "film", "by", "of", "please",
    "music", "track", "start", "put", "on", "me", "some", "paata", "pata", "gaana", "gana", "padal", "haadu"
  )

  internal fun words(text: String): List<String> =
    text.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), " ").split(' ').filter { it.isNotBlank() && it !in FILLER }

  /** How well [said] matches the words in [field], 0 to 1: whole words, or the start of one (3+ letters). */
  internal fun overlap(said: List<String>, field: List<String>): Float {
    if (said.isEmpty() || field.isEmpty()) return 0f
    val joined = field.joinToString("")
    val hits = said.count { w ->
      field.any { it == w || (w.length >= 3 && (it.startsWith(w) || w.startsWith(it) && it.length >= 3)) || nearStart(w, it) } || (w.length >= 4 && w in joined)
    }
    return hits.toFloat() / said.size
  }

  /** Voice typing spells names loosely ("vaikunta" for "vaikuntha…"): the start of [field] within a letter or two of [w]. */
  internal fun nearStart(w: String, field: String): Boolean {
    if (w.length < 4 || field.length < w.length - 1) return false
    val allowed = maxOf(1, w.length / 5)
    return (w.length - 1..w.length + 1).any { n -> n <= field.length && edits(w, field.substring(0, n)) <= allowed }
  }

  private fun edits(a: String, b: String): Int {
    var prev = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
      val cur = IntArray(b.length + 1); cur[0] = i
      for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
      prev = cur
    }
    return prev[b.length]
  }

  private fun fieldWords(s: String): List<String> {
    val latin = Transliteration.toLatin(s)
    return words(s) + (latin?.let(::words) ?: emptyList())
  }

  internal fun score(said: String, title: String, film: String, artist: String): Float {
    val w = words(said)
    if (w.isEmpty()) return 0f
    val t = overlap(w, fieldWords(title))
    val all = overlap(w, fieldWords("$title $film $artist"))
    // The title alone counts most; title with film or singer nearly as much.
    return maxOf(t, all * 0.9f)
  }

  /** Songs for what was heard ([phrases]: the recogniser's guesses, best first), best match first. */
  fun rank(phrases: List<String>, songs: List<FileItem>, max: Int = 30): List<Pair<FileItem, Float>> =
    songs.map { f ->
      f to phrases.take(3).mapIndexed { i, p -> score(p, f.songTitle, f.songAlbum, f.songArtist) * (1f - i * 0.05f) }.maxOrNull().orZero()
    }.filter { it.second >= 0.5f }.sortedByDescending { it.second }.take(max)

  private fun Float?.orZero() = this ?: 0f
}

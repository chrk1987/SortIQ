package com.storiq.app.data.audio

import android.content.Context
import com.storiq.app.data.FileItem

/**
 * "Guess the song": a line from lyrics saved on the phone and four songs to choose from. Only
 * songs with saved lyrics take part; lines too short to be fair, and the song's own title, are
 * skipped. Everything stays on the phone.
 */
object GuessSong {
  class Round(val song: FileItem, val line: String, val lineMs: Long?, val choices: List<FileItem>)

  /** A line worth guessing from: at least four words, not just the title repeated. */
  internal fun fairLine(line: String, title: String): Boolean {
    val words = line.split(Regex("\\s+")).filter { it.any(Char::isLetter) }
    if (words.size < 4) return false
    val t = title.lowercase().trim()
    return t.length < 3 || !line.lowercase().contains(t)
  }

  /** The lines of [lyrics] fit to guess from, with their times when the lyrics are timed. */
  internal fun candidates(lyrics: Lyrics, title: String): List<Lyrics.Line> =
    lyrics.lines.filter { fairLine(it.text, title) }.distinctBy { it.text.lowercase() }

  /** Up to [count] rounds from [songs]. Blocking (reads saved lyrics). */
  fun rounds(context: Context, songs: List<FileItem>, count: Int = 10, random: kotlin.random.Random = kotlin.random.Random.Default): List<Round> {
    val pool = songs.distinctBy { it.songTitle.lowercase() }
    if (pool.size < 4) return emptyList()
    val out = ArrayList<Round>()
    for (song in pool.shuffled(random)) {
      if (out.size >= count) break
      val lyrics = LyricsReader.parse(LyricsStore.load(context, song.id), "saved") ?: continue
      val lines = candidates(lyrics, song.songTitle)
      if (lines.isEmpty()) continue
      // Not the very first lines: too easy, and often the title.
      val line = lines.drop(lines.size / 5).ifEmpty { lines }.random(random)
      val others = pool.filter { it.id != song.id && it.songTitle.lowercase() != song.songTitle.lowercase() }.shuffled(random).take(3)
      if (others.size < 3) continue
      out += Round(song, line.text.trim(), line.timeMs.takeIf { lyrics.synced }, (others + song).shuffled(random))
    }
    return out
  }
}

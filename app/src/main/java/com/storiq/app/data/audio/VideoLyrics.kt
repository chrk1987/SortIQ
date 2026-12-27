package com.storiq.app.data.audio

import android.content.Context
import com.storiq.app.data.FileItem
import kotlin.math.abs

/**
 * Synced lyrics for a song's video: the video's name is tidied ("Full Video Song", "4K",
 * "Official", channel names after "|") and looked up online by name and length. Found lyrics are
 * kept for that video.
 */
object VideoLyrics {
  private const val PREFS = "storiq_video_lyrics"
  private val junk = Regex(
    """(?i)\b(full\s+)?(video|lyrical|lyric|audio)(\s+song)?s?\b|\bofficial\b|\b4k\b|\bhd\b|\bhq\b|\b1080p\b|\b720p\b|\bfull\s+song\b|\bsong\b""")

  /** Lyrics for [file], or null if none with timings were found. Blocking network call. */
  fun find(context: Context, file: FileItem): Lyrics? {
    val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    prefs.getString(file.id, null)?.let { saved -> LyricsReader.parse(saved, "online lyrics")?.let { return it } }
    val name = cleanName(file.title)
    if (name.isBlank()) return null
    val found = LyricsStore.searchByName(name, "", file.durationMs) ?: return null
    val sec = file.durationMs / 1000
    // Videos often have an intro or an end card: allow some difference in length.
    val pick = found.filter { it.synced != null }
      .minByOrNull { if (sec > 0) abs(it.durationSec - sec) else 0L } ?: return null
    if (sec > 0 && abs(pick.durationSec - sec) > 45) return null
    val lyrics = LyricsReader.parse(pick.synced, "online lyrics") ?: return null
    if (!lyrics.synced) return null
    prefs.edit().putString(file.id, pick.synced).apply()
    return lyrics
  }

  internal fun cleanName(fileName: String): String =
    fileName.substringBeforeLast('.')
      .substringBefore('|')
      .replace(Regex("""[\[(][^\])]*[\])]"""), " ") // (Official Video), [4K]
      .replace('_', ' ')
      .replace(junk, " ")
      .replace(Regex("""\s*-\s*$"""), "")
      .replace(Regex("""\s+"""), " ")
      .trim(' ', '-', '.')
}

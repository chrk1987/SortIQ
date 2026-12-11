package com.storiq.app.data.audio

import android.content.ContentValues
import android.content.Context
import android.provider.MediaStore
import android.util.Log
import com.storiq.app.data.FileItem

/**
 * Readable song names. Downloaded music is often named like "05 - Star Star Megastar [www.SenSongsMp3.co].mp3"
 * or "Bommali-SenSongsMp3.Co.mp3"; this strips website tags, bitrates, track numbers and underscores
 * so lists, the player and the notification show "Star Star Megastar" and "Bommali".
 */
object SongNames {
  private const val TAG = "StorIQNames"
  private const val TLD = "com|co|in|net|org|info|me|cc|io|fm|pk|ws|biz|mobi|site|xyz|live|pro|club|tv"
  // Hyphens only after "www." so "Bommali-SenSongsMp3.Co" loses just the site, not the song.
  private val site = """(?:https?://)?(?:www\.[a-z0-9-]+|[a-z0-9]+)\.(?:$TLD)(?:\.[a-z]{2})?\b"""
  /** Hyphenated site names ("Naa-Songs.com"): only after a spaced separator or inside brackets. */
  private val hyphenSite = """(?:www\.)?[a-z0-9][a-z0-9-]*\.(?:$TLD)(?:\.[a-z]{2})?\b"""
  private val spacedSiteTag = Regex("""\s+[-_|~:]\s+$hyphenSite""", RegexOption.IGNORE_CASE)
  private val bracketJunk = Regex("""[\[(\{][^\])\}]*?(?:$hyphenSite|\d{2,3}\s?kbps|\bmp3\b|www\.)[^\])\}]*[\])\}]""", RegexOption.IGNORE_CASE)
  private val siteTag = Regex("""\s*[-_|~:@]*\s*$site""", RegexOption.IGNORE_CASE)
  private val bitrate = Regex("""\b\d{2,3}\s?kbps\b""", RegexOption.IGNORE_CASE)
  private val trackNo = Regex("""^\s*\d{1,3}\s*[-._)]\s*(?=\S)""")
  private val emptyBrackets = Regex("""[\[(\{]\s*[\])\}]""")
  private val edgeSeparators = Regex("""^[\s\-_|~:.]+|[\s\-_|~:.]+$""")
  private val spaces = Regex("""\s{2,}""")

  /** File name (with or without extension) → clean song title; falls back to the original. */
  fun clean(fileName: String): String {
    val base = fileName.substringBeforeLast('.', fileName).let { if (fileName.length - it.length in 2..6) it else fileName }
    var t = base.replace('_', ' ')
    t = t.replace(bracketJunk, " ")
    t = t.replace(spacedSiteTag, " ")
    t = t.replace(siteTag, " ")
    t = t.replace(bitrate, " ")
    t = t.replace(emptyBrackets, " ")
    t = t.replace(trackNo, "")
    t = t.replace(spaces, " ").replace(edgeSeparators, "").trim()
    return t.ifBlank { base.trim() }
  }

  /** Artist tag without website names ("www.SenSongsMp3.co" → ""). */
  fun cleanArtist(artist: String): String {
    val t = artist.replace(bracketJunk, " ").replace(siteTag, " ").replace(spaces, " ").replace(edgeSeparators, "").trim()
    return if (t.equals("<unknown>", true)) "" else t
  }

  /** Whether the file name itself carries junk that [rename] would remove. */
  fun needsCleaning(file: FileItem): Boolean {
    val base = file.title.substringBeforeLast('.', file.title)
    return clean(file.title) != base.trim() && clean(file.title).length >= 2
  }

  /** New file name keeping the extension, e.g. "Bommali.mp3". */
  fun cleanFileName(file: FileItem): String {
    val ext = file.title.substringAfterLast('.', "")
    val safe = clean(file.title).replace(Regex("""[\\/:*?"<>|]"""), " ").trim()
    return if (ext.isNotEmpty() && ext.length <= 5) "$safe.$ext" else safe
  }

  /**
   * Renames the files in the media library (needs write access to them: All files access, or the
   * system consent from MediaStore.createWriteRequest). Returns id → new name for those renamed.
   */
  fun rename(context: Context, files: List<FileItem>): Map<String, String> {
    val done = mutableMapOf<String, String>()
    files.forEach { f ->
      val uri = f.uri ?: return@forEach
      val name = cleanFileName(f)
      val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name) }
      runCatching { if (context.contentResolver.update(uri, values, null, null) > 0) done[f.id] = name }
        .onFailure { Log.w(TAG, "Rename failed for ${f.title}", it) }
    }
    return done
  }
}

/** Song title for display (website tags and track numbers removed). */
val FileItem.songTitle: String get() = SongNames.clean(title)

/** Artist for display, without website names. */
val FileItem.songArtist: String get() = SongNames.cleanArtist(artist)

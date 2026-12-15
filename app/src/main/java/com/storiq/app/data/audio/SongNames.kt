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
  /** A site name without its ".com" at the end: "Losammaye - NaaSongsHD" (one word, "songs"/"mp3" joined to more letters). */
  /**
   * Copy markers phones and browsers add when a file is saved again: "Song (1)", "Song (1) (2)",
   * "Song - Copy", "Song copy (2)", "Copy of Song". Only one or two digits, so a year "(2005)" stays.
   */
  private val copyTail = Regex("""(?:\s*(?:[(\[]\s*\d{1,2}\s*[)\]]|[-_]?\s*\bcopy\b(?:\s*[(\[]\s*\d{1,2}\s*[)\]])?|[(\[]\s*copy\s*[)\]]))+\s*$""", RegexOption.IGNORE_CASE)
  private val copyOf = Regex("""^\s*copy\s+of\s+""", RegexOption.IGNORE_CASE)
  /** "Takkari Donga - (2001)" → "Takkari Donga (2001)". */
  private val dashBeforeYear = Regex("""\s+[-–|:]\s*(\((?:19|20)\d{2}\))""")

  /** Without copy markers; keeps the original when nothing else would be left. */
  private fun dropCopyMarks(s: String): String =
    s.replace(copyTail, "").replace(copyOf, "").trim().ifBlank { s }

  private val bareSite = Regex("""\s+[-_|~:]\s+(?:[a-z0-9]+(?:songs|mp3)[a-z0-9]*|(?:songs|mp3)[a-z0-9]+)\s*$""", RegexOption.IGNORE_CASE)

  /** File name (with or without extension) → clean song title; falls back to the original. */
  fun clean(fileName: String): String {
    val base = fileName.substringBeforeLast('.', fileName).let { if (fileName.length - it.length in 2..6) it else fileName }
    var t = base.replace('_', ' ')
    t = dropCopyMarks(t)
    t = t.replace(bracketJunk, " ")
    t = t.replace(spacedSiteTag, " ")
    t = t.replace(siteTag, " ")
    t = t.replace(bareSite, " ")
    t = t.replace(bitrate, " ")
    t = t.replace(emptyBrackets, " ")
    t = t.replace(trackNo, "")
    t = t.replace(spaces, " ").replace(edgeSeparators, "").trim()
    t = dropCopyMarks(t) // a marker that sat before a site tag: "Song (1) - Site.com"
    return t.ifBlank { base.trim() }
  }

  /** Artist tag without website names ("www.SenSongsMp3.co" → "") or stray commas (" ,A , B ," → "A, B"). */
  fun cleanArtist(artist: String): String {
    val t = artist.replace(bracketJunk, " ").replace(spacedSiteTag, " ").replace(siteTag, " ").replace(spaces, " ")
      .split(',').map { it.replace(edgeSeparators, "").trim() }.filter { it.isNotEmpty() }.joinToString(", ")
    return if (t.equals("<unknown>", true)) "" else t
  }

  /** Folders the phone uses as an "album" when the song has none. */
  private val folderAlbums = setOf(
    "download", "downloads", "audio", "audios", "music", "whatsapp audio", "whatsapp documents", "whatsapp voice notes",
    "recordings", "call recordings", "call", "ringtones", "notifications", "alarms", "sounds", "telegram audio", "bluetooth", "0"
  )
  private val doubleSep = Regex("""\s*(?:\||::|~)\s*.*$""")

  /** Album name without website tags ("Street Dancer 3D (2019) | Mp3Wale.org"); "" for a folder name. */
  fun cleanAlbum(album: String, folder: String = ""): String {
    var t = dropCopyMarks(album).replace(bracketJunk, " ")
    // "Film | Site.org" or "Title :: Site.Com": drop a trailing part that holds a site name.
    doubleSep.find(t)?.let { m -> if (Regex(hyphenSite, RegexOption.IGNORE_CASE).containsMatchIn(m.value)) t = t.removeRange(m.range) }
    t = t.replace(spacedSiteTag, " ").replace(siteTag, " ").replace(spaces, " ").replace(edgeSeparators, "").trim()
    t = dropCopyMarks(t).replace(dashBeforeYear, " $1")
    if (t.equals("<unknown>", true) || t.lowercase() in folderAlbums || (folder.isNotBlank() && t.equals(folder, true))) return ""
    return t
  }

  // ------------------------------------------------------------ display format

  /** Short forms in song tags → the name the singer is known by (letters-only keys). */
  val ARTIST_ALIASES = mapOf(
    "spb" to "S. P. Balasubrahmanyam", "balu" to "S. P. Balasubrahmanyam", "spbalu" to "S. P. Balasubrahmanyam",
    "spbalasubramanyam" to "S. P. Balasubrahmanyam", "spbalasubrahmanyam" to "S. P. Balasubrahmanyam",
    "spbalasubramaniam" to "S. P. Balasubrahmanyam",
    "chitra" to "K. S. Chithra", "kschitra" to "K. S. Chithra", "kschithra" to "K. S. Chithra",
    "kk" to "KK", "arrahman" to "A. R. Rahman", "dsp" to "Devi Sri Prasad", "mmkeeravani" to "M. M. Keeravani",
    "keeravani" to "M. M. Keeravani", "sidsriram" to "Sid Sriram"
  )

  /** Letters and digits only, lower case: "K.K" = "KK" = "Kk", "Aadhi(2002)" = "Aadhi (2002)". */
  fun nameKey(name: String) = name.lowercase().filter { it.isLetterOrDigit() }

  private val glued = Regex("""(?<=[\p{L}\p{N}])\(""")
  private val yearTail = Regex("""\s*[-_ ]\s*((?:19|20)\d{2})$""")
  private val word = Regex("""\p{L}[\p{L}'’]*""")

  /**
   * A name in the usual format: one space before brackets ("Aadhi(2002)" → "Aadhi (2002)"),
   * words with a capital first letter when the name is all small or ALL CAPS ("animal" → "Animal",
   * "VEERA" → "Veera"; short forms like "DC", "KK" or "DRGM" stay). Names already written in mixed
   * case ("WhatsApp Audio", "iPhone") are kept. [years]: a year at the end goes in brackets
   * ("animal-2023" → "Animal (2023)"), for films and folders.
   */
  fun tidy(name: String, years: Boolean = false): String {
    var t = name.replace('_', ' ').replace(spaces, " ").trim()
    if (t.isEmpty()) return t
    if (years && !t.endsWith(")")) t = t.replace(yearTail, " ($1)")
    t = t.replace(glued, " (").replace(spaces, " ")
    val letters = t.filter { it.isLetter() && it.lowercaseChar() != it.uppercaseChar() }
    val allSmall = letters.isNotEmpty() && letters.none { it.isUpperCase() }
    val allCaps = letters.length > 3 && letters.none { it.isLowerCase() }
    if (allSmall || allCaps) t = word.replace(t) { m ->
      val w = m.value
      // Short forms stay: three letters or fewer ("DC", "SPB"), or no vowel at all ("DRGM").
      if (allCaps && (w.length <= 3 || w.none { it.lowercaseChar() in "aeiou" })) w else w.lowercase().replaceFirstChar { it.uppercase() }
    }
    return t
  }

  /** Singers in the usual format: known short forms in full, each name tidied, the same singer once. */
  fun tidyArtist(artist: String): String {
    if (artist.isBlank()) return artist
    val seen = HashSet<String>()
    return artist.split(',').map { it.trim() }.filter { it.isNotEmpty() }
      .map { ARTIST_ALIASES[nameKey(it)] ?: tidy(it) }
      .filter { seen.add(nameKey(it)) }
      .joinToString(", ")
  }

  /** Whether the file name itself carries junk that [rename] would remove. */
  fun needsCleaning(file: FileItem): Boolean {
    val base = file.title.substringBeforeLast('.', file.title)
    return clean(file.title) != base.trim() && clean(file.title).length >= 2
  }

  /**
   * Files whose names can be cleaned without clashing: "Theme Music (1).mp3" is left alone when
   * "Theme Music.mp3" (often another song) is already in the same folder, and two files never get
   * the same new name.
   */
  fun renamable(files: List<FileItem>): List<FileItem> {
    fun key(f: FileItem, name: String) = "${f.storage}/${f.folder}/${name.lowercase()}"
    val existing = files.map { key(it, it.title) }.toHashSet()
    val given = HashSet<String>()
    return files.filter { needsCleaning(it) }.filter { f ->
      val k = key(f, cleanFileName(f))
      k !in existing && given.add(k)
    }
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
    val taken = HashSet<String>() // "folder/name" given out in this batch
    files.forEach { f ->
      val uri = f.uri ?: return@forEach
      val name = cleanFileName(f)
      // "Song (1).mp3" next to "Song.mp3": the plain name belongs to the other file, so leave this one.
      val folder = relativePath(context, uri)
      if (folder != null && (!taken.add("$folder/${name.lowercase()}") || nameTaken(context, folder, name, uri))) {
        Log.i(TAG, "Skipped rename of ${f.title}: $name already exists there")
        return@forEach
      }
      val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name) }
      runCatching { if (context.contentResolver.update(uri, values, null, null) > 0) done[f.id] = name }
        .onFailure { Log.w(TAG, "Rename failed for ${f.title}", it) }
    }
    return done
  }

  private fun relativePath(context: Context, uri: android.net.Uri): String? = if (android.os.Build.VERSION.SDK_INT < 29) null else runCatching {
    context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)?.use { c ->
      if (c.moveToFirst()) c.getString(0) else null
    }
  }.getOrNull()

  /** Another file in [folder] already has [name] (any case). */
  private fun nameTaken(context: Context, folder: String, name: String, self: android.net.Uri): Boolean = runCatching {
    context.contentResolver.query(
      MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
      arrayOf(MediaStore.MediaColumns._ID),
      "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ? COLLATE NOCASE AND ${MediaStore.MediaColumns._ID} != ?",
      arrayOf(folder, name, android.content.ContentUris.parseId(self).toString()),
      null
    )?.use { it.count > 0 } ?: false
  }.getOrDefault(true) // can't tell: don't risk a clash
}

/** Song title for display: the user's own, else the file name without website tags and track numbers. */
val FileItem.songTitle: String get() = SongTags.of(id)?.title?.takeIf { it.isNotBlank() } ?: SongNames.tidy(SongNames.clean(title))

/** Artist for display: the user's own, else the tag without website names. */
val FileItem.songArtist: String get() = SongTags.of(id)?.artist ?: SongNames.tidyArtist(SongNames.cleanArtist(artist))

/** Album (film) for display: the user's own, else the tag without website names ("" when unknown). */
val FileItem.songAlbum: String get() = SongTags.of(id)?.album ?: SongNames.tidy(SongNames.cleanAlbum(album, folder), years = true)

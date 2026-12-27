package com.storiq.app.data.audio

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.storiq.app.data.FileItem

/**
 * Playlists to and from .m3u files, the format most music players read and write.
 * Export writes each song's full path; import matches lines by file name (then by title), so a list
 * made on another phone or app still finds the same songs here.
 */
object PlaylistFiles {

  /** Writes [songs] as an extended M3U to [target]. Returns how many were written. Blocking. */
  fun export(context: Context, target: Uri, songs: List<FileItem>): Int {
    val paths = pathsOf(context, songs.mapNotNull { it.uri })
    val text = buildString {
      append("#EXTM3U\n")
      songs.forEach { s ->
        val path = s.uri?.let { paths[it.toString()] } ?: return@forEach
        val who = s.artist.takeIf { it.isNotBlank() }?.let { "$it - " }.orEmpty()
        append("#EXTINF:${s.durationMs / 1000},$who${s.songTitle}\n")
        append(path).append('\n')
      }
    }
    context.contentResolver.openOutputStream(target, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
    return text.lines().count { it.isNotBlank() && !it.startsWith("#") }
  }

  /** Reads an .m3u/.m3u8 and returns the ids of the songs found in [library], in order, and how many lines weren't found. */
  fun import(context: Context, source: Uri, library: List<FileItem>): Pair<List<String>, Int> {
    val text = context.contentResolver.openInputStream(source)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: return emptyList<String>() to 0
    return match(parse(text), library, pathsOf(context, library.mapNotNull { it.uri }))
  }

  /** One entry per song line: its path (or URL) and the #EXTINF title before it, if any. */
  internal data class Entry(val path: String, val title: String?)

  internal fun parse(text: String): List<Entry> {
    val out = mutableListOf<Entry>()
    var title: String? = null
    text.removePrefix("\uFEFF").lineSequence().map { it.trim() }.forEach { line ->
      when {
        line.isEmpty() -> Unit
        line.startsWith("#EXTINF", ignoreCase = true) -> title = line.substringAfter(',', "").trim().ifEmpty { null }
        line.startsWith("#") -> Unit
        else -> { out += Entry(line, title); title = null }
      }
    }
    return out
  }

  internal fun fileName(path: String): String =
    path.replace('\\', '/').substringAfterLast('/').let { n ->
      if ('%' in n) runCatching { java.net.URLDecoder.decode(n.replace("+", "%2B"), "UTF-8") }.getOrDefault(n) else n
    }.lowercase()

  private fun match(entries: List<Entry>, library: List<FileItem>, paths: Map<String, String>): Pair<List<String>, Int> {
    val byName = HashMap<String, String>()
    library.forEach { s -> s.uri?.let { paths[it.toString()] }?.let { byName.putIfAbsent(fileName(it), s.id) } }
    library.forEach { s -> byName.putIfAbsent(s.title.lowercase(), s.id) }
    val byTitle = library.groupBy { it.songTitle.lowercase() }
    var missing = 0
    val ids = entries.mapNotNull { e ->
      val id = byName[fileName(e.path)]
        ?: e.title?.let { t -> t.substringAfter(" - ", t).lowercase().let { byTitle[it]?.firstOrNull()?.id } }
      if (id == null) missing++
      id
    }.distinct()
    return ids to missing
  }

  @Suppress("DEPRECATION")
  private fun pathsOf(context: Context, uris: List<Uri>): Map<String, String> {
    val want = uris.map { it.toString() }.toSet()
    val base = MediaStore.Audio.Media.getContentUri("external")
    val out = HashMap<String, String>()
    runCatching {
      context.contentResolver.query(base, arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DATA), null, null, null)?.use { c ->
        while (c.moveToNext()) {
          val key = android.content.ContentUris.withAppendedId(base, c.getLong(0)).toString()
          if (key in want) c.getString(1)?.let { out[key] = it }
        }
      }
    }
    return out
  }
}

package com.storiq.app.data

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import java.io.File

/**
 * Subtitle files saved next to a video with the same name ("Movie.mp4" → "Movie.srt",
 * "Movie.en.srt", "Movie.vtt"), or one the user picks, added to the video as a subtitle track.
 */
object VideoSubtitles {
  private val EXTENSIONS = listOf("srt", "vtt", "ass", "ssa")

  /** Subtitle files beside the video (needs All files access to see them on Android 11+). */
  fun beside(context: Context, video: FileItem): List<Uri> = runCatching {
    val path = video.filePath ?: video.uri?.let { pathOf(context, it) } ?: return emptyList()
    val file = File(path)
    val base = file.nameWithoutExtension
    val dir = file.parentFile ?: return emptyList()
    dir.listFiles { f ->
      val ext = f.extension.lowercase()
      ext in EXTENSIONS && (f.nameWithoutExtension.equals(base, ignoreCase = true) ||
        f.nameWithoutExtension.startsWith("$base.", ignoreCase = true))
    }.orEmpty().sortedBy { it.name.length }.map { Uri.fromFile(it) }
  }.getOrDefault(emptyList())

  private fun pathOf(context: Context, uri: Uri): String? = runCatching {
    @Suppress("DEPRECATION")
    context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
      if (c.moveToFirst()) c.getString(0) else null
    }
  }.getOrNull()

  /** A subtitle track for [uri]; the type comes from its name (SubRip when unknown). */
  fun track(uri: Uri, name: String? = null, first: Boolean = true): MediaItem.SubtitleConfiguration {
    val n = (name ?: uri.lastPathSegment ?: "").lowercase()
    val mime = when {
      n.endsWith(".vtt") -> MimeTypes.TEXT_VTT
      n.endsWith(".ass") || n.endsWith(".ssa") -> MimeTypes.TEXT_SSA
      else -> MimeTypes.APPLICATION_SUBRIP
    }
    // "Movie.en.srt" → English, shown as the track's label.
    val lang = Regex("""\.([a-z]{2,3})\.(srt|vtt|ass|ssa)$""").find(n)?.groupValues?.get(1)
    return MediaItem.SubtitleConfiguration.Builder(uri)
      .setMimeType(mime)
      .setLanguage(lang ?: "und")
      .setLabel(name ?: uri.lastPathSegment)
      .setSelectionFlags(if (first) C.SELECTION_FLAG_DEFAULT else 0)
      .build()
  }

  /** Display name of a picked document. */
  fun nameOf(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
      if (c.moveToFirst()) c.getString(0) else null
    }
  }.getOrNull()
}

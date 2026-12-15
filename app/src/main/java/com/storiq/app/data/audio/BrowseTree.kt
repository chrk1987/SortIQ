package com.storiq.app.data.audio

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.storiq.app.data.FileCategory
import com.storiq.app.data.FileItem
import com.storiq.app.data.Formatters
import com.storiq.app.data.StorageScanner

/**
 * What car screens (Android Auto) and other media browsers see:
 * Songs · Recently added · Favourites · Playlists → songs. Song ids are the same content URIs
 * the app uses, so favourites and playlists match.
 */
class BrowseTree(private val context: Context) {

  /** Lists last shown to the car, so tapping a song plays the rest of that list after it. */
  private val lastLists = HashMap<String, List<FileItem>>()

  fun root(): MediaItem = folder(ROOT, "StorIQ")

  fun children(parentId: String): List<MediaItem> {
    MusicLibrary.init(context)
    return when {
      parentId == ROOT -> listOf(
        folder(SONGS, "Songs"),
        folder(PLAYED, "Recently played"),
        folder(MOST, "Most played"),
        folder(MIXES, "Mixes"),
        folder(RECENT, "Recently added"),
        folder(FAVOURITES, "Favourites"),
        folder(PLAYLISTS, "Playlists")
      )
      parentId == PLAYLISTS -> MusicLibrary.playlists.value.keys.map { folder(PLAYLIST_PREFIX + it, it) }
      parentId == MIXES -> mixes(songs()).map { folder(MIX_PREFIX + it.name, it.name) }
      else -> songsFor(parentId).also { lastLists[parentId] = it }.map(::playable)
    }
  }

  fun item(mediaId: String): MediaItem? = when (mediaId) {
    ROOT -> root()
    SONGS, RECENT, PLAYED, MOST, MIXES, FAVOURITES, PLAYLISTS -> folder(mediaId, mediaId)
    else -> songs().firstOrNull { it.id == mediaId }?.let(::playable)
  }

  /** The list a tapped song came from, and its position in it (null when unknown). */
  fun listContaining(mediaId: String): Pair<List<FileItem>, Int>? {
    lastLists.values.forEach { l ->
      val i = l.indexOfFirst { it.id == mediaId }
      if (i >= 0) return l to i
    }
    val all = songs()
    val i = all.indexOfFirst { it.id == mediaId }
    return if (i >= 0) all to i else null
  }

  fun toMediaItems(files: List<FileItem>): List<MediaItem> = files.map(::playable)

  /**
   * The songs behind [ids] in that order, skipping any deleted since. With nothing saved (or all
   * gone) it falls back to every song A–Z, so play on the lock screen always starts something.
   */
  fun resumeList(ids: List<String>): List<FileItem> {
    val all = songs()
    if (ids.isNotEmpty()) {
      val byId = all.associateBy { it.id }
      val found = ids.mapNotNull { byId[it] }
      if (found.isNotEmpty()) return found
    }
    return all.sortedBy { it.songTitle.lowercase() }
  }

  private fun songsFor(parentId: String): List<FileItem> {
    val all = songs()
    return when {
      parentId == SONGS -> all.sortedBy { it.songTitle.lowercase() }
      parentId == RECENT -> all.sortedByDescending { it.dateMillis }.take(100)
      parentId == PLAYED -> all.associateBy { it.id }.let { byId -> MusicLibrary.recentIds().mapNotNull { byId[it] } }
      parentId == MOST -> all.associateBy { it.id }.let { byId -> MusicLibrary.mostPlayedIds().mapNotNull { byId[it] } }
      parentId == FAVOURITES -> MusicLibrary.favourites.value.let { favs -> all.filter { it.id in favs } }
      parentId.startsWith(MIX_PREFIX) -> mixes(all).firstOrNull { it.name == parentId.removePrefix(MIX_PREFIX) }?.songs.orEmpty()
      parentId.startsWith(PLAYLIST_PREFIX) -> {
        val byId = all.associateBy { it.id }
        MusicLibrary.playlists.value[parentId.removePrefix(PLAYLIST_PREFIX)].orEmpty().mapNotNull { byId[it] }
      }
      else -> emptyList()
    }
  }

  private fun mixes(all: List<FileItem>) =
    SmartMixes.build(all, MusicLibrary.plays.value, MusicLibrary.favourites.value, AudioHub.currentId())

  /** Music on the phone (30 s or longer), read straight from the media library. */
  internal fun songs(): List<FileItem> {
    val collection = MediaStore.Audio.Media.getContentUri("external")
    val projection = arrayOf(
      MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME, MediaStore.Audio.Media.TITLE,
      MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.DURATION,
      MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.DATE_ADDED, MediaStore.Audio.Media.MIME_TYPE
    )
    val out = ArrayList<FileItem>()
    runCatching {
      context.contentResolver.query(
        collection, projection,
        "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} >= 30000", null, null
      )?.use { c ->
        while (c.moveToNext()) {
          val uri = ContentUris.withAppendedId(collection, c.getLong(0))
          val size = c.getLong(6)
          val added = c.getLong(7) * 1000
          out += FileItem(
            id = uri.toString(),
            title = c.getString(1) ?: c.getString(2) ?: "Song",
            category = FileCategory.AUDIO,
            fileSize = Formatters.size(size),
            fileSizeBytes = size,
            date = Formatters.date(added),
            dateMillis = added,
            durationMs = c.getLong(5),
            uri = uri,
            mimeType = c.getString(8) ?: "audio/*",
            groupTag = StorageScanner.AUDIO_MUSIC,
            artist = c.getString(3)?.takeUnless { it == MediaStore.UNKNOWN_STRING }.orEmpty(),
            album = c.getString(4).orEmpty()
          )
        }
      }
    }
    return out
  }

  private fun folder(id: String, title: String) = MediaItem.Builder()
    .setMediaId(id)
    .setMediaMetadata(
      MediaMetadata.Builder().setTitle(title).setIsBrowsable(true).setIsPlayable(false)
        .setMediaType(if (id.startsWith(PLAYLIST_PREFIX) || id.startsWith(MIX_PREFIX)) MediaMetadata.MEDIA_TYPE_PLAYLIST else MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
        .build()
    )
    .build()

  private fun playable(f: FileItem) = MediaItem.Builder()
    .setMediaId(f.id)
    .setUri(f.uri ?: Uri.parse(f.id))
    .setMediaMetadata(
      MediaMetadata.Builder()
        .setTitle(f.songTitle)
        .setArtist(f.songArtist.ifBlank { null })
        .setAlbumTitle(f.songAlbum.ifBlank { null })
        .setIsBrowsable(false).setIsPlayable(true)
        .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
        .build()
    )
    .build()

  companion object {
    const val ROOT = "root"
    const val SONGS = "songs"
    const val RECENT = "recent"
    const val PLAYED = "played"
    const val MOST = "most"
    const val FAVOURITES = "favourites"
    const val PLAYLISTS = "playlists"
    const val PLAYLIST_PREFIX = "playlist:"
    const val MIXES = "mixes"
    const val MIX_PREFIX = "mix:"
  }
}

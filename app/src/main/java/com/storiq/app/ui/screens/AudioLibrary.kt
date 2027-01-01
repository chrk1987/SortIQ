package com.storiq.app.ui.screens

import android.app.Activity
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import com.storiq.app.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.storiq.app.data.FileItem
import com.storiq.app.data.Formatters
import com.storiq.app.data.StorageScanner
import com.storiq.app.data.audio.ArtistPhotos
import com.storiq.app.data.audio.AudioHub
import com.storiq.app.data.audio.MusicLibrary
import com.storiq.app.data.audio.SongNames
import com.storiq.app.data.audio.songArtist
import com.storiq.app.data.audio.songTitle
import com.storiq.app.data.audio.songAlbum
import com.storiq.app.data.audio.SongTags

// ============================================================== state

enum class LibraryView(val label: String, val icon: ImageVector, val key: ((FileItem) -> String)? = null) {
  SONGS("Songs", Icons.Default.MusicNote),
  NEW("New", Icons.Default.FiberNew),
  ALBUMS("Albums", Icons.Default.Album, { it.songAlbum.ifBlank { "Unknown album" } }),
  ARTISTS("Artists", Icons.Default.Person, { it.songArtist.ifBlank { "Unknown artist" } }),
  FOLDERS("Folders", Icons.Default.Folder, { SongNames.tidy(it.folder, years = true).ifBlank { "Other" } }),
  FAVOURITES("Favourites", Icons.Default.Favorite),
  RECENT("Recently played", Icons.Default.History),
  MOST("Most played", Icons.Default.Whatshot),
  MIXES("Mixes", Icons.Default.AutoAwesome),
  PLAYLISTS("Playlists", Icons.AutoMirrored.Filled.QueueMusic),
  DUPLICATES("Duplicates", Icons.Default.ContentCopy),
  LOW_QUALITY("Low quality", Icons.Default.GraphicEq),
  QUIET("Quiet songs", Icons.Default.VolumeMute)
}

/** What the Audio tab is showing: view, open album / artist / folder / playlist, filters and sort. */
class AudioLibraryState {
  var view by mutableStateOf(LibraryView.SONGS)
  var open by mutableStateOf<String?>(null)
  var kind by mutableStateOf<String?>(null)
  var query by mutableStateOf("")
  var sort by mutableIntStateOf(0) // 0 = newest, 1 = A–Z, 2 = largest
}

data class AudioGroup(val name: String, val files: List<FileItem>)

/** The Audio tab's content: [songs] is the playable list (Play all / select all apply to it). */
class AudioContent(
  val songs: List<FileItem>,
  val groups: List<AudioGroup>? = null,
  val duplicates: List<MusicLibrary.DuplicateGroup>? = null
)

@Composable
fun rememberAudioContent(lib: AudioLibraryState, allAudio: List<FileItem>): AudioContent {
  val context = LocalContext.current
  LaunchedEffect(Unit) { MusicLibrary.init(context) }
  val favs by MusicLibrary.favourites.collectAsStateWithLifecycle()
  val lists by MusicLibrary.playlists.collectAsStateWithLifecycle()
  val plays by MusicLibrary.plays.collectAsStateWithLifecycle()
  LaunchedEffect(Unit) { com.storiq.app.data.audio.Loudness.init(context) }
  val levels by com.storiq.app.data.audio.Loudness.levels.collectAsStateWithLifecycle()
  val q = lib.query.trim()
  fun matches(f: FileItem) = q.isEmpty() || listOf(f.title, f.songTitle, f.songArtist, f.songAlbum, f.folder).any { it.contains(q, ignoreCase = true) }
  val base = allAudio.filter { (lib.kind == null || it.groupTag == lib.kind) && matches(it) }
  fun sorted(l: List<FileItem>) = when (lib.sort) {
    1 -> l.sortedBy { it.songTitle.lowercase() }
    2 -> l.sortedByDescending { it.fileSizeBytes }
    else -> l.sortedByDescending { it.dateMillis }
  }
  return when (val v = lib.view) {
    LibraryView.SONGS -> AudioContent(sorted(base))
    LibraryView.NEW -> AudioContent(MusicLibrary.newSongs(base))
    LibraryView.FAVOURITES -> AudioContent(sorted(base.filter { it.id in favs }))
    // Kept in their own order (newest play first / most plays first), so no sorting here.
    LibraryView.RECENT, LibraryView.MOST -> {
      val byId = base.associateBy { it.id }
      AudioContent((if (v == LibraryView.RECENT) MusicLibrary.recentIds(plays) else MusicLibrary.mostPlayedIds(plays)).mapNotNull { byId[it] })
    }
    LibraryView.MIXES -> {
      val mixes = com.storiq.app.data.audio.SmartMixes.build(base, plays, favs, AudioHub.currentId())
      val open = lib.open
      if (open == null) AudioContent(emptyList(), groups = mixes.map { AudioGroup(it.name, it.songs) })
      else AudioContent(mixes.firstOrNull { it.name == open }?.songs.orEmpty()) // mix order
    }
    LibraryView.ALBUMS, LibraryView.ARTISTS, LibraryView.FOLDERS -> {
      val key = v.key!!
      // "KK", "Kk" and "K.K" (or "Aadhi(2002)" and "Aadhi (2002)") are one group, named the way most of its songs write it.
      val merge = { f: FileItem -> SongNames.nameKey(key(f)).ifEmpty { key(f) } }
      val open = lib.open
      if (open == null) AudioContent(emptyList(), groups = base.groupBy(merge).map { (_, l) ->
        AudioGroup(l.groupingBy(key).eachCount().maxBy { it.value }.key, l)
      }.sortedBy { it.name.lowercase() })
      else {
        val openKey = SongNames.nameKey(open).ifEmpty { open }
        AudioContent(sorted(base.filter { merge(it) == openKey }))
      }
    }
    LibraryView.PLAYLISTS -> {
      val byId = allAudio.associateBy { it.id }
      val open = lib.open
      if (open == null) AudioContent(emptyList(), groups = lists.map { (n, ids) -> AudioGroup(n, ids.mapNotNull { byId[it] }) })
      else AudioContent(lists[open].orEmpty().mapNotNull { byId[it] }.filter(::matches)) // playlist order
    }
    LibraryView.DUPLICATES -> {
      val d = MusicLibrary.findDuplicates(allAudio.filter(::matches))
      AudioContent(d.flatMap { it.all }, duplicates = d)
    }
    LibraryView.LOW_QUALITY -> AudioContent(MusicLibrary.findLowQuality(allAudio.filter(::matches)))
    LibraryView.QUIET -> AudioContent(com.storiq.app.data.audio.Loudness.quietSongs(allAudio.filter(::matches), levels))
  }
}

// ============================================================== list content

/** Everything below the tabs for the Audio tab. */
fun LazyListScope.audioLibraryItems(
  lib: AudioLibraryState,
  content: AudioContent,
  allAudio: List<FileItem>,
  onToggleSelection: (String) -> Unit,
  onPlayAudio: (List<FileItem>, Int) -> Unit,
  onRenamed: (Map<String, String>) -> Unit
) {
  if (allAudio.isEmpty()) return
  fun setSelected(list: List<FileItem>, on: Boolean) = list.filter { it.isSelected != on }.forEach { onToggleSelection(it.id) }

  item(key = "lib_views") {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      LibraryView.entries.forEach { v ->
        FilterChip(
          selected = lib.view == v,
          onClick = { lib.view = v; lib.open = null },
          label = { Text(v.label, fontSize = 11.sp) },
          leadingIcon = { Icon(v.icon, null, Modifier.size(15.dp)) },
          modifier = Modifier.height(32.dp)
        )
      }
    }
  }

  if (lib.view != LibraryView.DUPLICATES && lib.view != LibraryView.PLAYLISTS && lib.view != LibraryView.LOW_QUALITY && lib.view != LibraryView.QUIET && allAudio.map { it.groupTag }.distinct().size > 1) {
    item(key = "lib_kinds") {
      val kinds = allAudio.groupBy { it.groupTag }
      Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(selected = lib.kind == null, onClick = { lib.kind = null }, label = { Text("All (${allAudio.size})", fontSize = 11.sp) }, modifier = Modifier.height(32.dp))
        listOf(StorageScanner.AUDIO_MUSIC, StorageScanner.AUDIO_RECORDING, StorageScanner.AUDIO_CALL, StorageScanner.AUDIO_TONE)
          .filter { kinds.containsKey(it) }
          .forEach { k ->
            FilterChip(selected = lib.kind == k, onClick = { lib.kind = k }, label = { Text("$k (${kinds[k]!!.size})", fontSize = 11.sp) }, modifier = Modifier.height(32.dp))
          }
      }
    }
  }

  if (lib.view == LibraryView.SONGS && lib.open == null) {
    val messy = SongNames.renamable(allAudio)
    if (messy.isNotEmpty()) item(key = "lib_names") { NameCleanupCard(messy, onRenamed) }
    item(key = "lib_covers") { CoverFixCard(allAudio) }
  }

  item(key = "lib_search") { SearchField(lib.query, { lib.query = it }, "Search songs, artists, albums, folders") }
  if (lib.query.trim().length >= 4) item(key = "lib_lyric_hits") { LyricMatches(lib.query, allAudio, onPlayAudio) }

  val open = lib.open
  val browsingGroups = content.groups != null
  if (open != null) {
    item(key = "lib_open_header") { OpenGroupHeader(lib, content.songs, onPlayAudio) }
  } else if (!browsingGroups && content.duplicates == null) {
    item(key = "lib_play_sort") {
      Row(verticalAlignment = Alignment.CenterVertically) {
        PlayAllButton(enabled = content.songs.isNotEmpty()) { onPlayAudio(content.songs, 0) }
        Spacer(Modifier.weight(1f))
        if (lib.view != LibraryView.RECENT && lib.view != LibraryView.MOST) SortButton(lib)
      }
    }
  }

  // ---- group lists (albums / artists / folders / playlists)
  content.groups?.let { groups ->
    if (lib.view == LibraryView.PLAYLISTS) item(key = "lib_new_playlist") { NewPlaylistRow() }
    if (groups.isEmpty()) item(key = "lib_empty") {
      EmptyNote(
        when (lib.view) {
          LibraryView.PLAYLISTS -> "No playlists yet. Create one, or use ⋮ → Add to playlist on any song."
          LibraryView.MIXES -> "Mixes appear as you play music: songs for this time of day, more from the film playing, forgotten favourites and more."
          else -> "Nothing matches."
        }
      )
    }
    if (lib.view == LibraryView.ARTISTS && groups.isNotEmpty()) item(key = "lib_artist_photos") { ArtistPhotosCard() }
    items(groups, key = { "g_" + it.name }) { g ->
      GroupCard(
        g, lib.view.icon, onOpen = { lib.open = g.name }, onPlay = { if (g.files.isNotEmpty()) onPlayAudio(g.files, 0) },
        cover = lib.view == LibraryView.ALBUMS || lib.view == LibraryView.PLAYLISTS || lib.view == LibraryView.MIXES,
        artist = lib.view == LibraryView.ARTISTS
      )
    }
    return
  }

  // ---- duplicates
  content.duplicates?.let { dups ->
    item(key = "dup_summary") {
      DuplicateSummary(dups) {
        dups.forEach { g -> setSelected(g.extras, true); setSelected(listOf(g.keep), false) }
      }
    }
    dups.forEachIndexed { gi, g ->
      item(key = "dup_h_$gi") {
        Text(
          "${MusicLibrary.normalTitle(g.keep.title).replaceFirstChar { it.uppercase() }} · ${g.all.size} copies · ${Formatters.size(g.wastedBytes)} extra",
          fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary,
          maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp, start = 4.dp)
        )
      }
      itemsIndexed(g.all, key = { _, f -> "dup_${gi}_${f.id}" }) { i, f ->
        AudioFileCard(
          file = f, onToggle = { onToggleSelection(f.id) }, onPlay = { onPlayAudio(g.all, i) },
          badge = if (i == 0) "Best copy · keep" else listOfNotNull(f.folder.ifBlank { null }, f.storage.ifBlank { null }).joinToString(" · ")
        )
      }
    }
    return
  }

  // ---- song list
  if (content.songs.isEmpty()) {
    item(key = "lib_empty") {
      EmptyNote(
        when (lib.view) {
          LibraryView.FAVOURITES -> "No favourites yet. Tap the heart on any song to add it here."
          LibraryView.RECENT -> "Songs you play show up here, newest first."
          LibraryView.MOST -> "Songs you play again and again show up here, most played first."
          LibraryView.PLAYLISTS -> "This playlist is empty. Use ⋮ → Add to playlist on any song."
          LibraryView.LOW_QUALITY -> "No low-quality songs. Every song is saved at ${MusicLibrary.LOW_KBPS} kbps or better."
          else -> "Nothing matches."
        }
      )
    }
    return
  }
  item(key = "lib_select_all") {
    SelectAllRow(
      label = "Select every audio file in this list",
      allSelected = content.songs.all { it.isSelected },
      onSelectAll = { on -> setSelected(content.songs, on) }
    )
  }
  val playlist = if (lib.view == LibraryView.PLAYLISTS) open else null
  val lowQuality = lib.view == LibraryView.LOW_QUALITY
  val history = lib.view == LibraryView.RECENT || lib.view == LibraryView.MOST
  val stats = if (history) MusicLibrary.plays.value else emptyMap()
  if (lowQuality) item(key = "lq_note") {
    Text(
      "${content.songs.size} songs are saved below ${MusicLibrary.LOW_KBPS} kbps (${Formatters.size(content.songs.sumOf { it.fileSizeBytes })}). " +
        "They can sound dull or watery. Replace them with a better copy, or delete the ones you don't need.",
      fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp)
    )
  }
  itemsIndexed(content.songs, key = { _, f -> f.id }) { i, f ->
    AudioFileCard(
      file = f, onToggle = { onToggleSelection(f.id) }, onPlay = { onPlayAudio(content.songs, i) }, playlist = playlist,
      badge = when {
        lowQuality -> "≈ ${MusicLibrary.kbps(f)} kbps · low quality"
        history -> stats[f.id]?.let { st ->
          val times = if (st.count == 1) "Played once" else "Played ${st.count} times"
          "$times · " + android.text.format.DateUtils.getRelativeTimeSpanString(st.lastMillis, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS)
        }
        else -> null
      }
    )
  }
}

// ============================================================== pieces

@Composable
internal fun SearchField(value: String, onChange: (String) -> Unit, hint: String, focus: androidx.compose.ui.focus.FocusRequester? = null) {
  // Compact search field (40 dp), matching the app's chips and buttons.
  Surface(
    shape = RoundedCornerShape(10.dp),
    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
    modifier = Modifier.fillMaxWidth().height(40.dp)
  ) {
    Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
      Icon(Icons.Default.Search, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
      Spacer(Modifier.width(8.dp))
      Box(Modifier.weight(1f)) {
        if (value.isEmpty()) Text(hint, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        BasicTextField(
          value = value,
          onValueChange = onChange,
          singleLine = true,
          textStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface),
          cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
          modifier = Modifier.fillMaxWidth().then(if (focus != null) Modifier.focusRequester(focus) else Modifier)
        )
      }
      if (value.isNotEmpty()) {
        Icon(Icons.Default.Close, "Clear search", Modifier.size(18.dp).clickable { onChange("") }, tint = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
  }
}

@Composable
private fun PlayAllButton(enabled: Boolean, onClick: () -> Unit) {
  FilledTonalButton(
    onClick = onClick, enabled = enabled,
    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
    modifier = Modifier.height(34.dp)
  ) {
    Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Play all", fontSize = 12.sp, maxLines = 1, softWrap = false)
  }
}

@Composable
private fun SortButton(lib: AudioLibraryState) {
  TextButton(onClick = { lib.sort = (lib.sort + 1) % 3 }) {
    Icon(Icons.AutoMirrored.Filled.Sort, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp))
    Text(listOf("Newest", "A–Z", "Largest")[lib.sort], fontSize = 12.sp)
  }
}

@Composable
internal fun EmptyNote(text: String) {
  Text(text, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp, horizontal = 8.dp))
}

/** Back arrow, name, Play all and sort for an open album / artist / folder / playlist. */
@Composable
internal fun OpenGroupHeader(lib: AudioLibraryState, songs: List<FileItem>, onPlayAudio: (List<FileItem>, Int) -> Unit, compact: Boolean = false) {
  val name = lib.open ?: return
  var menu by remember { mutableStateOf(false) }
  var renaming by remember { mutableStateOf(false) }
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/x-mpegurl")) { uri ->
    if (uri == null) return@rememberLauncherForActivityResult
    scope.launch {
      val n = withContext(Dispatchers.IO) { runCatching { com.storiq.app.data.audio.PlaylistFiles.export(context, uri, songs) }.getOrDefault(-1) }
      Toast.makeText(context, if (n < 0) "Couldn't save the playlist" else "Saved $n songs. Other music apps can open this file.", Toast.LENGTH_LONG).show()
    }
  }
  Column {
    Row(verticalAlignment = Alignment.CenterVertically) {
      IconButton(onClick = { lib.open = null }, modifier = Modifier.size(36.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
      Column(Modifier.weight(1f)) {
        Text(name, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("${songs.size} songs · ${Formatters.size(songs.sumOf { it.fileSizeBytes })}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      if (lib.view == LibraryView.PLAYLISTS) {
        Box {
          IconButton(onClick = { menu = true }, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.MoreVert, "Playlist options") }
          DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("Rename", fontSize = 13.sp) }, leadingIcon = { Icon(Icons.Default.Edit, null) }, onClick = { menu = false; renaming = true })
            DropdownMenuItem(
              text = { Text("Save as .m3u file", fontSize = 13.sp) }, leadingIcon = { Icon(Icons.Default.SaveAlt, null) },
              onClick = { menu = false; exporter.launch("$name.m3u") }
            )
            DropdownMenuItem(
              text = { Text("Delete playlist", fontSize = 13.sp) }, leadingIcon = { Icon(Icons.Default.Delete, null) },
              onClick = { menu = false; MusicLibrary.deletePlaylist(name); lib.open = null }
            )
          }
        }
      }
    }
    if (!compact) Row(verticalAlignment = Alignment.CenterVertically) {
      PlayAllButton(enabled = songs.isNotEmpty()) { onPlayAudio(songs, 0) }
      Spacer(Modifier.weight(1f))
      if (lib.view != LibraryView.PLAYLISTS && lib.view != LibraryView.MIXES) SortButton(lib)
    }
  }
  if (renaming) {
    NameDialog(title = "Rename playlist", initial = name, onDismiss = { renaming = false }) { newName ->
      if (MusicLibrary.renamePlaylist(name, newName)) { lib.open = newName.trim(); true } else false
    }
  }
}

/**
 * A song's cover in a rounded tile: the cover found online, else its own picture (never a download
 * site's banner), else [fallback]. Loaded off the main thread and cached.
 */
@Composable
fun SongPicture(file: FileItem?, modifier: Modifier, px: Int = 144, fallback: @Composable () -> Unit) {
  val context = LocalContext.current
  val changes by com.storiq.app.data.audio.AlbumArtStore.changes.collectAsStateWithLifecycle()
  val bmp by produceState<android.graphics.Bitmap?>(null, file?.id, changes) {
    value = file?.let { f -> withContext(Dispatchers.IO) { com.storiq.app.data.audio.AlbumArtStore.picture(context, f, px) } }
  }
  Box(modifier, contentAlignment = Alignment.Center) {
    val b = bmp
    if (b != null) androidx.compose.foundation.Image(
      b.asImageBitmap(), contentDescription = null,
      contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize()
    ) else fallback()
  }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun GroupCard(
  group: AudioGroup, icon: ImageVector, onOpen: () -> Unit, onPlay: () -> Unit, cover: Boolean = false, artist: Boolean = false,
  /** Clean layout: a plain row (no card, no play button). */
  flat: Boolean = false
) {
  val context = LocalContext.current
  var askRemove by remember { mutableStateOf(false) }
  val click = Modifier.fillMaxWidth().combinedClickable(
    onClick = onOpen,
    // Artists: hold to remove a wrong photo.
    onLongClick = if (artist) ({ if (ArtistPhotos.cached(context, group.name) != null) askRemove = true }) else null
  )
  val body: @Composable () -> Unit = {
    Row(Modifier.fillMaxWidth().padding(horizontal = if (flat) 14.dp else 10.dp, vertical = if (flat) 7.dp else 8.dp), verticalAlignment = Alignment.CenterVertically) {
      val tile = Modifier.size(if (flat) 48.dp else 44.dp).clip(if (artist) CircleShape else RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.secondaryContainer)
      // Films, playlists and mixes show the cover of their first song that has one; artists their singer's photo.
      // Albums, artists, folders, playlists and mixes with no picture: a still record, like songs with no cover.
      val record = artist || icon in listOf(LibraryView.ALBUMS.icon, LibraryView.FOLDERS.icon, LibraryView.PLAYLISTS.icon, LibraryView.MIXES.icon)
      val none: @Composable () -> Unit = {
        if (record) RecordArt(Modifier.fillMaxSize()) else Icon(icon, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
      }
      when {
        artist -> ArtistPicture(group.name, tile, none)
        cover -> SongPicture(group.files.firstOrNull(), tile, fallback = none)
        record -> Box(tile, contentAlignment = Alignment.Center) { none() }
        else -> Box(tile, contentAlignment = Alignment.Center) { Icon(icon, null, tint = MaterialTheme.colorScheme.onSecondaryContainer) }
      }
      Spacer(Modifier.width(if (flat) 12.dp else 10.dp))
      Column(Modifier.weight(1f)) {
        Text(group.name, fontWeight = if (flat) FontWeight.SemiBold else FontWeight.Bold, fontSize = if (flat) 13.sp else 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
          "${group.files.size} ${if (group.files.size == 1) "song" else "songs"} · ${Formatters.size(group.files.sumOf { it.fileSizeBytes })}",
          fontSize = if (flat) 11.sp else 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
      }
      if (!flat) IconButton(onClick = onPlay, enabled = group.files.isNotEmpty()) {
        Icon(Icons.Default.PlayCircle, contentDescription = "Play ${group.name}", tint = MaterialTheme.colorScheme.primary)
      }
      Icon(Icons.Default.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (flat) 0.6f else 1f))
    }
  }
  if (flat) Box(click) { body() }
  else Card(
    shape = RoundedCornerShape(12.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    modifier = click
  ) { body() }
  if (askRemove) {
    val singer = ArtistPhotos.mainArtist(group.name)
    AlertDialog(
      onDismissRequest = { askRemove = false },
      title = { Text("Wrong photo?", fontSize = 16.sp) },
      text = { Text("Stop showing this photo for $singer. StorIQ won't look for one again.", fontSize = 12.sp) },
      confirmButton = { TextButton(onClick = { ArtistPhotos.removePhoto(context, group.name); askRemove = false }) { Text("Remove photo", fontSize = 12.sp, maxLines = 1, softWrap = false) } },
      dismissButton = { TextButton(onClick = { askRemove = false }) { Text("Cancel", fontSize = 12.sp, maxLines = 1, softWrap = false) } }
    )
  }
}

/** A singer's photo (found online once photos are on), else [fallback]. Looks the singer up when shown. */
@Composable
private fun ArtistPicture(group: String, modifier: Modifier, fallback: @Composable () -> Unit) {
  val context = LocalContext.current
  val changes by ArtistPhotos.changes.collectAsStateWithLifecycle()
  val bmp by produceState<android.graphics.Bitmap?>(null, group, changes) {
    value = withContext(Dispatchers.IO) {
      ArtistPhotos.picture(context, group, 144) ?: run {
        if (ArtistPhotos.shouldLook(context, group)) ArtistPhotos.find(context, group)
        ArtistPhotos.picture(context, group, 144)
      }
    }
  }
  Box(modifier, contentAlignment = Alignment.Center) {
    val b = bmp
    if (b != null) androidx.compose.foundation.Image(
      b.asImageBitmap(), contentDescription = null,
      contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize()
    ) else fallback()
  }
}

/** Artists list: offer singers' photos until they're turned on. */
@Composable
internal fun ArtistPhotosCard() {
  val context = LocalContext.current
  val changes by ArtistPhotos.changes.collectAsStateWithLifecycle()
  val on = remember(changes) { ArtistPhotos.enabled(context) }
  var dismissed by rememberSaveable { mutableStateOf(false) }
  if (on || dismissed) return
  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)),
    shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()
  ) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Show singers' photos", fontWeight = FontWeight.SemiBold, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Icon(Icons.Default.Close, "Hide", Modifier.size(18.dp).clickable { dismissed = true }, tint = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      Text(
        "StorIQ can show each singer's real photo (it sends only singer names to Deezer's search). Hold an artist to remove a wrong one.",
        fontSize = 11.sp
      )
      Button(
        onClick = { ArtistPhotos.setEnabled(context, true) },
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp), modifier = Modifier.height(34.dp)
      ) {
        Icon(Icons.Default.Person, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Show photos", fontSize = 12.sp, maxLines = 1, softWrap = false)
      }
    }
  }
}

@Composable
internal fun NewPlaylistRow() {
  var creating by remember { mutableStateOf(false) }
  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    OutlinedButton(onClick = { creating = true }, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp), modifier = Modifier.height(34.dp)) {
      Icon(Icons.Default.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("New playlist", fontSize = 12.sp, maxLines = 1, softWrap = false)
    }
    ImportPlaylistButton()
  }
  if (creating) NameDialog(title = "New playlist", initial = "", onDismiss = { creating = false }) { MusicLibrary.createPlaylist(it) }
}

/** Imports a playlist from an .m3u file made by another music app (songs matched by file name, then title). */
@Composable
internal fun ImportPlaylistButton() {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri == null) return@rememberLauncherForActivityResult
    scope.launch {
      val (ids, missing) = withContext(Dispatchers.IO) {
        runCatching {
          com.storiq.app.data.audio.PlaylistFiles.import(context, uri, com.storiq.app.data.audio.BrowseTree(context).songs())
        }.getOrDefault(emptyList<String>() to 0)
      }
      val base = (runCatching {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
      }.getOrNull() ?: "Imported")
        .substringBeforeLast('.').ifBlank { "Imported" }
      val name = generateSequence(base) { prev -> "$base ${(prev.substringAfterLast(' ').toIntOrNull() ?: 1) + 1}" }
        .first { it !in MusicLibrary.playlists.value }
      val msg = if (ids.isEmpty()) "No songs from that playlist are on this phone"
      else {
        MusicLibrary.createPlaylist(name, ids)
        "Playlist \"$name\": ${ids.size} songs" + if (missing > 0) " · $missing not on this phone" else ""
      }
      Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
    }
  }
  OutlinedButton(
    onClick = { picker.launch(arrayOf("audio/x-mpegurl", "audio/mpegurl", "application/vnd.apple.mpegurl", "application/x-mpegurl", "text/plain", "application/octet-stream")) },
    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp), modifier = Modifier.height(34.dp)
  ) {
    Icon(Icons.Default.FileOpen, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Import .m3u", fontSize = 12.sp, maxLines = 1, softWrap = false)
  }
}

@Composable
internal fun DuplicateSummary(dups: List<MusicLibrary.DuplicateGroup>, onSelectExtras: () -> Unit) {
  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)),
    shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()
  ) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      if (dups.isEmpty()) {
        Text("No duplicate songs found.", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Text("StorIQ looks for the same song saved twice: identical copies, and the same title and length (e.g. \"Song (1).mp3\").", fontSize = 11.sp)
      } else {
        val extra = dups.sumOf { it.extras.size }
        Text("${dups.size} songs are saved more than once", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Text(
          "$extra extra copies use ${Formatters.size(dups.sumOf { it.wastedBytes })}. The biggest copy (best quality) of each is kept.",
          fontSize = 11.sp
        )
        Button(onClick = onSelectExtras, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp), modifier = Modifier.height(34.dp)) {
          Icon(Icons.Default.DoneAll, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Select extra copies", fontSize = 12.sp)
        }
      }
    }
  }
}

/** Single text-field dialog; [onConfirm] returns false to keep it open (e.g. name already used). */
@Composable
private fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Boolean) {
  var text by remember { mutableStateOf(initial) }
  var error by remember { mutableStateOf(false) }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title, fontSize = 16.sp) },
    text = {
      OutlinedTextField(
        value = text, onValueChange = { text = it; error = false }, singleLine = true,
        label = { Text("Name") }, isError = error,
        supportingText = if (error) ({ Text("Use a different name") }) else null
      )
    },
    confirmButton = { TextButton(onClick = { if (onConfirm(text)) onDismiss() else error = true }, enabled = text.isNotBlank()) { Text("Save", maxLines = 1, softWrap = false) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", maxLines = 1, softWrap = false) } }
  )
}

/**
 * Title, artist and film the way the user wants them shown. Saved in StorIQ only, so the song
 * file isn't touched; Reset goes back to the cleaned names from the file.
 */
@Composable
private fun EditSongDialog(file: FileItem, onDismiss: () -> Unit) {
  val plain = remember(file.id) { SongNames.clean(file.title) to SongNames.cleanArtist(file.artist) }
  val plainAlbum = remember(file.id) { SongNames.cleanAlbum(file.album, file.folder) }
  var title by remember { mutableStateOf(file.songTitle) }
  var artist by remember { mutableStateOf(file.songArtist) }
  var album by remember { mutableStateOf(file.songAlbum) }
  val small = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp)
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Song details", fontSize = 16.sp) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(title, { title = it }, singleLine = true, label = { Text("Title", fontSize = 12.sp) }, textStyle = small, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(artist, { artist = it }, singleLine = true, label = { Text("Singers", fontSize = 12.sp) }, textStyle = small, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(album, { album = it }, singleLine = true, label = { Text("Film / album", fontSize = 12.sp) }, textStyle = small, modifier = Modifier.fillMaxWidth())
        Text("Only StorIQ shows these. The song file isn't changed.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    },
    confirmButton = {
      TextButton(enabled = title.isNotBlank(), onClick = {
        // Store only what differs from the cleaned file names.
        SongTags.set(file.id, SongTags.Tags(
          title.trim().takeIf { it != plain.first },
          artist.trim().takeIf { it != plain.second },
          album.trim().takeIf { it != plainAlbum }
        ))
        AudioHub.songDetailsChanged(file.id)
        onDismiss()
      }) { Text("Save", maxLines = 1, softWrap = false) }
    },
    dismissButton = {
      Row {
        if (SongTags.of(file.id) != null) TextButton(onClick = { SongTags.set(file.id, null); AudioHub.songDetailsChanged(file.id); onDismiss() }) { Text("Reset", maxLines = 1, softWrap = false) }
        TextButton(onClick = onDismiss) { Text("Cancel", maxLines = 1, softWrap = false) }
      }
    }
  )
}

// ============================================================== per-song actions

/** Heart (favourite) and ⋮ menu: add to playlist, remove from [playlist], set as ringtone / notification / alarm. */
/** Deletes a song file (system confirmation, trash setting, queue update); provided by MainActivity. */
val LocalSongDeleter = staticCompositionLocalOf<((FileItem) -> Unit)?> { null }

@Composable
fun SongActions(file: FileItem, playlist: String? = null, compact: Boolean = true, quietHeart: Boolean = false) {
  val context = LocalContext.current
  LaunchedEffect(Unit) { MusicLibrary.init(context) }
  val favs by MusicLibrary.favourites.collectAsStateWithLifecycle()
  val fav = file.id in favs
  var menu by remember { mutableStateOf(false) }
  var addTo by remember { mutableStateOf(false) }
  var confirmDelete by remember { mutableStateOf(false) }
  var editing by remember { mutableStateOf(false) }
  var trimming by remember { mutableStateOf(false) }
  // Album art lookups started from this menu report back here (not from every song row).
  var askedCover by remember { mutableStateOf(false) }
  val coverSearch by AudioHub.coverSearch.collectAsStateWithLifecycle()
  LaunchedEffect(coverSearch, askedCover) {
    if (!askedCover) return@LaunchedEffect
    val msg = when (coverSearch) {
      AudioHub.CoverSearch.FOUND -> "Found the album art. Your song file isn't changed."
      AudioHub.CoverSearch.NOT_FOUND -> "Couldn't find album art for \"${file.songTitle}\" online"
      AudioHub.CoverSearch.OFFLINE -> "You're offline. Connect to the internet and try again."
      else -> return@LaunchedEffect
    }
    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    askedCover = false
  }
  val deleter = LocalSongDeleter.current
  val btn = if (compact) Modifier.size(36.dp) else Modifier
  val iconSize = if (compact) 20.dp else 24.dp
  // Clean layout: the heart shows only on favourites; adding one is in the ⋮ menu.
  if (!quietHeart || fav) IconButton(onClick = { MusicLibrary.toggleFavourite(file.id) }, modifier = btn) {
    Icon(
      if (fav) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
      contentDescription = if (fav) "Remove from favourites" else "Add to favourites",
      tint = if (fav) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.size(iconSize)
    )
  }
  Box {
    IconButton(onClick = { menu = true }, modifier = btn) {
      Icon(Icons.Default.MoreVert, contentDescription = "More options", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(iconSize))
    }
    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
      if (quietHeart) DropdownMenuItem(
        text = { Text(if (fav) "Remove from favourites" else "Add to favourites", fontSize = 13.sp) },
        leadingIcon = { Icon(if (fav) Icons.Default.FavoriteBorder else Icons.Default.Favorite, null) },
        onClick = { menu = false; MusicLibrary.toggleFavourite(file.id) }
      )
      if (file.uri != null && file.id != AudioHub.currentId()) {
        fun queued(r: AudioHub.Enqueued) {
          val msg = when (r) {
            AudioHub.Enqueued.NEXT -> "\"${file.songTitle}\" plays next"
            AudioHub.Enqueued.LAST -> "\"${file.songTitle}\" added to the end of the queue"
            AudioHub.Enqueued.PLAYING_NOW -> "Playing \"${file.songTitle}\""
            AudioHub.Enqueued.ALREADY_PLAYING -> "\"${file.songTitle}\" is playing now"
          }
          Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
        DropdownMenuItem(
          text = { Text("Play next", fontSize = 13.sp) },
          leadingIcon = { Icon(Icons.Default.QueuePlayNext, null) },
          onClick = { menu = false; queued(AudioHub.playNext(context, file)) }
        )
        DropdownMenuItem(
          text = { Text("Add to queue", fontSize = 13.sp) },
          leadingIcon = { Icon(Icons.Default.AddToQueue, null) },
          onClick = { menu = false; queued(AudioHub.addToQueue(context, file)) }
        )
        HorizontalDivider()
      } else if (file.uri != null) {
        // The playing song: fetch its real album cover (for no picture or a site's banner).
        DropdownMenuItem(
          text = { Text("Find album art online", fontSize = 13.sp) },
          leadingIcon = { Icon(Icons.Default.ImageSearch, null) },
          onClick = {
            menu = false
            askedCover = true
            Toast.makeText(context, "Looking for album art…", Toast.LENGTH_SHORT).show()
            AudioHub.findCoverOnline()
          }
        )
        DropdownMenuItem(
          text = { Text("Use the song's own picture", fontSize = 13.sp) },
          leadingIcon = { Icon(Icons.Default.Image, null) },
          onClick = { menu = false; AudioHub.useOwnCover() }
        )
        HorizontalDivider()
      }
      DropdownMenuItem(
        text = { Text("Edit song details", fontSize = 13.sp) },
        leadingIcon = { Icon(Icons.Default.Edit, null) },
        onClick = { menu = false; editing = true }
      )
      DropdownMenuItem(
        text = { Text("Add to playlist", fontSize = 13.sp) },
        leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null) },
        onClick = { menu = false; addTo = true }
      )
      if (playlist != null) {
        DropdownMenuItem(
          text = { Text("Remove from \"$playlist\"", fontSize = 13.sp) },
          leadingIcon = { Icon(Icons.Default.PlaylistRemove, null) },
          onClick = { menu = false; MusicLibrary.removeFromPlaylist(playlist, file.id) }
        )
      }
      HorizontalDivider()
      if (file.uri != null && file.durationMs >= 5_000) DropdownMenuItem(
        text = { Text("Trim & set as ringtone", fontSize = 13.sp) },
        leadingIcon = { Icon(Icons.Default.ContentCut, null) },
        onClick = { menu = false; trimming = true }
      )
      MusicLibrary.ToneType.entries.forEach { tone ->
        DropdownMenuItem(
          text = { Text("Set as ${tone.label.lowercase()}", fontSize = 13.sp) },
          leadingIcon = {
            Icon(
              when (tone) {
                MusicLibrary.ToneType.RINGTONE -> Icons.Default.RingVolume
                MusicLibrary.ToneType.NOTIFICATION -> Icons.Default.NotificationsActive
                MusicLibrary.ToneType.ALARM -> Icons.Default.Alarm
              }, null
            )
          },
          onClick = {
            menu = false
            when {
              !MusicLibrary.canSetTones(context) -> {
                Toast.makeText(context, "Allow \"Modify system settings\" for StorIQ, then try again", Toast.LENGTH_LONG).show()
                MusicLibrary.requestToneAccess(context)
              }
              MusicLibrary.setAsTone(context, file, tone) ->
                Toast.makeText(context, "\"${file.songTitle}\" is now your ${tone.label.lowercase()}", Toast.LENGTH_SHORT).show()
              else -> Toast.makeText(context, "This phone didn't accept the ${tone.label.lowercase()}", Toast.LENGTH_SHORT).show()
            }
          }
        )
      }
      if (deleter != null) {
        HorizontalDivider()
        DropdownMenuItem(
          text = { Text("Delete song", fontSize = 13.sp, color = MaterialTheme.colorScheme.error) },
          leadingIcon = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) },
          onClick = { menu = false; confirmDelete = true }
        )
      }
    }
  }
  if (addTo) AddToPlaylistDialog(listOf(file.id)) { addTo = false }
  if (editing) EditSongDialog(file) { editing = false }
  if (trimming) RingtoneTrimSheet(file) { trimming = false }
  if (confirmDelete && deleter != null) {
    val playlists by MusicLibrary.playlists.collectAsStateWithLifecycle()
    val inLists = playlists.filterValues { file.id in it }.keys
    AlertDialog(
      onDismissRequest = { confirmDelete = false },
      title = { Text("Delete this song?") },
      text = {
        Text(
          buildString {
            append("\"${file.songTitle}\" (${file.fileSize}) will be removed from this phone.")
            if (fav || inLists.isNotEmpty()) {
              append(" It is in ")
              append((listOfNotNull(if (fav) "Favourites" else null) + inLists.map { "\"$it\"" }).joinToString(", "))
              append(".")
            }
            append(" If it is playing, the next song starts.")
          },
          fontSize = 13.sp
        )
      },
      confirmButton = {
        TextButton(onClick = { confirmDelete = false; deleter(file) }) {
          Text("Delete", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
        }
      },
      dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel", maxLines = 1, softWrap = false) } }
    )
  }
}

@Composable
fun AddToPlaylistDialog(ids: List<String>, onDismiss: () -> Unit) {
  val context = LocalContext.current
  val lists by MusicLibrary.playlists.collectAsStateWithLifecycle()
  var newName by remember { mutableStateOf("") }
  fun done(name: String) {
    Toast.makeText(context, "Added to \"$name\"", Toast.LENGTH_SHORT).show()
    onDismiss()
  }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Add to playlist", fontSize = 16.sp) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        lists.forEach { (name, songIds) ->
          val already = ids.all { it in songIds }
          Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
              .clickable(enabled = !already) { MusicLibrary.addToPlaylist(name, ids); done(name) }
              .padding(horizontal = 6.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Icon(if (already) Icons.Default.CheckCircle else Icons.AutoMirrored.Filled.QueueMusic, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(10.dp))
            Text(name, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (already) "Added" else "${songIds.size}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
        OutlinedTextField(
          value = newName, onValueChange = { newName = it }, singleLine = true,
          label = { Text("New playlist name") }, modifier = Modifier.fillMaxWidth()
        )
      }
    },
    confirmButton = {
      TextButton(
        enabled = newName.isNotBlank(),
        onClick = { if (MusicLibrary.createPlaylist(newName, ids)) done(newName.trim()) else Toast.makeText(context, "A playlist with that name exists", Toast.LENGTH_SHORT).show() }
      ) { Text("Create", maxLines = 1, softWrap = false) }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Close", maxLines = 1, softWrap = false) } }
  )
}

// ============================================================== name cleanup

/**
 * "N song names have website tags": shows a preview and renames the files to their clean names.
 * Needs All files access, or Android's one-time consent for those files (Android 11+).
 */
/**
 * "Find real covers": songs with no picture or a download site's banner get their film's cover
 * from iTunes (one search per film). Hidden when there's nothing to fix.
 */
@Composable
internal fun CoverFixCard(allAudio: List<FileItem>, precomputed: List<FileItem>? = null) {
  val context = LocalContext.current
  val store = com.storiq.app.data.audio.AlbumArtStore
  val fix by store.fix.collectAsStateWithLifecycle()
  var dismissed by rememberSaveable { mutableStateOf(false) }
  val running = fix?.running == true
  // Working out which songs need covers looks at every song's picture once (in the background).
  val needing by produceState<List<FileItem>?>(null, allAudio.size, running) {
    if (!running && precomputed == null) value = withContext(Dispatchers.IO) { store.needingCovers(context, allAudio) }
  }
  val list = precomputed ?: needing.orEmpty()
  val last = fix
  if (dismissed || (!running && list.isEmpty() && (last == null || last.running))) return
  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)),
    shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()
  ) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.ImageSearch, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Text(
          when {
            running -> "Finding covers… ${last!!.done} of ${last.total}"
            list.isEmpty() && last != null -> "Found covers for ${last.found} of ${last.total} songs"
            else -> if (list.size == 1) "1 song shows no cover or a download site's picture" else "${list.size} songs show no cover or a download site's picture"
          },
          fontWeight = FontWeight.SemiBold, fontSize = 12.sp, modifier = Modifier.weight(1f)
        )
        if (!running) Icon(Icons.Default.Close, "Hide", Modifier.size(18.dp).clickable { dismissed = true }, tint = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      if (running) {
        LinearProgressIndicator(
          progress = { if (last!!.total > 0) last.done.toFloat() / last.total else 0f },
          modifier = Modifier.fillMaxWidth().height(3.dp), drawStopIndicator = {}
        )
        Text("You can keep using StorIQ; covers appear as they're found.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
      } else if (list.isNotEmpty()) {
        Text(
          "StorIQ can find the real film covers online (it sends song and film names to Apple's iTunes search). Your song files aren't changed.",
          fontSize = 11.sp
        )
        Button(
          onClick = { store.fixAll(context, list) },
          contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp), modifier = Modifier.height(34.dp)
        ) {
          Icon(Icons.Default.ImageSearch, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Find covers", fontSize = 12.sp, maxLines = 1, softWrap = false)
        }
      } else Text("Songs still without a cover weren't found online; StorIQ tries them again next week.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

@Composable
internal fun NameCleanupCard(messy: List<FileItem>, onRenamed: (Map<String, String>) -> Unit) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var busy by remember { mutableStateOf(false) }
  var showAll by remember { mutableStateOf(false) }
  var dismissed by rememberSaveable { mutableStateOf(false) }
  if (dismissed) return
  fun rename() {
    busy = true
    scope.launch {
      val done = withContext(Dispatchers.IO) { SongNames.rename(context, messy) }
      busy = false
      onRenamed(done)
      Toast.makeText(
        context,
        if (done.size == messy.size) "Renamed ${done.size} ${if (done.size == 1) "song" else "songs"}" else "Renamed ${done.size} of ${messy.size} songs",
        Toast.LENGTH_SHORT
      ).show()
    }
  }
  val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
    if (r.resultCode == Activity.RESULT_OK) rename()
  }
  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)),
    shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()
  ) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.AutoFixHigh, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Text(if (messy.size == 1) "1 song name has extra bits like a website, a track number or (1)" else "${messy.size} song names have extra bits like websites, track numbers or (1)", fontWeight = FontWeight.SemiBold, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Icon(Icons.Default.Close, "Hide", Modifier.size(18.dp).clickable { dismissed = true }, tint = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      Text("StorIQ already shows clean names. You can also rename the files so other apps show them too:", fontSize = 11.sp)
      (if (showAll) messy else messy.take(3)).forEach { f ->
        Text(
          "${f.title}  →  ${SongNames.cleanFileName(f)}",
          fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis
        )
      }
      Row(verticalAlignment = Alignment.CenterVertically) {
        Button(
          enabled = !busy,
          onClick = {
            val uris = messy.mapNotNull { it.uri }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
              val req = MediaStore.createWriteRequest(context.contentResolver, uris)
              consent.launch(IntentSenderRequest.Builder(req.intentSender).build())
            } else rename()
          },
          contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp), modifier = Modifier.height(34.dp)
        ) {
          if (busy) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp) else Icon(Icons.Default.DriveFileRenameOutline, null, Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp)); Text("Fix file names", fontSize = 12.sp, maxLines = 1, softWrap = false)
        }
        Spacer(Modifier.weight(1f))
        if (messy.size > 3) TextButton(onClick = { showAll = !showAll }) { Text(if (showAll) "Show less" else "See all ${messy.size}", fontSize = 12.sp) }
      }
    }
  }
}

/** Songs whose saved lyrics contain the words being searched (also typed in English letters). */
@Composable
internal fun LyricMatches(query: String, songs: List<FileItem>, onPlayAudio: (List<FileItem>, Int) -> Unit) {
  val context = LocalContext.current
  val hits by produceState<List<com.storiq.app.data.audio.LyricSearch.Hit>>(emptyList(), query, songs) {
    kotlinx.coroutines.delay(350) // typing: wait for a pause
    value = withContext(Dispatchers.IO) { com.storiq.app.data.audio.LyricSearch.search(context, query, songs) }
  }
  if (hits.isEmpty()) return
  Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp)) {
    Text("In the lyrics", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
    hits.forEach { h ->
      Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onPlayAudio(listOf(h.song), 0) }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        Icon(Icons.Default.Lyrics, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
          Text(h.song.songTitle, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
          Text("“${h.line}”", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
      }
    }
  }
}

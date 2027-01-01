package com.storiq.app.ui.screens

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import com.storiq.app.ui.i18n.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import com.storiq.app.data.FileItem
import com.storiq.app.data.Formatters
import com.storiq.app.data.StorageScanner
import com.storiq.app.data.audio.AudioHub
import com.storiq.app.data.audio.MusicLibrary
import com.storiq.app.data.audio.SongNames
import com.storiq.app.data.audio.songArtist
import com.storiq.app.data.audio.songTitle
import kotlinx.coroutines.Dispatchers
import kotlin.math.roundToInt
import kotlinx.coroutines.withContext

/** The id of the song playing (or paused) now, kept up to date. */
@Composable
internal fun rememberPlayingId(): String? {
  val controller by AudioHub.controller.collectAsStateWithLifecycle()
  var id by remember { mutableStateOf<String?>(null) }
  DisposableEffect(controller) {
    val p = controller
    id = p?.currentMediaItem?.mediaId
    val listener = object : Player.Listener {
      override fun onEvents(player: Player, events: Player.Events) { id = player.currentMediaItem?.mediaId }
    }
    p?.addListener(listener)
    onDispose { p?.removeListener(listener) }
  }
  return id
}

private val TAB_ORDER = listOf(
  LibraryView.SONGS, LibraryView.NEW, LibraryView.ALBUMS, LibraryView.ARTISTS, LibraryView.FOLDERS, LibraryView.FAVOURITES,
  LibraryView.PLAYLISTS, LibraryView.RECENT, LibraryView.MOST, LibraryView.MIXES, LibraryView.DUPLICATES, LibraryView.LOW_QUALITY, LibraryView.QUIET
)

private fun LibraryView.tabLabel() = when (this) {
  LibraryView.RECENT -> "Recent"
  LibraryView.MOST -> "Most played"
  else -> label
}

private fun AudioLibraryState.sortable() = when (view) {
  LibraryView.RECENT, LibraryView.MOST, LibraryView.DUPLICATES, LibraryView.QUIET, LibraryView.NEW -> false
  LibraryView.PLAYLISTS, LibraryView.MIXES -> false
  LibraryView.ALBUMS, LibraryView.ARTISTS, LibraryView.FOLDERS -> open != null
  else -> true
}

/**
 * The clean Audio tab: a one-line title bar (search and ⋮), slim tabs, a count with Play and
 * Shuffle, then flat song rows. Hold a song to select; the title bar then shows the selection.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CleanAudioScreen(
  lib: AudioLibraryState,
  allAudio: List<FileItem>,
  audio: AudioContent,
  looking: Boolean,
  refreshing: Boolean,
  onToggleSelection: (String) -> Unit,
  onPlayAudio: (List<FileItem>, Int) -> Unit,
  onRenameAudio: (Map<String, String>) -> Unit,
  onNavigateToCleanup: () -> Unit,
  onRefresh: (announce: Boolean) -> Unit,
  onClassic: () -> Unit
) {
  val selected = allAudio.filter { it.isSelected }
  var selecting by rememberSaveable { mutableStateOf(false) }
  val selectMode = selecting || selected.isNotEmpty()
  var searching by rememberSaveable { mutableStateOf(false) }
  val playingId = rememberPlayingId()
  fun setSelected(list: List<FileItem>, on: Boolean) = list.filter { it.isSelected != on }.forEach { onToggleSelection(it.id) }
  fun endSelection() { setSelected(selected, false); selecting = false }

  // First run: today's library is the starting point, so only songs added after it count as new.
  val appContext = androidx.compose.ui.platform.LocalContext.current
  LaunchedEffect(allAudio.isNotEmpty()) {
    MusicLibrary.init(appContext)
    if (allAudio.isNotEmpty() && MusicLibrary.seenUpTo.value == 0L) MusicLibrary.markNewSeen(allAudio)
  }
  var sendList by remember { mutableStateOf<List<FileItem>?>(null) }
  sendList?.let { SendFilesSheet(it, onClose = { sendList = null }) }
  val voiceContext = LocalContext.current
  // Say a song: a clear match plays at once (with the other matches after it); otherwise the words go in the search.
  val voice = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { r ->
    val heard = r.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS).orEmpty()
    if (heard.isEmpty()) return@rememberLauncherForActivityResult
    val ranked = com.storiq.app.data.audio.VoicePick.rank(heard, allAudio)
    val top = ranked.firstOrNull()
    val second = ranked.getOrNull(1)?.second ?: 0f
    if (top != null && top.second >= 0.75f && top.second - second >= 0.1f) {
      onPlayAudio(ranked.map { it.first }, 0)
      android.widget.Toast.makeText(voiceContext, "Playing ${top.first.songTitle}", android.widget.Toast.LENGTH_SHORT).show()
    } else {
      lib.query = heard.first()
      searching = true
      if (ranked.isEmpty()) android.widget.Toast.makeText(voiceContext, "No song matched \"${heard.first()}\"", android.widget.Toast.LENGTH_SHORT).show()
    }
  }
  BackHandler(enabled = selectMode) { endSelection() }
  BackHandler(enabled = !selectMode && searching) { searching = false; lib.query = "" }
  BackHandler(enabled = !selectMode && !searching && lib.open != null) { lib.open = null }

  Column(Modifier.fillMaxSize()) {
    when {
      selectMode -> SelectionBar(
        count = selected.size,
        bytes = selected.sumOf { it.fileSizeBytes },
        allSelected = audio.songs.isNotEmpty() && audio.songs.all { it.isSelected },
        onClose = ::endSelection,
        onSelectAll = { on -> setSelected(audio.songs, on) },
        onClean = onNavigateToCleanup,
        onSend = { sendList = selected }
      )
      searching -> SearchBar(lib) { searching = false; lib.query = "" }
      else -> TitleBar(lib, allAudio, refreshing, onSearch = { searching = true }, onSelect = { selecting = true }, onRefresh = { onRefresh(true) }, onClassic = onClassic, onVoice = {
        val ask = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
          .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
          .putExtra(android.speech.RecognizerIntent.EXTRA_MAX_RESULTS, 5)
          .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Say a song, film or singer")
        runCatching { voice.launch(ask) }.onFailure {
          android.widget.Toast.makeText(voiceContext, "This phone has no voice typing. Turn on Google voice typing in Settings.", android.widget.Toast.LENGTH_LONG).show()
        }
      })
    }
    if (allAudio.isNotEmpty() && lib.open == null) CleanTabs(lib)

    PullToRefreshBox(isRefreshing = refreshing, onRefresh = { onRefresh(true) }, modifier = Modifier.fillMaxWidth().weight(1f)) {
      LazyColumn(Modifier.fillMaxSize()) {
        if (allAudio.isEmpty()) {
          item(key = "c_looking") {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
              if (looking) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)) }
              Text(
                if (looking) "Looking for music on this phone…" else "No audio files found on this phone.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
          }
        } else cleanAudioItems(
          lib, audio, allAudio, playingId, selectMode,
          onToggle = { onToggleSelection(it.id) },
          onHold = { f -> if (!f.isSelected) onToggleSelection(f.id) },
          onPlayAudio = onPlayAudio, onRenamed = onRenameAudio,
          onSelectExtras = { dups -> dups.forEach { g -> setSelected(g.extras, true); setSelected(listOf(g.keep), false) } }
        )
        item(key = "c_end") { Spacer(Modifier.height(12.dp)) }
      }
    }
  }
}

// ============================================================== bars

@Composable
private fun TitleBar(
  lib: AudioLibraryState, allAudio: List<FileItem>, refreshing: Boolean,
  onSearch: () -> Unit, onSelect: () -> Unit, onRefresh: () -> Unit, onClassic: () -> Unit, onVoice: () -> Unit = {}
) {
  var menu by remember { mutableStateOf(false) }
  var tool by remember { mutableStateOf<MusicTool?>(null) }
  tool?.let { MusicToolSheet(it, allAudio) { tool = null } }
  var carMode by remember { mutableStateOf(false) }
  if (carMode) CarMode { carMode = false }
  var youTube by remember { mutableStateOf(false) }
  if (youTube) YouTubeLinkDialog { youTube = false }
  var floating by remember { mutableStateOf(false) }
  if (floating) FloatingLyricsSheet { floating = false }
  var guess by remember { mutableStateOf(false) }
  if (guess) GuessSongSheet(allAudio) { guess = false }
  Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
    Text("Audio", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
    if (refreshing) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
    IconButton(onClick = onVoice) { Icon(Icons.Default.Mic, "Say a song to play it") }
    IconButton(onClick = onSearch, modifier = Modifier.testTag("audio_search")) { Icon(Icons.Default.Search, "Search songs") }
    Box {
      IconButton(onClick = { menu = true }, modifier = Modifier.testTag("audio_menu")) { Icon(Icons.Default.MoreVert, "More options") }
      DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
        @Composable
        fun choice(label: String, on: Boolean, onClick: () -> Unit) = DropdownMenuItem(
          text = { Text(label, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal) },
          leadingIcon = { if (on) Icon(Icons.Default.Check, null, Modifier.size(18.dp)) else Spacer(Modifier.size(18.dp)) },
          onClick = { menu = false; onClick() },
          modifier = Modifier.height(40.dp)
        )
        @Composable
        fun heading(label: String) = Text(
          label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary,
          modifier = Modifier.padding(start = 16.dp, top = 6.dp, bottom = 2.dp)
        )
        if (lib.sortable()) {
          heading("Sort by")
          listOf("Newest", "A–Z", "Largest").forEachIndexed { i, s -> choice(s, lib.sort == i) { lib.sort = i } }
          HorizontalDivider()
        }
        val kinds = remember(allAudio) { allAudio.groupingBy { it.groupTag }.eachCount() }
        if (kinds.size > 1) {
          heading("Show")
          choice("All audio (${allAudio.size})", lib.kind == null) { lib.kind = null }
          listOf(StorageScanner.AUDIO_MUSIC, StorageScanner.AUDIO_RECORDING, StorageScanner.AUDIO_CALL, StorageScanner.AUDIO_TONE)
            .filter { kinds.containsKey(it) }
            .forEach { k -> choice("$k (${kinds[k]})", lib.kind == k) { lib.kind = k } }
          HorizontalDivider()
        }
        heading("Music tools")
        DropdownMenuItem(
          text = { Text("Earlier lists", fontSize = 13.sp) }, leadingIcon = { Icon(Icons.Default.History, null) },
          onClick = { menu = false; tool = MusicTool.EARLIER }
        )
        DropdownMenuItem(
          text = { Text("Send songs to a phone", fontSize = 13.sp) }, leadingIcon = { Icon(Icons.Default.Send, null) },
          onClick = { menu = false; tool = MusicTool.SEND }
        )
        DropdownMenuItem(
          text = { Text("YouTube with lyrics", fontSize = 13.sp) }, leadingIcon = { Icon(Icons.Default.SmartDisplay, null) },
          onClick = { menu = false; youTube = true }
        )
        DropdownMenuItem(
          text = { Text("Floating lyrics", fontSize = 13.sp) }, leadingIcon = { Icon(Icons.Default.PictureInPicture, null) },
          onClick = { menu = false; floating = true }
        )
        DropdownMenuItem(
          text = { Text("Guess the song", fontSize = 13.sp) }, leadingIcon = { Icon(Icons.Default.Quiz, null) },
          onClick = { menu = false; guess = true }
        )
        DropdownMenuItem(
          text = { Text("Car mode", fontSize = 13.sp) }, leadingIcon = { Icon(Icons.Default.DirectionsCar, null) },
          onClick = { menu = false; carMode = true }
        )
        DropdownMenuItem(
          text = { Text("Listen together", fontSize = 13.sp) }, leadingIcon = { Icon(Icons.Default.Speaker, null) },
          onClick = { menu = false; tool = MusicTool.TOGETHER }
        )
        DropdownMenuItem(
          text = { Text("Lyrics for offline", fontSize = 13.sp) }, leadingIcon = { Icon(Icons.Default.CloudDownload, null) },
          onClick = { menu = false; tool = MusicTool.OFFLINE_LYRICS }
        )
        DropdownMenuItem(
          text = { Text("Back up music data", fontSize = 13.sp) }, leadingIcon = { Icon(Icons.Default.Backup, null) },
          onClick = { menu = false; tool = MusicTool.BACKUP }
        )
        DropdownMenuItem(
          text = { Text("Your ${java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)} in music", fontSize = 13.sp) }, leadingIcon = { Icon(Icons.Default.AutoAwesome, null) },
          onClick = { menu = false; tool = MusicTool.YEAR }
        )
        DropdownMenuItem(
          text = { Text("Wake up to music", fontSize = 13.sp) }, leadingIcon = { Icon(Icons.Default.Alarm, null) },
          onClick = { menu = false; tool = MusicTool.ALARM }
        )
        DropdownMenuItem(
          text = { Text("Fill in song details", fontSize = 13.sp) }, leadingIcon = { Icon(Icons.Default.EditNote, null) },
          onClick = { menu = false; tool = MusicTool.DETAILS }
        )
        HorizontalDivider()
        DropdownMenuItem(
          text = { Text("Select songs", fontSize = 13.sp) }, leadingIcon = { Icon(Icons.Default.Checklist, null) },
          onClick = { menu = false; onSelect() }
        )
        DropdownMenuItem(
          text = { Text("Rescan songs", fontSize = 13.sp) }, leadingIcon = { Icon(Icons.Default.Refresh, null) },
          enabled = !refreshing, onClick = { menu = false; onRefresh() }
        )
        DropdownMenuItem(
          text = { Text("Classic layout", fontSize = 13.sp) }, leadingIcon = { Icon(Icons.Default.ViewAgenda, null) },
          onClick = { menu = false; onClassic() }
        )
      }
    }
  }
}

@Composable
private fun SearchBar(lib: AudioLibraryState, onClose: () -> Unit) {
  val focus = remember { FocusRequester() }
  LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
  Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Close search") }
    Box(Modifier.weight(1f)) { SearchField(lib.query, { lib.query = it }, "Songs, artists, albums, folders", focus) }
  }
}

@Composable
private fun SelectionBar(
  count: Int, bytes: Long, allSelected: Boolean,
  onClose: () -> Unit, onSelectAll: (Boolean) -> Unit, onClean: () -> Unit, onSend: () -> Unit
) {
  Surface(color = MaterialTheme.colorScheme.tertiaryContainer) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 10.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
      IconButton(onClick = onClose) { Icon(Icons.Default.Close, "End selection", tint = MaterialTheme.colorScheme.onTertiaryContainer) }
      Column(Modifier.weight(1f)) {
        Text(if (count == 0) "Select songs" else "$count selected", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = MaterialTheme.colorScheme.onTertiaryContainer)
        if (count > 0) Text(Formatters.size(bytes), fontSize = 11.sp, color = MaterialTheme.colorScheme.onTertiaryContainer)
      }
      TextButton(onClick = { onSelectAll(!allSelected) }) {
        Text(if (allSelected) "Select none" else "Select all", fontSize = 12.sp, color = MaterialTheme.colorScheme.onTertiaryContainer)
      }
      IconButton(onClick = onSend, enabled = count > 0) {
        Icon(Icons.Default.Send, "Send the selected songs to a phone", tint = MaterialTheme.colorScheme.onTertiaryContainer)
      }
      Button(
        onClick = onClean, enabled = count > 0,
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary),
        shape = RoundedCornerShape(8.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
        modifier = Modifier.height(32.dp).testTag("audio_clean_btn")
      ) { Text("Clean", fontSize = 12.sp, maxLines = 1, softWrap = false) }
    }
  }
}

@Composable
private fun CleanTabs(lib: AudioLibraryState) =
  SlimTabs(TAB_ORDER.map { it.tabLabel() }, TAB_ORDER.indexOf(lib.view), { lib.view = TAB_ORDER[it]; lib.open = null })

/** "274 songs · 2.8 GB" with Play and Shuffle (or just the count for lists of albums etc.). */
@Composable
private fun CountRow(lib: AudioLibraryState, text: String?, songs: List<FileItem>, onPlayAudio: (List<FileItem>, Int) -> Unit) {
  Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
      if (text != null) Text(text, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
      lib.kind?.let { k ->
        Spacer(Modifier.width(6.dp))
        Surface(
          shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.secondaryContainer,
          modifier = Modifier.height(24.dp).clip(RoundedCornerShape(8.dp)).clickable { lib.kind = null }
        ) {
          Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(k, fontSize = 11.sp); Spacer(Modifier.width(2.dp)); Icon(Icons.Default.Close, "Show all audio", Modifier.size(12.dp))
          }
        }
      }
    }
    PlayButtons(songs, onPlayAudio)
  }
}

/** Play and Shuffle; [compact] shows Shuffle as an icon only (next to a long name). */
@Composable
private fun PlayButtons(songs: List<FileItem>, onPlayAudio: (List<FileItem>, Int) -> Unit, compact: Boolean = false) {
    if (songs.isNotEmpty()) {
      FilledTonalButton(
        onClick = { onPlayAudio(songs, 0) },
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp), modifier = Modifier.height(32.dp)
      ) { Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Play", fontSize = 12.sp, maxLines = 1, softWrap = false) }
      Spacer(Modifier.width(6.dp))
      if (compact) OutlinedIconButton(onClick = { onPlayAudio(songs.shuffled(), 0) }, modifier = Modifier.size(32.dp)) {
        Icon(Icons.Default.Shuffle, "Shuffle", Modifier.size(16.dp))
      } else OutlinedButton(
        onClick = { onPlayAudio(songs.shuffled(), 0) },
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp), modifier = Modifier.height(32.dp)
      ) { Icon(Icons.Default.Shuffle, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Shuffle", fontSize = 12.sp, maxLines = 1, softWrap = false) }
    }
}

// ============================================================== list

private fun LazyListScope.cleanAudioItems(
  lib: AudioLibraryState,
  content: AudioContent,
  allAudio: List<FileItem>,
  playingId: String?,
  selecting: Boolean,
  onToggle: (FileItem) -> Unit,
  onHold: (FileItem) -> Unit,
  onPlayAudio: (List<FileItem>, Int) -> Unit,
  onRenamed: (Map<String, String>) -> Unit,
  onSelectExtras: (List<MusicLibrary.DuplicateGroup>) -> Unit
) {
  val open = lib.open
  fun count(n: Int, one: String, many: String) = "$n ${if (n == 1) one else many}"
  val songsText = "${count(content.songs.size, "song", "songs")} · ${Formatters.size(content.songs.sumOf { it.fileSizeBytes })}"

  if (lib.view == LibraryView.SONGS && open == null && lib.query.isBlank()) {
    item(key = "c_tips") { SuggestionsRow(allAudio, onRenamed) }
  }
  if (lib.query.trim().length >= 4) item(key = "c_lyric_hits") {
    Box(Modifier.padding(horizontal = 10.dp)) { LyricMatches(lib.query, allAudio, onPlayAudio) }
  }

  if (open != null) {
    item(key = "c_open") {
      // Back, name and count, with Play and Shuffle on the same line.
      Row(Modifier.padding(start = 6.dp, end = 12.dp, top = 2.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { OpenGroupHeader(lib, content.songs, onPlayAudio, compact = true) }
        PlayButtons(content.songs, onPlayAudio, compact = true)
      }
    }
  }

  // ---- albums / artists / folders / playlists / mixes
  content.groups?.let { groups ->
    val noun = when (lib.view) {
      LibraryView.ALBUMS -> "album" to "albums"
      LibraryView.ARTISTS -> "artist" to "artists"
      LibraryView.FOLDERS -> "folder" to "folders"
      LibraryView.PLAYLISTS -> "playlist" to "playlists"
      else -> "mix" to "mixes"
    }
    item(key = "c_count") { CountRow(lib, count(groups.size, noun.first, noun.second), emptyList(), onPlayAudio) }
    if (lib.view == LibraryView.PLAYLISTS) item(key = "c_new_playlist") { Box(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) { NewPlaylistRow() } }
    if (lib.view == LibraryView.ARTISTS && groups.isNotEmpty()) item(key = "c_artist_photos") { Box(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) { ArtistPhotosCard() } }
    if (groups.isEmpty()) item(key = "c_empty") {
      Box(Modifier.padding(horizontal = 8.dp)) {
        EmptyNote(
          when (lib.view) {
            LibraryView.PLAYLISTS -> "No playlists yet. Create one, or use ⋮ → Add to playlist on any song."
            LibraryView.MIXES -> "Mixes appear as you play music: songs for this time of day, more from the film playing, forgotten favourites and more."
            else -> "Nothing matches."
          }
        )
      }
    }
    items(groups, key = { "cg_" + it.name }) { g ->
      GroupCard(
        g, lib.view.icon, onOpen = { lib.open = g.name }, onPlay = { if (g.files.isNotEmpty()) onPlayAudio(g.files, 0) },
        cover = lib.view == LibraryView.ALBUMS || lib.view == LibraryView.PLAYLISTS || lib.view == LibraryView.MIXES,
        artist = lib.view == LibraryView.ARTISTS, flat = true
      )
    }
    return
  }

  // ---- duplicates
  content.duplicates?.let { dups ->
    item(key = "c_dup_summary") { Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) { DuplicateSummary(dups) { onSelectExtras(dups) } } }
    dups.forEachIndexed { gi, g ->
      item(key = "c_dup_h_$gi") {
        Text(
          "${MusicLibrary.normalTitle(g.keep.title).replaceFirstChar { it.uppercase() }} · ${g.all.size} copies · ${Formatters.size(g.wastedBytes)} extra",
          fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary,
          maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 2.dp)
        )
      }
      itemsIndexed(g.all, key = { _, f -> "c_dup_${gi}_${f.id}" }) { i, f ->
        CleanSongRow(
          f, playing = f.id == playingId, selecting = selecting,
          onClick = { if (selecting) onToggle(f) else onPlayAudio(g.all, i) }, onHold = { onHold(f) },
          badge = if (i == 0) "Best copy · keep" else listOfNotNull(f.folder.ifBlank { null }, f.storage.ifBlank { null }).joinToString(" · ")
        )
      }
    }
    return
  }

  // ---- songs
  if (lib.view == LibraryView.QUIET) item(key = "c_quiet_note") { QuietSongsNote(allAudio, content.songs.size) }
  if (lib.view == LibraryView.SONGS && open == null) {
    val unseen = MusicLibrary.unseenCount(allAudio)
    if (unseen > 0) item(key = "c_new_note") {
      Surface(
        shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clip(RoundedCornerShape(10.dp)).clickable { lib.view = LibraryView.NEW }
      ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
          Icon(Icons.Default.FiberNew, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
          Text("${count(unseen, "new song", "new songs")} since you last looked", fontSize = 12.sp, modifier = Modifier.weight(1f))
          Text("See", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
        }
      }
    }
  }
  if (lib.view == LibraryView.NEW) {
    item(key = "c_new_seen") {
      // Opening the tab counts as seeing them; the first time, everything is simply listed.
      LaunchedEffect(content.songs) { MusicLibrary.markNewSeen(allAudio) }
      Text(
        "Songs added in the last ${MusicLibrary.NEW_DAYS} days, newest first. Hold one to select, then add them to a playlist.",
        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
      )
    }
  }
  if (lib.view == LibraryView.QUIET && content.songs.isEmpty()) return
  if (open == null) item(key = "c_count") { CountRow(lib, songsText, content.songs, onPlayAudio) }
  if (content.songs.isEmpty()) {
    item(key = "c_empty") {
      Box(Modifier.padding(horizontal = 8.dp)) {
        EmptyNote(
          when (lib.view) {
            LibraryView.FAVOURITES -> "No favourites yet. Use ⋮ → Add to favourites on any song."
            LibraryView.RECENT -> "Songs you play show up here, newest first."
            LibraryView.MOST -> "Songs you play again and again show up here, most played first."
            LibraryView.PLAYLISTS -> "This playlist is empty. Use ⋮ → Add to playlist on any song."
            LibraryView.LOW_QUALITY -> "No low-quality songs. Every song is saved at ${MusicLibrary.LOW_KBPS} kbps or better."
            LibraryView.NEW -> "No songs added in the last ${MusicLibrary.NEW_DAYS} days."
            else -> "Nothing matches."
          }
        )
      }
    }
    return
  }
  val playlist = if (lib.view == LibraryView.PLAYLISTS) open else null
  val lowQuality = lib.view == LibraryView.LOW_QUALITY
  val history = lib.view == LibraryView.RECENT || lib.view == LibraryView.MOST
  val stats = if (history) MusicLibrary.plays.value else emptyMap()
  if (lowQuality) item(key = "c_lq_note") {
    Text(
      "Saved below ${MusicLibrary.LOW_KBPS} kbps, these can sound dull or watery. Replace them with a better copy, or delete the ones you don't need.",
      fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
    )
  }
  itemsIndexed(content.songs, key = { _, f -> "c_" + f.id }) { i, f ->
    CleanSongRow(
      f, playing = f.id == playingId, selecting = selecting, playlist = playlist,
      onClick = { if (selecting) onToggle(f) else onPlayAudio(content.songs, i) }, onHold = { onHold(f) },
      badge = when {
        lowQuality -> "≈ ${MusicLibrary.kbps(f)} kbps · low quality"
        lib.view == LibraryView.NEW -> "Added " + android.text.format.DateUtils.getRelativeTimeSpanString(f.dateMillis, System.currentTimeMillis(), android.text.format.DateUtils.DAY_IN_MILLIS)
        lib.view == LibraryView.QUIET -> com.storiq.app.data.audio.Loudness.let { L ->
          val d = L.typicalDb() - L.level(f.id)
          if (d.isNaN()) null else "${d.roundToInt()} dB quieter than your usual"
        }
        history -> stats[f.id]?.let { st ->
          val times = if (st.count == 1) "Played once" else "Played ${st.count} times"
          "$times · " + android.text.format.DateUtils.getRelativeTimeSpanString(st.lastMillis, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS)
        }
        else -> null
      }
    )
  }
}

/** A flat song row: cover, title (highlighted while playing), singer · length, and ⋮ (or a tick while selecting). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CleanSongRow(
  file: FileItem, playing: Boolean, selecting: Boolean,
  onClick: () -> Unit, onHold: () -> Unit, badge: String? = null, playlist: String? = null
) {
  val scheme = MaterialTheme.colorScheme
  Row(
    Modifier.fillMaxWidth()
      .background(if (file.isSelected) scheme.tertiaryContainer.copy(alpha = 0.35f) else Color.Transparent)
      .combinedClickable(onClick = onClick, onLongClick = onHold)
      .padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Box(Modifier.size(46.dp)) {
      val tile = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp))
      SongPicture(file, tile.background(scheme.primaryContainer)) {
        if (file.groupTag !in setOf(StorageScanner.AUDIO_CALL, StorageScanner.AUDIO_RECORDING, StorageScanner.AUDIO_TONE)) {
          RecordArt(Modifier.fillMaxSize())
        } else Icon(
          when (file.groupTag) {
            StorageScanner.AUDIO_CALL -> Icons.Default.Call
            StorageScanner.AUDIO_RECORDING -> Icons.Default.Mic
            StorageScanner.AUDIO_TONE -> Icons.Default.NotificationsActive
            else -> Icons.Default.MusicNote
          },
          contentDescription = null, tint = scheme.onPrimaryContainer
        )
      }
      if (file.isSelected) Box(tile.background(scheme.tertiary.copy(alpha = 0.75f)), contentAlignment = Alignment.Center) {
        Icon(Icons.Default.Check, "Selected", tint = scheme.onTertiary)
      }
    }
    Spacer(Modifier.width(12.dp))
    Column(Modifier.weight(1f)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        if (playing) { Icon(Icons.Default.GraphicEq, "Playing", Modifier.size(14.dp), tint = scheme.primary); Spacer(Modifier.width(4.dp)) }
        Text(
          file.songTitle, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
          color = if (playing) scheme.primary else scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
      }
      Text(
        listOf(file.songArtist, file.duration).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { file.fileSize },
        fontSize = 11.sp, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
      )
      if (!badge.isNullOrBlank()) Text(badge, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = scheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (selecting) CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
      // Same 36 dp as the ⋮ button, so rows keep their height while selecting.
      Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
        Checkbox(checked = file.isSelected, onCheckedChange = { onClick() }, colors = CheckboxDefaults.colors(checkedColor = scheme.tertiary))
      }
    }
    else SongActions(file, playlist, quietHeart = true)
  }
}

/** One small "N suggestions" line in place of the cover and file-name cards; tap to open them. */
@Composable
private fun SuggestionsRow(allAudio: List<FileItem>, onRenamed: (Map<String, String>) -> Unit) {
  val context = LocalContext.current
  val store = com.storiq.app.data.audio.AlbumArtStore
  val fix by store.fix.collectAsStateWithLifecycle()
  val running = fix?.running == true
  val needing by produceState<List<FileItem>?>(null, allAudio.size, running) {
    if (!running) value = withContext(Dispatchers.IO) { store.needingCovers(context, allAudio) }
  }
  val messy = remember(allAudio) { SongNames.renamable(allAudio) }
  val covers = running || needing.orEmpty().isNotEmpty()
  val n = (if (messy.isNotEmpty()) 1 else 0) + (if (covers) 1 else 0)
  var expanded by rememberSaveable { mutableStateOf(false) }
  if (n == 0) return
  Column {
    Row(
      Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(horizontal = 16.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      Icon(Icons.Default.AutoAwesome, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
      Spacer(Modifier.width(8.dp))
      Text(
        if (running) "Finding covers… ${fix!!.done} of ${fix!!.total}" else if (n == 1) "1 suggestion for your music" else "$n suggestions for your music",
        fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f)
      )
      Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, if (expanded) "Hide" else "Show", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
    }
    if (expanded) Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      if (messy.isNotEmpty()) NameCleanupCard(messy, onRenamed)
      if (covers) CoverFixCard(allAudio, if (running) null else needing)
    }
  }
}

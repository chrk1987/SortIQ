package com.storiq.app.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.storiq.app.data.FileItem
import com.storiq.app.data.Formatters
import com.storiq.app.data.StorageScanner
import com.storiq.app.data.audio.AudioHub
import com.storiq.app.data.audio.Loudness
import com.storiq.app.data.audio.MusicBackup
import com.storiq.app.data.audio.MusicLibrary
import com.storiq.app.data.audio.SmartVolume
import com.storiq.app.data.audio.songArtist
import com.storiq.app.data.audio.songTitle
import com.storiq.app.ui.components.AppSwitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The Audio tab's ⋮ → Music tools: which sheet is open. */
enum class MusicTool { EARLIER, OFFLINE_LYRICS, BACKUP }

@Composable
fun MusicToolSheet(tool: MusicTool, allAudio: List<FileItem>, onClose: () -> Unit) {
  @OptIn(ExperimentalMaterial3Api::class)
  ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 18.dp)) {
      when (tool) {
        MusicTool.EARLIER -> EarlierQueues(allAudio, onClose)
        MusicTool.OFFLINE_LYRICS -> OfflineLyrics(allAudio)
        MusicTool.BACKUP -> Backup(allAudio)
      }
    }
  }
}

@Composable
private fun SheetTitle(text: String, note: String) {
  Text(text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
  Text(note, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp, bottom = 10.dp))
}

// ============================================================== earlier lists

@Composable
private fun EarlierQueues(allAudio: List<FileItem>, onClose: () -> Unit) {
  val context = LocalContext.current
  var lists by remember { mutableStateOf(AudioHub.earlierQueues(context)) }
  val byId = remember(allAudio) { allAudio.associateBy { it.id } }
  SheetTitle("Earlier lists", "The last few lists you played before starting another. Tap one to carry on where it stopped.")
  if (lists.isEmpty()) {
    Text("None yet. When you start a different list, the one before it is kept here.", fontSize = 13.sp)
    return
  }
  LazyColumn(Modifier.heightIn(max = 420.dp)) {
    items(lists, key = { it.savedAt }) { q ->
      val files = q.ids.mapNotNull { byId[it] }
      val start = files.indexOfFirst { it.id == q.currentId }.coerceAtLeast(0)
      val song = files.getOrNull(start)
      Row(
        Modifier.fillMaxWidth().clickable(enabled = files.isNotEmpty()) {
          AudioHub.resumeQueue(context, files, start, if (song?.id == q.currentId) q.positionMs else 0L)
          onClose()
        }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        Icon(Icons.AutoMirrored.Filled.QueueMusic, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
          Text(
            if (song != null) "${song.songTitle} and ${files.size - 1} more" else "${q.ids.size} songs",
            fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis
          )
          Text(
            buildString {
              append("${files.size} songs")
              if (song != null && q.positionMs >= 1_000 && song.id == q.currentId) append(" · stopped at ${Formatters.duration(q.positionMs)}")
              append(" · ")
              append(android.text.format.DateUtils.getRelativeTimeSpanString(q.savedAt, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS))
              if (files.size < q.ids.size) append(" · ${q.ids.size - files.size} no longer on the phone")
            },
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
          )
        }
        IconButton(onClick = { AudioHub.forgetEarlierQueue(context, q); lists = AudioHub.earlierQueues(context) }) {
          Icon(Icons.Default.Close, "Forget this list", Modifier.size(18.dp))
        }
      }
    }
  }
}

// ============================================================== lyrics for offline

@Composable
private fun OfflineLyrics(allAudio: List<FileItem>) {
  val context = LocalContext.current
  LaunchedEffect(Unit) { MusicLibrary.init(context) }
  val favs by MusicLibrary.favourites.collectAsStateWithLifecycle()
  val lists by MusicLibrary.playlists.collectAsStateWithLifecycle()
  val progress by AudioHub.offlineLyrics.collectAsStateWithLifecycle()
  val byId = remember(allAudio) { allAudio.associateBy { it.id } }
  val songs = remember(favs, lists, byId) { (favs + lists.values.flatten()).distinct().mapNotNull { byId[it] } }
  SheetTitle(
    "Lyrics for offline",
    "Finds lyrics now for your favourites and playlist songs, so they show without internet later. Songs that already have lyrics are skipped."
  )
  Text("${songs.size} songs in favourites and playlists", fontSize = 13.sp)
  Spacer(Modifier.height(10.dp))
  val p = progress
  if (p != null) {
    LinearProgressIndicator(progress = { if (p.total == 0) 1f else p.done / p.total.toFloat() }, modifier = Modifier.fillMaxWidth())
    Text(
      when {
        p.offline -> "Stopped: no internet. ${p.found} found so far."
        p.finished -> "Done: lyrics found for ${p.found}, ${p.already} already had them, ${p.done - p.found - p.already} not found."
        else -> "${p.done} of ${p.total} · ${p.found} found"
      },
      fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp)
    )
    Spacer(Modifier.height(8.dp))
  }
  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    if (p != null && !p.finished) SmallChip("Stop", Icons.Default.Stop) { AudioHub.stopOfflineLyrics() }
    else SmallChip(if (p?.finished == true) "Check again" else "Get lyrics", Icons.Default.CloudDownload) {
      AudioHub.clearOfflineLyricsResult()
      if (songs.isEmpty()) Toast.makeText(context, "Add songs to favourites or a playlist first", Toast.LENGTH_SHORT).show()
      else AudioHub.saveLyricsForOffline(context, songs)
    }
  }
  Text(
    "Only each song's name, singer, film and length are sent to the free lyrics service (LRCLIB).",
    fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp)
  )
}

// ============================================================== backup

@Composable
private fun Backup(allAudio: List<FileItem>) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var busy by remember { mutableStateOf(false) }
  var message by remember { mutableStateOf<String?>(null) }
  var restored by remember { mutableStateOf(false) }
  val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
    if (uri == null) return@rememberLauncherForActivityResult
    busy = true
    scope.launch {
      val s = withContext(Dispatchers.IO) { runCatching { MusicBackup.export(context, uri, allAudio) }.getOrNull() }
      busy = false
      message = if (s == null) "Couldn't save the backup there. Try another place."
        else "Saved: ${s.favourites} favourites, ${s.playlists} playlists, lyrics for ${s.lyrics} songs and your sound settings."
    }
  }
  val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri == null) return@rememberLauncherForActivityResult
    busy = true
    scope.launch {
      val r = withContext(Dispatchers.IO) { runCatching { MusicBackup.restore(context, uri, allAudio) }.getOrNull() }
      busy = false
      if (r == null) message = "That file isn't a StorIQ music backup."
      else {
        restored = true
        message = "Restored ${r.summary.favourites} favourites, ${r.summary.playlists} playlists and lyrics for ${r.summary.lyrics} songs. " +
          "${r.matched} songs matched" + (if (r.missing > 0) ", ${r.missing} aren't on this phone." else ".") +
          " Restart StorIQ to use it."
      }
    }
  }
  SheetTitle(
    "Back up music data",
    "Favourites, playlists, play counts, saved lyrics and timing, song keys and your sound, LED and screen settings, in one file. " +
      "Keep it in Drive or Downloads; on a new phone, songs are matched by name and length."
  )
  Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    SmallChip("Back up", Icons.Default.Backup) {
      if (!busy) save.launch("StorIQ music backup ${java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())}.json")
    }
    SmallChip("Restore", Icons.Default.SettingsBackupRestore) { if (!busy) open.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) }
    if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
  }
  message?.let { Text(it, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp)) }
  if (restored) {
    Spacer(Modifier.height(8.dp))
    SmallChip("Restart StorIQ", Icons.Default.RestartAlt, selected = true) { MusicBackup.restartApp(context) }
  }
  Text(
    "Restoring replaces the music settings on this phone with the ones in the file. Songs themselves aren't in the backup.",
    fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp)
  )
}

// ============================================================== quiet songs (Audio tab)

/** Above the Quiet songs list: how many are measured, Measure all, and Auto volume. */
@Composable
internal fun QuietSongsNote(allAudio: List<FileItem>, quietCount: Int) {
  val context = LocalContext.current
  val levels by Loudness.levels.collectAsStateWithLifecycle()
  val scan by Loudness.scan.collectAsStateWithLifecycle()
  val auto by SmartVolume.autoLevel.collectAsStateWithLifecycle()
  val music = remember(allAudio) { allAudio.filter { it.groupTag == StorageScanner.AUDIO_MUSIC && it.durationMs >= 30_000 } }
  val measured = music.count { it.id in levels }
  val s = scan
  Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
    Text(
      when {
        measured < Loudness.MIN_MEASURED -> "Songs are measured as they play, or measure them all now. Then the ones recorded much quieter than the rest show here."
        quietCount == 0 -> "No quiet songs: all $measured measured songs are within ${Loudness.QUIET_BELOW_DB.toInt()} dB of your usual level."
        else -> (if (quietCount == 1) "1 song is" else "$quietCount songs are") + " ${Loudness.QUIET_BELOW_DB.toInt()} dB or more quieter than your usual level, so you'd turn the volume up for " + (if (quietCount == 1) "it." else "them.")
      },
      fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Text("$measured of ${music.size} songs measured", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
    if (s != null && !s.finished) {
      LinearProgressIndicator(progress = { if (s.total == 0) 1f else s.done / s.total.toFloat() }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
      Text("Measuring ${s.done} of ${s.total}…", fontSize = 10.sp, modifier = Modifier.padding(top = 2.dp))
    }
    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
      if (s != null && !s.finished) SmallChip("Stop", Icons.Default.Stop) { Loudness.stopScan() }
      else if (measured < music.size) SmallChip("Measure all songs", Icons.Default.Speed) {
        val app = context.applicationContext
        kotlin.concurrent.thread(name = "StorIQ-loudness") { Loudness.measureAll(app, music) }
      }
      Spacer(Modifier.weight(1f))
      Text("Auto volume", fontSize = 12.sp)
      Spacer(Modifier.width(6.dp))
      AppSwitch(checked = auto, onCheckedChange = { SmartVolume.setAutoLevel(context, it) })
    }
    if (quietCount > 0) Text(
      if (auto) "Auto volume is on: these are brought up to your usual level as they play, from the first second."
      else "Turn on Auto volume to bring these up to your usual level as they play.",
      fontSize = 10.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp)
    )
  }
}

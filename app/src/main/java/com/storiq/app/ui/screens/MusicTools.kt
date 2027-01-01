package com.storiq.app.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import com.storiq.app.ui.i18n.Text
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
import com.storiq.app.data.audio.songAlbum
import com.storiq.app.ui.components.AppSwitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The Audio tab's ⋮ → Music tools: which sheet is open. */
enum class MusicTool { EARLIER, OFFLINE_LYRICS, BACKUP, ALARM, YEAR, DETAILS, SEND, TOGETHER }

@Composable
fun MusicToolSheet(tool: MusicTool, allAudio: List<FileItem>, onClose: () -> Unit) {
  @OptIn(ExperimentalMaterial3Api::class)
  ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 18.dp)) {
      when (tool) {
        MusicTool.EARLIER -> EarlierQueues(allAudio, onClose)
        MusicTool.OFFLINE_LYRICS -> OfflineLyrics(allAudio)
        MusicTool.BACKUP -> Backup(allAudio)
        MusicTool.ALARM -> AlarmSheet()
        MusicTool.YEAR -> YearSheet(allAudio)
        MusicTool.DETAILS -> DetailsSheet(allAudio)
        MusicTool.SEND -> SendSongsSheet(allAudio)
        MusicTool.TOGETHER -> ListenTogetherSheet(allAudio)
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
  // The whole library, little by little, on Wi-Fi.
  LaunchedEffect(Unit) { com.storiq.app.data.audio.LibraryLyrics.init(context) }
  val libOn by com.storiq.app.data.audio.LibraryLyrics.on.collectAsStateWithLifecycle()
  val libStatus by com.storiq.app.data.audio.LibraryLyrics.status.collectAsStateWithLifecycle()
  Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).padding(end = 8.dp)) {
      Text("All my songs, on Wi-Fi", fontSize = 13.sp)
      Text(
        libStatus?.let { "${it.have} of ${it.total} songs have lyrics. " }.orEmpty() +
          "Fetches up to 200 a day in the background, on Wi-Fi only, while the battery isn't low.",
        fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
      )
    }
    AppSwitch(checked = libOn, onCheckedChange = { com.storiq.app.data.audio.LibraryLyrics.setOn(context, it) })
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

// ============================================================== music alarm

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AlarmSheet() {
  val context = LocalContext.current
  LaunchedEffect(Unit) { com.storiq.app.data.audio.MusicAlarm.init(context); MusicLibrary.init(context) }
  val s by com.storiq.app.data.audio.MusicAlarm.settings.collectAsStateWithLifecycle()
  val lists by MusicLibrary.playlists.collectAsStateWithLifecycle()
  var allowed by remember { mutableStateOf(com.storiq.app.data.audio.MusicAlarm.canSchedule(context)) }
  val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
  DisposableEffect(lifecycle) {
    val o = androidx.lifecycle.LifecycleEventObserver { _, e ->
      if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        allowed = com.storiq.app.data.audio.MusicAlarm.canSchedule(context)
        if (allowed) com.storiq.app.data.audio.MusicAlarm.schedule(context)
      }
    }
    lifecycle.lifecycle.addObserver(o)
    onDispose { lifecycle.lifecycle.removeObserver(o) }
  }
  var picking by remember { mutableStateOf(false) }
  var listMenu by remember { mutableStateOf(false) }
  fun save(n: com.storiq.app.data.audio.MusicAlarm.AlarmSettings) = com.storiq.app.data.audio.MusicAlarm.save(context, n)
  val fmt = remember { java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT) }
  val time = remember(s.hour, s.minute) {
    fmt.format(java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, s.hour); set(java.util.Calendar.MINUTE, s.minute) }.time)
  }

  SheetTitle("Wake up to music", "Your songs start quiet and rise over half a minute. Stop or snooze from the notification.")
  Row(verticalAlignment = Alignment.CenterVertically) {
    Text(time, fontSize = 32.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { picking = true }.weight(1f))
    AppSwitch(checked = s.on, onCheckedChange = { save(s.copy(on = it)) })
  }
  val next = com.storiq.app.data.audio.MusicAlarm.nextRing(s)
  Text(
    if (next == null) "Off · tap the time to change it"
    else "Rings " + android.text.format.DateUtils.getRelativeTimeSpanString(next, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS),
    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
  )
  if (s.on && !allowed) {
    Spacer(Modifier.height(6.dp))
    Text("Android needs your OK for StorIQ to ring at an exact time.", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
    SmallChip("Allow alarms", Icons.Default.Alarm) { com.storiq.app.data.audio.MusicAlarm.askPermission(context) }
  }
  Spacer(Modifier.height(10.dp))
  Text("Repeat", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
  Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    val names = listOf("S", "M", "T", "W", "T", "F", "S")
    (1..7).forEach { d ->
      FilterChip(
        selected = d in s.days,
        onClick = { save(s.copy(days = if (d in s.days) s.days - d else s.days + d)) },
        label = { Text(names[d - 1], fontSize = 11.sp) },
        modifier = Modifier.height(32.dp)
      )
    }
  }
  Text(if (s.days.isEmpty()) "Once" else "Every selected day", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
  Spacer(Modifier.height(10.dp))
  Text("Play", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
  Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    SmallChip("Favourites", Icons.Default.Favorite, selected = s.source == com.storiq.app.data.audio.MusicAlarm.Source.FAVOURITES) { save(s.copy(source = com.storiq.app.data.audio.MusicAlarm.Source.FAVOURITES, target = "", targetLabel = "")) }
    Box {
      SmallChip(if (s.source == com.storiq.app.data.audio.MusicAlarm.Source.PLAYLIST) s.targetLabel else "A playlist", Icons.AutoMirrored.Filled.QueueMusic, selected = s.source == com.storiq.app.data.audio.MusicAlarm.Source.PLAYLIST) { listMenu = true }
      DropdownMenu(expanded = listMenu, onDismissRequest = { listMenu = false }) {
        if (lists.isEmpty()) DropdownMenuItem(text = { Text("No playlists yet", fontSize = 13.sp) }, onClick = { listMenu = false })
        lists.keys.forEach { n ->
          DropdownMenuItem(text = { Text(n, fontSize = 13.sp) }, onClick = { listMenu = false; save(s.copy(source = com.storiq.app.data.audio.MusicAlarm.Source.PLAYLIST, target = n, targetLabel = n)) })
        }
      }
    }
    SmallChip(if (s.source == com.storiq.app.data.audio.MusicAlarm.Source.SONG) s.targetLabel.take(18) else "Song playing now", Icons.Default.MusicNote, selected = s.source == com.storiq.app.data.audio.MusicAlarm.Source.SONG) {
      val song = AudioHub.currentSongItem()
      if (song == null) Toast.makeText(context, "Play the song first", Toast.LENGTH_SHORT).show()
      else save(s.copy(source = com.storiq.app.data.audio.MusicAlarm.Source.SONG, target = song.id, targetLabel = song.songTitle))
    }
  }
  Spacer(Modifier.height(10.dp))
  Text("Volume it rises to · ${(s.volume * 100).toInt()}%", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
  var vol by remember(s.volume) { mutableFloatStateOf(s.volume) }
  Slider(value = vol, onValueChange = { vol = it }, onValueChangeFinished = { save(s.copy(volume = vol)) }, valueRange = 0.2f..1f, modifier = Modifier.height(32.dp))
  Text("It plays through headphones if they're connected, otherwise the speaker.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

  if (picking) {
    val state = rememberTimePickerState(initialHour = s.hour, initialMinute = s.minute, is24Hour = android.text.format.DateFormat.is24HourFormat(context))
    AlertDialog(
      onDismissRequest = { picking = false },
      confirmButton = { TextButton(onClick = { picking = false; save(s.copy(hour = state.hour, minute = state.minute, on = true)) }) { Text("Set", maxLines = 1, softWrap = false) } },
      dismissButton = { TextButton(onClick = { picking = false }) { Text("Cancel", maxLines = 1, softWrap = false) } },
      text = { TimePicker(state = state) }
    )
  }
}

// ============================================================== year in music

@Composable
private fun YearSheet(allAudio: List<FileItem>) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  LaunchedEffect(Unit) { MusicLibrary.init(context) }
  val plays by MusicLibrary.plays.collectAsStateWithLifecycle()
  val r = remember(plays, allAudio) { com.storiq.app.data.audio.YearInMusic.build(allAudio, plays) }
  val year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
  SheetTitle("Your $year in music", "From the songs you played in StorIQ this year.")
  if (r == null) { Text("Play some songs and come back: your top songs, singers and films show up here.", fontSize = 13.sp); return }
  Column(Modifier.heightIn(max = 520.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      YearStat("${r.minutes / 60}h ${r.minutes % 60}m", "listening", Modifier.weight(1f))
      YearStat("${r.plays}", "plays", Modifier.weight(1f))
      YearStat("${r.songs}", "songs", Modifier.weight(1f))
    }
    Text(
      "You listen mostly in the ${com.storiq.app.data.audio.YearInMusic.partWord(r.dayPart)}. Plays count once a song has played half a minute.",
      fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp)
    )
    YearList("Top songs", r.topSongs.map { (f, n) -> f.songTitle to "$n plays" })
    YearList("Top singers", r.topSingers.map { it.name to "${it.plays} plays" })
    YearList("Top films & albums", r.topFilms.map { it.name to "${it.plays} plays" })
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      SmallChip("Share as picture", Icons.Default.Share, selected = true) {
        scope.launch {
          val uri = withContext(Dispatchers.IO) { com.storiq.app.data.audio.YearInMusic.card(context, r) }
          if (uri == null) Toast.makeText(context, "Couldn't make the picture", Toast.LENGTH_SHORT).show()
          else com.storiq.app.data.audio.LyricCard.share(context, uri)
        }
      }
      SmallChip("Play my top songs", Icons.Default.PlayArrow) { AudioHub.playQueue(context, r.topSongs.map { it.first }, 0) }
    }
  }
}

@Composable
private fun YearStat(value: String, label: String, modifier: Modifier) {
  Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primaryContainer, modifier = modifier) {
    Column(Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
      Text(value, fontSize = 18.sp, fontWeight = FontWeight.Bold)
      Text(label, fontSize = 11.sp)
    }
  }
}

@Composable
private fun YearList(title: String, rows: List<Pair<String, String>>) {
  if (rows.isEmpty()) return
  Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp, bottom = 2.dp))
  rows.forEachIndexed { i, (name, value) ->
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
      Text("${i + 1}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(22.dp))
      Text(name, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
      Text(value, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

// ============================================================== fill in song details

@Composable
private fun DetailsSheet(allAudio: List<FileItem>) {
  val context = LocalContext.current
  LaunchedEffect(Unit) { com.storiq.app.data.audio.SongTags.init(context) }
  val missing = remember(allAudio) { com.storiq.app.data.audio.SongDetailsFinder.missing(allAudio) }
  val p by com.storiq.app.data.audio.SongDetailsFinder.progress.collectAsStateWithLifecycle()
  var unticked by remember { mutableStateOf(setOf<String>()) }
  SheetTitle(
    "Fill in song details",
    "Finds the singer, film or album and year for songs saved without them. Only each song's name is sent (to iTunes search). Nothing changes until you apply."
  )
  Text("${missing.size} songs have no singer or album", fontSize = 13.sp)
  val pr = p
  if (pr == null || pr.finished && pr.found.isEmpty()) {
    if (pr != null) Text("No matches found for those songs.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
    Spacer(Modifier.height(8.dp))
    SmallChip(if (missing.size > 60) "Look up the first 60" else "Look up", Icons.Default.ManageSearch) {
      if (missing.isNotEmpty()) kotlin.concurrent.thread(name = "StorIQ-details") { com.storiq.app.data.audio.SongDetailsFinder.run(missing) }
    }
    return
  }
  if (!pr.finished) {
    LinearProgressIndicator(progress = { if (pr.total == 0) 1f else pr.done / pr.total.toFloat() }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
    Text("${pr.done} of ${pr.total} · ${pr.found.size} found", fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
  }
  LazyColumn(Modifier.heightIn(max = 340.dp).padding(top = 6.dp)) {
    items(pr.found, key = { it.song.id }) { sgg ->
      val on = sgg.song.id !in unticked
      Row(Modifier.fillMaxWidth().clickable { unticked = if (on) unticked + sgg.song.id else unticked - sgg.song.id }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = on, onCheckedChange = null, modifier = Modifier.size(32.dp))
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
          Text(sgg.song.songTitle, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
          Text("${sgg.artist} · ${sgg.album}" + (if (sgg.year.isNotBlank()) " · ${sgg.year}" else ""), fontSize = 11.sp, maxLines = 2, color = MaterialTheme.colorScheme.primary)
          Text("Now: " + listOf(sgg.song.songArtist, sgg.song.songAlbum).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "no details" }, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
      }
    }
  }
  Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    if (!pr.finished) SmallChip("Stop", Icons.Default.Stop) { com.storiq.app.data.audio.SongDetailsFinder.stop() }
    val chosen = pr.found.filter { it.song.id !in unticked }
    SmallChip("Apply ${chosen.size}", Icons.Default.Check, selected = true) {
      com.storiq.app.data.audio.SongDetailsFinder.apply(chosen)
      Toast.makeText(context, "Updated ${chosen.size} songs. Undo any from the song's ⋮ → Song details → Reset.", Toast.LENGTH_LONG).show()
      com.storiq.app.data.audio.SongDetailsFinder.clear()
    }
  }
}

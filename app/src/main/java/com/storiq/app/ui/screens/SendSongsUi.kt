package com.storiq.app.ui.screens

import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.storiq.app.data.FileItem
import com.storiq.app.data.Formatters
import com.storiq.app.data.audio.AudioHub
import com.storiq.app.data.audio.MusicLibrary
import com.storiq.app.data.audio.PartyQueue
import com.storiq.app.data.audio.SongShare
import com.storiq.app.data.audio.songArtist
import com.storiq.app.data.audio.songTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Send songs to another phone, fast: Quick Share (Android to Android, phone to phone over Wi-Fi
 * Direct, no network needed), or a Wi-Fi link any phone opens by scanning a QR code. Both are
 * many times faster than Bluetooth.
 */
@Composable
internal fun SendSongsSheet(allAudio: List<FileItem>) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val songs = remember(allAudio) { allAudio.filter { it.uri != null }.sortedBy { it.songTitle.lowercase() } }
  val favourites by MusicLibrary.favourites.collectAsStateWithLifecycle()
  val playlists by MusicLibrary.playlists.collectAsStateWithLifecycle()
  val queue by AudioHub.queue.collectAsStateWithLifecycle()
  var picked by remember { mutableStateOf(emptySet<String>()) }
  var query by remember { mutableStateOf("") }
  val share by SongShare.state.collectAsStateWithLifecycle()
  var noWifi by remember { mutableStateOf(false) }
  DisposableEffect(Unit) { onDispose { SongShare.stop() } }
  val chosen = songs.filter { it.id in picked }
  val bytes = chosen.sumOf { it.fileSizeBytes }

  Text("Send songs to a phone", fontSize = 15.sp, fontWeight = FontWeight.Bold)
  val s = share
  if (s != null) { WifiLinkPanel(s); return }
  Text(
    "Pick songs, then send them by Quick Share (Android phones, about 10–50× faster than Bluetooth) or by a Wi-Fi link any phone can open, even an iPhone. Lyrics go along. Receive works the same way in reverse.",
    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 6.dp)
  )
  // Quick picks
  Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    if (queue.isNotEmpty()) SmallChip("Playing list ${queue.size}", Icons.Default.QueueMusic) { picked = picked + queue.map { it.id } }
    if (favourites.isNotEmpty()) SmallChip("Favourites ${favourites.size}", Icons.Default.Favorite) { picked = picked + favourites.filter { id -> songs.any { it.id == id } } }
    playlists.forEach { (name, ids) -> SmallChip("$name ${ids.size}", Icons.Default.QueueMusic) { picked = picked + ids.filter { id -> songs.any { it.id == id } } } }
    if (picked.isNotEmpty()) SmallChip("Clear", Icons.Default.RadioButtonUnchecked) { picked = emptySet() }
  }
  OutlinedTextField(
    value = query, onValueChange = { query = it }, singleLine = true,
    placeholder = { Text("Search songs or singers", fontSize = 13.sp) },
    textStyle = MaterialTheme.typography.bodySmall,
    keyboardOptions = KeyboardOptions.Default,
    modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
  )
  val shown = remember(songs, query) {
    val q = query.trim().lowercase()
    if (q.isEmpty()) songs else songs.filter { it.songTitle.lowercase().contains(q) || it.songArtist.lowercase().contains(q) }
  }
  if (shown.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(
      if (query.isBlank()) "${shown.size} songs" else "${shown.size} found",
      fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f)
    )
    val allOn = shown.all { it.id in picked }
    SmallChip(if (allOn) "Select none" else if (query.isBlank()) "Select all" else "Select these", if (allOn) Icons.Default.RadioButtonUnchecked else Icons.Default.CheckCircle) {
      val ids = shown.map { it.id }
      picked = if (allOn) picked - ids.toSet() else picked + ids
    }
  }
  LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
    items(shown, key = { it.id }) { song ->
      val on = song.id in picked
      Row(Modifier.fillMaxWidth().clickable { picked = if (on) picked - song.id else picked + song.id }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (on) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked, null, Modifier.size(18.dp),
          tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
          Text(song.songTitle, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
          Text(listOf(song.songArtist, Formatters.size(song.fileSizeBytes)).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
      }
    }
  }
  if (noWifi) Text("Connect to Wi-Fi or turn on your hotspot first (the other phone joins it), then try again.", fontSize = 11.sp, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp))
  Text(
    if (chosen.isEmpty()) "Nothing picked yet" else "${chosen.size} songs · ${Formatters.size(bytes)} · " + estimate(bytes),
    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp)
  )
  Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Button(
      enabled = chosen.isNotEmpty(), shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f),
      onClick = {
        quickShare(context, chosen)
      }
    ) { Icon(Icons.Default.Share, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Quick Share", fontSize = 12.sp) }
    OutlinedButton(
      enabled = chosen.isNotEmpty(), shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f),
      onClick = {
        scope.launch {
          val st = withContext(Dispatchers.IO) { runCatching { SongShare.start(context, chosen) }.getOrNull() }
          noWifi = st == null
        }
      }
    ) { Icon(Icons.Default.Wifi, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Wi-Fi link", fontSize = 12.sp) }
  }
  OutlinedButton(
    shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
    onClick = {
      scope.launch {
        val st = withContext(Dispatchers.IO) { runCatching { SongShare.startReceiving(context) }.getOrNull() }
        noWifi = st == null
      }
    }
  ) { Icon(Icons.Default.Download, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Receive from another phone", fontSize = 12.sp) }
}

/**
 * The QR code and progress of a running Wi-Fi link, sending or receiving. Shared by Send songs and
 * by All Files (send any files).
 */
@Composable
internal fun WifiLinkPanel(s: SongShare.State) {
  val qr = remember(s.url) { PartyQueue.qr(s.url) }
  val what = if (s.onlySongs) "songs" else "files"
  Text(
    if (s.receiving) "On the other phone (same Wi-Fi, or joined to your hotspot) scan this with the camera, tap Choose files and pick what to send. Songs go to Music, photos to Pictures, videos to Movies, the rest to Download, each in StorIQ Received."
    else "On the other phone (same Wi-Fi, or joined to your hotspot) scan this with the camera and tap Download all, or Save on single $what. Keep this open until it finishes.",
    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
  )
  Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
    Image(qr.asImageBitmap(), contentDescription = if (s.receiving) "QR code to send files to this phone" else "QR code to download", modifier = Modifier.size(220.dp))
    Text(s.url, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
  }
  if (s.receiving) {
    Text(
      if (s.received == 0 && s.receivedBytes == 0L) "Waiting for files…" else "Received ${s.received} · ${Formatters.size(s.receivedBytes)}",
      fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp)
    )
    if (s.lastReceived.isNotBlank()) Text("Last: ${s.lastReceived}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
  } else {
    Text("${s.songs} $what · ${Formatters.size(s.bytes)}", fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
    if (s.sentBytes > 0) {
      LinearProgressIndicator(progress = { (s.sentBytes.toFloat() / s.bytes.coerceAtLeast(1)).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
      Text("Sent ${Formatters.size(s.sentBytes)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Text("If the Wi-Fi drops, single files carry on from where they stopped; the .zip starts again.", fontSize = 10.sp,
      color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
  }
  Spacer(Modifier.size(10.dp))
  OutlinedButton(onClick = { SongShare.stop() }, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
    Text(if (s.receiving) "Stop receiving" else "Stop sending", fontSize = 13.sp)
  }
}

/**
 * Send picked files (songs, photos, videos, anything) from any list with a selection: Quick Share
 * for Android phones, or the Wi-Fi link (QR) for any phone. The link stops when this closes.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun SendFilesSheet(files: List<FileItem>, onClose: () -> Unit) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val share by SongShare.state.collectAsStateWithLifecycle()
  var noWifi by remember { mutableStateOf(false) }
  DisposableEffect(Unit) { onDispose { SongShare.stop() } }
  val list = remember(files) { files.filter { it.uri != null } }
  val bytes = list.sumOf { it.fileSizeBytes }
  val what = when {
    list.all { it.mimeType.startsWith("audio/") } -> "songs"
    list.all { it.isImage } -> "photos"
    list.all { it.isVideo } -> "videos"
    else -> "files"
  }
  androidx.compose.material3.ModalBottomSheet(onDismissRequest = onClose, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 18.dp)) {
      Text("Send ${list.size} $what", fontSize = 15.sp, fontWeight = FontWeight.Bold)
      val s = share
      if (s != null && !s.receiving) { WifiLinkPanel(s); return@Column }
      Text(
        "${Formatters.size(bytes)} · ${estimate(bytes)}. Quick Share for Android phones, or a Wi-Fi link any phone can open, even an iPhone.",
        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
      )
      if (noWifi) Text("Connect to Wi-Fi or turn on your hotspot first (the other phone joins it), then try again.", fontSize = 11.sp,
        color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 6.dp))
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(enabled = list.isNotEmpty(), shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f), onClick = { quickShare(context, list) }) {
          Icon(Icons.Default.Share, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Quick Share", fontSize = 12.sp)
        }
        OutlinedButton(
          enabled = list.isNotEmpty(), shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f),
          onClick = { scope.launch { noWifi = withContext(Dispatchers.IO) { runCatching { SongShare.start(context, list) }.getOrNull() } == null } }
        ) { Icon(Icons.Default.Wifi, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Wi-Fi link", fontSize = 12.sp) }
      }
    }
  }
}

/** Android's share sheet with every picked file: choose Quick Share (Nearby Share) for phone to phone. */
internal fun quickShare(context: android.content.Context, files: List<FileItem>) {
  val uris = ArrayList(files.mapNotNull { it.uri }.filter { it.scheme == "content" })
  if (uris.isEmpty()) return
  val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
    type = when {
      files.all { it.mimeType.startsWith("audio/") } -> "audio/*"
      files.all { it.isImage } -> "image/*"
      files.all { it.isVideo } -> "video/*"
      else -> "*/*"
    }
    putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
  }
  context.startActivity(Intent.createChooser(send, "Send with Quick Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/**
 * Listen together: other phones on the same Wi-Fi play what this phone plays, in step. Keeps
 * running when the sheet closes (so you can pick songs); stop it here, or it ends after 4 hours.
 */
@Composable
internal fun ListenTogetherSheet() {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val st by com.storiq.app.data.audio.ListenTogether.state.collectAsStateWithLifecycle()
  var noWifi by remember { mutableStateOf(false) }
  Text("Listen together", fontSize = 15.sp, fontWeight = FontWeight.Bold)
  Text(
    "Other phones on your Wi-Fi (or joined to your hotspot) play the same song at the same moment, so the room sounds fuller. They scan the code with the camera and tap Join: no app needed, even an iPhone. Pause, skip or seek here and they follow.",
    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
  )
  val s = st
  if (s == null) {
    if (noWifi) Text("Connect to Wi-Fi or turn on your hotspot first, then try again.", fontSize = 11.sp, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 6.dp))
    Button(
      shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth(),
      onClick = { scope.launch { noWifi = withContext(Dispatchers.IO) { runCatching { com.storiq.app.data.audio.ListenTogether.start(context) }.getOrNull() } == null } }
    ) { Icon(Icons.Default.Wifi, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Start", fontSize = 12.sp) }
    return
  }
  val qr = remember(s.url) { PartyQueue.qr(s.url) }
  Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
    Image(qr.asImageBitmap(), contentDescription = "QR code to listen together", modifier = Modifier.size(220.dp))
    Text(s.url, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
  }
  Text(
    when (s.listeners) { 0 -> "No one listening yet"; 1 -> "1 phone listening"; else -> "${s.listeners} phones listening" },
    fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp)
  )
  Text(
    "Each phone's speaker has its own small delay: if one sounds behind, tap Ahead on it. Bluetooth speakers add more delay than phone speakers. It stays on when you close this.",
    fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp)
  )
  Spacer(Modifier.size(10.dp))
  OutlinedButton(onClick = { com.storiq.app.data.audio.ListenTogether.stop() }, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
    Text("Stop", fontSize = 13.sp)
  }
}

/** Rough time over Wi-Fi (about 8 MB/s) against Bluetooth (about 0.2 MB/s). */
internal fun estimate(bytes: Long): String {
  fun t(sec: Long) = when { sec < 60 -> "${sec.coerceAtLeast(1)} s"; sec < 3600 -> "${sec / 60} min"; else -> "${sec / 3600} h ${sec % 3600 / 60} min" }
  return "about ${t(bytes / (8L * 1024 * 1024))} over Wi-Fi (Bluetooth: ${t(bytes / (200L * 1024))})"
}

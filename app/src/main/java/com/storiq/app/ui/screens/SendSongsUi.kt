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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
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
  if (s != null) {
    val qr = remember(s.url) { PartyQueue.qr(s.url) }
    Text(
      "On the other phone (same Wi-Fi, or joined to your hotspot) scan this with the camera and tap Download all. Keep this open until it finishes.",
      fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
    )
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
      Image(qr.asImageBitmap(), contentDescription = "QR code to download the songs", modifier = Modifier.size(220.dp))
      Text(s.url, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
    }
    Text("${s.songs} songs · ${Formatters.size(s.bytes)}", fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
    if (s.sentBytes > 0) {
      LinearProgressIndicator(progress = { (s.sentBytes.toFloat() / s.bytes.coerceAtLeast(1)).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
      Text("Sent ${Formatters.size(s.sentBytes)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Spacer(Modifier.size(10.dp))
    OutlinedButton(onClick = { SongShare.stop() }, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) { Text("Stop sending", fontSize = 13.sp) }
    return
  }
  Text(
    "Pick songs, then send them by Quick Share (Android phones, about 10–50× faster than Bluetooth) or by a Wi-Fi link any phone can open, even an iPhone. Lyrics go along.",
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
        // Android's share sheet: pick Quick Share (Nearby Share) for phone to phone.
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
          type = "audio/*"
          putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(chosen.mapNotNull { it.uri }))
          addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Send with Quick Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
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
}

/** Rough time over Wi-Fi (about 8 MB/s) against Bluetooth (about 0.2 MB/s). */
internal fun estimate(bytes: Long): String {
  fun t(sec: Long) = when { sec < 60 -> "${sec.coerceAtLeast(1)} s"; sec < 3600 -> "${sec / 60} min"; else -> "${sec / 3600} h ${sec % 3600 / 60} min" }
  return "about ${t(bytes / (8L * 1024 * 1024))} over Wi-Fi (Bluetooth: ${t(bytes / (200L * 1024))})"
}

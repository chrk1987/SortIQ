package com.storiq.app.ui.screens

import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.filled.QrCodeScanner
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
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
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
import com.storiq.app.ui.i18n.Text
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
  var history by remember { mutableStateOf(false) }
  if (history) TransferHistoryDialog(onDismiss = { history = false })
  DisposableEffect(Unit) { onDispose { SongShare.stop() } }
  val chosen = songs.filter { it.id in picked }
  val bytes = chosen.sumOf { it.fileSizeBytes }

  val move by com.storiq.app.data.audio.PhoneMove.state.collectAsStateWithLifecycle()
  var scanning by remember { mutableStateOf(false) }
  if (scanning) QrScanDialog(
    title = "Scan the new phone's code",
    note = "On the new phone open StorIQ → Music ⋮ → Send songs to a phone → Receive, and scan the code it shows. Both phones on the same Wi-Fi (or the new phone on this one's hotspot).",
    onResult = { link ->
      scanning = false
      if (com.storiq.app.data.audio.PhoneMove.parse(link) == null) android.widget.Toast.makeText(context, "That isn't a StorIQ receive code", android.widget.Toast.LENGTH_LONG).show()
      else scope.launch(Dispatchers.IO) { com.storiq.app.data.audio.PhoneMove.send(context, link, songs) }
    },
    onDismiss = { scanning = false }
  )
  // Title, with the transfer history on the right.
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Text("Send songs to a phone", fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
    androidx.compose.material3.IconButton(onClick = { history = true }, modifier = Modifier.size(36.dp)) {
      Icon(Icons.Default.History, contentDescription = "Transfer history", modifier = Modifier.size(20.dp))
    }
  }
  move?.let { m -> PhoneMovePanel(m); return }
  val s = share
  if (s != null) { WifiLinkPanel(s, allAudio); return }

  // Send · Receive · New phone
  var tab by rememberSaveable { mutableIntStateOf(0) }
  Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 2.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    SmallChip("Send", Icons.Default.Send, selected = tab == 0) { tab = 0 }
    SmallChip("Receive", Icons.Default.Download, selected = tab == 1) { tab = 1 }
    SmallChip("New phone", Icons.Default.PhoneAndroid, selected = tab == 2) { tab = 2 }
  }
  if (noWifi) Text("Connect to Wi-Fi or turn on your hotspot first (the other phone joins it), then try again.", fontSize = 11.sp,
    color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 6.dp))

  when (tab) {
    1 -> {
      Note("Get songs or any files from another phone over Wi-Fi. It scans a QR code here; no app needed on the other phone. Songs go to Music, photos to Pictures, videos to Movies, the rest to Download.")
      Spacer(Modifier.height(10.dp))
      Button(
        shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth().height(44.dp),
        onClick = {
          scope.launch {
            val st = withContext(Dispatchers.IO) { runCatching { SongShare.startReceiving(context) }.getOrNull() }
            noWifi = st == null
          }
        }
      ) { Icon(Icons.Default.Download, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Start receiving", fontSize = 13.sp, maxLines = 1, softWrap = false) }
    }
    2 -> {
      Note("Moves all ${songs.size} songs (${Formatters.size(songs.sumOf { it.fileSizeBytes })}) with their lyrics, playlists, favourites and settings to StorIQ on the new phone. Songs it already has are skipped.")
      Note("On the new phone: Send songs to a phone → Receive → Start receiving. Then scan its code here.")
      Spacer(Modifier.height(10.dp))
      Button(
        enabled = songs.isNotEmpty(), shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth().height(44.dp),
        onClick = { scanning = true }
      ) { Icon(Icons.Default.QrCodeScanner, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Scan the new phone's code", fontSize = 13.sp) }
    }
    else -> {
      SearchField(query, { query = it }, "Search songs or singers")
      // Quick picks: the playing list, favourites, playlists and folders, in one row.
      val folders = remember(songs) { songs.groupBy { songFolder(it) }.filterKeys { it.isNotBlank() }.toList().sortedByDescending { it.second.size } }
      val known = remember(songs) { songs.map { it.id }.toHashSet() }
      Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        @Composable
        fun group(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, ids: List<String>) {
          val mine = ids.filter { it in known }
          if (mine.isEmpty()) return
          val on = mine.all { it in picked }
          SmallChip("$label ${mine.size}", icon, selected = on) { picked = if (on) picked - mine.toSet() else picked + mine }
        }
        group("Playing", Icons.Default.QueueMusic, queue.map { it.id })
        group("Favourites", Icons.Default.Favorite, favourites.toList())
        playlists.forEach { (name, ids) -> group(name, Icons.Default.QueueMusic, ids) }
        if (folders.size > 1) folders.forEach { (name, list) -> group(name, Icons.Default.Folder, list.map { it.id }) }
      }
      val shown = remember(songs, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) songs else songs.filter { it.songTitle.lowercase().contains(q) || it.songArtist.lowercase().contains(q) }
      }
      Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
          if (query.isBlank()) "${shown.size} songs" else "${shown.size} found",
          fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f)
        )
        if (picked.isNotEmpty()) TextButton(onClick = { picked = emptySet() }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp), modifier = Modifier.height(32.dp)) {
          Text("Clear", fontSize = 11.sp, maxLines = 1, softWrap = false)
        }
        if (shown.isNotEmpty()) {
          val allOn = shown.all { it.id in picked }
          TextButton(
            onClick = { val ids = shown.map { it.id }; picked = if (allOn) picked - ids.toSet() else picked + ids },
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp), modifier = Modifier.height(32.dp)
          ) { Text(if (allOn) "Select none" else if (query.isBlank()) "Select all" else "Select these", fontSize = 11.sp) }
        }
      }
      if (shown.isEmpty()) Text(if (songs.isEmpty()) "No songs on this phone yet." else "No songs match.", fontSize = 13.sp, modifier = Modifier.padding(vertical = 16.dp))
      LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
        items(shown, key = { it.id }) { song ->
          val on = song.id in picked
          Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { picked = if (on) picked - song.id else picked + song.id }
              .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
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
      HorizontalDivider(Modifier.padding(top = 4.dp))
      Text(
        if (chosen.isEmpty()) "Tap songs to pick them" else "${chosen.size} songs · ${Formatters.size(bytes)} · " + estimate(bytes),
        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 6.dp)
      )
      Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
          enabled = chosen.isNotEmpty(), shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f).height(44.dp),
          contentPadding = PaddingValues(horizontal = 8.dp),
          onClick = { quickShare(context, chosen) }
        ) { Icon(Icons.Default.Share, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Quick Share", fontSize = 12.sp, maxLines = 1) }
        OutlinedButton(
          enabled = chosen.isNotEmpty(), shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f).height(44.dp),
          contentPadding = PaddingValues(horizontal = 8.dp),
          onClick = {
            scope.launch {
              val st = withContext(Dispatchers.IO) { runCatching { SongShare.start(context, chosen) }.getOrNull() }
              noWifi = st == null
            }
          }
        ) { Icon(Icons.Default.Wifi, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Wi-Fi link", fontSize = 12.sp, maxLines = 1) }
      }
      Note("Quick Share: Android phones, 10–50× faster than Bluetooth. Wi-Fi link: any phone, even an iPhone. Lyrics go along.")
    }
  }
}

@Composable
private fun Note(text: String) = Text(text, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))

/** Progress of moving everything to a new phone. */
@Composable
private fun PhoneMovePanel(m: com.storiq.app.data.audio.PhoneMove.Progress) {
  Text(if (m.finished) (if (m.error == null) "All sent to the new phone" else "Moving stopped") else "Moving to the new phone…",
    fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
  LinearProgressIndicator(
    progress = { if (m.totalBytes > 0) (m.bytes.toFloat() / m.totalBytes).coerceIn(0f, 1f) else (m.done.toFloat() / m.total.coerceAtLeast(1)) },
    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
  )
  Text("${m.done} of ${m.total} · ${Formatters.size(m.bytes)} of ${Formatters.size(m.totalBytes)}" +
    (if (m.skipped > 0) " · ${m.skipped} already there" else "") + (if (m.failed > 0) " · ${m.failed} not sent" else ""),
    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
  if (m.current.isNotBlank()) Text(m.current, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
  m.error?.let { Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp)) }
  if (m.finished && m.error == null) Text("On the new phone tap Restore playlists, favourites and settings.", fontSize = 11.sp,
    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
  Spacer(Modifier.size(10.dp))
  OutlinedButton(
    onClick = { if (m.finished) com.storiq.app.data.audio.PhoneMove.clear() else com.storiq.app.data.audio.PhoneMove.stop() },
    shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()
  ) { Text(if (m.finished) "Done" else "Stop", fontSize = 13.sp) }
}

/**
 * The QR code and progress of a running Wi-Fi link, sending or receiving. Shared by Send songs and
 * by All Files (send any files).
 */
@Composable
internal fun WifiLinkPanel(s: SongShare.State, allAudio: List<FileItem> = emptyList()) {
  val qr = remember(s.qrUrl) { PartyQueue.qr(s.qrUrl) }
  val what = if (s.onlySongs) "songs" else "files"
  Text(
    if (s.receiving) "Moving from an old phone with StorIQ? On it open Send songs to a phone → New phone and scan this. Any other phone: scan this with the camera, tap Choose files and pick what to send. Songs go to Music, photos to Pictures, videos to Movies, the rest to Download, each in StorIQ Received."
    else "On the other phone (same Wi-Fi, or joined to your hotspot) scan this with the camera and tap Download all, or Save on single $what. Keep this open until it finishes.",
    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
  )
  val context = LocalContext.current
  val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
  Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
    // Always on white, so cameras find it in the dark theme too.
    androidx.compose.material3.Surface(color = androidx.compose.ui.graphics.Color.White, shape = RoundedCornerShape(12.dp)) {
      Image(qr.asImageBitmap(), contentDescription = if (s.receiving) "QR code to send files to this phone" else "QR code to download",
        modifier = Modifier.padding(6.dp).size(220.dp))
    }
    Text("Camera not opening it? Type this in the other phone's browser:", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(top = 8.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    androidx.compose.foundation.text.selection.SelectionContainer {
      Text(s.url, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 2.dp))
    }
    if (s.pin.isNotEmpty()) PinNote(s.pin)
    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      SmallChip("Copy link", Icons.Default.ContentCopy) {
        clipboard.setText(androidx.compose.ui.text.AnnotatedString(s.url))
        android.widget.Toast.makeText(context, "Link copied", android.widget.Toast.LENGTH_SHORT).show()
      }
      SmallChip("Send link", Icons.Default.Share) {
        runCatching {
          context.startActivity(android.content.Intent.createChooser(
            android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, s.url), "Send the link"
          ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }
      }
    }
  }
  if (s.receiving) {
    Text(
      if (s.received == 0 && s.receivedBytes == 0L) "Waiting for files…" else "Received ${s.received} · ${Formatters.size(s.receivedBytes)}",
      fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp)
    )
    if (s.skipped > 0) Text("${s.skipped} skipped: already on this phone", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    RestoreReceived(s.backupWaiting, allAudio)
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
  // Photos: send copies without where they were taken (on unless turned off).
  val photos = list.count { it.isImage }
  val prefs = remember { context.getSharedPreferences("storiq_send", android.content.Context.MODE_PRIVATE) }
  var noPlace by remember { mutableStateOf(prefs.getBoolean("no_place", true)) }
  // HEIC photos as JPG, so any phone or computer opens them (on unless turned off).
  val heics = list.count { com.storiq.app.data.PhotoPrivacy.isHeic(it) }
  var asJpg by remember { mutableStateOf(prefs.getBoolean("heic_as_jpg", true)) }
  var preparing by remember { mutableStateOf<String?>(null) }
  fun ready(then: (List<FileItem>) -> Unit) {
    if (!com.storiq.app.data.PhotoPrivacy.needsCopies(list, noPlace, asJpg)) { then(list); return }
    preparing = "Getting $photos photos ready…"
    scope.launch {
      val out = withContext(Dispatchers.IO) {
        com.storiq.app.data.PhotoPrivacy.clear(context)
        com.storiq.app.data.PhotoPrivacy.forSending(context, list, noPlace, asJpg) { d, n -> preparing = "Getting photos ready: $d of $n" }
      }
      preparing = null
      then(out)
    }
  }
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
      if (photos > 0) Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
          Text("Remove photo location", fontSize = 13.sp)
          Text("Sends copies without where they were taken. Your photos stay as they are.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        com.storiq.app.ui.components.AppSwitch(checked = noPlace, onCheckedChange = { on -> noPlace = on; prefs.edit().putBoolean("no_place", on).apply() })
      }
      if (heics > 0) Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
          Text("Send HEIC photos as JPG", fontSize = 13.sp)
          Text("$heics ${if (heics == 1) "photo is" else "photos are"} HEIC, which some phones and computers can't open.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        com.storiq.app.ui.components.AppSwitch(checked = asJpg, onCheckedChange = { on -> asJpg = on; prefs.edit().putBoolean("heic_as_jpg", on).apply() })
      }
      preparing?.let { Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 6.dp)) }
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(enabled = list.isNotEmpty() && preparing == null, shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f), onClick = { ready { quickShare(context, it) } }) {
          Icon(Icons.Default.Share, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Quick Share", fontSize = 12.sp, maxLines = 1, softWrap = false)
        }
        OutlinedButton(
          enabled = list.isNotEmpty() && preparing == null, shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f),
          onClick = { ready { send -> scope.launch { noWifi = withContext(Dispatchers.IO) { runCatching { SongShare.start(context, send) }.getOrNull() } == null } } }
        ) { Icon(Icons.Default.Wifi, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Wi-Fi link", fontSize = 12.sp, maxLines = 1, softWrap = false) }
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
    // Every file attached, so the app picked can read StorIQ's own copies too (photos without location).
    clipData = android.content.ClipData.newRawUri("", uris[0]).apply { uris.drop(1).forEach { addItem(android.content.ClipData.Item(it)) } }
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
  }
  context.startActivity(Intent.createChooser(send, "Send with Quick Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
  com.storiq.app.data.audio.TransferLog.add(context, com.storiq.app.data.audio.TransferLog.Entry(
    System.currentTimeMillis(), true, if (files.size == 1) files[0].title else "${files.size} files by Quick Share", files.sumOf { it.fileSizeBytes },
    if (files.size == 1) files[0].uri?.toString().orEmpty() else "", if (files.size == 1) files[0].mimeType else ""
  ))
}

/** The folder a song is in (its own folder name). */
internal fun songFolder(f: FileItem): String =
  f.folder.ifBlank { f.filePath?.substringBeforeLast('/', "")?.substringAfterLast('/').orEmpty() }

/** What was sent and received, newest first. Received files open from here. */
@Composable
internal fun TransferHistoryDialog(onDismiss: () -> Unit) {
  val context = LocalContext.current
  var list by remember { mutableStateOf(com.storiq.app.data.audio.TransferLog.all(context)) }
  val fmt = remember { java.text.SimpleDateFormat("d MMM, h:mm a", java.util.Locale.getDefault()) }
  androidx.compose.material3.AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Sent and received", fontSize = 15.sp, fontWeight = FontWeight.Bold) },
    text = {
      if (list.isEmpty()) Text("Nothing yet. Files you send or receive show here.", fontSize = 13.sp)
      else LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
        items(list.size) { i ->
          val e = list[i]
          val canOpen = !e.sent && e.uri.isNotBlank()
          Row(
            Modifier.fillMaxWidth().clickable(enabled = canOpen) {
              runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(android.net.Uri.parse(e.uri), e.mime.ifBlank { "*/*" })
                  .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
              }
            }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Icon(if (e.sent) Icons.Default.Send else Icons.Default.Download, null, Modifier.size(16.dp),
              tint = if (e.sent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
              Text(e.name, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
              Text("${if (e.sent) "Sent" else "Received"} · ${fmt.format(java.util.Date(e.at))}${if (e.bytes > 0) " · " + Formatters.size(e.bytes) else ""}",
                fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (canOpen) Text("Open", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
          }
        }
      }
    },
    confirmButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Close", maxLines = 1, softWrap = false) } },
    dismissButton = {
      if (list.isNotEmpty()) androidx.compose.material3.TextButton(onClick = { com.storiq.app.data.audio.TransferLog.clear(context); list = emptyList() }) { Text("Clear", maxLines = 1, softWrap = false) }
    }
  )
}

/**
 * Listen together: other phones on the same Wi-Fi play what this phone plays, in step. Keeps
 * running when the sheet closes (so you can pick songs); stop it here, or it ends after 4 hours.
 */
@Composable
internal fun ListenTogetherSheet(allAudio: List<FileItem>) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val st by com.storiq.app.data.audio.ListenTogether.state.collectAsStateWithLifecycle()
  var noWifi by remember { mutableStateOf(false) }
  Text("Listen together", fontSize = 15.sp, fontWeight = FontWeight.Bold)
  Text(
    "Other phones on your Wi-Fi (or joined to your hotspot) play the same song at the same moment, so the room sounds fuller. They scan the code with the camera and tap Join: no app needed, even an iPhone. Pause, skip or seek here and they follow. They see the lyrics scroll and can ask for songs from your library.",
    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
  )
  val s = st
  if (s == null) {
    if (noWifi) Text("Connect to Wi-Fi or turn on your hotspot first, then try again.", fontSize = 11.sp, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 6.dp))
    Button(
      shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth(),
      onClick = { scope.launch { noWifi = withContext(Dispatchers.IO) { runCatching { com.storiq.app.data.audio.ListenTogether.start(context, allAudio) }.getOrNull() } == null } }
    ) { Icon(Icons.Default.Wifi, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Start", fontSize = 12.sp, maxLines = 1, softWrap = false) }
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
  Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Text("Add their requests without asking", fontSize = 13.sp, modifier = Modifier.weight(1f))
    com.storiq.app.ui.components.AppSwitch(checked = s.autoAdd, onCheckedChange = { on -> com.storiq.app.data.audio.ListenTogether.setAutoAdd(on) })
  }
  if (s.requests.isNotEmpty()) {
    Text("Asked for", fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
    s.requests.forEach { r ->
      Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
          Text(r.song.songTitle, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
          Text(listOf(r.song.songArtist, r.from).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        SmallChip("Play next", Icons.Default.CheckCircle) { com.storiq.app.data.audio.ListenTogether.approve(context, r) }
        Spacer(Modifier.width(6.dp))
        SmallChip("No", Icons.Default.Close) { com.storiq.app.data.audio.ListenTogether.decline(r) }
      }
    }
  }
  Text(
    "Each phone's speaker has its own small delay: if one sounds behind, tap Ahead on it. Bluetooth speakers add more delay than phone speakers. It stays on when you close this.",
    fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp)
  )
  Spacer(Modifier.size(10.dp))
  OutlinedButton(onClick = { com.storiq.app.data.audio.ListenTogether.stop() }, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
    Text("Stop", fontSize = 13.sp, maxLines = 1, softWrap = false)
  }
}

/** Rough time over Wi-Fi (about 8 MB/s) against Bluetooth (about 0.2 MB/s). */
internal fun estimate(bytes: Long): String {
  fun t(sec: Long) = when { sec < 60 -> "${sec.coerceAtLeast(1)} s"; sec < 3600 -> "${sec / 60} min"; else -> "${sec / 3600} h ${sec % 3600 / 60} min" }
  return "about ${t(bytes / (8L * 1024 * 1024))} over Wi-Fi (Bluetooth: ${t(bytes / (200L * 1024))})"
}

/**
 * The words in a photo or PDF, read on the phone, ready to select and copy. Phone numbers, emails
 * and links found are shown as chips: tap one to copy just that.
 */
@Composable
internal fun CopyTextDialog(item: FileItem, onDismiss: () -> Unit) {
  val context = LocalContext.current
  val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
  var text by remember(item.id) { mutableStateOf<String?>(null) }
  var page by remember(item.id) { mutableStateOf("") }
  val voice = remember(item.id) { com.storiq.app.data.VoiceText.canRead(item) }
  val prefs = remember { context.getSharedPreferences("storiq_voice_text", android.content.Context.MODE_PRIVATE) }
  var lang by remember { mutableStateOf(prefs.getString("lang", "en-IN") ?: "en-IN") }
  var problem by remember(item.id) { mutableStateOf<String?>(null) }
  LaunchedEffect(item.id, lang) {
    text = null; problem = null
    if (voice && android.os.Build.VERSION.SDK_INT >= 33) {
      page = "listening to the note"
      when (val r = com.storiq.app.data.VoiceText.transcribe(context, item, lang)) {
        is com.storiq.app.data.VoiceText.Result.Text -> text = r.text
        is com.storiq.app.data.VoiceText.Result.Failed -> { problem = r.why; text = "" }
      }
      return@LaunchedEffect
    }
    text = withContext(Dispatchers.Default) {
      runCatching { com.storiq.app.data.TextReader.read(context, item) { p, n -> page = "page $p of $n" } }.getOrDefault("")
    }
  }
  fun copy(s: String, what: String) {
    clipboard.setText(androidx.compose.ui.text.AnnotatedString(s))
    android.widget.Toast.makeText(context, "$what copied", android.widget.Toast.LENGTH_SHORT).show()
  }
  FullScreenDialog(onDismissRequest = onDismiss) {
    androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
      Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 18.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          androidx.compose.material3.IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Close") }
          Column(Modifier.weight(1f)) {
            Text(if (voice) "Words in this voice note" else "Text in this file", fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(item.title, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
          val t = text
          if (!t.isNullOrBlank()) androidx.compose.material3.TextButton(onClick = { copy(t, "All the text") }) { Text("Copy all", fontSize = 12.sp, maxLines = 1, softWrap = false) }
        }
        if (voice) Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          com.storiq.app.data.VoiceText.LANGUAGES.forEach { (label, tag) ->
            SmallChip(label, Icons.Default.Translate, selected = lang == tag) { if (text != null) { lang = tag; prefs.edit().putString("lang", tag).apply() } }
          }
        }
        val t = text
        when {
          t == null -> {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
            Text("Reading the words${if (page.isNotBlank()) ", $page" else ""}…", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
          }
          t.isBlank() -> Text(problem ?: if (voice) "No words heard. If the note is in another language, pick it above." else "No words found in this file.", fontSize = 13.sp, modifier = Modifier.padding(top = 16.dp))
          else -> {
            val bits = remember(t) { com.storiq.app.data.TextReader.findBits(t) }
            if (bits.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              bits.forEach { b -> SmallChip(b, Icons.Default.ContentCopy) { copy(b, b) } }
            }
            Text("Hold on the text to select part of it.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            androidx.compose.foundation.text.selection.SelectionContainer {
              Text(t, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 8.dp))
            }
          }
        }
      }
    }
  }
}


/** Playlists, favourites and settings that came from the old phone: put them in place, then restart. */
@Composable
private fun RestoreReceived(arrived: Boolean, allAudio: List<FileItem>) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var restored by remember { mutableStateOf<String?>(null) }
  val file = remember(arrived, restored) { SongShare.receivedBackup(context) }
  if (restored != null) {
    Text(restored!!, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
    SmallChip("Restart StorIQ", Icons.Default.RestartAlt, selected = true) { com.storiq.app.data.audio.MusicBackup.restartApp(context) }
    return
  }
  if (file == null) return
  Button(
    shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    onClick = {
      scope.launch {
        val r = withContext(Dispatchers.IO) { runCatching { com.storiq.app.data.audio.MusicBackup.restore(context, android.net.Uri.fromFile(file), allAudio) }.getOrNull() }
        restored = if (r == null) "Couldn't read the settings from the old phone." else {
          file.delete()
          "Restored ${r.summary.playlists} playlists, ${r.summary.favourites} favourites and ${r.summary.lyrics} lyrics for ${r.matched} songs" +
            (if (r.missing > 0) " (${r.missing} songs aren't on this phone yet)" else "") + ". Restart StorIQ to use them."
        }
      }
    }
  ) { Text("Restore playlists, favourites and settings", fontSize = 12.sp) }
  Text("Wait until all the songs have arrived first, so they're matched.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}


/** "PIN 4821": what someone who got the link (not the QR code) types. */
@Composable
internal fun PinNote(pin: String) {
  Text("PIN $pin", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp), maxLines = 1)
  Text("Scanning the code needs no PIN. Anyone opening the link asks for it.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
}

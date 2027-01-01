package com.storiq.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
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
import com.storiq.app.data.Formatters
import com.storiq.app.data.audio.CastHub

/** Cast to a TV or speaker: pick a device, then control what plays on it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CastSheet(onClose: () -> Unit) {
  val context = LocalContext.current
  LaunchedEffect(Unit) { CastHub.init(context) }
  val available by CastHub.available.collectAsStateWithLifecycle()
  val devices by CastHub.devices.collectAsStateWithLifecycle()
  val state by CastHub.state.collectAsStateWithLifecycle()
  var connecting by remember { mutableStateOf<String?>(null) }
  DisposableEffect(available, state.connected) {
    if (available && !state.connected) CastHub.startScan()
    onDispose { CastHub.stopScan() }
  }
  LaunchedEffect(state.connected) { if (state.connected) connecting = null }

  ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 18.dp)) {
      Text(if (state.connected) "Playing on ${state.device.ifBlank { "your TV" }}" else "Cast to a TV or speaker", fontSize = 15.sp, fontWeight = FontWeight.Bold)
      Text(
        if (state.connected) "The songs stream from this phone over Wi-Fi. Keep StorIQ open in the background."
        else "Chromecast, Google TV and Nest speakers on the same Wi-Fi as this phone.",
        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp, bottom = 10.dp)
      )
      when {
        !available -> Text("Casting needs Google Play services, which isn't available on this phone.", fontSize = 13.sp)
        state.connected -> CastControls(state)
        else -> {
          if (devices.isEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
              CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
              Spacer(Modifier.width(10.dp))
              Text("Looking for TVs and speakers…", fontSize = 13.sp)
            }
            Text("Make sure the phone and the TV are on the same Wi-Fi.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
          } else {
            LazyColumn(Modifier.heightIn(max = 320.dp)) {
              items(devices, key = { it.id }) { d ->
                Row(
                  Modifier.fillMaxWidth().clickable { connecting = d.id; CastHub.connect(d.id) }.padding(vertical = 10.dp),
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Icon(if (d.description.contains("speaker", true) || d.description.contains("audio", true)) Icons.Default.Speaker else Icons.Default.Tv, null, Modifier.size(20.dp))
                  Spacer(Modifier.width(12.dp))
                  Column(Modifier.weight(1f)) {
                    Text(d.name, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (d.description.isNotBlank()) Text(d.description, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                  }
                  if (connecting == d.id) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun CastControls(s: CastHub.State) {
  Text(s.title.ifBlank { "—" }, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
  if (s.artist.isNotBlank()) Text(s.artist, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
  Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
    Text(Formatters.duration(s.positionMs), fontSize = 11.sp)
    CompactSlider(
      value = if (s.durationMs > 0) (s.positionMs.toFloat() / s.durationMs).coerceIn(0f, 1f) else 0f,
      onValueChange = { v -> if (s.durationMs > 0) CastHub.seekTo((v * s.durationMs).toLong()) },
      modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
    )
    Text(Formatters.duration(s.durationMs), fontSize = 11.sp)
  }
  Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
    IconButton(onClick = { CastHub.previous() }, enabled = s.hasPrevious) { Icon(Icons.Default.SkipPrevious, "Previous") }
    FilledTonalIconButton(onClick = { CastHub.playPause() }) { Icon(if (s.playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (s.playing) "Pause" else "Play") }
    IconButton(onClick = { CastHub.next() }, enabled = s.hasNext) { Icon(Icons.Default.SkipNext, "Next") }
  }
  Row(Modifier.padding(top = 8.dp)) {
    SmallChip("Stop casting", Icons.Default.CastConnected) { CastHub.disconnect() }
  }
}

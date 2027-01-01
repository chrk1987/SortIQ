package com.storiq.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingDown
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import com.storiq.app.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.storiq.app.data.FileItem
import com.storiq.app.data.Formatters
import com.storiq.app.data.audio.MusicLibrary
import com.storiq.app.data.audio.RingtoneMaker
import com.storiq.app.data.audio.songTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

private const val DEFAULT_LENGTH_MS = 30_000L
private const val MIN_LENGTH_MS = 3_000L

/**
 * Pick the part of a song to use as a ringtone, notification or alarm: drag the two ends, nudge
 * them by a second, listen to the part, add a fade, then save it as its own sound and set it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RingtoneTrimSheet(file: FileItem, onClose: () -> Unit) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val length = file.durationMs.coerceAtLeast(1_000L)
  // Start about a third in (often where the chorus is), 30 s long.
  val firstStart = remember(file.id) {
    if (length <= DEFAULT_LENGTH_MS) 0L else (length * 3 / 10).coerceAtMost(length - DEFAULT_LENGTH_MS) / 1_000 * 1_000
  }
  var start by remember(file.id) { mutableLongStateOf(firstStart) }
  var end by remember(file.id) { mutableLongStateOf((firstStart + DEFAULT_LENGTH_MS).coerceAtMost(length)) }
  var fadeIn by remember { mutableStateOf(true) }
  var fadeOut by remember { mutableStateOf(true) }
  var tone by remember { mutableStateOf(MusicLibrary.ToneType.RINGTONE) }
  var saving by remember { mutableStateOf(false) }

  // Listening to the chosen part (takes audio focus, so the music player pauses).
  val preview = remember {
    ExoPlayer.Builder(context).build().apply {
      setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
    }
  }
  DisposableEffect(preview) { onDispose { preview.release() } }
  var playing by remember { mutableStateOf(false) }
  var heard by remember { mutableLongStateOf(0L) }
  DisposableEffect(preview) {
    val listener = object : Player.Listener {
      override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
      override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) { playing = false; heard = 0 } }
    }
    preview.addListener(listener)
    onDispose { preview.removeListener(listener) }
  }
  LaunchedEffect(playing) { while (playing) { heard = preview.currentPosition; delay(200) } }
  fun stop() { preview.stop(); playing = false; heard = 0 }
  fun play() {
    val uri = file.uri ?: return
    preview.setMediaItem(
      MediaItem.Builder().setUri(uri)
        .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(start).setEndPositionMs(end).build())
        .build()
    )
    preview.prepare()
    preview.play()
  }
  // Moving an end stops the preview, so what plays next is the new part.
  fun move(newStart: Long, newEnd: Long) {
    if (playing) stop()
    start = newStart.coerceIn(0L, length - MIN_LENGTH_MS)
    end = newEnd.coerceIn(start + MIN_LENGTH_MS, length)
  }

  ModalBottomSheet(onDismissRequest = { if (!saving) onClose() }) {
    Column(
      Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 20.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.ContentCut, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
          Text("Trim for a ringtone", fontWeight = FontWeight.Bold, fontSize = 15.sp)
          Text(file.songTitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
      }

      Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
              "${Formatters.duration(start)} – ${Formatters.duration(end)}",
              fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f)
            )
            Text("${(end - start + 500) / 1_000} s", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
          }
          RangeSlider(
            value = start.toFloat()..end.toFloat(),
            onValueChange = { r -> move((r.start / 1_000).toLong() * 1_000, (r.endInclusive / 1_000).toLong() * 1_000) },
            valueRange = 0f..length.toFloat(),
            enabled = !saving
          )
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text("0:00", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text(Formatters.duration(length), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
          // Fine-tune each end by a second.
          Row(verticalAlignment = Alignment.CenterVertically) {
            Nudge("Start", start, enabled = !saving, onMinus = { move(start - 1_000, end) }, onPlus = { move(start + 1_000, end) })
            Spacer(Modifier.weight(1f))
            Nudge("End", end, enabled = !saving, onMinus = { move(start, end - 1_000) }, onPlus = { move(start, end + 1_000) })
          }
        }
      }

      Row(verticalAlignment = Alignment.CenterVertically) {
        FilledTonalButton(
          onClick = { if (playing) stop() else play() },
          enabled = !saving && file.uri != null,
          contentPadding = PaddingValues(horizontal = 14.dp),
          modifier = Modifier.height(36.dp)
        ) {
          Icon(if (playing) Icons.Default.Stop else Icons.Default.PlayArrow, null, Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text(if (playing) "Stop" else "Play this part", fontSize = 12.sp)
        }
        Spacer(Modifier.width(10.dp))
        if (playing) {
          LinearProgressIndicator(
            progress = { (heard / (end - start).toFloat()).coerceIn(0f, 1f) },
            modifier = Modifier.weight(1f).height(3.dp)
          )
        }
      }

      // The chorus, found from the saved lyrics or the sound: the usual ringtone part.
      var finding by remember { mutableStateOf(false) }
      Row(verticalAlignment = Alignment.CenterVertically) {
        TrimChip(if (finding) "Finding…" else "Find the chorus", Icons.Default.AutoAwesome, false) {
          if (finding || saving) return@TrimChip
          finding = true
          scope.launch {
            val at = withContext(Dispatchers.IO) { runCatching { com.storiq.app.data.audio.ChorusFinder.find(context, file) }.getOrNull() }
            finding = false
            if (at == null) Toast.makeText(context, "Couldn't find a clear chorus in this song", Toast.LENGTH_SHORT).show()
            else { val len = (end - start).coerceAtLeast(MIN_LENGTH_MS); move(at / 1_000 * 1_000, at / 1_000 * 1_000 + len); play() }
          }
        }
      }

      Text("Fade", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TrimChip("Fade in", Icons.AutoMirrored.Filled.TrendingUp, fadeIn) { fadeIn = !fadeIn }
        TrimChip("Fade out", Icons.AutoMirrored.Filled.TrendingDown, fadeOut) { fadeOut = !fadeOut }
      }
      Text("Use it as", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MusicLibrary.ToneType.entries.forEach { t ->
          TrimChip(
            t.label.substringBefore(' '),
            when (t) {
              MusicLibrary.ToneType.RINGTONE -> Icons.Default.RingVolume
              MusicLibrary.ToneType.NOTIFICATION -> Icons.Default.NotificationsActive
              MusicLibrary.ToneType.ALARM -> Icons.Default.Alarm
            },
            tone == t
          ) { tone = t }
        }
      }
      Text(
        "Saved as a new sound in your ${tone.label.substringBefore(' ')}s folder. The song itself isn't changed.",
        fontSize = 10.sp, lineHeight = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
      )

      Button(
        onClick = {
          if (!MusicLibrary.canSetTones(context)) {
            Toast.makeText(context, "Allow \"Modify system settings\" for StorIQ, then try again", Toast.LENGTH_LONG).show()
            MusicLibrary.requestToneAccess(context)
            return@Button
          }
          stop()
          saving = true
          scope.launch {
            val made = RingtoneMaker.make(context, file, start, end, fadeIn, fadeOut, tone)
            saving = false
            if (made != null) {
              Toast.makeText(context, "Your ${tone.label.lowercase()} is now this part of \"${file.songTitle}\"", Toast.LENGTH_SHORT).show()
              onClose()
            } else {
              Toast.makeText(context, "Couldn't make the ${tone.label.lowercase()} from this song", Toast.LENGTH_SHORT).show()
            }
          }
        },
        enabled = !saving && file.uri != null,
        modifier = Modifier.fillMaxWidth().height(44.dp),
        shape = RoundedCornerShape(10.dp)
      ) {
        if (saving) {
          CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
          Spacer(Modifier.width(8.dp))
          Text("Cutting…", fontSize = 13.sp, maxLines = 1, softWrap = false)
        } else {
          Text("Save & set as ${tone.label.lowercase()}", fontSize = 13.sp)
        }
      }
    }
  }
}

@Composable
private fun Nudge(label: String, at: Long, enabled: Boolean, onMinus: () -> Unit, onPlus: () -> Unit) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    IconButton(onClick = onMinus, enabled = enabled, modifier = Modifier.size(32.dp)) {
      Icon(Icons.Default.Remove, "$label 1 second earlier", Modifier.size(16.dp))
    }
    Text("$label ${Formatters.duration(at)}", fontSize = 11.sp)
    IconButton(onClick = onPlus, enabled = enabled, modifier = Modifier.size(32.dp)) {
      Icon(Icons.Default.Add, "$label 1 second later", Modifier.size(16.dp))
    }
  }
}

@Composable
private fun TrimChip(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
  FilterChip(
    selected = selected,
    onClick = onClick,
    label = { Text(label, fontSize = 11.sp) },
    leadingIcon = { Icon(icon, null, Modifier.size(16.dp)) },
    modifier = Modifier.height(32.dp)
  )
}

package com.storiq.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.storiq.app.data.Formatters
import com.storiq.app.data.audio.AudioHub
import com.storiq.app.data.audio.Karaoke
import com.storiq.app.data.audio.SingAlong
import com.storiq.app.data.audio.songTitle
import com.storiq.app.ui.components.AppSwitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class SingStep { READY, RECORDING, MIXING, REVIEW, SAVING, SAVED }

/**
 * Sing along: the song plays with the singer taken out and the lyrics large; the mic records you.
 * Then listen back, set your voice, the music, the timing and an echo, and save your version.
 */
@Composable
fun SingDialog(onClose: () -> Unit) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val controller by AudioHub.controller.collectAsStateWithLifecycle()
  val ui = rememberPlayerUi(controller)
  val lyrics by AudioHub.lyrics.collectAsStateWithLifecycle()
  val onSpeaker by AudioHub.onSpeaker.collectAsStateWithLifecycle()
  val noEffect by Karaoke.noEffect.collectAsStateWithLifecycle()
  val level by SingAlong.level.collectAsStateWithLifecycle()
  val song = remember { AudioHub.currentSongItem() }

  var step by remember { mutableStateOf(SingStep.READY) }
  var fromStart by remember { mutableStateOf(true) }
  var hearMyself by remember { mutableStateOf(false) }
  var take by remember { mutableStateOf<SingAlong.Take?>(null) }
  var music by remember { mutableStateOf<SingAlong.Music?>(null) }
  var mixFile by remember { mutableStateOf<java.io.File?>(null) }
  var progress by remember { mutableFloatStateOf(0f) }
  var settings by remember { mutableStateOf(SingAlong.MixSettings()) }
  var savedUri by remember { mutableStateOf<Uri?>(null) }
  var elapsed by remember { mutableLongStateOf(0L) }
  // Song position heard at a known voice frame: refreshed while singing, so it's exact at the end.
  var anchorSong by remember { mutableLongStateOf(0L) }
  var anchorFrame by remember { mutableLongStateOf(0L) }
  val karaokeBefore = remember { Karaoke.on.value }
  var removedVoice by remember { mutableStateOf(true) }

  val preview = remember {
    ExoPlayer.Builder(context)
      .setAudioAttributes(androidx.media3.common.AudioAttributes.Builder().setUsage(androidx.media3.common.C.USAGE_MEDIA).setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
      .build()
  }
  var previewPlaying by remember { mutableStateOf(false) }
  var previewPos by remember { mutableLongStateOf(0L) }
  DisposableEffect(preview) {
    val l = object : Player.Listener {
      override fun onIsPlayingChanged(isPlaying: Boolean) { previewPlaying = isPlaying }
    }
    preview.addListener(l)
    onDispose {
      preview.removeListener(l); preview.release()
      SingAlong.cancel()
      SingAlong.cleanUp(context)
      Karaoke.set(karaokeBefore)
    }
  }

  fun finishTake() {
    controller?.pause()
    val s = song ?: return
    val t = SingAlong.stop(s.uri!!, s.songTitle, anchorSong, anchorFrame, removedVoice)
    Karaoke.set(karaokeBefore)
    if (t == null) { step = SingStep.READY; Toast.makeText(context, "That was too short to keep", Toast.LENGTH_SHORT).show(); return }
    take = t
    step = SingStep.MIXING
    progress = 0f
    scope.launch {
      val m = withContext(Dispatchers.Default) { SingAlong.renderMusic(context, t) { progress = it * 0.8f } }
      if (m == null) { Toast.makeText(context, "Couldn't read the song's music", Toast.LENGTH_LONG).show(); step = SingStep.READY; return@launch }
      music = m
      val f = withContext(Dispatchers.Default) { SingAlong.mix(context, t, m, settings) }
      mixFile = f
      preview.setMediaItem(MediaItem.fromUri(Uri.fromFile(f)))
      preview.prepare()
      step = SingStep.REVIEW
    }
  }

  fun startSinging() {
    val s = song ?: return
    val c = controller ?: return
    Karaoke.set(true)
    scope.launch {
      val rate = withContext(Dispatchers.IO) { SingAlong.songRate(context, s.uri!!) }
      if (fromStart) c.seekTo(0)
      if (!SingAlong.start(context, rate, hearMyself)) {
        Toast.makeText(context, "Couldn't open the microphone", Toast.LENGTH_LONG).show()
        Karaoke.set(karaokeBefore)
        return@launch
      }
      c.play()
      step = SingStep.RECORDING
      elapsed = 0L
    }
  }

  val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
    if (ok) startSinging() else Toast.makeText(context, "StorIQ needs the microphone to record you", Toast.LENGTH_LONG).show()
  }

  // While singing: keep the timing anchor fresh, and stop at the end of the song.
  LaunchedEffect(step) {
    if (step != SingStep.RECORDING) return@LaunchedEffect
    val startId = AudioHub.currentId()
    var ticks = 0
    while (step == SingStep.RECORDING) {
      delay(100)
      elapsed += 100
      val c = controller ?: break
      if (c.isPlaying && c.playbackState == Player.STATE_READY && ++ticks % 10 == 0) {
        // Read together on the main thread: what you hear now, and how much voice is in.
        anchorFrame = SingAlong.framesRecorded
        anchorSong = AudioHub.positionNowMs()
        removedVoice = !Karaoke.noEffect.value
      }
      val ended = AudioHub.currentId() != startId || (c.duration > 0 && c.currentPosition >= c.duration - 400) || c.playbackState == Player.STATE_ENDED
      if (ended) { finishTake(); break }
    }
  }
  LaunchedEffect(previewPlaying) {
    while (previewPlaying) { previewPos = preview.currentPosition; delay(200) }
  }

  fun remix(new: SingAlong.MixSettings) {
    settings = new
    val t = take ?: return
    val m = music ?: return
    val wasPlaying = preview.isPlaying
    val at = preview.currentPosition
    scope.launch {
      preview.stop()
      val f = withContext(Dispatchers.Default) { SingAlong.mix(context, t, m, new) }
      mixFile = f
      preview.setMediaItem(MediaItem.fromUri(Uri.fromFile(f)), at)
      preview.prepare()
      preview.playWhenReady = wasPlaying
    }
  }

  Dialog(
    onDismissRequest = { if (step != SingStep.RECORDING && step != SingStep.SAVING) onClose() },
    properties = DialogProperties(usePlatformDefaultWidth = false)
  ) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
      Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 18.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(Icons.Default.Mic, null, tint = MaterialTheme.colorScheme.primary)
          Spacer(Modifier.width(8.dp))
          Column(Modifier.weight(1f)) {
            Text("Sing along", fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(song?.songTitle ?: "No song playing", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
          if (step != SingStep.RECORDING && step != SingStep.SAVING) IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Close") }
        }
        Spacer(Modifier.height(10.dp))
        if (song == null) {
          Text("Play a song first, then open Sing along.", fontSize = 13.sp)
          return@Column
        }
        when (step) {
          SingStep.READY -> {
            Note(
              if (onSpeaker) Icons.Default.Headphones to "Plug in headphones. Through the speaker the microphone hears the music too, and your recording sounds doubled."
              else Icons.Default.Headphones to "Headphones on: the microphone only hears you.",
              warn = onSpeaker
            )
            if (noEffect) Note(Icons.Default.Info to "This song is recorded in mono, so the singer can't be taken out. You'll sing with the original voice.", warn = true)
            Spacer(Modifier.height(12.dp))
            Text("Start from", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              SmallChip("The beginning", Icons.Default.SkipPrevious, selected = fromStart) { fromStart = true }
              SmallChip("Here · ${Formatters.duration(ui.position)}", Icons.Default.PlayArrow, selected = !fromStart) { fromStart = false }
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
              Column(Modifier.weight(1f)) {
                Text("Hear my voice", fontSize = 13.sp)
                Text("Your voice in the headphones as you sing. Some phones add a small delay; Bluetooth adds more.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
              AppSwitch(checked = hearMyself, onCheckedChange = { hearMyself = it })
            }
            Spacer(Modifier.weight(1f))
            Text(
              "The song plays with the singer taken out and the lyrics large. Sing, then tap Stop (or let the song end).",
              fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            BigButton(Icons.Default.FiberManualRecord, "Start singing", Color(0xFFD32F2F)) {
              val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
              if (granted) startSinging() else askMic.launch(Manifest.permission.RECORD_AUDIO)
            }
          }

          SingStep.RECORDING -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Box(Modifier.size(10.dp).clip(CircleShape).background(Color(0xFFD32F2F)))
              Spacer(Modifier.width(6.dp))
              Text("Recording ${Formatters.duration(elapsed)}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
              Spacer(Modifier.width(12.dp))
              LinearProgressIndicator(progress = { level }, modifier = Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)))
            }
            Text(
              "${Formatters.duration(ui.position)} / ${Formatters.duration(ui.duration)}",
              fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp)
            )
            Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp)) {
              if (lyrics != null) LyricsView(lyrics, ui.position, Modifier.fillMaxSize(), large = true, tools = false) { }
              else Text("No lyrics for this song. Sing from memory, or find lyrics in the player first.", fontSize = 13.sp, modifier = Modifier.align(Alignment.Center), textAlign = TextAlign.Center)
            }
            BigButton(Icons.Default.Stop, "Stop", MaterialTheme.colorScheme.primary) { finishTake() }
          }

          SingStep.MIXING -> {
            Spacer(Modifier.weight(1f))
            Text("Putting your voice with the music…", fontSize = 13.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
            Spacer(Modifier.weight(1f))
          }

          SingStep.REVIEW, SingStep.SAVING, SingStep.SAVED -> {
            val t = take!!
            Text("Your take · ${Formatters.duration(t.lengthMs)}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
              FilledTonalIconButton(onClick = { if (preview.isPlaying) preview.pause() else { if (preview.playbackState == Player.STATE_ENDED) preview.seekTo(0); preview.play() } }) {
                Icon(if (previewPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, if (previewPlaying) "Pause" else "Listen")
              }
              Spacer(Modifier.width(10.dp))
              CompactSlider(
                value = if (t.lengthMs > 0) (previewPos.toFloat() / t.lengthMs).coerceIn(0f, 1f) else 0f,
                onValueChange = { v -> previewPos = (v * t.lengthMs).toLong(); preview.seekTo(previewPos) },
                modifier = Modifier.weight(1f)
              )
              Spacer(Modifier.width(8.dp))
              Text(Formatters.duration(previewPos), fontSize = 11.sp)
            }
            Spacer(Modifier.height(10.dp))
            MixSlider("My voice", "${(settings.voice * 100).toInt()}%", settings.voice, 0f..2f) { remix(settings.copy(voice = it)) }
            MixSlider("Music", "${(settings.music * 100).toInt()}%", settings.music, 0f..1.5f) { remix(settings.copy(music = it)) }
            MixSlider(
              "Timing",
              when {
                settings.shiftMs > 0 -> "voice ${settings.shiftMs} ms later"
                settings.shiftMs < 0 -> "voice ${-settings.shiftMs} ms earlier"
                else -> "as sung"
              },
              settings.shiftMs.toFloat(), -400f..400f, steps = 39
            ) { remix(settings.copy(shiftMs = (it / 20).toInt() * 20)) }
            Text("If your voice sounds behind the music, move it earlier.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
              Text("Echo", fontSize = 13.sp, modifier = Modifier.weight(1f))
              AppSwitch(checked = settings.echo, onCheckedChange = { remix(settings.copy(echo = it)) })
            }
            if (!t.removeVoice) Note(Icons.Default.Info to "This song is mono, so the original singer is in the music too.", warn = true)
            Spacer(Modifier.weight(1f))
            when (step) {
              SingStep.SAVED -> {
                Text("Saved in Music › StorIQ Recordings. It's in your songs too.", fontSize = 12.sp, modifier = Modifier.padding(bottom = 8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                  SmallChip("Share", Icons.Default.Share) {
                    savedUri?.let { u ->
                      val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "audio/mp4"; putExtra(android.content.Intent.EXTRA_STREAM, u); addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                      }
                      context.startActivity(android.content.Intent.createChooser(send, "Share my song").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                  }
                  SmallChip("Sing again", Icons.Default.Mic) { preview.stop(); take = null; step = SingStep.READY }
                  SmallChip("Done", Icons.Default.Check) { onClose() }
                }
              }
              SingStep.SAVING -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)); Text("Saving…", fontSize = 13.sp)
              }
              else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallChip("Save my version", Icons.Default.Save, selected = true) {
                  val f = mixFile ?: return@SmallChip
                  val m = music ?: return@SmallChip
                  preview.pause()
                  step = SingStep.SAVING
                  scope.launch {
                    val uri = withContext(Dispatchers.IO) { SingAlong.save(context, f, m.rate, "${t.title} (my version)") }
                    savedUri = uri
                    step = if (uri != null) SingStep.SAVED else SingStep.REVIEW
                    if (uri == null) Toast.makeText(context, "Couldn't save it", Toast.LENGTH_LONG).show()
                  }
                }
                SmallChip("Sing again", Icons.Default.Refresh) { preview.stop(); take = null; step = SingStep.READY }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun Note(content: Pair<androidx.compose.ui.graphics.vector.ImageVector, String>, warn: Boolean = false) {
  Surface(
    shape = RoundedCornerShape(10.dp),
    color = if (warn) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
    modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
  ) {
    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
      Icon(content.first, null, Modifier.size(18.dp))
      Spacer(Modifier.width(8.dp))
      Text(content.second, fontSize = 11.sp)
    }
  }
}

@Composable
private fun BigButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, color: Color, onClick: () -> Unit) {
  Button(
    onClick = onClick,
    colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = Color.White),
    shape = RoundedCornerShape(24.dp),
    modifier = Modifier.fillMaxWidth().height(48.dp)
  ) {
    Icon(icon, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
  }
}

/** A labelled slider that re-mixes when the finger lifts (mixing takes a moment). */
@Composable
private fun MixSlider(label: String, value: String, current: Float, range: ClosedFloatingPointRange<Float>, steps: Int = 0, onDone: (Float) -> Unit) {
  var v by remember(current) { mutableFloatStateOf(current) }
  Row(verticalAlignment = Alignment.CenterVertically) {
    Text(label, fontSize = 13.sp, modifier = Modifier.width(80.dp))
    Slider(value = v, onValueChange = { v = it }, onValueChangeFinished = { onDone(v) }, valueRange = range, steps = steps, modifier = Modifier.weight(1f).height(32.dp))
    Text(value, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(96.dp), textAlign = TextAlign.End)
  }
}

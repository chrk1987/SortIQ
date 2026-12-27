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
  var result by remember { mutableStateOf<com.storiq.app.data.audio.SingScore.Result?>(null) }
  var showLines by remember { mutableStateOf(false) }
  // Film me too: the front camera records you while you sing.
  val canFilm = remember { com.storiq.app.data.audio.SingVideo.hasFrontCamera(context) }
  var filmMe by remember { mutableStateOf(false) }
  var camera by remember { mutableStateOf<com.storiq.app.data.audio.SingVideo.Camera?>(null) }
  var film by remember { mutableStateOf<com.storiq.app.data.audio.SingVideo.Film?>(null) }
  var filmReady by remember { mutableStateOf(false) }
  var videoProgress by remember { mutableStateOf<Float?>(null) }
  var videoUri by remember { mutableStateOf<Uri?>(null) }
  val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
  val previewView = remember { androidx.camera.view.PreviewView(context).apply { scaleType = androidx.camera.view.PreviewView.ScaleType.FILL_CENTER } }
  val wantCamera = filmMe && (step == SingStep.READY || step == SingStep.RECORDING)
  LaunchedEffect(wantCamera) {
    if (wantCamera) {
      if (camera == null) camera = com.storiq.app.data.audio.SingVideo.open(context, lifecycleOwner, previewView.surfaceProvider)
      if (camera == null) { filmMe = false; Toast.makeText(context, "Couldn't open the front camera", Toast.LENGTH_SHORT).show() }
    } else if (camera != null) {
      com.storiq.app.data.audio.SingVideo.close(camera); camera = null
    }
  }
  var elapsed by remember { mutableLongStateOf(0L) }
  // Song position heard at a known voice frame: refreshed while singing, so it's exact at the end.
  var anchorSong by remember { mutableLongStateOf(0L) }
  var anchorFrame by remember { mutableLongStateOf(0L) }
  val karaokeBefore = remember { Karaoke.on.value }
  var removedVoice by remember { mutableStateOf(true) }
  // Key for your voice: the song (and the saved version) moves up or down to suit you.
  var key by remember { mutableIntStateOf(com.storiq.app.data.audio.SoundLab.keyFor(song?.id)) }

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
      film?.let { runCatching { it.recording.stop() } }
      com.storiq.app.data.audio.SingVideo.close(camera)
      com.storiq.app.data.audio.SingVideo.cleanUp(context)
      Karaoke.set(karaokeBefore)
    }
  }

  fun finishTake() {
    controller?.pause()
    val filming = film
    filming?.let { runCatching { it.recording.stop() } }
    val s = song ?: return
    val t = SingAlong.stop(s.uri!!, s.songTitle, anchorSong, anchorFrame, removedVoice, key)
    Karaoke.set(karaokeBefore)
    if (t == null) { step = SingStep.READY; Toast.makeText(context, "That was too short to keep", Toast.LENGTH_SHORT).show(); return }
    take = t
    step = SingStep.MIXING
    progress = 0f
    filmReady = false
    videoUri = null
    scope.launch {
      if (filming != null) filmReady = com.storiq.app.data.audio.SingVideo.stop(filming)
      val m = withContext(Dispatchers.Default) { SingAlong.renderMusic(context, t) { progress = it * 0.8f } }
      if (m == null) { Toast.makeText(context, "Couldn't read the song's music", Toast.LENGTH_LONG).show(); step = SingStep.READY; return@launch }
      music = m
      result = withContext(Dispatchers.Default) {
        m.guide?.let { g -> runCatching { com.storiq.app.data.audio.SingScore.score(t, g, AudioHub.lyrics.value, AudioHub.lyricsOffset.value) }.getOrNull() }
      }
      progress = 0.9f
      showLines = false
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
      film = camera?.let { cam -> com.storiq.app.data.audio.SingVideo.start(context, cam) { AudioHub.positionNowMs() } }
      step = SingStep.RECORDING
      elapsed = 0L
    }
  }

  val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
    if (ok) filmMe = true else Toast.makeText(context, "StorIQ needs the camera to film you", Toast.LENGTH_LONG).show()
  }

  fun saveVideo() {
    val t = take ?: return
    val f = film ?: return
    val wav = mixFile ?: return
    preview.pause()
    videoProgress = 0f
    val lines = AudioHub.lyrics.value?.takeIf { it.synced }?.lines.orEmpty()
      .map { com.storiq.app.data.audio.SongClip.Line(it.timeMs - AudioHub.lyricsOffset.value, it.text) }
    scope.launch {
      val uri = com.storiq.app.data.audio.SingVideo.make(context, t, wav, f, t.title, lines) { videoProgress = it }
      videoProgress = null
      videoUri = uri
      if (uri == null) Toast.makeText(context, "Couldn't make the video", Toast.LENGTH_LONG).show()
      else com.storiq.app.data.audio.SingVideo.share(context, uri)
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
          if (wantCamera && camera != null) {
            androidx.compose.ui.viewinterop.AndroidView(
              factory = { previewView },
              modifier = Modifier.padding(start = 8.dp).size(width = 66.dp, height = 88.dp).clip(RoundedCornerShape(10.dp))
            )
          }
          if (step != SingStep.RECORDING && step != SingStep.SAVING && videoProgress == null) IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Close") }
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
            Text("Key for my voice", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              SmallChip("Lower", Icons.Default.Remove) { if (key > -6) { key--; AudioHub.setKey(key) } }
              Text(com.storiq.app.data.audio.SoundLab.keyLabel(key), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.widthIn(min = 90.dp), textAlign = TextAlign.Center)
              SmallChip("Higher", Icons.Default.Add) { if (key < 6) { key++; AudioHub.setKey(key) } }
            }
            Text("Lower suits a deeper voice. Play a little to hear it; the song keeps this key.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
              Column(Modifier.weight(1f)) {
                Text("Hear my voice", fontSize = 13.sp)
                Text("Your voice in the headphones as you sing. Some phones add a small delay; Bluetooth adds more.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
              AppSwitch(checked = hearMyself, onCheckedChange = { hearMyself = it })
            }
            if (canFilm) Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
              Column(Modifier.weight(1f)) {
                Text("Film me too", fontSize = 13.sp)
                Text("The front camera films you; afterwards save a video with your song and the lyrics.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
              AppSwitch(checked = filmMe, onCheckedChange = { on ->
                if (!on) filmMe = false
                else if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) filmMe = true
                else askCamera.launch(Manifest.permission.CAMERA)
              })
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
            ScoreCard(result, showLines) { showLines = !showLines }
            Spacer(Modifier.height(10.dp))
            if (showLines && result != null) {
              LineScores(result!!, Modifier.weight(1f))
            } else {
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
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
              Column(Modifier.weight(1f)) {
                Text("Pitch correction", fontSize = 13.sp)
                Text("Gently moves flat or sharp notes towards the right note.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
              AppSwitch(checked = settings.tune, onCheckedChange = { remix(settings.copy(tune = it)) })
            }
            if (!t.removeVoice) Note(Icons.Default.Info to "This song is mono, so the original singer is in the music too.", warn = true)
            Spacer(Modifier.weight(1f))
            }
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
                if (filmReady) VideoRow(videoProgress, videoUri, context, ::saveVideo)
              }
              SingStep.SAVING -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)); Text("Saving…", fontSize = 13.sp)
              }
              else -> Column {
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
              if (filmReady) VideoRow(videoProgress, videoUri, context, ::saveVideo)
              }
            }
          }
        }
      }
    }
  }
}

/** Save (or share again) the video of you singing. */
@Composable
private fun VideoRow(progress: Float?, uri: Uri?, context: android.content.Context, onSave: () -> Unit) {
  Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    when {
      progress != null -> {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        Text("Making your video… ${(progress * 100).toInt()}%", fontSize = 12.sp)
      }
      uri != null -> {
        SmallChip("Share video", Icons.Default.Share) { com.storiq.app.data.audio.SingVideo.share(context, uri) }
        Text("Saved in Movies › StorIQ", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      else -> SmallChip("Save as video", Icons.Default.Videocam) { onSave() }
    }
  }
}

/** Your score for the take, with a tap to see it line by line. */
@Composable
private fun ScoreCard(r: com.storiq.app.data.audio.SingScore.Result?, open: Boolean, onToggle: () -> Unit) {
  Surface(
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.secondaryContainer,
    modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
    onClick = { if (r != null && r.lines.isNotEmpty()) onToggle() }
  ) {
    if (r == null) {
      Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.Star, null, Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("No score this time: not enough clear singing was heard.", fontSize = 11.sp)
      }
      return@Surface
    }
    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
      Box(Modifier.size(52.dp).clip(CircleShape).background(scoreColor(r.score)), contentAlignment = Alignment.Center) {
        Text("${r.score}", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
      }
      Spacer(Modifier.width(12.dp))
      Column(Modifier.weight(1f)) {
        Text(r.verdict, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Text(
          "In tune ${r.inTune}%" + if (r.linesTotal > 0) " · Lines sung ${r.linesSung} of ${r.linesTotal}" else "",
          fontSize = 11.sp, color = MaterialTheme.colorScheme.onSecondaryContainer
        )
        Text("Compared with the original singer's notes. An estimate.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      if (r.lines.isNotEmpty()) Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, if (open) "Hide lines" else "Line by line")
    }
  }
}

@Composable
private fun LineScores(r: com.storiq.app.data.audio.SingScore.Result, modifier: Modifier) {
  androidx.compose.foundation.lazy.LazyColumn(modifier.fillMaxWidth()) {
    items(r.lines.size) { i ->
      val l = r.lines[i]
      Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(l.text, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        val label = when {
          l.score != null -> "${l.score}"
          l.sung -> "–"
          else -> "missed"
        }
        Surface(shape = RoundedCornerShape(8.dp), color = l.score?.let { scoreColor(it) } ?: MaterialTheme.colorScheme.surfaceVariant) {
          Text(
            label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
            color = if (l.score != null) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
          )
        }
      }
    }
  }
}

private fun scoreColor(score: Int) = when {
  score >= 70 -> Color(0xFF2E7D32)
  score >= 45 -> Color(0xFFEF6C00)
  else -> Color(0xFFC62828)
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

package com.storiq.app.ui.screens

import android.Manifest
import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.os.Build
import android.util.Size
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import com.storiq.app.data.FileItem
import com.storiq.app.data.Formatters
import com.storiq.app.data.audio.AudioEffects
import com.storiq.app.data.audio.AudioHub
import com.storiq.app.data.audio.SmartVolume
import com.storiq.app.data.audio.SoundKind
import com.storiq.app.data.audio.Spectrum
import com.storiq.app.ui.components.AppSwitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

// ============================================================== player state

/** Snapshot of a [Player] for Compose, refreshed by its listener and a light position poll. */
class PlayerUiState {
  var isPlaying by mutableStateOf(false)
  var index by mutableIntStateOf(0)
  var count by mutableIntStateOf(0)
  var position by mutableLongStateOf(0L)
  var duration by mutableLongStateOf(0L)
  var shuffle by mutableStateOf(false)
  var repeat by mutableIntStateOf(Player.REPEAT_MODE_OFF)
  var speed by mutableFloatStateOf(1f)
  var title by mutableStateOf("")
  var artist by mutableStateOf("")
  var hasNext by mutableStateOf(false)

  fun refresh(p: Player) {
    isPlaying = p.isPlaying
    index = p.currentMediaItemIndex
    count = p.mediaItemCount
    position = p.currentPosition
    duration = p.duration.coerceAtLeast(0L)
    shuffle = p.shuffleModeEnabled
    repeat = p.repeatMode
    speed = p.playbackParameters.speed
    title = p.mediaMetadata.title?.toString().orEmpty()
    artist = p.mediaMetadata.artist?.toString().orEmpty()
    hasNext = p.hasNextMediaItem()
  }
}

@Composable
fun rememberPlayerUi(player: Player?): PlayerUiState {
  val state = remember { PlayerUiState() }
  DisposableEffect(player) {
    if (player == null) {
      state.count = 0
      return@DisposableEffect onDispose { }
    }
    state.refresh(player)
    val listener = object : Player.Listener {
      override fun onEvents(p: Player, events: Player.Events) = state.refresh(p)
    }
    player.addListener(listener)
    onDispose { player.removeListener(listener) }
  }
  LaunchedEffect(player) {
    while (player != null) {
      state.position = player.currentPosition
      state.duration = player.duration.coerceAtLeast(0L)
      delay(400)
    }
  }
  return state
}

private enum class SleepOption(val label: String, val minutes: Int) {
  OFF("Off", 0), M15("15 min", 15), M30("30 min", 30), M45("45 min", 45), M60("1 hour", 60), END("End of song", -1)
}

private enum class VisualMode(val label: String) { SPECTRUM("Spectrum"), METER("L / R meter"), OFF("Off") }

private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

// ============================================================== full player

/** Full-screen player for the current queue. Music keeps playing after it is closed. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioPlayerScreen(onDismiss: () -> Unit) {
  val context = LocalContext.current
  val controller by AudioHub.controller.collectAsStateWithLifecycle()
  val queue by AudioHub.queue.collectAsStateWithLifecycle()
  val sleepAt by AudioHub.sleepAt.collectAsStateWithLifecycle()
  val resumedFrom by AudioHub.resumedFrom.collectAsStateWithLifecycle()
  val muted by AudioHub.muted.collectAsStateWithLifecycle()
  val ui = rememberPlayerUi(controller)
  LaunchedEffect(Unit) { SmartVolume.ensureListening(context) }
  var showEq by remember { mutableStateOf(false) }
  var showQueue by remember { mutableStateOf(false) }
  var scrubbing by remember { mutableStateOf<Float?>(null) }
  var visual by rememberSaveable { mutableStateOf(VisualMode.SPECTRUM) }
  val current = queue.getOrNull(ui.index)
  val p = controller

  Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
      Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
      ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
          IconButton(onClick = onDismiss) { Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Minimise player") }
          Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("NOW PLAYING", fontSize = 10.sp, letterSpacing = 1.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (ui.count > 0) Text("${ui.index + 1} of ${ui.count}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
          }
          MuteButton(muted)
          IconButton(onClick = { showQueue = true }) { Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = "Queue") }
        }

        Spacer(Modifier.height(8.dp))
        AlbumArt(current, Modifier.fillMaxWidth(0.66f).aspectRatio(1f))
        Spacer(Modifier.height(14.dp))

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
          // Balances the heart + menu on the right so the title stays centred.
          Spacer(Modifier.width(if (current != null) 72.dp else 0.dp))
          Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
              ui.title.ifBlank { current?.title?.substringBeforeLast('.').orEmpty() },
              fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center
            )
            Text(
              listOf(current?.artist.orEmpty(), current?.album.orEmpty()).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { current?.groupTag.orEmpty() },
              fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
          }
          current?.let { SongActions(it) }
        }

        Spacer(Modifier.height(10.dp))
        // Live LED visualiser (tap to switch style).
        LedVisualizer(
          mode = visual,
          playing = ui.isPlaying,
          modifier = Modifier.fillMaxWidth().height(74.dp).clickable {
            visual = VisualMode.entries[(visual.ordinal + 1) % VisualMode.entries.size]
          }
        )

        Spacer(Modifier.height(6.dp))
        val fraction = if (ui.duration > 0) (scrubbing ?: (ui.position.toFloat() / ui.duration)).coerceIn(0f, 1f) else 0f
        CompactSlider(
          value = fraction,
          onValueChange = { scrubbing = it },
          onValueChangeFinished = { scrubbing?.let { p?.seekTo((it * ui.duration).toLong()) }; scrubbing = null },
          modifier = Modifier.fillMaxWidth()
        )
        Row(Modifier.fillMaxWidth()) {
          Text(Formatters.duration((fraction * ui.duration).toLong()).ifBlank { "0:00" }, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
          Spacer(Modifier.weight(1f))
          if (resumedFrom > 0) Text("Resumed where you left off", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
          Spacer(Modifier.weight(1f))
          Text(Formatters.duration(ui.duration).ifBlank { "0:00" }, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          IconButton(onClick = { p?.shuffleModeEnabled = !ui.shuffle }) {
            Icon(Icons.Default.Shuffle, contentDescription = "Shuffle", tint = if (ui.shuffle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
          }
          IconButton(onClick = { p?.seekToPrevious() }) { Icon(Icons.Default.SkipPrevious, contentDescription = "Previous", modifier = Modifier.size(30.dp)) }
          IconButton(onClick = { p?.seekBack() }) { Icon(Icons.Default.Replay10, contentDescription = "Back 10 seconds") }
          FilledIconButton(
            onClick = { p?.let { if (it.isPlaying) it.pause() else { if (it.playbackState == Player.STATE_ENDED) it.seekTo(0); it.play() } } },
            modifier = Modifier.size(58.dp)
          ) {
            Icon(if (ui.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = if (ui.isPlaying) "Pause" else "Play", modifier = Modifier.size(32.dp))
          }
          IconButton(onClick = { p?.seekForward() }) { Icon(Icons.Default.Forward10, contentDescription = "Forward 10 seconds") }
          IconButton(onClick = { p?.seekToNext() }, enabled = ui.hasNext || ui.repeat != Player.REPEAT_MODE_OFF) {
            Icon(Icons.Default.SkipNext, contentDescription = "Next", modifier = Modifier.size(30.dp))
          }
          IconButton(onClick = {
            p?.repeatMode = when (ui.repeat) {
              Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
              Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
              else -> Player.REPEAT_MODE_OFF
            }
          }) {
            Icon(
              if (ui.repeat == Player.REPEAT_MODE_ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
              contentDescription = "Repeat",
              tint = if (ui.repeat != Player.REPEAT_MODE_OFF) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
        }

        Spacer(Modifier.weight(1f))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          SmallChip("${ui.speed.toString().removeSuffix(".0")}×", Icons.Default.Speed) {
            p?.playbackParameters = PlaybackParameters(SPEEDS[(SPEEDS.indexOf(ui.speed).coerceAtLeast(0) + 1) % SPEEDS.size])
          }
          SmartVolumeChips(AudioHub.leveler)
          var sleepMenu by remember { mutableStateOf(false) }
          Box {
            SmallChip(
              when {
                sleepAt == -1L -> "End of song"
                sleepAt > 0 -> "${((sleepAt - System.currentTimeMillis()) / 60_000 + 1).coerceAtLeast(1)} min"
                else -> "Sleep"
              },
              Icons.Default.Bedtime, selected = sleepAt != 0L
            ) { sleepMenu = true }
            DropdownMenu(expanded = sleepMenu, onDismissRequest = { sleepMenu = false }) {
              SleepOption.entries.forEach { o ->
                DropdownMenuItem(text = { Text(o.label, fontSize = 13.sp) }, onClick = { AudioHub.setSleepTimer(o.minutes); sleepMenu = false })
              }
            }
          }
          SmallChip("Equalizer", Icons.Default.Equalizer, selected = AudioHub.effects?.enabled == true) { showEq = true }
          current?.let { f ->
            SmallChip("Share", Icons.Default.Share) { shareFile(context, f) }
            SmallChip("Open with", Icons.AutoMirrored.Filled.OpenInNew) { openWith(context, f) }
          }
        }
        Spacer(Modifier.height(6.dp))
      }
    }

    if (showEq) {
      ModalBottomSheet(onDismissRequest = { showEq = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        val fx = AudioHub.effects
        if (fx != null) EqualizerPanel(fx) else Text("Start playing to use the equalizer.", fontSize = 12.sp, modifier = Modifier.padding(20.dp))
      }
    }
    if (showQueue) {
      ModalBottomSheet(onDismissRequest = { showQueue = false }) {
        val listState = rememberLazyListState(initialFirstVisibleItemIndex = ui.index.coerceAtLeast(0))
        Text("Up next", fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp)) {
          itemsIndexed(queue, key = { _, f -> f.id }) { i, f ->
            val isCurrent = i == ui.index
            Row(
              Modifier.fillMaxWidth().clickable { p?.seekTo(i, 0L); p?.play(); showQueue = false }.padding(horizontal = 20.dp, vertical = 9.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Icon(
                if (isCurrent) Icons.Default.GraphicEq else Icons.Default.MusicNote, null, Modifier.size(20.dp),
                tint = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
              )
              Spacer(Modifier.width(12.dp))
              Column(Modifier.weight(1f)) {
                Text(
                  f.title.substringBeforeLast('.'), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp,
                  fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                  color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                )
                Text(f.artist.ifBlank { f.groupTag }, maxLines = 1, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
              Text(f.duration, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
          }
        }
        Spacer(Modifier.height(16.dp))
      }
    }
  }
}

@Composable
private fun MuteButton(muted: Boolean, compact: Boolean = false) {
  IconButton(onClick = { AudioHub.setMuted(!muted) }, modifier = if (compact) Modifier.size(40.dp) else Modifier) {
    Icon(
      if (muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
      contentDescription = if (muted) "Unmute" else "Mute",
      tint = if (muted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.size(if (compact) 20.dp else 24.dp)
    )
  }
}

/**
 * Toggles Noise boost, asking for the microphone the first time. Returns the click handler.
 * Used by the music player and the video player.
 */
@Composable
fun rememberNoiseBoostToggle(): () -> Unit {
  val context = LocalContext.current
  val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
    if (granted) {
      SmartVolume.setAmbient(context, true)
      Toast.makeText(context, "Noise boost on: volume rises in noisy places (headphones only)", Toast.LENGTH_LONG).show()
    } else {
      Toast.makeText(context, "Noise boost needs the microphone to hear how noisy it is around you", Toast.LENGTH_LONG).show()
    }
  }
  return {
    when {
      SmartVolume.ambient.value -> SmartVolume.setAmbient(context, false)
      SmartVolume.hasMicPermission(context) -> SmartVolume.setAmbient(context, true)
      else -> ask.launch(Manifest.permission.RECORD_AUDIO)
    }
  }
}

/** "Auto volume" and "Noise boost" chips, showing how many dB each is adding right now. */
@Composable
private fun SmartVolumeChips(leveler: SmartVolume.Leveler) {
  val context = LocalContext.current
  val auto by SmartVolume.autoLevel.collectAsStateWithLifecycle()
  val ambient by SmartVolume.ambient.collectAsStateWithLifecycle()
  val headphones by SmartVolume.headphones.collectAsStateWithLifecycle()
  val noise by SmartVolume.noiseDb.collectAsStateWithLifecycle()
  val gain by leveler.gain.collectAsStateWithLifecycle()
  val toggleNoise = rememberNoiseBoostToggle()
  SmallChip(
    if (auto && gain.autoDb > 0) "Auto vol +${gain.autoDb} dB" else "Auto volume",
    Icons.Default.AutoFixHigh, selected = auto
  ) { SmartVolume.setAutoLevel(context, !auto) }
  SmallChip(
    when {
      !ambient -> "Noise boost"
      !headphones -> "Noise · headphones only"
      noise == null -> "Noise · listening"
      gain.noiseDb > 0 -> "${SmartVolume.noiseWord(noise!!)} +${gain.noiseDb} dB"
      else -> SmartVolume.noiseWord(noise!!)
    },
    Icons.Default.Hearing, selected = ambient, onClick = toggleNoise
  )
}

@Composable
private fun SmallChip(label: String, icon: ImageVector, selected: Boolean = false, onClick: () -> Unit) {
  FilterChip(
    selected = selected,
    onClick = onClick,
    label = { Text(label, fontSize = 11.sp) },
    leadingIcon = { Icon(icon, null, Modifier.size(15.dp)) },
    modifier = Modifier.height(32.dp)
  )
}

// ============================================================== mini player

/** Slim bar above the bottom navigation while something is queued; tap to open the full player. */
@Composable
fun MiniPlayer(onOpen: () -> Unit) {
  val controller by AudioHub.controller.collectAsStateWithLifecycle()
  val queue by AudioHub.queue.collectAsStateWithLifecycle()
  val muted by AudioHub.muted.collectAsStateWithLifecycle()
  val ui = rememberPlayerUi(controller)
  if (controller == null || ui.count == 0) return
  val current = queue.getOrNull(ui.index)
  Surface(color = MaterialTheme.colorScheme.secondaryContainer, tonalElevation = 3.dp) {
    Column {
      LinearProgressIndicator(
        progress = { if (ui.duration > 0) (ui.position.toFloat() / ui.duration).coerceIn(0f, 1f) else 0f },
        modifier = Modifier.fillMaxWidth().height(2.dp),
        drawStopIndicator = {}
      )
      Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        LedVisualizer(mode = VisualMode.SPECTRUM, playing = ui.isPlaying, compact = true, modifier = Modifier.size(width = 30.dp, height = 24.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
          Text(ui.title.ifBlank { current?.title.orEmpty() }, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
          Text(
            ui.artist.ifBlank { current?.groupTag.orEmpty() },
            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
          )
        }
        MuteButton(muted, compact = true)
        IconButton(onClick = { controller?.let { if (it.isPlaying) it.pause() else it.play() } }) {
          Icon(if (ui.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = if (ui.isPlaying) "Pause" else "Play")
        }
        IconButton(onClick = { controller?.seekToNext() }, enabled = ui.hasNext) { Icon(Icons.Default.SkipNext, contentDescription = "Next") }
        IconButton(onClick = { AudioHub.stop() }) { Icon(Icons.Default.Close, contentDescription = "Stop and close", modifier = Modifier.size(20.dp)) }
      }
    }
  }
}

// ============================================================== LED visualiser

/**
 * LEDs driven by the audio actually playing: a 16-band spectrum or a left/right level meter, with
 * falling peak markers. Colours follow the sound type: green→amber→red for music, cyan for voice.
 */
@Composable
private fun LedVisualizer(mode: VisualMode, playing: Boolean, modifier: Modifier, compact: Boolean = false) {
  val anim = remember { LedMotion() }
  // Redraw on every screen frame: rise instantly with the music, fall at a steady speed.
  var tick by remember { mutableLongStateOf(0L) }
  LaunchedEffect(playing) {
    var last = 0L
    while (isActive) {
      val now = withFrameNanos { it }
      val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceIn(0f, 0.1f)
      last = now
      val moving = anim.step(if (playing) AudioHub.spectrum.value else Spectrum.EMPTY, dt)
      tick = now
      if (!playing && !moving) break
    }
  }
  val shown = anim.shown
  val peaks = anim.peaks
  val meter = anim.meter
  val voice = anim.kind == SoundKind.VOICE
  val s = anim

  if (compact) {
    Canvas(modifier) { tick; drawBars(shown, peaks, voice, segments = 6, columns = 5, showPeaks = false) }
    return
  }
  Surface(color = Color(0xFF101014), shape = RoundedCornerShape(12.dp), modifier = modifier) {
    Box(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp)) {
      when (mode) {
        VisualMode.SPECTRUM -> Canvas(Modifier.fillMaxSize().padding(top = 14.dp)) {
          tick
          drawBars(shown, peaks, voice, segments = 10, columns = Spectrum.BANDS, showPeaks = true)
        }
        VisualMode.METER -> Column(Modifier.fillMaxSize().padding(top = 16.dp), verticalArrangement = Arrangement.SpaceEvenly) {
          listOf("L", "R").forEach { ch ->
            Row(verticalAlignment = Alignment.CenterVertically) {
              Text(ch, fontSize = 10.sp, color = Color(0xFFB0B0B8), modifier = Modifier.width(14.dp))
              Canvas(Modifier.weight(1f).height(12.dp)) { tick; drawMeter(meter[if (ch == "L") 0 else 1], voice) }
            }
          }
        }
        VisualMode.OFF -> Text("Visualiser off · tap to turn on", fontSize = 11.sp, color = Color(0xFF8A8A94), modifier = Modifier.align(Alignment.Center))
      }
      if (mode != VisualMode.OFF) {
        Row(Modifier.align(Alignment.TopStart), verticalAlignment = Alignment.CenterVertically) {
          Box(Modifier.size(6.dp).clip(CircleShape).background(if (!playing) Color(0xFF55555E) else if (voice) LED_VOICE else LED_GREEN))
          Spacer(Modifier.width(5.dp))
          Text(if (!playing) "Paused" else s.kind.label, fontSize = 9.sp, color = Color(0xFFB0B0B8), fontWeight = FontWeight.SemiBold)
        }
        Text("${mode.label} · tap to change", fontSize = 9.sp, color = Color(0xFF6E6E78), modifier = Modifier.align(Alignment.TopEnd))
      }
    }
  }
}

/** LED levels over time: instant attack, linear release, peak markers that hold then drop. */
private class LedMotion {
  val shown = FloatArray(Spectrum.BANDS)
  val peaks = FloatArray(Spectrum.BANDS)
  private val hold = FloatArray(Spectrum.BANDS)
  val meter = FloatArray(2)
  var kind by mutableStateOf(SoundKind.QUIET)

  /** Advances by [dt] seconds toward [s]; false once everything has settled at zero. */
  fun step(s: Spectrum, dt: Float): Boolean {
    var moving = false
    for (i in 0 until Spectrum.BANDS) {
      val v = s.bands[i]
      shown[i] = if (v >= shown[i]) v else maxOf(v, shown[i] - RELEASE_PER_SEC * dt)
      if (shown[i] >= peaks[i]) {
        peaks[i] = shown[i]; hold[i] = PEAK_HOLD_SEC
      } else if (hold[i] > 0f) hold[i] -= dt
      else peaks[i] = maxOf(shown[i], peaks[i] - PEAK_FALL_PER_SEC * dt)
      if (shown[i] > 0.001f || peaks[i] > 0.001f) moving = true
    }
    meter[0] = if (s.left >= meter[0]) s.left else maxOf(s.left, meter[0] - RELEASE_PER_SEC * dt)
    meter[1] = if (s.right >= meter[1]) s.right else maxOf(s.right, meter[1] - RELEASE_PER_SEC * dt)
    if (meter[0] > 0.001f || meter[1] > 0.001f) moving = true
    if (s.kind != kind) kind = s.kind
    return moving
  }

  private companion object {
    const val RELEASE_PER_SEC = 2.6f
    const val PEAK_HOLD_SEC = 0.3f
    const val PEAK_FALL_PER_SEC = 1.1f
  }
}

private val LED_GREEN = Color(0xFF30D158)
private val LED_AMBER = Color(0xFFFFB300)
private val LED_RED = Color(0xFFFF3B30)
private val LED_VOICE = Color(0xFF40C8F4)
private val LED_VOICE_TOP = Color(0xFF8E7CFF)
private val LED_OFF = Color(0xFF26262C)

private fun ledColor(frac: Float, voice: Boolean): Color = when {
  voice -> if (frac > 0.75f) LED_VOICE_TOP else LED_VOICE
  frac > 0.8f -> LED_RED
  frac > 0.55f -> LED_AMBER
  else -> LED_GREEN
}

private fun DrawScope.drawBars(values: FloatArray, peaks: FloatArray, voice: Boolean, segments: Int, columns: Int, showPeaks: Boolean) {
  val gap = 2.dp.toPx()
  val colW = (size.width - gap * (columns - 1)) / columns
  val segH = (size.height - gap * (segments - 1)) / segments
  for (c in 0 until columns) {
    val band = c * Spectrum.BANDS / columns // fewer columns: sample across the bands
    val lit = (values[band] * segments).roundToInt()
    val peakSeg = (peaks[band] * segments).roundToInt().coerceIn(0, segments)
    for (sgm in 0 until segments) {
      val on = sgm < lit
      val isPeak = showPeaks && sgm == peakSeg - 1 && peakSeg > lit
      drawRoundRect(
        color = if (on || isPeak) ledColor((sgm + 1f) / segments, voice) else LED_OFF,
        topLeft = Offset(c * (colW + gap), size.height - (sgm + 1) * segH - sgm * gap),
        size = androidx.compose.ui.geometry.Size(colW, segH),
        cornerRadius = CornerRadius(1.5.dp.toPx())
      )
    }
  }
}

private fun DrawScope.drawMeter(value: Float, voice: Boolean) {
  val segments = 24
  val gap = 2.dp.toPx()
  val w = (size.width - gap * (segments - 1)) / segments
  val lit = (value * segments).roundToInt()
  for (sgm in 0 until segments) {
    drawRoundRect(
      color = if (sgm < lit) ledColor((sgm + 1f) / segments, voice) else LED_OFF,
      topLeft = Offset(sgm * (w + gap), 0f),
      size = androidx.compose.ui.geometry.Size(w, size.height),
      cornerRadius = CornerRadius(1.5.dp.toPx())
    )
  }
}

/** Embedded album art (Android 10+), or a gradient tile with a note. */
@Composable
private fun AlbumArt(file: FileItem?, modifier: Modifier) {
  val context = LocalContext.current
  val art by produceState<Bitmap?>(initialValue = null, file?.id) {
    value = null
    val uri = file?.uri ?: return@produceState
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      value = withContext(Dispatchers.IO) { runCatching { context.contentResolver.loadThumbnail(uri, Size(720, 720), null) }.getOrNull() }
    }
  }
  Box(
    modifier.clip(RoundedCornerShape(18.dp)).background(
      Brush.linearGradient(listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary))
    ),
    contentAlignment = Alignment.Center
  ) {
    val bmp = art
    if (bmp != null) {
      Image(bmp.asImageBitmap(), contentDescription = "Album art", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    } else {
      Icon(Icons.Default.MusicNote, contentDescription = null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.fillMaxSize(0.4f))
    }
  }
}

// ============================================================== equalizer UI

@Composable
private fun EqualizerPanel(effects: AudioEffects) {
  // `version` re-runs this panel after each change without rebuilding the LED bands mid-drag.
  var version by remember { mutableIntStateOf(0) }
  fun change(block: () -> Unit) { block(); version++ }
  @Suppress("UNUSED_VARIABLE") val v = version
  Column(
    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 20.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp)
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Icon(Icons.Default.Equalizer, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
      Spacer(Modifier.width(8.dp))
      Text("Equalizer", fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
      if (effects.supported) AppSwitch(checked = effects.enabled, onCheckedChange = { on -> change { effects.setEnabled(on) } })
    }
    if (!effects.supported) {
      Text("This phone doesn't offer an equalizer to apps.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
      return@Column
    }

    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      FilterChip(
        selected = effects.enabled && effects.preset == -1, onClick = { change { effects.setEnabled(true) } },
        label = { Text("Custom", fontSize = 11.sp) }, modifier = Modifier.height(32.dp)
      )
      effects.presets.forEachIndexed { i, name ->
        FilterChip(
          selected = effects.enabled && effects.preset == i, onClick = { change { effects.usePreset(i) } },
          label = { Text(name, fontSize = 11.sp) }, modifier = Modifier.height(32.dp)
        )
      }
    }

    Surface(color = Color(0xFF101014), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
      Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
        (0 until effects.bandCount).forEach { band ->
          LedBand(
            level = effects.levels.getOrElse(band) { 0 },
            range = effects.levelRange,
            label = effects.bandLabel(band),
            active = effects.enabled,
            onChange = { lvl -> change { effects.setBand(band, lvl) } }
          )
        }
      }
    }
    Text("Drag a bar up or down. Low Hz = bass, high Hz = treble.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

    if (effects.hasBass) EffectSlider("Bass boost", Icons.Default.Speaker, effects.bassStrength, 1000) { x -> change { effects.setBass(x) } }
    if (effects.hasVirtualizer) EffectSlider("3D surround", Icons.Default.SurroundSound, effects.virtStrength, 1000) { x -> change { effects.setVirtualizer(x) } }
    if (effects.hasLoudness) EffectSlider("Volume boost", Icons.AutoMirrored.Filled.VolumeUp, effects.loudGain, 1500) { x -> change { effects.setLoudness(x) } }

    TextButton(onClick = { change { effects.reset() } }, modifier = Modifier.align(Alignment.End)) {
      Icon(Icons.Default.RestartAlt, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Reset to flat", fontSize = 12.sp)
    }
  }
}

private const val LED_SEGMENTS = 14

/** One equalizer band as a column of LEDs: green → amber → red, dim when the equalizer is off. */
@Composable
private fun LedBand(level: Int, range: IntRange, label: String, active: Boolean, onChange: (Int) -> Unit) {
  val span = (range.last - range.first).coerceAtLeast(1)
  val lit = (((level - range.first).toFloat() / span) * LED_SEGMENTS).roundToInt().coerceIn(1, LED_SEGMENTS)
  val currentOnChange by rememberUpdatedState(onChange)
  Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Text("${if (level > 0) "+" else ""}${(level / 100f).roundToInt()} dB", fontSize = 9.sp, color = Color(0xFFB0B0B8))
    Spacer(Modifier.height(4.dp))
    Column(
      Modifier.width(26.dp).height(150.dp).pointerInput(range) {
        fun levelAt(y: Float): Int {
          val frac = (1f - y / size.height).coerceIn(0f, 1f)
          return ((range.first + frac * span) / 100f).roundToInt() * 100 // 1 dB steps
        }
        awaitEachGesture {
          val down = awaitFirstDown()
          down.consume()
          currentOnChange(levelAt(down.position.y))
          while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull() ?: break
            if (!change.pressed) break
            currentOnChange(levelAt(change.position.y))
            change.consume()
          }
        }
      },
      verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
      for (seg in LED_SEGMENTS downTo 1) {
        val on = seg <= lit
        Box(
          Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(2.dp))
            .background(if (on && active) ledColor(seg.toFloat() / LED_SEGMENTS, voice = false) else if (on) Color(0xFF6E6E78) else LED_OFF)
        )
      }
    }
    Spacer(Modifier.height(4.dp))
    Text(label, fontSize = 9.sp, color = Color(0xFFB0B0B8))
  }
}

@Composable
private fun EffectSlider(title: String, icon: ImageVector, value: Int, max: Int, onChange: (Int) -> Unit) {
  var local by remember(value) { mutableFloatStateOf(value.toFloat()) }
  Column {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Icon(icon, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
      Spacer(Modifier.width(8.dp))
      Text(title, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, modifier = Modifier.weight(1f))
      Text("${(local / max * 100).roundToInt()}%", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    CompactSlider(value = local / max, onValueChange = { local = it * max }, onValueChangeFinished = { onChange(local.roundToInt()) })
  }
}

/** Slim slider (4 dp track, small round thumb) matching StorIQ's compact controls. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompactSlider(
  value: Float,
  onValueChange: (Float) -> Unit,
  modifier: Modifier = Modifier,
  onValueChangeFinished: (() -> Unit)? = null
) {
  val interaction = remember { MutableInteractionSource() }
  val colors = SliderDefaults.colors()
  Slider(
    value = value,
    onValueChange = onValueChange,
    onValueChangeFinished = onValueChangeFinished,
    interactionSource = interaction,
    modifier = modifier.height(28.dp),
    thumb = { Box(Modifier.size(14.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary)) },
    track = { state ->
      SliderDefaults.Track(
        sliderState = state,
        modifier = Modifier.height(4.dp),
        colors = colors,
        drawStopIndicator = null,
        thumbTrackGapSize = 0.dp
      )
    }
  )
}

package com.storiq.app.ui.screens

import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.layout.onSizeChanged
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
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import com.storiq.app.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import kotlin.math.pow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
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
import com.storiq.app.data.audio.songAlbum
import com.storiq.app.data.audio.Lyrics
import com.storiq.app.data.audio.HearingCare
import com.storiq.app.data.audio.SmartVolume
import com.storiq.app.data.audio.ToneControl
import com.storiq.app.data.audio.songArtist
import com.storiq.app.data.audio.songTitle
import com.storiq.app.data.audio.SoundKind
import com.storiq.app.data.audio.Spectrum
import com.storiq.app.ui.components.AppSwitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback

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
    // While the lock screen shows the line being sung, the real artist rides along in the extras.
    artist = p.mediaMetadata.extras?.getString(com.storiq.app.data.audio.AudioHub.BASE_ARTIST)
      ?: p.mediaMetadata.artist?.toString().orEmpty()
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


private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

// ============================================================== full player

/**
 * Wraps the artwork and title: drag left for the next song, right for the previous one.
 * The content follows the finger, then slides out and the new song slides in.
 */
@Composable
private fun SwipeToSkip(player: Player?, onHold: (() -> Unit)? = null, content: @Composable () -> Unit) {
  val haptic = LocalHapticFeedback.current
  val scope = rememberCoroutineScope()
  val offset = remember { Animatable(0f) }
  Box(
    Modifier
      .fillMaxWidth()
      .pointerInput(player) {
        val width = size.width.toFloat()
        val threshold = width * 0.22f
        detectHorizontalDragGestures(
          onDragEnd = {
            val dx = offset.value
            scope.launch {
              val p = player
              val goNext = dx < -threshold && p != null && p.hasNextMediaItem()
              val goPrev = dx > threshold && p != null
              if (goNext || goPrev) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                val dir = if (goNext) -1f else 1f
                offset.animateTo(dir * width, tween(140))
                if (goNext) p!!.seekToNextMediaItem()
                else if (p!!.hasPreviousMediaItem()) p.seekToPreviousMediaItem() else p.seekTo(0)
                offset.snapTo(-dir * width * 0.6f)
              }
              offset.animateTo(0f, tween(220))
            }
          },
          onDragCancel = { scope.launch { offset.animateTo(0f, tween(220)) } },
          onHorizontalDrag = { change, amount ->
            change.consume()
            // Resist when there is nowhere to go.
            val blocked = player == null || (amount < 0 && offset.value <= 0f && !player.hasNextMediaItem())
            scope.launch { offset.snapTo(offset.value + if (blocked) amount * 0.3f else amount) }
          }
        )
      }
      // Double-tap: play / pause. Hold: voice command.
      .pointerInput(player, onHold) {
        detectTapGestures(
          onDoubleTap = {
            player?.let { if (it.isPlaying) it.pause() else it.play() }
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
          },
          onLongPress = { onHold?.let { haptic.performHapticFeedback(HapticFeedbackType.LongPress); it() } }
        )
      }
      .graphicsLayer {
        translationX = offset.value
        alpha = 1f - (kotlin.math.abs(offset.value) / size.width.coerceAtLeast(1f)).coerceIn(0f, 0.6f)
      },
    contentAlignment = Alignment.Center
  ) { content() }
}

/** Full-screen player for the current queue, in the golden vintage look. Music keeps playing after it is closed. */
@Composable
fun AudioPlayerScreen(onDismiss: () -> Unit) = com.storiq.app.ui.theme.VintageTheme { AudioPlayerContent(onDismiss) }

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun AudioPlayerContent(onDismiss: () -> Unit) {
  val context = LocalContext.current
  val controller by AudioHub.controller.collectAsStateWithLifecycle()
  val queue by AudioHub.queue.collectAsStateWithLifecycle()
  val sleepAt by AudioHub.sleepAt.collectAsStateWithLifecycle()
  val resumedFrom by AudioHub.resumedFrom.collectAsStateWithLifecycle()
  val memory by AudioHub.memory.collectAsStateWithLifecycle()
  val muted by AudioHub.muted.collectAsStateWithLifecycle()
  val lyrics by AudioHub.lyrics.collectAsStateWithLifecycle()
  var showLyrics by rememberSaveable { mutableStateOf(false) }
  var fullLyrics by rememberSaveable { mutableStateOf(false) }
  val ui = rememberPlayerUi(controller)
  LaunchedEffect(Unit) { SmartVolume.ensureListening(context) }
  var showEq by remember { mutableStateOf(false) }
  var showQueue by remember { mutableStateOf(false) }
  var showHearing by remember { mutableStateOf(false) }
  var showHandsFree by remember { mutableStateOf(false) }
  var driving by rememberSaveable { mutableStateOf(false) }
  val voice = rememberVoiceCommand()
  var scrubbing by remember { mutableStateOf<Float?>(null) }
  remember { LedPrefs.init(context) }
  var visual by rememberSaveable { mutableStateOf(LedPrefs.defaultMode.value) }
  var showDisplaySettings by remember { mutableStateOf(false) }
  var fullLed by rememberSaveable { mutableStateOf(false) }
  var bedside by rememberSaveable { mutableStateOf(false) }
  var showLab by remember { mutableStateOf(false) }
  var hearingTest by remember { mutableStateOf(false) }
  val clean = LocalCleanUi.current
  // Clean layout: no empty black panel while the lights are off (the Lights tool turns them on).
  val showLed = !clean || visual != VisualMode.OFF
  val current = queue.getOrNull(ui.index)
  val p = controller
  remember { com.storiq.app.data.audio.ScreenCare.init(context) }
  val autoLyrics by com.storiq.app.data.audio.ScreenCare.autoLyrics.collectAsStateWithLifecycle()
  val bedsideAuto by com.storiq.app.data.audio.ScreenCare.bedsideAuto.collectAsStateWithLifecycle()
  val charging by com.storiq.app.data.audio.ScreenCare.charging.collectAsStateWithLifecycle()
  val lowBattery by com.storiq.app.data.audio.ScreenCare.lowBattery.collectAsStateWithLifecycle()
  // A song with synced lyrics starts: show the words (when asked to).
  LaunchedEffect(lyrics, autoLyrics) { if (autoLyrics && lyrics?.synced == true) showLyrics = true }
  // On the charger at night with music on: the bedside clock (once per opening of the player).
  var bedsideShown by remember { mutableStateOf(false) }
  LaunchedEffect(bedsideAuto, charging, ui.isPlaying) {
    if (bedsideAuto && charging && ui.isPlaying && !bedsideShown && com.storiq.app.data.audio.ScreenCare.isNight()) { bedside = true; bedsideShown = true }
  }
  LaunchedEffect(lowBattery) {
    if (lowBattery) Toast.makeText(context, "Battery low: the lights rest and the screen sleeps as usual", Toast.LENGTH_LONG).show()
  }

  FullScreenDialog(onDismissRequest = onDismiss) {
    // Synced lyrics on show: the screen stays awake to follow them (the full-screen views have their own).
    val touch = rememberKeepAwake(
      active = showLyrics && lyrics?.synced == true && !fullLyrics && !fullLed && !bedside && !driving,
      isPlaying = ui.isPlaying
    )
    Surface(
      modifier = Modifier.fillMaxSize().background(com.storiq.app.ui.theme.Vintage.background).then(touch),
      color = Color.Transparent, contentColor = MaterialTheme.colorScheme.onBackground
    ) {
      Column(
        // Android 15+ draws dialogs under the status and navigation bars: keep the player clear of them.
        modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 18.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
      ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
          IconButton(onClick = onDismiss) { Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Minimise player") }
          Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            if (!clean) Text("NOW PLAYING", fontSize = 10.sp, letterSpacing = 1.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (ui.count > 0) Text(
              "${ui.index + 1} of ${ui.count}", fontSize = 12.sp,
              fontWeight = if (clean) FontWeight.Medium else FontWeight.SemiBold,
              color = if (clean) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified
            )
          }
          IconButton(onClick = { showQueue = true }) { Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = "Queue") }
        }

        Spacer(Modifier.height(8.dp))
        // Swipe the artwork / title sideways to change song.
        SwipeToSkip(p, onHold = voice) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (showLyrics) {
          LyricsView(lyrics, ui.position, Modifier.fillMaxWidth().aspectRatio(1.5f), onExpand = { fullLyrics = true }) { ms -> p?.seekTo(ms) }
        } else {
          AlbumArt(current, Modifier.fillMaxWidth(if (clean) (if (showLed) 0.72f else 0.86f) else 0.66f).aspectRatio(1f), playing = ui.isPlaying, tonearm = true)
        }
        Spacer(Modifier.height(if (clean) 18.dp else 14.dp))

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
          // Classic: balances the heart + menu on the right so the title stays centred. Clean: title on the left.
          Spacer(Modifier.width(if (clean) 4.dp else if (current != null) 72.dp else 0.dp))
          Column(Modifier.weight(1f), horizontalAlignment = if (clean) Alignment.Start else Alignment.CenterHorizontally) {
            Text(
              (current?.songTitle ?: ui.title),
              fontSize = if (clean) 19.sp else 16.sp, fontWeight = FontWeight.Bold, maxLines = if (clean) 1 else 2,
              overflow = TextOverflow.Ellipsis, textAlign = if (clean) TextAlign.Start else TextAlign.Center
            )
            Text(
              listOf(current?.songArtist.orEmpty(), current?.songAlbum.orEmpty()).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { current?.groupTag.orEmpty() },
              fontSize = if (clean) 13.sp else 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
          }
          current?.let { SongActions(it) }
        }
        }
        }

        Spacer(Modifier.height(10.dp))
        // Live LED visualiser (tap to switch style).
        if (showLed) LedVisualizer(
          mode = visual,
          playing = ui.isPlaying,
          onFullScreen = { fullLed = true },
          modifier = Modifier.fillMaxWidth().height(74.dp).combinedClickable(
            onClick = { visual = LedPrefs.next(visual) },
            onLongClick = { showDisplaySettings = true },
            onLongClickLabel = "Display settings"
          )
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
          else memory?.let { Text("♪ $it", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary) }
          Spacer(Modifier.weight(1f))
          Text(Formatters.duration(ui.duration).ifBlank { "0:00" }, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        // Audiobooks and podcasts: 30-second jumps and silence skipping (resuming per file is automatic).
        if (ui.duration >= AudioHub.BOOK_MIN_MS) {
          val skipSilence by AudioHub.skipSilence.collectAsStateWithLifecycle()
          Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
            SmallChip("30 s", Icons.Default.Replay30) { AudioHub.jumpBy(-30_000) }
            SmallChip("Skip silence", Icons.Default.GraphicEq, selected = skipSilence) { AudioHub.setSkipSilence(context, !skipSilence) }
            SmallChip("30 s", Icons.Default.Forward30) { AudioHub.jumpBy(30_000) }
          }
        }
        if (clean) CleanControls(ui, p) else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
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
          IconButton(onClick = { p?.seekToNext() }, enabled = p != null) {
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

        Spacer(Modifier.height(6.dp))
        MasterVolume(muted, Modifier.fillMaxWidth().padding(horizontal = 4.dp), showPercent = !clean)

        Spacer(Modifier.weight(1f))
        VoiceStatus(Modifier.fillMaxWidth().padding(bottom = 6.dp))
        PlayerTools(
          onVoice = voice, onHandsFree = { showHandsFree = true }, onDrive = { driving = true }, onBedside = { bedside = true }, onSoundLab = { showLab = true },
          speed = ui.speed, onSpeed = { p?.let { it.playbackParameters = PlaybackParameters(SPEEDS[(SPEEDS.indexOf(ui.speed).coerceAtLeast(0) + 1) % SPEEDS.size], it.playbackParameters.pitch) } },
          lyricsSynced = lyrics?.synced == true, showLyrics = showLyrics, onLyrics = { showLyrics = !showLyrics },
          onHearing = { showHearing = true }, onEq = { showEq = true }, sleepAt = sleepAt, current = current,
          lights = if (clean) ({
            visual = if (visual == VisualMode.OFF) LedPrefs.defaultMode.value.takeIf { it != VisualMode.OFF } ?: VisualMode.SPECTRUM else VisualMode.OFF
            LedPrefs.setDefault(visual) // remembered next time the player opens
          }) else null,
          lightsOn = visual != VisualMode.OFF
        )
        Spacer(Modifier.height(6.dp))
      }
    }

    if (showHandsFree) {
      ModalBottomSheet(onDismissRequest = { showHandsFree = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        HandsFreePanel(onDrive = { showHandsFree = false; driving = true }, onBedside = { showHandsFree = false; bedside = true })
      }
    }
    if (driving) DrivingMode(current, ui.title, ui.isPlaying, p) { driving = false }
    if (showLab) {
      ModalBottomSheet(onDismissRequest = { showLab = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        SoundLabPanel(onHearingTest = { showLab = false; hearingTest = true })
      }
    }
    if (hearingTest) HearingTestDialog { hearingTest = false }
    if (bedside) BedsideClock(current, ui.title, lyrics, ui.isPlaying, p) { bedside = false }
    if (showEq) {
      ModalBottomSheet(onDismissRequest = { showEq = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        val fx = AudioHub.effects
        // Rebuilt when headphones come or go, so it shows that output's own settings.
        val onSpeakerNow by AudioHub.onSpeaker.collectAsStateWithLifecycle()
        if (fx != null) key(onSpeakerNow) { EqualizerPanel(fx) }
        else Text("Start playing to use the equalizer.", fontSize = 12.sp, modifier = Modifier.padding(20.dp))
      }
    }
    if (showDisplaySettings) {
      ModalBottomSheet(onDismissRequest = { showDisplaySettings = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        DisplaySettings(current = visual, onShow = { visual = it }) { m ->
          LedVisualizer(mode = m, playing = ui.isPlaying, modifier = Modifier.fillMaxWidth().height(74.dp))
        }
      }
    }
    if (fullLed) {
      FullScreenLed(
        visual, onModeChange = { visual = it },
        title = (current?.songTitle ?: ui.title), artist = current?.songArtist.orEmpty(), ui = ui, player = p
      ) { fullLed = false }
    }
    if (fullLyrics) {
      FullScreenLyrics(
        lyrics, (current?.songTitle ?: ui.title), current?.songArtist.orEmpty(), ui, p
      ) { fullLyrics = false }
    }
    if (showHearing) {
      ModalBottomSheet(onDismissRequest = { showHearing = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { HearingPanel() }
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
                  f.songTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp,
                  fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                  color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                )
                Text(f.songArtist.ifBlank { f.groupTag }, maxLines = 1, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

/**
 * The phone's media volume (the same one the side buttons change), kept in step with them.
 * The speaker icon at the end mutes/unmutes StorIQ only.
 */
@Composable
private fun MasterVolume(muted: Boolean, modifier: Modifier = Modifier, showPercent: Boolean = true) {
  val context = LocalContext.current
  val am = remember { context.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager }
  if (remember { am.isVolumeFixed }) return
  val stream = android.media.AudioManager.STREAM_MUSIC
  val max = remember { am.getStreamMaxVolume(stream).coerceAtLeast(1) }
  var level by remember { mutableIntStateOf(am.getStreamVolume(stream)) }
  var dragging by remember { mutableStateOf<Float?>(null) }
  DisposableEffect(Unit) {
    val receiver = object : android.content.BroadcastReceiver() {
      override fun onReceive(c: android.content.Context, i: android.content.Intent) {
        if (dragging == null) level = am.getStreamVolume(stream)
      }
    }
    androidx.core.content.ContextCompat.registerReceiver(
      context, receiver, android.content.IntentFilter("android.media.VOLUME_CHANGED_ACTION"),
      androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
    )
    onDispose { runCatching { context.unregisterReceiver(receiver) } }
  }
  val silent = muted || level == 0
  Row(modifier, verticalAlignment = Alignment.CenterVertically) {
    Icon(
      Icons.AutoMirrored.Filled.VolumeDown, contentDescription = null, modifier = Modifier.size(18.dp),
      tint = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.width(6.dp))
    CompactSlider(
      value = dragging ?: (level.toFloat() / max),
      onValueChange = { f ->
        dragging = f
        val idx = (f * max).roundToInt().coerceIn(0, max)
        if (idx != level) {
          runCatching { am.setStreamVolume(stream, idx, 0) }
          level = am.getStreamVolume(stream)
          if (idx > 0 && muted) AudioHub.setMuted(false)
        }
      },
      onValueChangeFinished = { dragging = null; level = am.getStreamVolume(stream) },
      modifier = Modifier.weight(1f).semantics { contentDescription = "Volume" }
    )
    Spacer(Modifier.width(6.dp))
    if (showPercent) Text(
      "${level * 100 / max}%", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.End, modifier = Modifier.width(34.dp)
    )
    IconButton(onClick = { AudioHub.setMuted(!muted) }, modifier = Modifier.size(32.dp)) {
      Icon(
        if (silent) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
        contentDescription = if (muted) "Unmute" else "Mute",
        tint = if (muted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(18.dp)
      )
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
/**
 * One tool in the player's grid: an icon with its short name always shown underneath (like the
 * quick settings panel). When on, the icon and name turn gold on a light tint. Long-press for more.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ToolIcon(icon: ImageVector, name: String, description: String = name, selected: Boolean = false, onClick: () -> Unit) {
  val context = LocalContext.current
  val haptic = LocalHapticFeedback.current
  val tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
  Column(
    Modifier.width(68.dp).clip(RoundedCornerShape(10.dp))
      .combinedClickable(
        onClick = onClick, onClickLabel = description,
        onLongClick = {
          haptic.performHapticFeedback(HapticFeedbackType.LongPress)
          Toast.makeText(context, description, Toast.LENGTH_SHORT).show()
        }
      )
      .semantics { contentDescription = description }
      .padding(vertical = 4.dp),
    horizontalAlignment = Alignment.CenterHorizontally
  ) {
    Box(
      Modifier.size(width = 40.dp, height = 28.dp).clip(RoundedCornerShape(14.dp))
        .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent),
      contentAlignment = Alignment.Center
    ) { Icon(icon, null, Modifier.size(20.dp), tint = tint) }
    Spacer(Modifier.height(3.dp))
    Text(
      name, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
      color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
      fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
    )
  }
}

/**
 * The player's extra tools in one row along the bottom: swipe sideways for more. Each icon has its
 * name underneath, which carries the setting ("Sleep 12m"); long-press any tool for a fuller description.
 */
@Composable
private fun PlayerTools(
  onVoice: () -> Unit, onHandsFree: () -> Unit, onDrive: () -> Unit, onBedside: () -> Unit, onSoundLab: () -> Unit,
  speed: Float, onSpeed: () -> Unit,
  lyricsSynced: Boolean, showLyrics: Boolean, onLyrics: () -> Unit,
  onHearing: () -> Unit, onEq: () -> Unit, sleepAt: Long, current: FileItem?,
  /** Clean layout: turns the LED lights on or off (they're hidden while off). */
  lights: (() -> Unit)? = null, lightsOn: Boolean = false
) {
  val context = LocalContext.current
  val auto by SmartVolume.autoLevel.collectAsStateWithLifecycle()
  val ambient by SmartVolume.ambient.collectAsStateWithLifecycle()
  val headphones by SmartVolume.headphones.collectAsStateWithLifecycle()
  val noise by SmartVolume.noiseDb.collectAsStateWithLifecycle()
  val gain by AudioHub.leveler.gain.collectAsStateWithLifecycle()
  val toggleNoise = rememberNoiseBoostToggle()
  val hearing by HearingCare.state.collectAsStateWithLifecycle()
  val fade by AudioHub.fadeSec.collectAsStateWithLifecycle()
  val overlap by AudioHub.overlap.collectAsStateWithLifecycle()
  var fadeMenu by remember { mutableStateOf(false) }
  var singing by remember { mutableStateOf(false) }
  val loop by AudioHub.loop.collectAsStateWithLifecycle()
  if (singing) SingDialog { singing = false }
  var casting by remember { mutableStateOf(false) }
  if (casting) CastSheet { casting = false }
  val castState by com.storiq.app.data.audio.CastHub.state.collectAsStateWithLifecycle()
  val onConnect by AudioHub.playOnConnect.collectAsStateWithLifecycle()
  val smartQueue by com.storiq.app.data.audio.SmartQueue.on.collectAsStateWithLifecycle()
  val karaoke by com.storiq.app.data.audio.Karaoke.on.collectAsStateWithLifecycle()
  val place by SmartVolume.currentPlace.collectAsStateWithLifecycle()
  val listening by com.storiq.app.data.audio.VoiceCommands.state.collectAsStateWithLifecycle()
  val karaokeNoEffect by com.storiq.app.data.audio.Karaoke.noEffect.collectAsStateWithLifecycle()
  LaunchedEffect(karaokeNoEffect) {
    if (karaokeNoEffect) Toast.makeText(context, "This song is recorded in mono, so karaoke can't take the voice out", Toast.LENGTH_LONG).show()
  }
  val fxOn = AudioHub.effects?.enabled == true
  var sleepMenu by remember { mutableStateOf(false) }
  val speedText = "${speed.toString().removeSuffix(".0")}×"
  val sleepText = when {
    sleepAt == -1L -> "end"
    sleepAt > 0 -> "${((sleepAt - System.currentTimeMillis()) / 60_000 + 1).coerceAtLeast(1)}m"
    else -> null
  }
  val level = hearing.levelDb
  val dose = (hearing.dose * 100).roundToInt()
  val scroll = rememberScrollState()
  val edge = MaterialTheme.colorScheme.background
  Box(Modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 2.dp)) {
      if (lights != null) ToolIcon(
        Icons.Default.GraphicEq, "Lights", if (lightsOn) "LED lights on. Tap to hide them" else "LED lights off. Tap to show them",
        selected = lightsOn, onClick = lights
      )
      ToolIcon(Icons.Default.Speed, "Speed $speedText", "Playback speed $speedText. Tap to change", selected = speed != 1f, onClick = onSpeed)
      val labOn = rememberSoundLabActive()
      val key by com.storiq.app.data.audio.SoundLab.key.collectAsStateWithLifecycle()
      ToolIcon(
        Icons.Default.Tune, if (key != 0) "Key ${com.storiq.app.data.audio.SoundLab.keyLabel(key)}" else "Sound",
        "Sound lab: hearing curve, key change, rooms, 8D, old songs, background sounds", selected = labOn, onClick = onSoundLab
      )
      ToolIcon(
        Icons.Default.Lyrics, "Lyrics",
        if (lyricsSynced) "Lyrics (they scroll with the song)" else "Lyrics", selected = showLyrics, onClick = onLyrics
      )
      ToolIcon(
        Icons.Default.MicExternalOn, if (karaoke) "Karaoke on" else "Karaoke",
        "Karaoke: turns the singer down so you can sing along with the lyrics", selected = karaoke && !karaokeNoEffect
      ) {
        val on = !karaoke
        com.storiq.app.data.audio.Karaoke.set(on)
        // Singing along needs the words.
        if (on && !showLyrics) onLyrics()
        Toast.makeText(context, if (on) "Karaoke on: the singer is turned down" else "Karaoke off", Toast.LENGTH_SHORT).show()
      }
      ToolIcon(
        Icons.Default.Repeat,
        when { loop == null -> "Practice"; loop!!.b == null -> "Mark B"; else -> "A–B on" },
        when {
          loop == null -> "Practice loop: tap at the start of a part (A), then at its end (B); it repeats. Slow it with Speed"
          loop!!.b == null -> "Practice loop: A at ${Formatters.duration(loop!!.a)}. Tap at the end of the part"
          else -> "Repeating ${Formatters.duration(loop!!.a)}–${Formatters.duration(loop!!.b!!)}. Tap to stop"
        },
        selected = loop != null
      ) {
        val l = AudioHub.stepLoop()
        Toast.makeText(
          context,
          when { l == null -> "Practice loop off"; l.b == null -> "A at ${Formatters.duration(l.a)}: now tap at the end of the part"; else -> "Repeating ${Formatters.duration(l.a)}–${Formatters.duration(l.b)}" },
          Toast.LENGTH_SHORT
        ).show()
      }
      ToolIcon(Icons.Default.RecordVoiceOver, "Sing", "Sing along: sing over the music without the singer, and save your version") { singing = true }
      ToolIcon(
        if (castState.connected) Icons.Default.CastConnected else Icons.Default.Cast, "Cast",
        "Cast to a TV or speaker on your Wi-Fi", selected = castState.connected
      ) { casting = true }
      ToolIcon(
        Icons.Default.Mic, "Voice", "Voice command: say \"next\", \"volume 40\", \"play …\"",
        selected = listening.phase == com.storiq.app.data.audio.VoiceCommands.Phase.LISTENING, onClick = onVoice
      )
      ToolIcon(Icons.Default.TouchApp, "Hands-free", "Headset button, gestures, song names, conversation, bedtime", onClick = onHandsFree)
      ToolIcon(Icons.Default.DirectionsCar, "Drive", "Driving mode: big buttons and voice", onClick = onDrive)
      ToolIcon(Icons.Default.Bedtime, "Bedside", "Bedside clock: big dim clock, the song and its lyrics", onClick = onBedside)
      ToolIcon(Icons.Default.Equalizer, "Equalizer", "Equalizer, bass and treble", selected = fxOn, onClick = onEq)
      ToolIcon(
        Icons.Default.HealthAndSafety,
        if (hearing.lowered) "Ears · low" else "Ears $dose%",
        when {
          hearing.lowered -> "Hearing care: volume lowered to protect your ears"
          level != null && level >= 85 -> "Hearing care: ${HearingCare.levelWord(level)} $level dB"
          else -> "Hearing care: $dose% of this week's safe listening used"
        },
        selected = hearing.limitOn || (level ?: 0) >= 85, onClick = onHearing
      )
      ToolIcon(
        Icons.Default.AutoFixHigh,
        if (auto && gain.autoDb > 0) "Auto +${gain.autoDb}dB" else "Auto volume",
        if (auto) "Auto volume on: evens out loud and quiet songs" else "Auto volume off: evens out loud and quiet songs",
        selected = auto
      ) { SmartVolume.setAutoLevel(context, !auto) }
      ToolIcon(
        Icons.Default.Hearing,
        when {
          ambient && place != null -> place!!.short + if (gain.noiseDb > 0) " +${gain.noiseDb}dB" else ""
          ambient && gain.noiseDb > 0 -> "Noise +${gain.noiseDb}dB"
          else -> "Noise boost"
        },
        when {
          !ambient -> "Noise boost off: sets volume and sound to where you are (bus, street, room)"
          !headphones -> "Noise boost: works with headphones only"
          noise == null -> "Noise boost: listening to the room"
          else -> "Noise boost: ${place?.label ?: SmartVolume.noiseWord(noise!!)}" + if (gain.noiseDb > 0) " +${gain.noiseDb} dB" else ""
        },
        selected = ambient, onClick = toggleNoise
      )
      Box {
        ToolIcon(
          Icons.Default.Waves, if (fade > 0) (if (overlap) "Mix ${fade}s" else "Fade ${fade}s") else "Fade",
          when {
            fade == 0 -> "Between songs: off. Tap to choose a fade or crossfade"
            overlap -> "Crossfade: the next song starts under the last $fade s"
            else -> "Fade between songs: $fade s out, then in"
          },
          selected = fade > 0
        ) { fadeMenu = true }
        DropdownMenu(expanded = fadeMenu, onDismissRequest = { fadeMenu = false }) {
          Text(
            "Fade: one song fades out, the next fades in. Crossfade: they overlap, like a DJ mix",
            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp).widthIn(max = 200.dp)
          )
          @Composable
          fun option(label: String, sec: Int, mix: Boolean) = DropdownMenuItem(
            text = { Text(label, fontSize = 13.sp, fontWeight = if (fade == sec && (sec == 0 || overlap == mix)) FontWeight.SemiBold else FontWeight.Normal) },
            leadingIcon = {
              if (fade == sec && (sec == 0 || overlap == mix)) Icon(Icons.Default.Check, null, Modifier.size(18.dp)) else Spacer(Modifier.size(18.dp))
            },
            onClick = { AudioHub.setFade(context, sec, mix); fadeMenu = false },
            modifier = Modifier.height(40.dp)
          )
          option("Off", 0, false)
          AudioHub.FADE_CHOICES.filter { it > 0 }.forEach { option("Fade $it s", it, false) }
          AudioHub.FADE_CHOICES.filter { it > 0 }.forEach { option("Crossfade $it s", it, true) }
        }
      }
      Box {
        ToolIcon(
          Icons.Default.Bedtime, if (sleepText != null) "Sleep $sleepText" else "Sleep",
          if (sleepText != null) "Sleep timer: stops in $sleepText" else "Sleep timer", selected = sleepAt != 0L
        ) { sleepMenu = true }
        DropdownMenu(expanded = sleepMenu, onDismissRequest = { sleepMenu = false }) {
          Text(
            "The music fades out gently before it stops",
            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp).widthIn(max = 180.dp)
          )
          SleepOption.entries.forEach { o ->
            DropdownMenuItem(text = { Text(o.label, fontSize = 13.sp) }, onClick = { AudioHub.setSleepTimer(o.minutes); sleepMenu = false })
          }
          val finish by AudioHub.finishSong.collectAsStateWithLifecycle()
          DropdownMenuItem(
            text = { Text("Finish the song first", fontSize = 13.sp) },
            leadingIcon = { if (finish) Icon(Icons.Default.Check, null, Modifier.size(18.dp)) else Spacer(Modifier.size(18.dp)) },
            onClick = { AudioHub.setFinishSong(context, !finish) },
            modifier = Modifier.height(40.dp)
          )
        }
      }
      ToolIcon(
        Icons.Default.Headphones, "Auto-play",
        if (onConnect) "Auto-play on: the paused song plays when headphones connect" else "Auto-play off: tap to play when headphones connect",
        selected = onConnect
      ) {
        AudioHub.setPlayOnConnect(context, !onConnect)
        Toast.makeText(
          context,
          if (!onConnect) "The paused song plays when headphones or Bluetooth connect" else "Won't play by itself when headphones connect",
          Toast.LENGTH_SHORT
        ).show()
      }
      ToolIcon(
        Icons.Default.AllInclusive, "Similar",
        if (smartQueue) "Keep playing similar songs: on" else "Keep playing similar songs when the list ends",
        selected = smartQueue
      ) {
        com.storiq.app.data.audio.SmartQueue.setOn(context, !smartQueue)
        Toast.makeText(
          context,
          if (!smartQueue) "When the list ends, similar songs from your library keep playing" else "The list stops at its last song",
          Toast.LENGTH_SHORT
        ).show()
      }
      val party by com.storiq.app.data.audio.PartyQueue.state.collectAsStateWithLifecycle()
      var partyOpen by remember { mutableStateOf(false) }
      ToolIcon(Icons.Default.Celebration, "Party", if (party != null) "Party queue: on" else "Party queue: friends add songs", selected = party != null) { partyOpen = true }
      if (partyOpen) PartyDialog { partyOpen = false }
      if (current != null) {
        ToolIcon(Icons.Default.Share, "Share", "Share this song") { shareFile(context, current) }
        ToolIcon(Icons.AutoMirrored.Filled.OpenInNew, "Open with", "Open with another app") { openWith(context, current) }
      }
    }
    // Soft edges show there is more to swipe to on that side.
    if (scroll.canScrollBackward) Box(
      Modifier.matchParentSize().wrapContentWidth(Alignment.Start).width(28.dp)
        .background(Brush.horizontalGradient(listOf(edge, Color.Transparent)))
    )
    if (scroll.canScrollForward) Box(
      Modifier.matchParentSize().wrapContentWidth(Alignment.End).width(28.dp)
        .background(Brush.horizontalGradient(listOf(Color.Transparent, edge)))
    )
  }
}

/**
 * The clean layout's five controls: shuffle, previous, play, next, repeat. Hold previous / next
 * to jump back / forward 10 seconds.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun CleanControls(ui: PlayerUiState, p: Player?) {
  val haptic = LocalHapticFeedback.current
  val dim = MaterialTheme.colorScheme.onSurfaceVariant
  @Composable
  fun skip(icon: ImageVector, name: String, onTap: () -> Unit, onHold: () -> Unit) = Box(
    Modifier.size(52.dp).clip(CircleShape)
      .combinedClickable(onClick = onTap, onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onHold() }, onLongClickLabel = name)
      .semantics { contentDescription = name },
    contentAlignment = Alignment.Center
  ) { Icon(icon, null, Modifier.size(34.dp)) }
  Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
    IconButton(onClick = { p?.shuffleModeEnabled = !ui.shuffle }) {
      Icon(Icons.Default.Shuffle, contentDescription = "Shuffle", tint = if (ui.shuffle) MaterialTheme.colorScheme.primary else dim)
    }
    skip(Icons.Default.SkipPrevious, "Previous (hold: back 10 seconds)", { p?.seekToPrevious() }, { p?.seekBack() })
    FilledIconButton(
      onClick = { p?.let { if (it.isPlaying) it.pause() else { if (it.playbackState == Player.STATE_ENDED) it.seekTo(0); it.play() } } },
      modifier = Modifier.size(66.dp)
    ) {
      Icon(if (ui.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = if (ui.isPlaying) "Pause" else "Play", modifier = Modifier.size(36.dp))
    }
    skip(Icons.Default.SkipNext, "Next (hold: forward 10 seconds)", { p?.seekToNext() }, { p?.seekForward() })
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
        tint = if (ui.repeat != Player.REPEAT_MODE_OFF) MaterialTheme.colorScheme.primary else dim
      )
    }
  }
}

@Composable
internal fun SmallChip(label: String, icon: ImageVector, selected: Boolean = false, onClick: () -> Unit) {
  FilterChip(
    selected = selected,
    onClick = onClick,
    label = { Text(label, fontSize = 11.sp) },
    leadingIcon = { Icon(icon, null, Modifier.size(15.dp)) },
    modifier = Modifier.height(32.dp)
  )
}

// ============================================================== mini player

/**
 * Where the sung part of [text] may end at most [n] characters in: never inside a letter. Telugu,
 * Hindi and the other Indian scripts build one letter from several characters (a consonant, its
 * vowel sign, a halant joining the next consonant); splitting there drew broken letters.
 */
internal fun safeSplit(text: String, n: Int): Int {
  if (n <= 0) return 0
  if (n >= text.length) return text.length
  val bi = android.icu.text.BreakIterator.getCharacterInstance()
  bi.setText(text)
  var b = if (bi.isBoundary(n)) n else bi.preceding(n)
  fun joined(at: Int): Boolean {
    if (at <= 0 || at >= text.length) return false
    val before = text[at - 1]; val here = text[at]
    val halant = before in "\u094D\u09CD\u0A4D\u0ACD\u0B4D\u0BCD\u0C4D\u0CCD\u0D4D"
    val mark = Character.getType(here).let { it == Character.NON_SPACING_MARK.toInt() || it == Character.COMBINING_SPACING_MARK.toInt() || it == Character.ENCLOSING_MARK.toInt() }
    return halant || mark || here == '\u200C' || here == '\u200D' || before == '\u200D'
  }
  while (b > 0 && joined(b)) b = bi.preceding(b).let { if (it == android.icu.text.BreakIterator.DONE) 0 else it }
  return b.coerceAtLeast(0)
}

/** Slim bar above the bottom navigation while something is queued; tap to open the full player. */
@Composable
fun MiniPlayer(onOpen: () -> Unit) = com.storiq.app.ui.theme.VintageTheme { MiniPlayerContent(onOpen) }

@Composable
private fun MiniPlayerContent(onOpen: () -> Unit) {
  val controller by AudioHub.controller.collectAsStateWithLifecycle()
  val queue by AudioHub.queue.collectAsStateWithLifecycle()
  val muted by AudioHub.muted.collectAsStateWithLifecycle()
  val ui = rememberPlayerUi(controller)
  if (controller == null || ui.count == 0) {
    // Nothing queued since a restart: offer to carry on where the music stopped.
    if (queue.isEmpty()) ResumeBar()
    return
  }
  val current = queue.getOrNull(ui.index)
  Surface(
    color = if (com.storiq.app.ui.theme.Vintage.on) com.storiq.app.ui.theme.Vintage.Walnut else MaterialTheme.colorScheme.secondaryContainer,
    contentColor = if (com.storiq.app.ui.theme.Vintage.on) com.storiq.app.ui.theme.Vintage.Cream else MaterialTheme.colorScheme.onSecondaryContainer,
    tonalElevation = if (com.storiq.app.ui.theme.Vintage.on) 0.dp else 3.dp
  ) {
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
        // The playing song's cover (a turning record when it has none).
        AlbumArt(current, Modifier.size(36.dp), corner = 6.dp, playing = ui.isPlaying)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
          Text(current?.songTitle ?: ui.title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
          Text(
            (current?.songArtist ?: ui.artist).ifBlank { current?.groupTag.orEmpty() },
            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
          )
        }
        // Six buttons share the row: slightly smaller targets leave room for the song name.
        MuteButton(muted, compact = true)
        IconButton(onClick = { controller?.seekToPrevious() }, enabled = controller != null, modifier = Modifier.size(40.dp)) {
          Icon(Icons.Default.SkipPrevious, contentDescription = "Previous", modifier = Modifier.size(22.dp))
        }
        IconButton(onClick = { controller?.let { if (it.isPlaying) it.pause() else it.play() } }, modifier = Modifier.size(44.dp)) {
          Icon(if (ui.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = if (ui.isPlaying) "Pause" else "Play", modifier = Modifier.size(26.dp))
        }
        IconButton(onClick = { controller?.seekToNext() }, enabled = controller != null, modifier = Modifier.size(40.dp)) {
          Icon(Icons.Default.SkipNext, contentDescription = "Next", modifier = Modifier.size(22.dp))
        }
        IconButton(onClick = { AudioHub.stop() }, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.Close, contentDescription = "Stop and close", modifier = Modifier.size(18.dp)) }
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
private fun LedVisualizer(
  mode: VisualMode,
  playing: Boolean,
  modifier: Modifier,
  compact: Boolean = false,
  /** Full-screen size: more LED segments, bigger labels. */
  big: Boolean = false,
  /** Shows a small full-screen button in the corner when set. */
  onFullScreen: (() -> Unit)? = null
) {
  // Low battery: the lights rest, to save power.
  val lowBattery by com.storiq.app.data.audio.ScreenCare.lowBattery.collectAsStateWithLifecycle()
  val live = playing && !lowBattery
  val anim = remember { LedMotion() }
  // Redraw on every screen frame: rise instantly with the music, fall at a steady speed.
  var tick by remember { mutableLongStateOf(0L) }
  LaunchedEffect(live) {
    var last = 0L
    while (isActive) {
      val now = withFrameNanos { it }
      val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceIn(0f, 0.1f)
      last = now
      val moving = anim.step(if (live) AudioHub.spectrum.value else Spectrum.EMPTY, dt)
      tick = now
      if (!live && !moving) break
    }
  }
  val shown = anim.shown
  val peaks = anim.peaks
  val meter = anim.meter
  val voice = anim.kind == SoundKind.VOICE
  val s = anim
  val name by LedPrefs.name.collectAsStateWithLifecycle()
  val nameStyle by LedPrefs.style.collectAsStateWithLifecycle()

  if (compact) {
    Canvas(modifier) { tick; drawBars(shown, peaks, voice, segments = 6, columns = 5, showPeaks = false) }
    return
  }
  Surface(color = com.storiq.app.ui.theme.Vintage.Panel, shape = RoundedCornerShape(12.dp), modifier = modifier) {
    Box(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp)) {
      if (onFullScreen != null) {
        Icon(
          Icons.Default.Fullscreen, contentDescription = "Full-screen display",
          tint = com.storiq.app.ui.theme.Vintage.PanelText,
          modifier = Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp).size(20.dp).clickable(onClick = onFullScreen)
        )
      }
      when (mode) {
        VisualMode.SPECTRUM -> Canvas(Modifier.fillMaxSize().padding(top = 14.dp)) {
          tick
          drawBars(shown, peaks, voice, segments = if (big) 24 else 10, columns = Spectrum.BANDS, showPeaks = true)
        }
        VisualMode.MIRROR -> Canvas(Modifier.fillMaxSize().padding(top = 14.dp)) { tick; drawMirror(shown, peaks, voice, half = if (big) 12 else 5) }
        VisualMode.PEAKS -> Canvas(Modifier.fillMaxSize().padding(top = 14.dp)) { tick; drawPeakDots(shown, peaks, voice, segments = if (big) 24 else 10) }
        VisualMode.SCOPE -> Canvas(Modifier.fillMaxSize().padding(top = 14.dp)) { tick; drawScope(anim.wave, anim.scopeGain) }
        VisualMode.EYE -> StereoPair(Modifier.fillMaxSize().padding(top = 12.dp)) { i, ch, _ ->
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text(ch, fontSize = 10.sp, color = com.storiq.app.ui.theme.Vintage.PanelText)
            Spacer(Modifier.width(6.dp))
            Canvas(Modifier.padding(4.dp).aspectRatio(1f)) { tick; drawMagicEye(meter[i], ch) }
          }
        }
        VisualMode.RADIAL -> Canvas(Modifier.fillMaxSize().padding(top = 14.dp)) {
          tick; drawRadial(shown, peaks, maxOf(meter[0], meter[1]), voice, segments = if (big) 12 else 5)
        }
        VisualMode.WATERFALL -> Canvas(Modifier.fillMaxSize().padding(top = 18.dp)) { tick; drawWaterfall(anim.history, voice, rows = if (big) 30 else 9) }
        VisualMode.DOTWAVE -> Canvas(Modifier.fillMaxSize().padding(top = 14.dp)) {
          tick; drawDotWave(anim.wave, anim.scopeGain, voice, columns = if (big) 26 else 40)
        }
        VisualMode.CENTER -> Canvas(Modifier.fillMaxSize().padding(top = 14.dp)) { tick; drawCenterOut(shown, peaks, voice, segments = if (big) 24 else 10) }
        VisualMode.FLAMES -> Canvas(Modifier.fillMaxSize().padding(top = 14.dp)) { tick; drawFlames(shown, peaks, segments = if (big) 24 else 10) }
        VisualMode.BUBBLES -> Canvas(Modifier.fillMaxSize().padding(top = 14.dp)) { tick; drawBubbles(shown, peaks, voice) }
        VisualMode.CURVE -> Canvas(Modifier.fillMaxSize().padding(top = 16.dp)) { tick; drawCurve(shown, peaks, voice) }
        VisualMode.ARCS -> StereoPair(Modifier.fillMaxSize().padding(top = 14.dp)) { i, ch, _ ->
          Row(verticalAlignment = Alignment.Bottom) {
            Text(ch, fontSize = 10.sp, color = com.storiq.app.ui.theme.Vintage.PanelText)
            Spacer(Modifier.width(6.dp))
            Canvas(Modifier.padding(4.dp).aspectRatio(2f)) { tick; drawArc(meter[i], voice) }
          }
        }
        VisualMode.SCANNER -> Canvas(Modifier.fillMaxSize().padding(top = 18.dp, bottom = if (big) 8.dp else 2.dp)) {
          tick; drawScanner(anim.sweep, maxOf(meter[0], meter[1]), voice, leds = if (big) 16 else 28)
        }
        VisualMode.RAIN -> Canvas(Modifier.fillMaxSize().padding(top = 14.dp)) { tick; drawCodeRain(shown, anim.rain, voice, rows = if (big) 26 else 9) }
        VisualMode.RIPPLES -> Canvas(Modifier.fillMaxSize().padding(top = 16.dp)) { tick; drawRipples(anim.history, voice, rings = if (big) 16 else 6) }
        VisualMode.SKYLINE -> Canvas(Modifier.fillMaxSize().padding(top = if (big) 14.dp else 20.dp)) { tick; drawSkyline(shown, peaks, maxOf(meter[0], meter[1]), voice, big) }
        VisualMode.HEARTBEAT -> Canvas(Modifier.fillMaxSize().padding(top = 16.dp)) { tick; drawHeartbeat(anim.history, shown, voice) }
        VisualMode.FIREWORKS -> Canvas(Modifier.fillMaxSize().padding(top = 14.dp)) { tick; drawFireworks(anim.history, anim.firstRow, voice, big) }
        VisualMode.WARP -> Canvas(Modifier.fillMaxSize().padding(top = 14.dp)) { tick; drawWarp(anim.clock, maxOf(meter[0], meter[1]), voice, big) }
        VisualMode.LAVA -> Canvas(Modifier.fillMaxSize().padding(top = 16.dp)) { tick; drawLava(shown, anim.clock, voice, big) }
        VisualMode.PIANO -> Canvas(Modifier.fillMaxSize().padding(top = 18.dp)) { tick; drawPiano(shown, voice) }
        VisualMode.DISCO -> Canvas(Modifier.fillMaxSize().padding(top = 16.dp)) { tick; drawDisco(shown, anim.clock, voice, big) }
        VisualMode.HELIX -> Canvas(Modifier.fillMaxSize().padding(top = 16.dp)) { tick; drawHelix(shown, anim.clock, voice, big) }
        VisualMode.BLOB -> Canvas(Modifier.fillMaxSize().padding(top = 16.dp)) { tick; drawBlob(shown, maxOf(meter[0], meter[1]), anim.clock, voice) }
        VisualMode.GALAXY -> Canvas(Modifier.fillMaxSize().padding(top = 14.dp)) { tick; drawGalaxy(shown, anim.clock, voice, big) }
        VisualMode.KALEIDO -> Canvas(Modifier.fillMaxSize().padding(top = 14.dp)) { tick; drawKaleidoscope(shown, anim.clock, voice) }
        VisualMode.BARS3D -> Canvas(Modifier.fillMaxSize().padding(top = 16.dp)) { tick; draw3dBars(shown, peaks, voice) }
        VisualMode.NAME -> Canvas(Modifier.fillMaxSize().padding(top = 17.dp)) {
          tick
          drawName(name, nameStyle, shown, maxOf(meter[0], meter[1]), tick / 1e9f, playing)
        }
        VisualMode.METER -> Column(Modifier.fillMaxSize().padding(top = 16.dp), verticalArrangement = Arrangement.SpaceEvenly) {
          listOf("L", "R").forEach { ch ->
            Row(verticalAlignment = Alignment.CenterVertically) {
              Text(ch, fontSize = 10.sp, lineHeight = 10.sp, color = com.storiq.app.ui.theme.Vintage.PanelText, modifier = Modifier.width(14.dp))
              Canvas(Modifier.weight(1f).height(if (big) 36.dp else 12.dp)) { tick; drawMeter(meter[if (ch == "L") 0 else 1], voice) }
            }
          }
        }
        VisualMode.ANALOG -> StereoPair(Modifier.fillMaxSize().padding(top = 14.dp)) { i, ch, tall ->
          val measurer = rememberTextMeasurer()
          // Meters keep their wide face; stacked on a tall screen, side by side on a wide one.
          Canvas(if (tall) Modifier.fillMaxWidth().padding(4.dp).aspectRatio(1.7f) else Modifier.fillMaxSize().padding(horizontal = 4.dp)) {
            tick; drawVu(anim.needles[i], anim.vuPeak[i] > 0f, ch, measurer)
          }
        }
        VisualMode.OFF -> Text("Visualiser off · tap to turn on", fontSize = 11.sp, color = com.storiq.app.ui.theme.Vintage.PanelDim, modifier = Modifier.align(Alignment.Center))
      }
      if (mode != VisualMode.OFF) {
        Row(Modifier.align(Alignment.TopStart), verticalAlignment = Alignment.CenterVertically) {
          Box(Modifier.size(6.dp).clip(CircleShape).background(if (!playing) com.storiq.app.ui.theme.Vintage.pick(Color(0xFF5A4A36), Color(0xFF55555E)) else if (voice) LED_VOICE else LED_GREEN))
          Spacer(Modifier.width(5.dp))
          Text(if (!playing) "Paused" else s.kind.label, fontSize = 9.sp, color = com.storiq.app.ui.theme.Vintage.PanelText, fontWeight = FontWeight.SemiBold)
        }
        Text(
          "${mode.label} · tap to change · hold for settings",
          fontSize = if (big) 11.sp else 9.sp, color = com.storiq.app.ui.theme.Vintage.PanelDim,
          modifier = Modifier.align(Alignment.TopEnd).padding(end = if (onFullScreen != null) 22.dp else 0.dp)
        )
      }
    }
  }
}

/**
 * Left and right gauges: side by side on a wide panel, one above the other on a tall one (the
 * full-screen display held upright). [gauge] gets the channel index, its label and whether it's tall.
 */
@Composable
private fun StereoPair(modifier: Modifier, gauge: @Composable (Int, String, Boolean) -> Unit) {
  BoxWithConstraints(modifier) {
    val tall = maxHeight > maxWidth
    if (tall) Column(Modifier.fillMaxSize()) {
      listOf("L", "R").forEachIndexed { i, ch ->
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { gauge(i, ch, true) }
      }
    } else Row(Modifier.fillMaxSize()) {
      listOf("L", "R").forEachIndexed { i, ch ->
        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) { gauge(i, ch, false) }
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
  val needles = floatArrayOf(VU_REST, VU_REST)
  val vuPeak = FloatArray(2)
  /** Oscilloscope trace (eased between frames) and its auto gain. */
  val wave = FloatArray(Spectrum.WAVE)
  var scopeGain = 4f
  var kind by mutableStateOf(SoundKind.QUIET)
  /** Recent spectrum lines for the waterfall, oldest first; one every [ROW_SEC]. */
  val history = ArrayList<FloatArray>()
  private var sinceRow = 0f
  /** Scanner: sweeps so far (0..1 = there and back); faster when louder. */
  var sweep = 0f
  /** Code rain: how far each band's stream has fallen, in rows; faster when that band is louder. */
  val rain = FloatArray(Spectrum.BANDS) { it * 2.7f }
  /** Warp speed and lava lamp: a clock that runs faster when the music is louder. */
  var clock = 0f
  /** How many lines the history has ever had: numbers its oldest line, so fireworks keep their place. */
  var firstRow = 0L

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
    // Analog VU needles: ~300 ms ballistics; 0 VU = -18 dBFS.
    floatArrayOf(s.left, s.right).forEachIndexed { i, v ->
      val target = if (v <= 0f) VU_REST else (v * 50f - 50f + 18f).coerceIn(VU_REST, 4f)
      needles[i] += (target - needles[i]) * (1f - kotlin.math.exp(-dt / 0.3f))
      vuPeak[i] = if (target > 2f) 0.5f else maxOf(0f, vuPeak[i] - dt)
      if (kotlin.math.abs(needles[i] - target) > 0.05f || vuPeak[i] > 0f) moving = true
    }
    var peak = 0f
    for (i in wave.indices) {
      wave[i] += (s.wave[i] - wave[i]) * 0.6f
      peak = maxOf(peak, kotlin.math.abs(wave[i]))
      if (kotlin.math.abs(wave[i]) > 0.002f) moving = true
    }
    // Quiet songs still fill the screen; loud ones aren't clipped. Gain changes slowly.
    val wanted = (0.8f / peak.coerceAtLeast(0.05f)).coerceIn(1f, 16f)
    scopeGain += (wanted - scopeGain) * (1f - kotlin.math.exp(-dt / 0.5f))
    if (s.kind != kind) kind = s.kind
    val loud = maxOf(meter[0], meter[1])
    if (loud > 0.001f) {
      sweep = (sweep + dt * (0.3f + 1.4f * loud)) % 1000f
      for (i in rain.indices) rain[i] = (rain[i] + dt * (3f + 14f * shown[i])) % 10_000f
      clock = (clock + dt * (0.25f + 1.8f * loud)) % 100_000f
    }
    sinceRow += dt
    if (sinceRow >= ROW_SEC) {
      sinceRow = 0f
      history.add(shown.copyOf())
      if (history.size > HISTORY) { history.removeAt(0); firstRow++ }
    }
    if (history.any { line -> line.any { it > 0.01f } }) moving = true
    return moving
  }

  private companion object {
    const val RELEASE_PER_SEC = 2.6f
    const val PEAK_HOLD_SEC = 0.3f
    const val PEAK_FALL_PER_SEC = 1.1f
    const val ROW_SEC = 0.12f
    const val HISTORY = 32
  }
}

internal val LED_GREEN_C get() = LED_GREEN
internal val LED_AMBER_C get() = LED_AMBER
internal val LED_RED_C get() = LED_RED
internal val LED_VOICE_C get() = LED_VOICE
internal val LED_VOICE_TOP_C get() = LED_VOICE_TOP
private val LED_GREEN = Color(0xFF30D158)
private val LED_AMBER = Color(0xFFFFB300)
private val LED_RED = Color(0xFFFF3B30)
private val LED_VOICE = Color(0xFF40C8F4)
private val LED_VOICE_TOP = Color(0xFF8E7CFF)
internal val LED_OFF: Color get() = com.storiq.app.ui.theme.Vintage.pick(Color(0xFF2A2018), Color(0xFF26262C))

internal fun ledColor(frac: Float, voice: Boolean): Color = when {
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

/**
 * Embedded album art (Android 10+), or a vinyl record on a gradient tile: it turns while [playing],
 * and with [tonearm] (the full player) an arm swings onto it.
 */
@Composable
internal fun AlbumArt(
  file: FileItem?, modifier: Modifier, corner: androidx.compose.ui.unit.Dp = 18.dp,
  playing: Boolean = false, tonearm: Boolean = false
) {
  val context = LocalContext.current
  // A cover found online (for songs with no picture or a download site's banner) wins.
  val found by com.storiq.app.data.audio.AudioHub.cover.collectAsState()
  val cover = found?.takeIf { it.id == file?.id }
  val changes by com.storiq.app.data.audio.AlbumArtStore.changes.collectAsState()
  val art by produceState<Bitmap?>(initialValue = null, file?.id, cover, changes) {
    if (cover != null) {
      value = withContext(Dispatchers.Default) { runCatching { android.graphics.BitmapFactory.decodeByteArray(cover.bytes, 0, cover.bytes.size) }.getOrNull() }
      if (value != null) return@produceState
    }
    // The song's own picture, unless it's a download site's banner (then the note tile shows).
    val f = file ?: run { value = null; return@produceState }
    value = withContext(Dispatchers.IO) { com.storiq.app.data.audio.AlbumArtStore.picture(context, f, 720) }
  }
  Box(
    modifier.clip(RoundedCornerShape(corner)).background(
      Brush.linearGradient(listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary))
    ),
    contentAlignment = Alignment.Center
  ) {
    val bmp = art
    if (bmp != null) {
      Image(bmp.asImageBitmap(), contentDescription = "Album art", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    } else {
      RecordArt(Modifier.fillMaxSize(), playing = playing, tonearm = tonearm)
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
    val onSpeaker by AudioHub.onSpeaker.collectAsStateWithLifecycle()
    Row(verticalAlignment = Alignment.CenterVertically) {
      Icon(
        if (onSpeaker) Icons.Default.Speaker else Icons.Default.Headphones, null, Modifier.size(14.dp),
        tint = MaterialTheme.colorScheme.primary
      )
      Spacer(Modifier.width(6.dp))
      Text(
        if (onSpeaker) "Settings for the phone speaker. Headphones keep their own and switch back by themselves."
        else "Settings for headphones. The phone speaker keeps its own.",
        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
      )
    }
    if (!effects.supported) {
      Text("This phone doesn't offer an equalizer to apps. Bass and Treble below still work.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
      ToneSection()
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

    Surface(color = com.storiq.app.ui.theme.Vintage.Panel, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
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

    ToneSection()

    if (effects.hasBass) EffectSlider("Bass boost", Icons.Default.Speaker, effects.bassStrength, 1000) { x -> change { effects.setBass(x) } }
    if (effects.hasVirtualizer) EffectSlider("3D surround", Icons.Default.SurroundSound, effects.virtStrength, 1000) { x -> change { effects.setVirtualizer(x) } }
    if (effects.hasLoudness) EffectSlider("Volume boost", Icons.AutoMirrored.Filled.VolumeUp, effects.loudGain, 1500) { x -> change { effects.setLoudness(x) } }

    TextButton(onClick = { change { effects.reset() } }, modifier = Modifier.align(Alignment.End)) {
      Icon(Icons.Default.RestartAlt, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Reset to flat", fontSize = 12.sp, maxLines = 1, softWrap = false)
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
    Text("${if (level > 0) "+" else ""}${(level / 100f).roundToInt()} dB", fontSize = 9.sp, color = com.storiq.app.ui.theme.Vintage.PanelText)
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
            .background(if (on && active) ledColor(seg.toFloat() / LED_SEGMENTS, voice = false) else if (on) com.storiq.app.ui.theme.Vintage.PanelDim else LED_OFF)
        )
      }
    }
    Spacer(Modifier.height(4.dp))
    Text(label, fontSize = 9.sp, color = com.storiq.app.ui.theme.Vintage.PanelText)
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

// ============================================================== lyrics

/** Lyrics in place of the album art: synced lines highlight and scroll along (tap a line to jump). */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun LyricsView(
  lyrics: Lyrics?,
  positionMs: Long,
  modifier: Modifier,
  /** Big text for the full-screen view. */
  large: Boolean = false,
  /** Shows a "full screen" button when set. */
  onExpand: (() -> Unit)? = null,
  /** False hides the timing button and the edit links under the lyrics (lyrics-only view). */
  tools: Boolean = true,
  /** Sideways full screen: a little bigger, and the sung line nearer the middle. */
  wide: Boolean = false,
  onSeek: (Long) -> Unit
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val lookup by AudioHub.lyricsLookup.collectAsStateWithLifecycle()
  val offset by AudioHub.lyricsOffset.collectAsStateWithLifecycle()
  var pasting by remember { mutableStateOf(false) }
  var searching by remember { mutableStateOf(false) }
  var syncing by remember { mutableStateOf(false) }
  var timing by remember { mutableStateOf(false) }
  var scriptMenu by remember { mutableStateOf(false) }
  var holdLine by remember { mutableIntStateOf(-1) }
  // Meaning in English under each line (translated on the phone).
  LaunchedEffect(Unit) { com.storiq.app.data.audio.LyricsMeaning.init(context) }
  val meaningOn by com.storiq.app.data.audio.LyricsMeaning.on.collectAsStateWithLifecycle()
  val meaningTo by com.storiq.app.data.audio.LyricsMeaning.target.collectAsStateWithLifecycle()
  // What the lyrics are written in: worked out, or chosen for this song (e.g. Telugu typed in English letters).
  val songId = AudioHub.currentSongItem()?.id.orEmpty()
  var meaningFrom by remember(songId) { mutableStateOf(com.storiq.app.data.audio.LyricsMeaning.fromFor(context, songId)) }
  var fromMenu by remember { mutableStateOf(false) }
  val romanized = meaningFrom.startsWith("latin:")
  val meaningLang = remember(lyrics, meaningTo, meaningFrom) { lyrics?.let { l -> com.storiq.app.data.audio.LyricsMeaning.sourceOf(l.lines.map { it.text }, meaningTo, meaningFrom) } }
  // Offered for any lyrics: English songs can be shown in Telugu, Hindi… once another language is picked.
  val meaningOffered = lyrics != null
  var langMenu by remember { mutableStateOf(false) }
  var meaningDownload by remember { mutableStateOf(false) }
  var meaningNeedsPack by remember { mutableStateOf(false) }
  var meaningBusy by remember { mutableStateOf(false) }
  val meaning by produceState<List<String?>?>(null, lyrics, meaningOn, meaningDownload, meaningTo, meaningFrom) {
    value = null
    meaningNeedsPack = false
    val l = lyrics ?: return@produceState
    val code = meaningLang ?: return@produceState
    if (!meaningOn) return@produceState
    val lines = l.lines.map { it.text }
    if (!romanized) withContext(Dispatchers.IO) { com.storiq.app.data.audio.LyricsMeaning.cached(context, lines, meaningTo) }?.let { value = it; return@produceState }
    val have = com.storiq.app.data.audio.LyricsMeaning.isDownloaded(code) && com.storiq.app.data.audio.LyricsMeaning.isDownloaded(meaningTo)
    if (!have && !meaningDownload) { meaningNeedsPack = true; return@produceState }
    meaningBusy = true
    // Starts at the line being sung, and shows each meaning as soon as it's ready.
    val startAt = l.indexAt(AudioHub.positionNowMs() + AudioHub.lyricsOffset.value).coerceAtLeast(0)
    value = com.storiq.app.data.audio.LyricsMeaning.translate(context, lines, code, download = !have, startAt = startAt, to = meaningTo, onPartial = { partial -> value = partial }, romanized = romanized)
    meaningBusy = false
    if (value == null && !have) Toast.makeText(context, "Couldn't download the language pack. Try again on Wi-Fi.", Toast.LENGTH_LONG).show()
  }
  val script by AudioHub.lyricsScript.collectAsStateWithLifecycle()
  val onLock by AudioHub.lyricsOnLock.collectAsStateWithLifecycle()
  val meaningLock by AudioHub.meaningOnLock.collectAsStateWithLifecycle()
  // Hand the meanings to the lock screen line.
  LaunchedEffect(meaning, meaningOn, lyrics) { AudioHub.setMeaningLines(lyrics, if (meaningOn) meaning else null) }
  // Each line in English letters (null for lines already in them), worked out off the main thread.
  val letters by AudioHub.lyricsLetters.collectAsStateWithLifecycle()
  val latin by produceState<List<String?>?>(null, lyrics, letters) {
    value = null
    val l = lyrics ?: return@produceState
    value = withContext(Dispatchers.Default) { l.lines.map { com.storiq.app.data.audio.Transliteration.convert(it.text, letters) } }
  }
  val hasOtherScript = latin?.any { it != null } == true
  val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri == null) return@rememberLauncherForActivityResult
    val text = runCatching { context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } }.getOrNull()
    if (text == null || !AudioHub.saveLyrics(text)) Toast.makeText(context, "That file doesn't contain lyrics", Toast.LENGTH_SHORT).show()
  }
  // Nothing on the phone: look online once, automatically, when the lyrics view opens.
  LaunchedEffect(lyrics == null) { if (lyrics == null && lookup == AudioHub.LyricsLookup.IDLE) AudioHub.findLyricsOnline() }
  if (pasting) PasteLyricsDialog(onDismiss = { pasting = false })
  // Hold a line: choose lines and share them as a picture or a video clip.
  if (holdLine >= 0) lyrics?.let { l ->
    ShareLyricsSheet(
      lyrics = l, startLine = holdLine,
      shown = { w -> if (script == AudioHub.SCRIPT_LATIN) com.storiq.app.data.audio.Transliteration.convert(w, letters) ?: w else w },
      meaning = if (meaningOn) meaning else null,
      meaningLanguage = com.storiq.app.data.audio.LyricsMeaning.languageName(meaningTo),
      offset = offset,
      onDismiss = { holdLine = -1 }
    )
  }
  if (searching) SearchLyricsDialog(onDismiss = { searching = false })
  if (syncing && lyrics != null) TapToSyncDialog(lyrics, onDismiss = { syncing = false })
  Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), shape = RoundedCornerShape(18.dp), modifier = modifier) {
    if (lyrics == null) {
      Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
      ) {
        if (lookup == AudioHub.LyricsLookup.SEARCHING) {
          CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.5.dp)
          Spacer(Modifier.height(8.dp))
          Text("Looking for lyrics online…", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
          return@Column
        }
        Icon(Icons.Default.Lyrics, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        Text(
          when (lookup) {
            AudioHub.LyricsLookup.OFFLINE -> "No lyrics here, and you're offline"
            AudioHub.LyricsLookup.NOT_FOUND -> "Couldn't find lyrics online for this song"
            else -> "No lyrics for this song"
          },
          fontWeight = FontWeight.SemiBold, fontSize = 13.sp, textAlign = TextAlign.Center
        )
        Text(
          "Search by another spelling or the film name, or copy them from Google and paste them here. StorIQ keeps them for this song.",
          fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          SmallChip("Search by name", Icons.Default.ManageSearch) { searching = true }
          SmallChip("Try again", Icons.Default.Refresh) { AudioHub.findLyricsOnline() }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          SmallChip("Search Google", Icons.Default.Search) {
            AudioHub.lyricsSearchQuery()?.let { q ->
              runCatching {
                context.startActivity(
                  android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com/search?q=" + android.net.Uri.encode(q)))
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                )
              }
            }
          }
          SmallChip("Paste", Icons.Default.ContentPaste) { pasting = true }
        }
        Spacer(Modifier.height(6.dp))
        SmallChip("Import .lrc", Icons.Default.FileOpen) { import.launch(arrayOf("*/*")) }
      }
      return@Surface
    }
    // The lyrics keep their own clock, read from the player 20 times a second (the screen's
    // position only moves every 400 ms, which made lines change late and the fill jump).
    val clock = remember { mutableLongStateOf(positionMs) }
    LaunchedEffect(Unit) {
      while (true) { clock.longValue = AudioHub.positionNowMs(); delay(50) }
    }
    LaunchedEffect(positionMs) { clock.longValue = AudioHub.positionNowMs() } // a seek shows at once
    // A timing nudge shows each line sooner (or later) without changing the saved lyrics.
    // Only a new line changes the list; the fill below redraws just the line being sung.
    val current by remember(lyrics, offset) { derivedStateOf { lyrics.indexAt(clock.longValue + offset) } }
    val listState = rememberLazyListState()
    // Reading ahead: scrolling by hand pauses the follow for 5 s after the finger lifts, then it
    // glides back to the line being sung.
    val dragged by listState.interactionSource.collectIsDraggedAsState()
    var following by remember { mutableStateOf(true) }
    LaunchedEffect(dragged) {
      if (dragged) following = false
      else if (!following) { delay(5_000); following = true }
    }
    // Keep the sung line a little above the middle (further down on the big screen).
    // Also again when the meanings or the script change: the lines change height.
    LaunchedEffect(current, following, meaning != null, latin != null, script) {
      if (current >= 0 && following) listState.animateScrollToItem((current - if (wide) 2 else if (large) 4 else 2).coerceAtLeast(0))
    }
    // Pinch to make the words bigger or smaller; remembered for next time.
    val scale by com.storiq.app.data.audio.ScreenCare.lyricsScale.collectAsStateWithLifecycle()
    val k = scale * if (wide) 1.12f else 1f
    Box(Modifier.fillMaxSize().pointerInput(Unit) {
      awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var pinched = false
        do {
          val event = awaitPointerEvent(PointerEventPass.Initial)
          if (event.changes.count { it.pressed } >= 2) {
            val zoom = event.calculateZoom()
            if (zoom != 1f) {
              pinched = true
              com.storiq.app.data.audio.ScreenCare.setLyricsScale(com.storiq.app.data.audio.ScreenCare.lyricsScale.value * zoom, save = false)
            }
            event.changes.forEach { it.consume() }
          }
        } while (event.changes.any { it.pressed })
        if (pinched) com.storiq.app.data.audio.ScreenCare.setLyricsScale(com.storiq.app.data.audio.ScreenCare.lyricsScale.value, save = true)
      }
    }) {
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = if (large) 24.dp else 16.dp, vertical = if (large) 40.dp else 14.dp)) {
      itemsIndexed(lyrics.lines) { i, line ->
        val active = i == current
        val english = latin?.getOrNull(i)
        Column(
          Modifier.fillMaxWidth()
            // Tap: play from this line. Hold: share it as a picture or a short video.
            .combinedClickable(
              onClick = { if (lyrics.synced) onSeek((line.timeMs - offset).coerceAtLeast(0)) },
              onLongClick = { holdLine = i }
            )
            .padding(vertical = if (large) 8.dp else 4.dp),
          horizontalAlignment = Alignment.CenterHorizontally
        ) {
        val shownText = (if (script == AudioHub.SCRIPT_LATIN && english != null) english else line.text).ifBlank { "♪" }
        // The line being sung fills in word by word (karaoke style).
        // In English letters the original's progress is carried over by proportion. Read inside
        // a derived state, so only the sung line redraws as the clock moves, and only when the
        // split moves to the next whole letter.
        val sung by remember(active, lyrics, i, shownText, offset) {
          derivedStateOf {
            if (!active || !lyrics.synced || line.text.isBlank()) -1
            else {
              val done = lyrics.sungChars(i, clock.longValue + offset).coerceIn(0, line.text.length)
              val n = if (shownText == line.text) done else (shownText.length * done / line.text.length)
              safeSplit(shownText, n)
            }
          }
        }
        Text(
          if (sung >= 0) androidx.compose.ui.text.buildAnnotatedString {
            withStyle(androidx.compose.ui.text.SpanStyle(color = MaterialTheme.colorScheme.primary)) { append(shownText.substring(0, sung)) }
            withStyle(androidx.compose.ui.text.SpanStyle(color = MaterialTheme.colorScheme.onSurface)) { append(shownText.substring(sung)) }
          } else androidx.compose.ui.text.AnnotatedString(shownText),
          fontSize = when {
            large && active -> 26.sp
            large -> 20.sp
            active -> 15.sp
            else -> 13.sp
          } * k,
          lineHeight = if (large) 30.sp * k else androidx.compose.ui.unit.TextUnit.Unspecified,
          fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
          color = when {
            active -> MaterialTheme.colorScheme.primary
            lyrics.synced && i < current -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
            else -> MaterialTheme.colorScheme.onSurface
          },
          textAlign = TextAlign.Center,
          modifier = Modifier.fillMaxWidth()
        )
        // Both: the English-letters line under the original, a little smaller.
        if (script == AudioHub.SCRIPT_BOTH && english != null && english.isNotBlank()) Text(
          english,
          fontSize = when {
            large && active -> 18.sp
            large -> 15.sp
            active -> 12.sp
            else -> 11.sp
          } * k,
          lineHeight = if (large) 22.sp * k else androidx.compose.ui.unit.TextUnit.Unspecified,
          fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
          color = (if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant).copy(alpha = 0.8f),
          textAlign = TextAlign.Center,
          modifier = Modifier.fillMaxWidth()
        )
        meaning?.getOrNull(i)?.let { m ->
          Text(
            m, fontSize = (if (large) 14.sp else 11.sp) * k, fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
            color = MaterialTheme.colorScheme.tertiary.copy(alpha = if (active) 1f else 0.75f),
            textAlign = TextAlign.Center,
            // Tap the meaning to hear it read aloud (the music dips while it's said).
            modifier = Modifier.fillMaxWidth().padding(top = 1.dp).clickable {
              if (!com.storiq.app.data.audio.Announcer.sayIn(context, m, meaningTo))
                Toast.makeText(context, "This phone has no ${com.storiq.app.data.audio.LyricsMeaning.languageName(meaningTo)} voice: add one in Settings → Text-to-speech", Toast.LENGTH_LONG).show()
            }
          )
        }
        }
      }
      if (tools) item {
        // One line on every phone: compact links, and the row scrolls sideways if it's still too wide.
        Row(
          Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 8.dp),
          horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically
        ) {
          LinkButton(if (lyrics.synced) "Fix timing" else "Tap to sync") { syncing = true }
          LinkButton("Edit") { pasting = true }
          LinkButton("Wrong lyrics?") { searching = true }
          if (lyrics.source == "saved lyrics" || lyrics.source.startsWith("online")) LinkButton("Remove") { AudioHub.removeSavedLyrics() }
        }
      }
      item {
        Text("From the ${lyrics.source}", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
      }
    }
    // Meaning status sits over the top of the lyrics (not in the list, so the lines don't shift).
    if (meaningOn && meaningLang != null && (meaningNeedsPack || meaningBusy)) {
      Surface(
        shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.align(Alignment.TopCenter).padding(8.dp).then(if (meaningBusy) Modifier else Modifier.fillMaxWidth())
      ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
          if (meaningBusy) {
            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp))
            Text("Translating…", fontSize = 11.sp)
          } else {
            Text(
              "To show the meaning, download ${com.storiq.app.data.audio.LyricsMeaning.languageName(meaningLang)} → ${com.storiq.app.data.audio.LyricsMeaning.languageName(meaningTo)} once (about 30 MB each). After that it works offline.",
              fontSize = 11.sp, modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(6.dp))
            SmallChip("Download", Icons.Default.Download) { meaningDownload = true }
          }
        }
      }
    }
    if (!following && lyrics.synced && current >= 0) {
      Surface(
        onClick = { following = true },
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp).height(32.dp)
      ) {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
          Icon(Icons.Default.MyLocation, null, Modifier.size(14.dp))
          Spacer(Modifier.width(6.dp))
          Text("Back to the song", fontSize = 11.sp)
        }
      }
    }
    if (onExpand != null) {
      FilledTonalIconButton(onClick = onExpand, modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(34.dp)) {
        Icon(Icons.Default.Fullscreen, contentDescription = "Full-screen lyrics", modifier = Modifier.size(20.dp))
      }
    }
    // Lyrics in another script (Telugu, Hindi…): show them in English letters, or both.
    if (tools && (hasOtherScript || lyrics.synced)) Box(Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = if (onExpand != null) 46.dp else 6.dp)) {
      FilledTonalIconButton(
        onClick = { scriptMenu = true },
        modifier = Modifier.size(34.dp),
        colors = if (script != AudioHub.SCRIPT_ORIGINAL) IconButtonDefaults.filledTonalIconButtonColors(containerColor = MaterialTheme.colorScheme.primaryContainer) else IconButtonDefaults.filledTonalIconButtonColors()
      ) {
        Icon(Icons.Default.Translate, contentDescription = "Lyrics options", modifier = Modifier.size(20.dp))
      }
      DropdownMenu(expanded = scriptMenu, onDismissRequest = { scriptMenu = false }) {
        run {
          Text(
            "Show the lyrics",
            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
          )
          // As written; in English, Telugu, Hindi, Tamil or Kannada letters; or both (as written + the chosen letters).
          val choices = listOf(Triple(AudioHub.SCRIPT_ORIGINAL, letters, "As written")) +
            com.storiq.app.data.audio.Transliteration.LETTERS.map { l -> Triple(AudioHub.SCRIPT_LATIN, l, "In ${com.storiq.app.data.audio.Transliteration.lettersName(l)} letters") } +
            Triple(AudioHub.SCRIPT_BOTH, letters, "Both: as written + ${com.storiq.app.data.audio.Transliteration.lettersName(letters)} letters")
          choices.forEach { (mode, l, label) ->
            val on = script == mode && (mode != AudioHub.SCRIPT_LATIN || l == letters)
            DropdownMenuItem(
              text = { Text(label, fontSize = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal) },
              leadingIcon = { Icon(if (on) Icons.Default.RadioButtonChecked else Icons.Default.RadioButtonUnchecked, null, Modifier.size(18.dp)) },
              onClick = { AudioHub.setLyricsLetters(l); AudioHub.setLyricsScript(mode); scriptMenu = false },
              modifier = Modifier.height(40.dp)
            )
          }
          HorizontalDivider()
        }
        if (meaningOffered) {
          val toName = com.storiq.app.data.audio.LyricsMeaning.languageName(meaningTo)
          Row(
            Modifier.clickable { com.storiq.app.data.audio.LyricsMeaning.setOn(context, !meaningOn) }.padding(horizontal = 12.dp, vertical = 6.dp).widthIn(max = 230.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Column(Modifier.weight(1f, fill = false).padding(end = 8.dp)) {
              Text("Meaning in $toName", fontSize = 13.sp)
              Text("What each line means, under it (translated on the phone)", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            com.storiq.app.ui.components.AppSwitch(checked = meaningOn, onCheckedChange = { com.storiq.app.data.audio.LyricsMeaning.setOn(context, it) })
          }
          Box {
            DropdownMenuItem(
              text = { Text("Meaning language: $toName", fontSize = 13.sp) },
              leadingIcon = { Icon(Icons.Default.Language, null, Modifier.size(18.dp)) },
              onClick = { langMenu = true },
              modifier = Modifier.height(40.dp)
            )
            DropdownMenu(expanded = langMenu, onDismissRequest = { langMenu = false }) {
              com.storiq.app.data.audio.LyricsMeaning.TARGETS.forEach { code ->
                DropdownMenuItem(
                  text = { Text(com.storiq.app.data.audio.LyricsMeaning.languageName(code), fontSize = 13.sp, fontWeight = if (code == meaningTo) FontWeight.Bold else FontWeight.Normal) },
                  leadingIcon = { Icon(if (code == meaningTo) Icons.Default.RadioButtonChecked else Icons.Default.RadioButtonUnchecked, null, Modifier.size(18.dp)) },
                  onClick = {
                    com.storiq.app.data.audio.LyricsMeaning.setTarget(context, code)
                    com.storiq.app.data.audio.LyricsMeaning.setOn(context, true)
                    langMenu = false; scriptMenu = false
                  },
                  modifier = Modifier.height(40.dp)
                )
              }
            }
          }
          Box {
            DropdownMenuItem(
              text = { Text("Lyrics are in: ${com.storiq.app.data.audio.LyricsMeaning.fromName(meaningFrom).let { n -> if (meaningFrom.isEmpty()) meaningLang?.let { "$n (${com.storiq.app.data.audio.LyricsMeaning.languageName(it)})" } ?: n else n }}", fontSize = 13.sp) },
              leadingIcon = { Icon(Icons.Default.Translate, null, Modifier.size(18.dp)) },
              onClick = { fromMenu = true },
              modifier = Modifier.height(40.dp)
            )
            DropdownMenu(expanded = fromMenu, onDismissRequest = { fromMenu = false }) {
              com.storiq.app.data.audio.LyricsMeaning.FROM_CHOICES.forEach { c ->
                DropdownMenuItem(
                  text = { Text(com.storiq.app.data.audio.LyricsMeaning.fromName(c), fontSize = 13.sp, fontWeight = if (c == meaningFrom) FontWeight.Bold else FontWeight.Normal) },
                  leadingIcon = { Icon(if (c == meaningFrom) Icons.Default.RadioButtonChecked else Icons.Default.RadioButtonUnchecked, null, Modifier.size(18.dp)) },
                  onClick = {
                    com.storiq.app.data.audio.LyricsMeaning.setFrom(context, songId, c)
                    meaningFrom = c
                    if (c.isNotEmpty()) com.storiq.app.data.audio.LyricsMeaning.setOn(context, true)
                    fromMenu = false; scriptMenu = false
                  },
                  modifier = Modifier.height(40.dp)
                )
              }
            }
          }
          HorizontalDivider()
        }
        if (lyrics.synced) Row(
          Modifier.clickable { AudioHub.setLyricsOnLock(!onLock) }.padding(horizontal = 12.dp, vertical = 6.dp).widthIn(max = 230.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(Modifier.weight(1f, fill = false).padding(end = 8.dp)) {
            Text("Line on the lock screen", fontSize = 13.sp)
            Text("Shows the line being sung on the lock screen and notification", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
          com.storiq.app.ui.components.AppSwitch(checked = onLock, onCheckedChange = { AudioHub.setLyricsOnLock(it) })
        }
        if (lyrics.synced && onLock && meaningOffered) Row(
          Modifier.clickable { AudioHub.setMeaningOnLock(!meaningLock) }.padding(horizontal = 12.dp, vertical = 6.dp).widthIn(max = 230.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(Modifier.weight(1f, fill = false).padding(end = 8.dp)) {
            Text("Meaning on the lock screen too", fontSize = 13.sp)
            Text("The line, then what it means (when Meaning is on)", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
          com.storiq.app.ui.components.AppSwitch(checked = meaningLock, onCheckedChange = {
            AudioHub.setMeaningOnLock(it)
            if (it) com.storiq.app.data.audio.LyricsMeaning.setOn(context, true)
          })
        }
      }
    }
    if (lyrics.synced && tools) {
      FilledTonalIconButton(
        onClick = { timing = !timing },
        modifier = Modifier.align(Alignment.TopStart).padding(6.dp).size(34.dp),
        colors = if (offset != 0L) IconButtonDefaults.filledTonalIconButtonColors(containerColor = MaterialTheme.colorScheme.primaryContainer) else IconButtonDefaults.filledTonalIconButtonColors()
      ) {
        Icon(Icons.Default.AvTimer, contentDescription = "Lyrics timing", modifier = Modifier.size(20.dp))
      }
      if (timing) LyricsTiming(offset, Modifier.align(Alignment.BottomCenter).padding(8.dp), onFixLines = { timing = false; syncing = true }) { timing = false }
    }
    }
  }
}

/** Close button with the song title and artist, for the full-screen views. */
@Composable
private fun FullScreenHeader(title: String, artist: String, onClose: () -> Unit, trailing: (@Composable () -> Unit)? = null) {
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    IconButton(onClick = onClose) { Icon(Icons.Default.FullscreenExit, contentDescription = "Close full screen") }
    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
      Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.primary)
      if (artist.isNotBlank()) Text(artist, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (trailing != null) trailing() else Spacer(Modifier.width(48.dp))
  }
}

/** Progress, time and previous / play-pause / next, for the full-screen views. */
@Composable
private fun FullScreenControls(ui: PlayerUiState, player: Player?) {
  Column(horizontalAlignment = Alignment.CenterHorizontally) {
    // Drag anywhere along the bar to move in the song; the time follows the finger, the jump happens on release.
    var scrubbing by remember { mutableStateOf<Float?>(null) }
    val fraction = if (ui.duration > 0) (scrubbing ?: (ui.position.toFloat() / ui.duration)).coerceIn(0f, 1f) else 0f
    CompactSlider(
      value = fraction,
      onValueChange = { scrubbing = it },
      onValueChangeFinished = { scrubbing?.let { player?.seekTo((it * ui.duration).toLong()) }; scrubbing = null },
      modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
    )
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
      Text(
        Formatters.duration((fraction * ui.duration).toLong()).ifBlank { "0:00" }, fontSize = 11.sp,
        color = if (scrubbing != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
      )
      Spacer(Modifier.weight(1f))
      Text(Formatters.duration(ui.duration).ifBlank { "0:00" }, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
      IconButton(onClick = { player?.seekToPrevious() }) { Icon(Icons.Default.SkipPrevious, contentDescription = "Previous", modifier = Modifier.size(30.dp)) }
      FilledIconButton(onClick = { player?.let { if (it.isPlaying) it.pause() else it.play() } }, modifier = Modifier.size(56.dp)) {
        Icon(if (ui.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = if (ui.isPlaying) "Pause" else "Play", modifier = Modifier.size(32.dp))
      }
      IconButton(onClick = { player?.seekToNext() }, enabled = player != null) { Icon(Icons.Default.SkipNext, contentDescription = "Next", modifier = Modifier.size(30.dp)) }
    }
    val muted by AudioHub.muted.collectAsStateWithLifecycle()
    MasterVolume(muted, Modifier.fillMaxWidth().padding(horizontal = 4.dp))
  }
}

/**
 * The LED display filling the screen (turn the phone sideways for a wide one). Tap it to change
 * the display, like the small one. The screen stays on while it is open.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun FullScreenLed(
  mode: VisualMode, onModeChange: (VisualMode) -> Unit,
  title: String, artist: String, ui: PlayerUiState, player: Player?, onClose: () -> Unit
) {
  FullScreenDialog(onDismissRequest = onClose) {
    val touch = rememberKeepAwake(active = true, isPlaying = ui.isPlaying, fullScreen = true)
    DarkBehindWhenSideways()
    Surface(Modifier.fillMaxSize().background(com.storiq.app.ui.theme.Vintage.background).then(touch), color = Color.Transparent, contentColor = MaterialTheme.colorScheme.onBackground) {
      Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 12.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        FullScreenHeader(title, artist, onClose)
        Spacer(Modifier.height(8.dp))
        LedVisualizer(
          mode = mode, playing = ui.isPlaying, big = true,
          modifier = Modifier.fillMaxWidth().weight(1f).clickable { onModeChange(LedPrefs.next(mode)) }
        )
        Spacer(Modifier.height(10.dp))
        FullScreenControls(ui, player)
      }
    }
  }
}

/**
 * Lyrics filling the whole screen, big and centred, following the song (tap a line to jump to
 * it). The screen stays on while it is open. Play/pause, previous/next and the time are at the bottom.
 */
@Composable
private fun FullScreenLyrics(lyrics: Lyrics?, title: String, artist: String, ui: PlayerUiState, player: Player?, onClose: () -> Unit) {
  // Lyrics only: hides the title, timing, seek bar, play controls and volume, leaving just the
  // words. The eye in the corner brings everything back.
  var lyricsOnly by rememberSaveable { mutableStateOf(false) }
  val context = LocalContext.current
  // Drawn edge to edge (behind the status and navigation bars) so nothing of the app shows
  // through when the bars hide; the content keeps clear of them while they're shown.
  Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
    val dialogView = androidx.compose.ui.platform.LocalView.current
    val window = (dialogView.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
    val edge = MaterialTheme.colorScheme.background.toArgb()
    LaunchedEffect(window) {
      val w = window ?: return@LaunchedEffect
      w.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
      w.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(edge))
      androidx.core.view.WindowCompat.setDecorFitsSystemWindows(w, false)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        // Android 11+: dialog windows fit inside the bars unless told not to.
        w.attributes = w.attributes.apply { fitInsetsTypes = 0 }
      }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        w.attributes = w.attributes.apply { layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
      }
    }
    // Comes back over the lock screen; while locked, the editing tools are hidden.
    ShowOverLockScreen(true)
    val locked = rememberPhoneLocked()
    val touch = rememberKeepAwake(active = true, isPlaying = ui.isPlaying, fullScreen = true)
    DarkBehindWhenSideways()
    val landscape = androidx.compose.ui.platform.LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val showTools = !lyricsOnly && !locked
    val hideControls = {
      lyricsOnly = true
      Toast.makeText(context, "Lyrics only. Tap the eye in the corner to show the controls.", Toast.LENGTH_SHORT).show()
    }
    Surface(Modifier.fillMaxSize().background(com.storiq.app.ui.theme.Vintage.background).then(touch), color = Color.Transparent, contentColor = MaterialTheme.colorScheme.onBackground) {
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
      if (landscape) {
        // Sideways: long lines across the width, the controls in a narrow column on the right.
        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
          LyricsView(lyrics, ui.position, Modifier.weight(1f).fillMaxHeight(), large = true, wide = true, tools = showTools) { ms -> player?.seekTo(ms) }
          androidx.compose.animation.AnimatedVisibility(!lyricsOnly) {
            Column(Modifier.width(260.dp).padding(start = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
              FullScreenHeader(title, artist, onClose) {
                IconButton(onClick = hideControls) { Icon(Icons.Default.VisibilityOff, contentDescription = "Lyrics only: hide the controls") }
              }
              Spacer(Modifier.height(8.dp))
              FullScreenControls(ui, player)
            }
          }
        }
      } else Column(
        Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
      ) {
        androidx.compose.animation.AnimatedVisibility(!lyricsOnly) {
          FullScreenHeader(title, artist, onClose) {
            IconButton(onClick = hideControls) { Icon(Icons.Default.VisibilityOff, contentDescription = "Lyrics only: hide the controls") }
          }
        }
        LyricsView(lyrics, ui.position, Modifier.fillMaxWidth().weight(1f), large = true, tools = showTools) { ms -> player?.seekTo(ms) }
        androidx.compose.animation.AnimatedVisibility(!lyricsOnly) {
          Column {
            Spacer(Modifier.height(8.dp))
            FullScreenControls(ui, player)
          }
        }
      }
      if (lyricsOnly) {
        // Kept faint so it doesn't distract from the words.
        FilledTonalIconButton(
          onClick = { lyricsOnly = false },
          modifier = Modifier.align(Alignment.TopEnd).padding(10.dp).size(38.dp).graphicsLayer { alpha = 0.55f }
        ) { Icon(Icons.Default.Visibility, contentDescription = "Show the controls", modifier = Modifier.size(20.dp)) }
      }
    }
    }
  }
}

// ============================================================== analog VU + tone knobs

private const val VU_REST = -22f
private val VU_FACE = Color(0xFFF3E7C9)
private val VU_INK = Color(0xFF2A2420)
private val VU_RED = Color(0xFFD7261E)

/** Needle angle (degrees from vertical) for a VU reading; the scale is linear in voltage like real meters. */
private fun vuAngle(vu: Float): Float {
  val lo = 10f.pow(-20f / 20f)
  val hi = 10f.pow(3f / 20f)
  val v = 10f.pow(vu.coerceIn(-22f, 4f) / 20f)
  return -48f + 96f * ((v - lo) / (hi - lo)).coerceIn(-0.03f, 1.04f)
}

private fun DrawScope.drawVu(vu: Float, peak: Boolean, channel: String, measurer: TextMeasurer) {
  val r = 6.dp.toPx()
  drawRoundRect(VU_FACE, cornerRadius = CornerRadius(r))
  val pivot = Offset(size.width / 2, size.height * 1.12f)
  val radius = size.height * 0.92f
  fun point(deg: Float, rad: Float): Offset {
    val a = Math.toRadians(deg.toDouble())
    return Offset(pivot.x + rad * kotlin.math.sin(a).toFloat(), pivot.y - rad * kotlin.math.cos(a).toFloat())
  }
  // Scale arc: black up to 0 VU, red above.
  val steps = 30
  for (k in 0 until steps) {
    val a0 = -48f + 96f * k / steps
    val a1 = -48f + 96f * (k + 1) / steps
    drawLine(if (a0 >= vuAngle(0f)) VU_RED else VU_INK, point(a0, radius * 0.8f), point(a1, radius * 0.8f), strokeWidth = if (a0 >= vuAngle(0f)) 2.5.dp.toPx() else 1.dp.toPx())
  }
  listOf(-20f, -10f, -7f, -5f, -3f, -1f, 0f, 1f, 2f, 3f).forEach { m ->
    val a = vuAngle(m)
    val major = m == -20f || m == -10f || m == -5f || m == 0f || m == 3f
    drawLine(if (m > 0f) VU_RED else VU_INK, point(a, radius * 0.8f), point(a, radius * (if (major) 0.9f else 0.86f)), strokeWidth = 1.dp.toPx())
    if (major) {
      val label = if (m > 0) "+${m.toInt()}" else "${m.toInt()}"
      val layout = measurer.measure(label, TextStyle(fontSize = 7.sp, color = if (m > 0) VU_RED else VU_INK))
      val p = point(a, radius * 0.99f)
      drawText(layout, topLeft = Offset(p.x - layout.size.width / 2, p.y - layout.size.height / 2))
    }
  }
  val vuText = measurer.measure("VU", TextStyle(fontSize = 8.sp, fontWeight = FontWeight.Bold, color = VU_INK))
  drawText(vuText, topLeft = Offset(size.width / 2 - vuText.size.width / 2, size.height * 0.52f))
  val chText = measurer.measure(channel, TextStyle(fontSize = 8.sp, color = VU_INK))
  drawText(chText, topLeft = Offset(5.dp.toPx(), size.height - chText.size.height - 3.dp.toPx()))
  // Peak lamp.
  drawCircle(if (peak) VU_RED else Color(0xFFB9AE95), radius = 2.5.dp.toPx(), center = Offset(size.width - 7.dp.toPx(), 7.dp.toPx()))
  // Needle, clipped to the face by starting it above the bottom edge.
  val angle = vuAngle(vu)
  val tip = point(angle, radius * 0.95f)
  val baseFrac = ((pivot.y - size.height) / (pivot.y - tip.y)).coerceIn(0f, 1f)
  val base = Offset(pivot.x + (tip.x - pivot.x) * baseFrac, pivot.y + (tip.y - pivot.y) * baseFrac)
  drawLine(Color(0xFF151515), base, tip, strokeWidth = 1.5.dp.toPx())
}

/** Bass and Treble knobs for the equalizer sheet. */
@Composable
private fun ToneSection() {
  val bass by ToneControl.bass.collectAsStateWithLifecycle()
  val treble by ToneControl.treble.collectAsStateWithLifecycle()
  Surface(color = com.storiq.app.ui.theme.Vintage.Panel, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
      Text("TONE", fontSize = 9.sp, letterSpacing = 2.sp, color = com.storiq.app.ui.theme.Vintage.PanelDim, fontWeight = FontWeight.Bold)
      // Bass, Treble and Volume side by side, sharing the width (smaller on narrow screens).
      Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.Top) {
        ToneKnob("BASS", bass, Modifier.weight(1f), ToneControl::setBass)
        ToneKnob("TREBLE", treble, Modifier.weight(1f), ToneControl::setTreble)
        MasterVolumeKnob(Modifier.weight(1f))
      }
      Text("Turn a knob, or drag up/down from its centre · double-tap resets tone", fontSize = 9.sp, color = com.storiq.app.ui.theme.Vintage.PanelDim)
    }
  }
}

/** Bass / Treble knob: −12…+12 dB around a centred 0, double-tap resets to 0. */
@Composable
private fun ToneKnob(label: String, value: Float, modifier: Modifier, onChange: (Float) -> Unit) = Knob(
  modifier = modifier,
  label = label,
  value = value,
  min = -ToneControl.MAX_DB,
  max = ToneControl.MAX_DB,
  centred = true,
  text = if (value == 0f) "0 dB" else "${if (value > 0) "+" else ""}${"%.1f".format(value).removeSuffix(".0")} dB",
  textOn = value != 0f,
  onDoubleTap = { onChange(0f) },
  onChange = onChange
)

/**
 * Master volume: the phone's media volume as a knob (0…100 %), one detent per volume step.
 * Follows the volume keys too; Hearing care's limit still applies.
 */
@Composable
private fun MasterVolumeKnob(modifier: Modifier) {
  val context = LocalContext.current
  val audio = remember { context.getSystemService(android.media.AudioManager::class.java) }
  val max = remember { audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
  var step by remember { mutableFloatStateOf(audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC).toFloat()) }
  // Keep up with the volume keys and other apps.
  LaunchedEffect(Unit) {
    while (true) {
      val now = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC).toFloat()
      if (kotlin.math.round(step) != now) step = now
      delay(400)
    }
  }
  val pct = (kotlin.math.round(step) / max * 100).roundToInt()
  Knob(
    modifier = modifier,
    label = "VOLUME",
    value = step,
    min = 0f,
    max = max.toFloat(),
    centred = false,
    text = if (pct == 0) "Muted" else "$pct%",
    textOn = true,
    onDoubleTap = null,
    onChange = { v ->
      step = v
      val idx = kotlin.math.round(v).toInt().coerceIn(0, max)
      if (idx != audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)) {
        runCatching { audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, idx, 0) }
      }
    }
  )
}

/**
 * Rotary knob that follows the finger: start near the rim and turn it in a circle, or start on the
 * centre and drag up/right (more) or down/left (less). A tick at each whole unit, a firmer detent
 * at 0. [centred]: the lit arc grows both ways from the top (tone); otherwise from the left end (volume).
 */
@Composable
private fun Knob(
  modifier: Modifier,
  label: String,
  value: Float,
  min: Float,
  max: Float,
  centred: Boolean,
  text: String,
  textOn: Boolean,
  onDoubleTap: (() -> Unit)?,
  onChange: (Float) -> Unit
) {
  val current by rememberUpdatedState(value)
  val change by rememberUpdatedState(onChange)
  val doubleTap by rememberUpdatedState(onDoubleTap)
  val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
  val primary = MaterialTheme.colorScheme.primary
  var lastTap by remember { mutableLongStateOf(0L) }
  Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
    Text(label, fontSize = 10.sp, letterSpacing = 1.5.sp, color = com.storiq.app.ui.theme.Vintage.PanelText, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(4.dp))
    Canvas(
      Modifier.widthIn(max = 84.dp).fillMaxWidth().padding(horizontal = 4.dp).aspectRatio(1f).pointerInput(Unit) {
        val range = max - min
        val dbPerDegree = range / 270f
        val dbPerPx = range / 180.dp.toPx()
        awaitEachGesture {
          val down = awaitFirstDown(requireUnconsumed = false)
          down.consume()
          val c = Offset(size.width / 2f, size.height / 2f)
          val start = down.position - c
          val rotary = start.getDistance() > minOf(size.width, size.height) * 0.28f
          fun angleOf(p: Offset): Float = Math.toDegrees(kotlin.math.atan2((p.x - c.x).toDouble(), -(p.y - c.y).toDouble())).toFloat()
          var lastAngle = angleOf(down.position)
          var acc = current
          var lastStep = kotlin.math.round(acc)
          var moved = false
          while (true) {
            val event = awaitPointerEvent()
            val ch = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!ch.pressed) break
            val delta = if (rotary) {
              val a = angleOf(ch.position)
              var d = a - lastAngle
              if (d > 180f) d -= 360f
              if (d < -180f) d += 360f
              lastAngle = a
              d * dbPerDegree
            } else {
              val m = ch.position - ch.previousPosition
              (m.x - m.y) * dbPerPx
            }
            if (delta != 0f) {
              moved = moved || (ch.position - down.position).getDistance() > viewConfiguration.touchSlop
              acc = (acc + delta).coerceIn(min, max)
              change(acc)
              val step = kotlin.math.round(acc)
              if (step != lastStep) {
                lastStep = step
                haptics.performHapticFeedback(
                  if (step == 0f) androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress
                  else androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove
                )
              }
            }
            ch.consume()
          }
          if (!moved) {
            val now = android.os.SystemClock.uptimeMillis()
            if (now - lastTap < 350) { doubleTap?.invoke(); lastTap = 0L } else lastTap = now
          }
        }
      }
    ) {
      val stroke = 4.dp.toPx()
      val inset = stroke / 2 + 2.dp.toPx()
      val arcSize = androidx.compose.ui.geometry.Size(size.width - inset * 2, size.height - inset * 2)
      // Scale ticks around the ring.
      for (k in 0..24) {
        val deg = -135f + 270f * k / 24
        val rad = Math.toRadians(deg.toDouble())
        val dir = Offset(kotlin.math.sin(rad).toFloat(), -kotlin.math.cos(rad).toFloat())
        val outer = size.minDimension / 2 - 1.dp.toPx()
        val len = if (k % 6 == 0) 5.dp.toPx() else 2.5.dp.toPx()
        drawLine(com.storiq.app.ui.theme.Vintage.pick(Color(0xFF7A6446), Color(0xFF55555F)), center + dir * (outer - len), center + dir * outer, strokeWidth = 1.dp.toPx())
      }
      val ringInset = inset + 6.dp.toPx()
      val ringSize = androidx.compose.ui.geometry.Size(size.width - ringInset * 2, size.height - ringInset * 2)
      drawArc(com.storiq.app.ui.theme.Vintage.pick(Color(0xFF3A2C1E), Color(0xFF2E2E36)), startAngle = 135f, sweepAngle = 270f, useCenter = false, topLeft = Offset(ringInset, ringInset), size = ringSize, style = Stroke(stroke, cap = StrokeCap.Round))
      val frac = ((value - min) / (max - min)).coerceIn(0f, 1f)
      // Pointer angle: 0 = straight up, −135…+135 across the scale.
      val sweep = if (centred) 135f * value / max else -135f + 270f * frac
      drawArc(primary, startAngle = if (centred) 270f else 135f, sweepAngle = if (centred) sweep else 270f * frac, useCenter = false, topLeft = Offset(ringInset, ringInset), size = ringSize, style = Stroke(stroke, cap = StrokeCap.Round))
      // Knob body with a pointer line.
      val body = size.minDimension / 2 - ringInset - stroke - 3.dp.toPx()
      drawCircle(com.storiq.app.ui.theme.Vintage.pick(Color(0xFF0E0906), Color(0xFF0A0A0D)), radius = body + 1.5.dp.toPx())
      drawCircle(Brush.radialGradient(if (com.storiq.app.ui.theme.Vintage.on) listOf(Color(0xFFC9A15A), Color(0xFF5A3F1C)) else listOf(Color(0xFF5A5A66), Color(0xFF24242B)), center = center - Offset(body * 0.25f, body * 0.25f), radius = body * 1.3f), radius = body)
      val a = Math.toRadians(sweep.toDouble())
      val dir = Offset(kotlin.math.sin(a).toFloat(), -kotlin.math.cos(a).toFloat())
      drawLine(Color.White, center + dir * (body * 0.3f), center + dir * (body * 0.85f), strokeWidth = 2.5.dp.toPx(), cap = StrokeCap.Round)
    }
    Spacer(Modifier.height(2.dp))
    Text(text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = if (textOn) primary else com.storiq.app.ui.theme.Vintage.PanelDim)
  }
}

// ============================================================== hearing care

/** Chip: this week's safe-listening use, red-ish when the sound is loud right now. */
@Composable
fun HearingChip(onClick: () -> Unit) {
  val s by HearingCare.state.collectAsStateWithLifecycle()
  val pct = (s.dose * 100).roundToInt()
  val level = s.levelDb
  SmallChip(
    when {
      s.lowered -> "Volume lowered"
      level != null && level >= 85 -> "${HearingCare.levelWord(level)} $level dB"
      else -> "Ears $pct%"
    },
    Icons.Default.HealthAndSafety,
    selected = s.limitOn || (s.levelDb ?: 0) >= 85,
    onClick = onClick
  )
}

/** Hearing care sheet: level now, weekly dose, volume limit and break reminder. */
@Composable
fun HearingPanel() {
  val s by HearingCare.state.collectAsStateWithLifecycle()
  Column(
    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 20.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp)
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Icon(Icons.Default.HealthAndSafety, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
      Spacer(Modifier.width(8.dp))
      Text("Hearing care", fontWeight = FontWeight.Bold, fontSize = 15.sp)
    }
    val level = s.levelDb
    val levelColor = when {
      level == null -> MaterialTheme.colorScheme.onSurfaceVariant
      level < 80 -> Color(0xFF2E9E50)
      level < 90 -> Color(0xFFE0A000)
      else -> MaterialTheme.colorScheme.error
    }
    Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), shape = RoundedCornerShape(12.dp)) {
      Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Right now", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
          when {
            !s.headphones -> "Headphones not connected"
            level == null -> "Nothing playing"
            else -> "≈ $level dB · ${HearingCare.levelWord(level)}"
          },
          fontWeight = FontWeight.Bold, fontSize = 18.sp, color = levelColor
        )
        LinearProgressIndicator(
          progress = { ((level ?: 0) - 50) / 60f },
          color = levelColor, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
          drawStopIndicator = {}
        )
        Text("Estimated from the phone volume, how loud this song is and any boost. Speaker listening isn't counted.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
    Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), shape = RoundedCornerShape(12.dp)) {
      Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val pct = (s.dose * 100).roundToInt()
        Text("This week", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("$pct% of safe listening", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = if (pct >= 100) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        LinearProgressIndicator(
          progress = { s.dose.coerceIn(0f, 1f) },
          color = if (pct >= 100) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
          modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
          drawStopIndicator = {}
        )
        Text(
          "${s.listenMinutes / 60} h ${s.listenMinutes % 60} min with headphones. WHO guideline: up to 40 hours a week at 80 dB; every +3 dB halves the safe time.",
          fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
      }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text("Volume limit", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Text("Lowers the phone volume when it stays above ${s.limitDb} dB", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      AppSwitch(checked = s.limitOn, onCheckedChange = { HearingCare.setLimit(it) })
    }
    if (s.limitOn) {
      var local by remember(s.limitDb) { mutableFloatStateOf(s.limitDb.toFloat()) }
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text("75", fontSize = 10.sp)
        CompactSlider(
          value = (local - 75f) / 20f, onValueChange = { local = 75f + it * 20f },
          onValueChangeFinished = { HearingCare.setLimit(true, local.roundToInt()) },
          modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
        )
        Text("95 dB", fontSize = 10.sp)
      }
      Text("Limit: ${local.roundToInt()} dB${if (local.roundToInt() <= 85) " (recommended)" else ""}", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text("Break reminder", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Text("A gentle notification after an hour of headphone listening", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      AppSwitch(checked = s.breakReminder, onCheckedChange = { HearingCare.setBreakReminder(it) })
    }
  }
}

/** "0.25 s sooner" style text for a lyrics timing nudge. */
private fun offsetLabel(ms: Long): String {
  if (ms == 0L) return "On time"
  val s = String.format(java.util.Locale.US, "%.2f", kotlin.math.abs(ms) / 1000.0).trimEnd('0').trimEnd('.')
  return if (ms > 0) "$s s sooner" else "$s s later"
}

/** Nudges this song's synced lyrics when they run ahead of or behind the singing. Kept per song. */
@Composable
private fun LyricsTiming(offset: Long, modifier: Modifier, onFixLines: () -> Unit = {}, onDone: () -> Unit) {
  Surface(
    shape = RoundedCornerShape(16.dp), tonalElevation = 6.dp, shadowElevation = 4.dp,
    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f), modifier = modifier
  ) {
    Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
      Text("Lyrics too early or too late?", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SmallChip("Later", Icons.Default.Remove) { AudioHub.nudgeLyrics(-250) }
        Text(
          offsetLabel(offset), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
          color = if (offset != 0L) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
          modifier = Modifier.widthIn(min = 84.dp)
        )
        SmallChip("Sooner", Icons.Default.Add) { AudioHub.nudgeLyrics(250) }
      }
      Row {
        if (offset != 0L) LinkButton("Reset") { AudioHub.setLyricsOffset(0) }
        LinkButton("Fix single lines", onClick = onFixLines)
        LinkButton("Done", onClick = onDone)
      }
    }
  }
}

/**
 * Finds lyrics online by a name the user types: the song's own name may be spelled differently,
 * or the film name finds it. Tap a result to use it for this song.
 */
@Composable
private fun SearchLyricsDialog(onDismiss: () -> Unit) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val start = remember { AudioHub.lyricsSearchStart() }
  var title by remember { mutableStateOf(start?.first.orEmpty()) }
  var artist by remember { mutableStateOf(start?.second.orEmpty()) }
  var results by remember { mutableStateOf<List<com.storiq.app.data.audio.LyricsStore.Found>?>(null) }
  var busy by remember { mutableStateOf(false) }
  var offline by remember { mutableStateOf(false) }
  /** The search didn't get an answer although the phone is online (service slow or unreachable). */
  var unreachable by remember { mutableStateOf(false) }
  // Read on the main thread: the player can't be asked from the background.
  val durationMs = remember { AudioHub.currentSongDurationMs() }
  val film = remember { AudioHub.currentSongFilm() }
  fun search() {
    if (title.isBlank() || busy) return
    busy = true
    scope.launch {
      val found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching { AudioHub.searchLyricsByName(title, artist, durationMs, film) }
          .onFailure { android.util.Log.w("StorIQLyrics", "Search by name failed", it) }
          .getOrNull()
      }
      busy = false
      val online = AudioHub.hasInternet()
      offline = found == null && !online
      unreachable = found == null && online
      results = found.orEmpty()
    }
  }
  LaunchedEffect(Unit) { search() }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Find lyrics by name", fontSize = 16.sp) },
    text = {
      Column {
        OutlinedTextField(
          value = title, onValueChange = { title = it }, singleLine = true,
          keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
          keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { search() }),
          label = { Text("Song name", fontSize = 11.sp) }, textStyle = MaterialTheme.typography.bodySmall,
          modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(4.dp))
        OutlinedTextField(
          value = artist, onValueChange = { artist = it }, singleLine = true,
          keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
          keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { search() }),
          label = { Text("Singer or film (optional)", fontSize = 11.sp) }, textStyle = MaterialTheme.typography.bodySmall,
          modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
          SmallChip("Search", Icons.Default.Search) { search() }
          Spacer(Modifier.width(8.dp))
          if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
          Spacer(Modifier.weight(1f))
          if (durationMs > 0) Text("Your song: ${Formatters.duration(durationMs)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(6.dp))
        // Dubbed film songs: the same song in Telugu, Hindi, Tamil… Results in the song's language come first.
        val songLang = remember { AudioHub.currentSongItem()?.let { com.storiq.app.data.audio.YouTubeLyrics.songLanguage(context, it) } }
        var langPick by remember { mutableStateOf<String?>(null) }
        val all = results
        val langs = remember(all) { all?.let { com.storiq.app.data.audio.YouTubeLyrics.languagesIn(it) }.orEmpty() }
        if (langs.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          SmallChip("All", Icons.Default.Language, selected = langPick == null) { langPick = null }
          langs.forEach { code ->
            SmallChip(com.storiq.app.data.audio.YouTubeLyrics.languageName(code), Icons.Default.Language, selected = langPick == code) { langPick = code }
          }
        }
        val list = remember(all, langPick, songLang) {
          all?.let { a ->
            (if (langPick != null) a.filter { com.storiq.app.data.audio.YouTubeLyrics.languageOf(it) == langPick } else a)
              .sortedBy { if (songLang != null && com.storiq.app.data.audio.YouTubeLyrics.languageOf(it) == songLang) 0 else 1 }
          }
        }
        when {
          busy -> {}
          offline -> Text("You're offline. Connect to the internet and search again.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
          unreachable -> Text("Couldn't reach the lyrics service just now. Search again in a moment.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
          list != null && list.isEmpty() -> Text(
            "Nothing found. Try fewer words, another spelling (Raagale / Ragale), or the film name as the singer.",
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
          )
          list != null -> {
            val sec = durationMs / 1000
            fun sameLength(f: com.storiq.app.data.audio.LyricsStore.Found) = sec > 0 && f.durationSec > 0 && kotlin.math.abs(f.durationSec - sec) <= 6
            // None as long as the song: it's probably not listed; these are only near matches (often the film's other songs).
            if (sec > 0 && list.none { sameLength(it) }) {
              Surface(color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f), shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                Column(Modifier.padding(8.dp)) {
                  Text(
                    "None of these is as long as your song (${Formatters.duration(durationMs)}), so it may not be listed. They may be other songs.",
                    fontSize = 11.sp, lineHeight = 14.sp
                  )
                  Spacer(Modifier.height(4.dp))
                  SmallChip("Search Google", Icons.Default.Search) {
                    val q = listOf(title.trim(), artist.trim(), "lyrics").filter { it.isNotBlank() }.joinToString(" ")
                    runCatching {
                      context.startActivity(
                        android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com/search?q=" + android.net.Uri.encode(q)))
                          .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                      )
                    }
                  }
                }
              }
            }
            var open by remember(list) { mutableStateOf<Int?>(null) }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
              itemsIndexed(list) { i, f ->
                val same = sameLength(f)
                Column(
                  Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                    .background(if (open == i) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f) else Color.Transparent)
                    .clickable { open = if (open == i) null else i }
                    .padding(horizontal = 6.dp, vertical = 6.dp)
                ) {
                  Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(f.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (same) {
                      Spacer(Modifier.width(6.dp))
                      Surface(color = MaterialTheme.colorScheme.primary, shape = RoundedCornerShape(4.dp)) {
                        Text("Same length", fontSize = 9.sp, color = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp))
                      }
                    }
                  }
                  Text(
                    listOf(f.artist, f.album).filter { it.isNotBlank() }.joinToString(" · "),
                    fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant
                  )
                  val gap = f.durationSec - sec
                  Text(
                    buildString {
                      if (f.durationSec > 0) {
                        append(Formatters.duration(f.durationSec * 1000L))
                        if (sec > 0 && !same) append(if (gap > 0) " (${Formatters.duration(gap * 1000)} longer)" else " (${Formatters.duration(-gap * 1000)} shorter)")
                        append(" · ")
                      }
                      append(if (f.synced != null) "scrolls with the song" else "words only")
                    },
                    fontSize = 10.sp, color = if (f.synced != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                  )
                  // Tap to look before using: the first lines, then "Use these lyrics".
                  if (open == i) {
                    val firstLines = remember(f) {
                      (f.plain ?: f.synced.orEmpty().lines().joinToString("\n") { it.replace(Regex("^(\\[[^\\]]*\\])+"), "").trim() })
                        .lines().map { it.trim() }.filter { it.isNotBlank() }.take(4)
                    }
                    Spacer(Modifier.height(4.dp))
                    firstLines.forEach { Text(it, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    Spacer(Modifier.height(4.dp))
                    SmallChip("Use these lyrics", Icons.Default.Check) {
                      // Remembered as the language you usually want, for songs that don't say theirs.
                      com.storiq.app.data.audio.YouTubeLyrics.languageOf(f)?.takeIf { it != "en" }?.let { com.storiq.app.data.audio.YouTubeLyrics.setUsualLanguage(context, it) }
                      if (AudioHub.useFoundLyrics(f)) {
                        AudioHub.setLyricsOffset(0)
                        onDismiss()
                      } else Toast.makeText(context, "Couldn't use those lyrics", Toast.LENGTH_SHORT).show()
                    }
                  }
                }
              }
            }
          }
        }
      }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("Close", maxLines = 1, softWrap = false) } }
  )
}

/**
 * Turns plain lyrics into synced ones: play the song and tap as each line starts. Saved as LRC
 * for this song, so the lines highlight and scroll from then on.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun TapToSyncDialog(lyrics: Lyrics, onDismiss: () -> Unit) {
  val context = LocalContext.current
  val haptic = LocalHapticFeedback.current
  val player by AudioHub.controller.collectAsStateWithLifecycle()
  // Editable: a typo or wrong word can be fixed right here ("Edit words" on a line).
  val lines = remember(lyrics) { mutableStateListOf<String>().apply { addAll(lyrics.lines.map { it.text.trim() }.filter { it.isNotBlank() }) } }
  var wordsOf by remember { mutableStateOf<Int?>(null) }
  wordsOf?.let { i ->
    var t by remember(i) { mutableStateOf(lines.getOrElse(i) { "" }) }
    AlertDialog(
      onDismissRequest = { wordsOf = null },
      title = { Text("Line ${i + 1}", fontSize = 15.sp, fontWeight = FontWeight.Bold) },
      text = { OutlinedTextField(value = t, onValueChange = { t = it.replace("\n", " ") }, singleLine = true, modifier = Modifier.fillMaxWidth(), textStyle = MaterialTheme.typography.bodyMedium) },
      confirmButton = { TextButton(enabled = t.isNotBlank(), onClick = { if (i < lines.size) lines[i] = t.trim(); wordsOf = null }) { Text("Save", fontSize = 13.sp, maxLines = 1, softWrap = false) } },
      dismissButton = { TextButton(onClick = { wordsOf = null }) { Text("Cancel", fontSize = 13.sp, maxLines = 1, softWrap = false) } }
    )
  }
  // Already timed (but wrongly): start from the current times, with the timing nudge built in, so
  // only the lines that are off need fixing. Plain lyrics start empty.
  val resync = lyrics.synced
  val stamps = remember(lyrics) {
    mutableStateListOf<Long>().apply {
      if (lyrics.synced) {
        val shift = AudioHub.lyricsOffset.value
        var last = -10L
        lyrics.lines.filter { it.text.isNotBlank() }.forEach { l -> last = maxOf((l.timeMs - shift).coerceAtLeast(0), last + 10); add(last) }
      }
    }
  }
  val scope = androidx.compose.runtime.rememberCoroutineScope()
  var timing by remember { mutableStateOf<Float?>(null) }
  // The song's singing, every 50 ms: drawn under a line being fine-tuned.
  var levels by remember { mutableStateOf<FloatArray?>(null) }
  var editing by remember { mutableStateOf<Int?>(null) }
  fun loadLevels(then: (FloatArray?) -> Unit) {
    levels?.let { then(it); return }
    val uri = AudioHub.currentSongItem()?.uri ?: run { then(null); return }
    timing = 0f
    scope.launch {
      val got = withContext(Dispatchers.Default) { com.storiq.app.data.audio.AutoTimer.levels(context, uri) { p -> timing = p } }
      timing = null
      levels = got
      then(got)
    }
  }
  var position by remember { mutableLongStateOf(0L) }
  var duration by remember { mutableLongStateOf(0L) }
  var playing by remember { mutableStateOf(false) }
  var seeking by remember { mutableStateOf<Float?>(null) }
  // Where the singing starts (after the music intro); 0 = from the beginning.
  var startAt by remember { mutableLongStateOf(0L) }
  LaunchedEffect(player) {
    while (true) {
      position = player?.currentPosition ?: 0L
      duration = player?.duration?.takeIf { it > 0 } ?: 0L
      playing = player?.isPlaying == true
      delay(100)
    }
  }
  val listState = rememberLazyListState()
  // Follow the line to tap next; when every line already has a time (fixing), stay where you are.
  LaunchedEffect(stamps.size) { if (stamps.size < lines.size) listState.animateScrollToItem((stamps.size - 2).coerceAtLeast(0)) }
  fun stamp(ms: Long) = String.format(java.util.Locale.US, "%02d:%05.2f", ms / 60_000, (ms % 60_000) / 1000f)
  val done = stamps.size >= lines.size
  FullScreenDialog(onDismissRequest = onDismiss) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
      Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Close") }
          Text(if (resync) "Fix the lyrics timing" else "Tap to sync lyrics", fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
          Text(Formatters.duration(position).ifBlank { "0:00" }, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (resync) Text(
          "Tap a line to hear it and drag its marker, or hold a line to tap again from there (the lines before it stay). " +
            "Start over to tap them all again. Save when they're right.",
          fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        ) else Text(
          "Play the song and tap the big button the moment each line begins. Missed one? Undo goes back a few seconds. " +
            "Or let StorIQ time them for you: if the song opens with music, drag the bar to where the words begin and tap \"Lyrics start here\" first. " +
            "Tap a line to hear it, hold it to tap again from there.",
          fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))
        // Seek past the music intro, then mark where the words begin.
        Row(verticalAlignment = Alignment.CenterVertically) {
          CompactSlider(
            value = seeking ?: if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f,
            onValueChange = { seeking = it },
            onValueChangeFinished = {
              seeking?.let { f -> if (duration > 0) player?.seekTo((f * duration).toLong()) }
              seeking = null
            },
            modifier = Modifier.weight(1f).semantics { contentDescription = "Song position" }
          )
          Spacer(Modifier.width(6.dp))
          Text(
            Formatters.duration(seeking?.let { (it * duration).toLong() } ?: position).ifBlank { "0:00" } + " / " + Formatters.duration(duration).ifBlank { "0:00" },
            fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1
          )
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          SmallChip(
            if (startAt > 0) "Lyrics start at ${Formatters.duration(startAt)}" else "Lyrics start here",
            Icons.Default.Flag, selected = startAt > 0
          ) {
            startAt = position
            Toast.makeText(context, "Words begin at ${Formatters.duration(position).ifBlank { "0:00" }}: \"Time it for me\" skips the music before it", Toast.LENGTH_SHORT).show()
          }
          if (startAt > 0) SmallChip("From the start", Icons.Default.Close) { startAt = 0L }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          SmallChip("Start over", Icons.Default.Replay) {
            stamps.clear()
            player?.seekTo(startAt)
            player?.play()
          }
          SmallChip(if (playing) "Pause" else "Play", if (playing) Icons.Default.Pause else Icons.Default.PlayArrow) {
            player?.let { if (it.isPlaying) it.pause() else it.play() }
          }
          SmallChip(timing?.let { "Listening ${(it * 100).toInt()}%" } ?: "Time it for me", Icons.Default.AutoAwesome) {
            if (timing != null) return@SmallChip
            if (AudioHub.currentSongItem()?.uri == null) { Toast.makeText(context, "Play the song first", Toast.LENGTH_SHORT).show(); return@SmallChip }
            loadLevels { lv ->
              val got = lv?.let { com.storiq.app.data.audio.AutoTimer.timeFrom(it, lines, startAt) }
              if (got == null || got.size != lines.size) {
                Toast.makeText(context, "Couldn't hear the singing in this song. Tap along instead.", Toast.LENGTH_LONG).show()
              } else {
                stamps.clear(); stamps.addAll(got)
                Toast.makeText(context, "Timed roughly. Tap a line to check and drag it; hold one to tap again from there.", Toast.LENGTH_LONG).show()
              }
            }
          }
          SmallChip("Undo", Icons.AutoMirrored.Filled.Undo) {
            if (stamps.isNotEmpty()) {
              val last = stamps.removeAt(stamps.lastIndex)
              player?.seekTo((last - 3_000).coerceAtLeast(0))
            }
          }
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().weight(1f)) {
          itemsIndexed(lines) { i, text ->
            val next = i == stamps.size
            Row(
              Modifier.fillMaxWidth().combinedClickable(
                enabled = i < stamps.size,
                onClick = {
                  stamps.getOrNull(i)?.let { player?.seekTo((it - 1_000).coerceAtLeast(0)); player?.play() }
                  editing = i
                  loadLevels { }
                },
                onLongClick = {
                  stamps.getOrNull(i)?.let { at ->
                    // Tap again from this line: keep the ones before it.
                    while (stamps.size > i) stamps.removeAt(stamps.lastIndex)
                    player?.seekTo((at - 3_000).coerceAtLeast(stamps.lastOrNull() ?: 0L))
                    player?.play()
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                  }
                }
              ).padding(vertical = 5.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Text(
                if (i < stamps.size) stamp(stamps[i]) else "",
                fontSize = 10.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(58.dp)
              )
              Text(
                text,
                fontSize = if (next) 16.sp else 13.sp,
                fontWeight = if (next) FontWeight.Bold else FontWeight.Normal,
                color = when {
                  next -> MaterialTheme.colorScheme.primary
                  i < stamps.size -> MaterialTheme.colorScheme.onSurfaceVariant
                  else -> MaterialTheme.colorScheme.onSurface
                }
              )
            }
          }
        }
        editing?.takeIf { it < stamps.size }?.let { i ->
          LineFineTune(
            line = i, levels = levels, at = stamps[i], position = position,
            min = (stamps.getOrNull(i - 1) ?: -100L) + 100, max = (stamps.getOrNull(i + 1) ?: Long.MAX_VALUE) - 100,
            onMove = { stamps[i] = it },
            onPlay = { player?.seekTo((stamps[i] - 1_500).coerceAtLeast(0)); player?.play() },
            onEditWords = { wordsOf = i },
            onDone = { editing = null }
          )
        }
        Spacer(Modifier.height(8.dp))
        if (!done) {
          Button(
            onClick = {
              val now = player?.currentPosition ?: return@Button
              // Always after the line before, so the order never changes.
              stamps.add(maxOf(now, (stamps.lastOrNull() ?: -10L) + 10))
              haptic.performHapticFeedback(HapticFeedbackType.LongPress)
              if (player?.isPlaying != true) player?.play()
            },
            modifier = Modifier.fillMaxWidth().height(64.dp),
            shape = RoundedCornerShape(16.dp)
          ) {
            Text(
              if (stamps.isEmpty()) "Tap when the first line starts" else "Tap when this line starts  (${stamps.size + 1} of ${lines.size})",
              fontSize = 14.sp, fontWeight = FontWeight.SemiBold
            )
          }
        } else {
          Button(
            onClick = {
              val lrc = lines.indices.joinToString("\n") { "[${stamp(stamps[it])}]${lines[it]}" }
              if (AudioHub.saveLyrics(lrc)) {
                AudioHub.setLyricsOffset(0)
                Toast.makeText(context, "Lyrics synced. They'll scroll along with the song.", Toast.LENGTH_SHORT).show()
                onDismiss()
              } else Toast.makeText(context, "Couldn't save the lyrics", Toast.LENGTH_SHORT).show()
            },
            modifier = Modifier.fillMaxWidth().height(56.dp),
            shape = RoundedCornerShape(16.dp)
          ) { Text("Save synced lyrics", fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
        }
      }
    }
  }
}

/**
 * Fine-tunes one line's start: six seconds of the song's singing drawn around it, with a marker to
 * drag, small steps either way and Play from just before.
 */
@Composable
private fun LineFineTune(line: Int, levels: FloatArray?, at: Long, position: Long, min: Long, max: Long, onMove: (Long) -> Unit, onPlay: () -> Unit, onEditWords: (() -> Unit)? = null, onDone: () -> Unit) {
  val windowMs = 6_000L
  // The view stays put while the line is dragged; it re-centres only if the line leaves it.
  var start by remember(line) { mutableLongStateOf((at - windowMs / 2).coerceAtLeast(0)) }
  if (at < start + 200 || at > start + windowMs - 200) start = (at - windowMs / 2).coerceAtLeast(0)
  val bar = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
  val mark = MaterialTheme.colorScheme.primary
  val now = MaterialTheme.colorScheme.tertiary
  fun stamp(ms: Long) = String.format(java.util.Locale.US, "%d:%05.2f", ms / 60_000, (ms % 60_000) / 1000f)
  Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
    Column(Modifier.padding(10.dp)) {
      Text("Starts at ${stamp(at)}: drag the line to where the singing begins", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
      var width by remember { mutableStateOf(1f) }
      val atNow by androidx.compose.runtime.rememberUpdatedState(at)
      val startNow by androidx.compose.runtime.rememberUpdatedState(start)
      val range by androidx.compose.runtime.rememberUpdatedState(min.coerceAtLeast(0)..max)
      val move by androidx.compose.runtime.rememberUpdatedState(onMove)
      androidx.compose.foundation.Canvas(
        Modifier.fillMaxWidth().height(64.dp).padding(vertical = 6.dp)
          .onSizeChanged { width = it.width.toFloat().coerceAtLeast(1f) }
          .pointerInput(Unit) {
            detectHorizontalDragGestures { change, dx ->
              change.consume()
              move((atNow + (dx / width * windowMs).toLong()).coerceIn(range.first, range.last))
            }
          }
          .pointerInput(Unit) {
            detectTapGestures { o -> move((startNow + (o.x / width * windowMs).toLong()).coerceIn(range.first, range.last)) }
          }
      ) {
        val w = size.width; val h = size.height
        val lv = levels
        if (lv != null && lv.isNotEmpty()) {
          val first = (start / com.storiq.app.data.audio.AutoTimer.FRAME_MS).toInt()
          val count = (windowMs / com.storiq.app.data.audio.AutoTimer.FRAME_MS).toInt()
          val peak = (first until (first + count)).maxOfOrNull { lv.getOrElse(it) { 0f } }?.coerceAtLeast(1e-9f) ?: 1f
          val step = w / count
          for (k in 0 until count) {
            val v = (lv.getOrElse(first + k) { 0f } / peak).coerceIn(0f, 1f)
            val bh = (h * (0.08f + 0.92f * kotlin.math.sqrt(v)))
            drawRect(bar, topLeft = androidx.compose.ui.geometry.Offset(k * step, (h - bh) / 2), size = androidx.compose.ui.geometry.Size((step * 0.7f).coerceAtLeast(1f), bh))
          }
        }
        if (position in start..(start + windowMs)) {
          val px = (position - start).toFloat() / windowMs * w
          drawLine(now, androidx.compose.ui.geometry.Offset(px, 0f), androidx.compose.ui.geometry.Offset(px, h), strokeWidth = 2f)
        }
        val mx = (at - start).toFloat() / windowMs * w
        drawLine(mark, androidx.compose.ui.geometry.Offset(mx, 0f), androidx.compose.ui.geometry.Offset(mx, h), strokeWidth = 6f)
      }
      if (levels == null) Text("Drawing the sound…", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        SmallChip("−0.1 s", Icons.Default.Remove) { onMove((at - 100).coerceIn(min.coerceAtLeast(0), max)) }
        SmallChip("+0.1 s", Icons.Default.Add) { onMove((at + 100).coerceIn(min.coerceAtLeast(0), max)) }
        SmallChip("Play", Icons.Default.PlayArrow) { onPlay() }
        onEditWords?.let { SmallChip("Edit words", Icons.Default.Edit) { it() } }
        SmallChip("Done", Icons.Default.Check) { onDone() }
      }
    }
  }
}

/** Paste lyrics copied from a website (plain text or LRC with [mm:ss] times). */
@Composable
private fun PasteLyricsDialog(onDismiss: () -> Unit) {
  val context = LocalContext.current
  val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
  val current = AudioHub.lyrics.value
  var text by remember {
    mutableStateOf(
      current?.lines?.joinToString("\n") { l ->
        if (current.synced) String.format(java.util.Locale.US, "[%02d:%05.2f]%s", l.timeMs / 60_000, (l.timeMs % 60_000) / 1000f, l.text) else l.text
      } ?: clipboard.getText()?.text.orEmpty()
    )
  }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Lyrics for this song", fontSize = 16.sp) },
    text = {
      Column {
        Text("Paste the lyrics you copied. They're kept for this song, also as a .lrc file next to it. Lines with [mm:ss] times scroll with the song; plain lyrics can be timed after with Tap to sync, which can also time them for you.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
          value = text, onValueChange = { text = it },
          modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 320.dp),
          textStyle = MaterialTheme.typography.bodySmall
        )
      }
    },
    confirmButton = {
      TextButton(enabled = text.isNotBlank(), onClick = {
        if (AudioHub.saveLyrics(text)) {
          Toast.makeText(context, "Lyrics saved for this song: they'll show every time it plays", Toast.LENGTH_SHORT).show()
          onDismiss()
        } else Toast.makeText(context, "Nothing to save", Toast.LENGTH_SHORT).show()
      }) { Text("Save", maxLines = 1, softWrap = false) }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", maxLines = 1, softWrap = false) } }
  )
}

/** Party queue: a QR code friends scan (same Wi-Fi or your hotspot) to add songs to your queue. */
@Composable
private fun PartyDialog(onClose: () -> Unit) {
  val context = LocalContext.current
  val party by com.storiq.app.data.audio.PartyQueue.state.collectAsStateWithLifecycle()
  var starting by remember { mutableStateOf(false) }
  var failed by remember { mutableStateOf(false) }
  val qr = remember(party?.url) { party?.url?.let { com.storiq.app.data.audio.PartyQueue.qr(it) } }
  LaunchedEffect(Unit) {
    if (party == null) {
      starting = true
      val s = withContext(Dispatchers.IO) { runCatching { com.storiq.app.data.audio.PartyQueue.start(context) }.getOrNull() }
      failed = s == null
      starting = false
    }
  }
  AlertDialog(
    onDismissRequest = onClose,
    title = { Text("Party queue", fontSize = 15.sp, fontWeight = FontWeight.Bold) },
    text = {
      Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        when {
          starting -> CircularProgressIndicator(Modifier.size(28.dp))
          failed -> Text("Connect to Wi-Fi (or turn on your hotspot) so friends can reach this phone.", fontSize = 13.sp)
          party != null -> {
            Text("Friends on the same Wi-Fi scan this and add songs to the end of your queue.", fontSize = 13.sp)
            qr?.let {
              Image(
                it.asImageBitmap(), contentDescription = "Party QR code",
                modifier = Modifier.padding(vertical = 10.dp).size(200.dp).clip(RoundedCornerShape(8.dp))
              )
            }
            Text(party!!.url, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
              if (party!!.adds == 0) "No songs added yet" else "${party!!.adds} added · last: ${party!!.last}",
              fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp)
            )
            Text("Only song names are shared; the music plays on this phone.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
      }
    },
    confirmButton = { TextButton(onClick = onClose) { Text("Close", fontSize = 13.sp, maxLines = 1, softWrap = false) } },
    dismissButton = {
      if (party != null) TextButton(onClick = { com.storiq.app.data.audio.PartyQueue.stop(); onClose() }) { Text("End party", fontSize = 13.sp, maxLines = 1, softWrap = false) }
    }
  )
}

/** A small text link that never wraps: used in rows of links under lyrics and in sheets. */
@Composable
internal fun LinkButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
  TextButton(
    onClick = onClick, enabled = enabled,
    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
    modifier = Modifier.heightIn(min = 36.dp)
  ) { Text(label, fontSize = 11.sp, maxLines = 1, softWrap = false) }
}

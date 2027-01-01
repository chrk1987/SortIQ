package com.storiq.app.ui.screens

import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.VideoSize
import androidx.media3.ui.TimeBar
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import android.content.Intent
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import com.storiq.app.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.storiq.app.data.audio.SmartVolume
import com.storiq.app.data.audio.VideoSound
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.storiq.app.data.FileCategory
import com.storiq.app.data.FileItem
import com.storiq.app.data.FileSource
import com.storiq.app.data.Formatters
import com.storiq.app.data.VideoResume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val MAX_ZOOM = 5f
private const val DOUBLE_TAP_ZOOM = 2.5f

/**
 * Full-screen viewer for photos and videos: swipe between files, pinch / double-tap zoom on photos,
 * a full video player (speed, ±10 s, mute, loop, fit/fill), file info, share and "open with".
 */
@Composable
fun PhotoFullscreenPreview(
  currentFile: FileItem,
  allFiles: List<FileItem>,
  onToggleSelection: (String) -> Unit,
  onDismiss: () -> Unit
) {
  val files = allFiles.ifEmpty { listOf(currentFile) }
  val pager = rememberPagerState(
    initialPage = files.indexOfFirst { it.id == currentFile.id }.coerceAtLeast(0),
    pageCount = { files.size }
  )
  val activeFile = files.getOrNull(pager.currentPage) ?: currentFile
  val context = LocalContext.current
  var chromeVisible by remember { mutableStateOf(true) }
  var zoomed by remember { mutableStateOf(false) }
  var showInfo by remember { mutableStateOf(false) }
  var textOf by remember { mutableStateOf<FileItem?>(null) }
  textOf?.let { CopyTextDialog(it, onDismiss = { textOf = null }) }
  // Video full view (no bars, landscape for wide videos) and touch lock.
  var fullView by remember { mutableStateOf(false) }
  var locked by remember { mutableStateOf(false) }
  val scope = rememberCoroutineScope()
  fun videoNear(from: Int, step: Int): Int? {
    var i = from + step
    while (i in files.indices) { if (files[i].isVideo && files[i].uri != null) return i; i += step }
    return null
  }

  // Back steps out one layer at a time: details, lock, full view, then the viewer itself.
  fun back() {
    when {
      showInfo -> showInfo = false
      locked -> locked = false
      fullView -> fullView = false
      else -> onDismiss()
    }
  }
  BackHandler { back() }
  LaunchedEffect(pager.currentPage) {
    zoomed = false
    if (!activeFile.isVideo) { fullView = false; locked = false }
  }

  FullScreenDialog(onDismissRequest = { back() }, dismissOnClickOutside = false) {
    Box(
      modifier = Modifier
        .fillMaxSize()
        .background(Color.Black)
    ) {
      // Media: swipe left/right between files (disabled while zoomed so panning works).
      HorizontalPager(
        state = pager,
        userScrollEnabled = !zoomed && !locked,
        key = { files[it].id },
        modifier = Modifier.fillMaxSize()
      ) { page ->
        val file = files[page]
        val isCurrent = page == pager.currentPage
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          when {
            file.isVideo && file.uri != null && isCurrent ->
              Box(Modifier.fillMaxSize().then(if (fullView) Modifier else Modifier.statusBarsPadding().navigationBarsPadding().padding(top = 72.dp, bottom = 120.dp))) {
                VideoPlayer(
                  file = file,
                  fullView = fullView,
                  locked = locked,
                  onPrevious = videoNear(page, -1)?.let { i -> { scope.launch { pager.animateScrollToPage(i) } } },
                  onNext = videoNear(page, 1)?.let { i -> { scope.launch { pager.animateScrollToPage(i) } } },
                  onFullView = { fullView = !fullView },
                  onLock = { locked = !locked }
                )
              }
            file.isImage && file.uri != null -> ZoomableImage(
              file = file,
              onZoomChanged = { if (isCurrent) zoomed = it },
              onTap = { chromeVisible = !chromeVisible }
            )
            file.isVideo && file.uri != null -> FileThumbnail(file, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
            else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
              FileThumbnail(file, Modifier.size(96.dp))
              Spacer(Modifier.height(12.dp))
              Text(file.title, color = Color.White, fontWeight = FontWeight.Bold)
              Text(file.groupTag, color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp)
            }
          }
        }
      }

      // Top bar
      AnimatedVisibility(
        visible = chromeVisible && !fullView && !locked,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.align(Alignment.TopCenter)
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.6f))
            .statusBarsPadding()
            .padding(horizontal = 4.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White) }
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = "${pager.currentPage + 1} of ${files.size} · ${activeFile.fileSize}",
              color = Color.White.copy(alpha = 0.7f),
              fontSize = 11.sp
            )
            Text(
              text = activeFile.title,
              color = Color.White,
              fontWeight = FontWeight.Bold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              fontSize = 13.sp
            )
          }
          StatusChip(activeFile)
          IconButton(onClick = { showInfo = !showInfo }) {
            Icon(Icons.Default.Info, contentDescription = "File details", tint = if (showInfo) MaterialTheme.colorScheme.primary else Color.White)
          }
          if (activeFile.source == FileSource.MEDIA_STORE && activeFile.uri != null) {
            IconButton(onClick = { openWith(context, activeFile) }) {
              Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open with another app", tint = Color.White)
            }
            IconButton(onClick = { shareFile(context, activeFile) }) {
              Icon(Icons.Default.Share, contentDescription = "Share or back up", tint = Color.White)
            }
          }
          if (!activeFile.isVideo && com.storiq.app.data.TextReader.canRead(activeFile)) {
            IconButton(onClick = { textOf = activeFile }) {
              Icon(Icons.Default.TextSnippet, contentDescription = "Copy the text in this photo", tint = Color.White)
            }
          }
        }
      }

      // Bottom: details panel + selection bar
      AnimatedVisibility(
        visible = chromeVisible && !fullView && !locked,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.align(Alignment.BottomCenter)
      ) {
        Column {
          if (showInfo) InfoPanel(activeFile)
          Surface(
            color = Color(0xFF1E1E24),
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
          ) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                  text = if (activeFile.isSelected) "Marked for cleanup" else "Kept",
                  fontWeight = FontWeight.Bold,
                  color = if (activeFile.isSelected) MaterialTheme.colorScheme.error else Color.White,
                  fontSize = 13.sp
                )
                Text(
                  text = if (activeFile.isImage && !zoomed) "Pinch or double-tap to zoom · swipe for next"
                  else if (zoomed) "Double-tap to reset zoom"
                  else "Swipe for next",
                  color = Color.White.copy(alpha = 0.6f),
                  fontSize = 10.sp,
                  lineHeight = 13.sp
                )
              }
              Button(
                onClick = { onToggleSelection(activeFile.id) },
                colors = ButtonDefaults.buttonColors(
                  containerColor = if (activeFile.isSelected) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                ),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
              ) {
                Icon(
                  if (activeFile.isSelected) Icons.Default.Check else Icons.Default.DeleteOutline,
                  contentDescription = null,
                  modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (activeFile.isSelected) "Selected" else "Select to clean", fontSize = 11.sp, maxLines = 1, softWrap = false)
              }
            }
          }
        }
      }
    }
  }
}

@Composable
fun VideoFullscreenPreview(
  file: FileItem,
  allFiles: List<FileItem> = emptyList(),
  onToggleSelection: (String) -> Unit,
  onDismiss: () -> Unit
) = PhotoFullscreenPreview(
  currentFile = file,
  allFiles = allFiles.ifEmpty { listOf(file) },
  onToggleSelection = onToggleSelection,
  onDismiss = onDismiss
)

/**
 * Pinch-zoom (1–5×), pan while zoomed, double-tap to zoom in at the tapped point / reset.
 * Single-finger drags are left alone at 1× so the pager can swipe to the next file.
 */
@Composable
private fun ZoomableImage(file: FileItem, onZoomChanged: (Boolean) -> Unit, onTap: () -> Unit) {
  val context = LocalContext.current
  var scale by remember(file.id) { mutableFloatStateOf(1f) }
  var offset by remember(file.id) { mutableStateOf(Offset.Zero) }
  LaunchedEffect(scale > 1.01f) { onZoomChanged(scale > 1.01f) }

  BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
    val w = constraints.maxWidth.toFloat()
    val h = constraints.maxHeight.toFloat()
    fun clamp(o: Offset, s: Float): Offset {
      val maxX = w * (s - 1) / 2
      val maxY = h * (s - 1) / 2
      return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }

    AsyncImage(
      // Decode at up to 2560 px so zoomed-in detail stays sharp without loading 20+ MP bitmaps.
      model = ImageRequest.Builder(context).data(file.uri).size(2560).build(),
      contentDescription = file.title,
      contentScale = ContentScale.Fit,
      modifier = Modifier
        .fillMaxSize()
        .pointerInput(file.id) {
          detectTapGestures(
            onTap = { onTap() },
            onDoubleTap = { tap ->
              if (scale > 1.01f) {
                scale = 1f; offset = Offset.Zero
              } else {
                val center = Offset(w / 2, h / 2)
                scale = DOUBLE_TAP_ZOOM
                offset = clamp((center - tap) * (DOUBLE_TAP_ZOOM - 1), DOUBLE_TAP_ZOOM)
              }
            }
          )
        }
        .pointerInput(file.id) {
          awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            do {
              val event = awaitPointerEvent()
              val fingers = event.changes.count { it.pressed }
              if (fingers >= 2 || scale > 1.01f) {
                val newScale = (scale * event.calculateZoom()).coerceIn(1f, MAX_ZOOM)
                offset = if (newScale <= 1.01f) Offset.Zero else clamp(offset + event.calculatePan(), newScale)
                scale = newScale
                event.changes.forEach { if (it.positionChanged()) it.consume() }
              }
            } while (event.changes.any { it.pressed })
          }
        }
        .graphicsLayer {
          scaleX = scale
          scaleY = scale
          translationX = offset.x
          translationY = offset.y
        }
    )

    if (scale > 1.01f) {
      Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color.Black.copy(alpha = 0.6f),
        modifier = Modifier.align(Alignment.TopEnd).padding(top = 96.dp, end = 12.dp)
      ) {
        Text(
          "${"%.1f".format(scale)}×",
          color = Color.White,
          fontSize = 11.sp,
          modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
      }
    }
  }
}

/** How the picture sits in the frame: letterboxed, cropped to fill, stretched, or forced to a ratio. */
@OptIn(UnstableApi::class)
private enum class VideoFit(val label: String, val ratio: Float?, val mode: Int) {
  FIT("Fit", null, AspectRatioFrameLayout.RESIZE_MODE_FIT),
  CROP("Crop", null, AspectRatioFrameLayout.RESIZE_MODE_ZOOM),
  STRETCH("Stretch", null, AspectRatioFrameLayout.RESIZE_MODE_FILL),
  WIDE("16:9", 16f / 9f, AspectRatioFrameLayout.RESIZE_MODE_FILL),
  CLASSIC("4:3", 4f / 3f, AspectRatioFrameLayout.RESIZE_MODE_FILL)
}

/** Kept while the app runs, so the next video opens the way the last one was watched. */
private var lastFit = VideoFit.FIT

/** Offers ⏮ ⏭ in the stock controls, moving to the previous / next video in the list. */
@OptIn(UnstableApi::class)
private class SkipPlayer(
  player: Player,
  private val toPrevious: () -> (() -> Unit)?,
  private val toNext: () -> (() -> Unit)?
) : ForwardingPlayer(player) {
  override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon().apply {
    if (toNext() != null) addAll(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
    if (toPrevious() != null) addAll(Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
  }.build()

  override fun isCommandAvailable(command: Int): Boolean = availableCommands.contains(command)

  override fun seekToNext() { val go = toNext(); if (go != null) go() else super.seekToNext() }
  override fun seekToNextMediaItem() = seekToNext()

  /** Like a music player: past the first 3 s, ⏮ restarts this video; otherwise it goes back one. */
  override fun seekToPrevious() {
    val go = toPrevious()
    if (go == null || currentPosition > 3_000) seekTo(0) else go()
  }
  override fun seekToPreviousMediaItem() = seekToPrevious()
}

/** The phone's own brightness as 0–1; some phones use a scale far above the standard 0–255. */
@android.annotation.SuppressLint("DiscouragedApi")
private fun systemBrightness(context: Context): Float {
  val raw = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, -1)
  if (raw < 0) return 0.5f
  val res = android.content.res.Resources.getSystem()
  val id = res.getIdentifier("config_screenBrightnessSettingMaximum", "integer", "android")
  val max = if (id != 0) runCatching { res.getInteger(id) }.getOrDefault(255) else 255
  return if (raw <= max) raw / max.toFloat() else 0.5f
}

/** Remembers taps between gestures, for double-tap seeking. */
private class TapMemory { var at = 0L; var side = 0; var streak = 0 }

/** Whether a touch at ([x], [y]) lands on one of the player's own buttons or its seek bar. */
private fun hitsControl(root: View, x: Float, y: Float): Boolean {
  val base = IntArray(2).also { root.getLocationOnScreen(it) }
  val at = IntArray(2)
  fun walk(v: View): Boolean {
    if (!v.isShown) return false
    val large = v.width > root.width * 0.9f && v.height > root.height * 0.5f
    if (v !== root && !large && (v.isClickable || v is TimeBar)) {
      v.getLocationOnScreen(at)
      val lx = x + base[0] - at[0]
      val ly = y + base[1] - at[1]
      if (lx >= 0 && ly >= 0 && lx < v.width && ly < v.height) return true
    }
    return v is ViewGroup && (0 until v.childCount).any { walk(v.getChildAt(it)) }
  }
  return walk(root)
}

/**
 * Media3 player: seek bar, ±10 s, ⏮ ⏭ between videos, speed (gear menu), subtitles when present;
 * swipe up/down on the left for brightness and on the right for volume, double-tap the sides to
 * jump 10 s (the middle to pause), hold for 2× speed; plus mute, loop, picture fit, full view and lock.
 */
@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VideoPlayer(
  file: FileItem,
  fullView: Boolean,
  locked: Boolean,
  onPrevious: (() -> Unit)?,
  onNext: (() -> Unit)?,
  onFullView: () -> Unit,
  onLock: () -> Unit
) {
  val context = LocalContext.current
  // Player with Auto volume (lifts quiet downloads) and Noise boost on its own audio session.
  // Picks up where this video was last left.
  val resumeKey = file.uri.toString()
  val resumedAt = remember(file.id) { VideoResume.position(context, resumeKey, file.durationMs) }
  // Subtitles saved beside the video with the same name come on by themselves.
  val besideSubs = remember(file.id) { com.storiq.app.data.VideoSubtitles.beside(context, file) }
  val sound = remember(file.id) {
    VideoSound(context).apply {
      player.setMediaItem(
        MediaItem.Builder().setUri(file.uri!!)
          .setSubtitleConfigurations(besideSubs.mapIndexed { i, u -> com.storiq.app.data.VideoSubtitles.track(u, first = i == 0) })
          .build(),
        resumedAt
      )
      player.prepare()
      player.playWhenReady = true
    }
  }
  val player = sound.player
  // Repeat A–B: plays the part between two marks again and again.
  var markA by remember(file.id) { mutableStateOf<Long?>(null) }
  var markB by remember(file.id) { mutableStateOf<Long?>(null) }
  fun savePlace() {
    if (player.playbackState == Player.STATE_ENDED) VideoResume.clear(context, resumeKey)
    else VideoResume.save(context, resumeKey, player.currentPosition, player.duration.takeIf { it > 0 } ?: file.durationMs)
  }
  DisposableEffect(sound) { onDispose { savePlace(); sound.release() } }
  var showResumed by remember(file.id) { mutableStateOf(resumedAt > 0) }
  LaunchedEffect(showResumed) { if (showResumed) { delay(5_000); showResumed = false } }
  LaunchedEffect(sound) {
    SmartVolume.ensureListening(context)
    var ticks = 0
    while (true) {
      if (++ticks % 50 == 0 && player.isPlaying) savePlace()
      val a = markA; val b = markB
      if (a != null && b != null && player.currentPosition >= b) player.seekTo(a)
      SmartVolume.videoPlaying = player.isPlaying
      sound.leveler.tick(0.1f)
      com.storiq.app.data.audio.HearingCare.tick(0.1f, player.isPlaying, sound.leveler.recentDb, sound.leveler.appliedDb, player.volume == 0f)
      delay(100)
    }
  }
  val autoLevel by SmartVolume.autoLevel.collectAsStateWithLifecycle()
  val noiseBoost by SmartVolume.ambient.collectAsStateWithLifecycle()
  val gain by sound.leveler.gain.collectAsStateWithLifecycle()
  val toggleNoise = rememberNoiseBoostToggle()
  val hearing by com.storiq.app.data.audio.HearingCare.state.collectAsStateWithLifecycle()
  var showHearing by remember(file.id) { mutableStateOf(false) }

  var muted by remember(file.id) { mutableStateOf(false) }
  var looping by remember(file.id) { mutableStateOf(false) }
  var subtitleName by remember(file.id) { mutableStateOf(besideSubs.firstOrNull()?.lastPathSegment) }
  // Song lyrics over a song's video (found online by the video's name and length).
  var songLyrics by remember(file.id) { mutableStateOf<com.storiq.app.data.audio.Lyrics?>(null) }
  var lyricsOnVideo by remember(file.id) { mutableStateOf(false) }
  var shareLyrics by remember(file.id) { mutableStateOf(false) }
  if (shareLyrics) songLyrics?.let { l ->
    ShareLyricsSheet(
      lyrics = l, startLine = l.indexAt(player.currentPosition).coerceAtLeast(0), shown = { it }, meaning = null, meaningLanguage = "",
      offset = 0L, song = file, nowMs = player.currentPosition, coverBytes = null,
      onDismiss = { shareLyrics = false }
    )
  }
  var lyricsSearching by remember(file.id) { mutableStateOf(false) }
  var videoPos by remember { mutableLongStateOf(0L) }
  val lyricsScope = rememberCoroutineScope()
  LaunchedEffect(lyricsOnVideo, songLyrics) {
    while (lyricsOnVideo && songLyrics != null) { videoPos = player.currentPosition; kotlinx.coroutines.delay(100) }
  }
  val pickSubtitles = androidx.activity.compose.rememberLauncherForActivityResult(
    androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
  ) { uri ->
    if (uri == null) return@rememberLauncherForActivityResult
    val name = com.storiq.app.data.VideoSubtitles.nameOf(context, uri)
    val at = player.currentPosition
    val playing = player.playWhenReady
    player.setMediaItem(
      MediaItem.Builder().setUri(file.uri!!)
        .setSubtitleConfigurations(listOf(com.storiq.app.data.VideoSubtitles.track(uri, name)))
        .build(),
      at
    )
    player.prepare()
    player.playWhenReady = playing
    subtitleName = name
  }
  var fit by remember { mutableStateOf(lastFit) }
  var speed by remember(file.id) { mutableFloatStateOf(1f) }

  // ⏮ ⏭ read the latest neighbours, which change as the list scrolls.
  val previousNow by rememberUpdatedState(onPrevious)
  val nextNow by rememberUpdatedState(onNext)
  val shown = remember(player) { SkipPlayer(player, { previousNow }, { nextNow }) }

  // Gesture feedback.
  val window = currentWindow()
  val audio = remember { context.getSystemService(AudioManager::class.java) }
  val maxVolume = remember { audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
  var adjusting by remember { mutableStateOf<Pair<Boolean, Float>?>(null) } // brightness? to level
  var dragging by remember { mutableStateOf(false) }
  var seekHint by remember { mutableStateOf<Int?>(null) }
  var boosted by remember { mutableStateOf(false) }
  var playerView by remember { mutableStateOf<PlayerView?>(null) }
  var controlsShown by remember { mutableStateOf(true) }
  val taps = remember { TapMemory() }
  LaunchedEffect(dragging) { if (!dragging) { delay(600); adjusting = null } }
  LaunchedEffect(seekHint) { if (seekHint != null) { delay(700); seekHint = null } }

  fun brightness(): Float = window?.attributes?.screenBrightness?.takeIf { it >= 0f } ?: systemBrightness(context)
  fun setBrightness(v: Float) {
    window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = v.coerceIn(0.01f, 1f) } }
  }
  fun volume(): Float = audio.getStreamVolume(AudioManager.STREAM_MUSIC) / maxVolume.toFloat()
  fun setVolume(v: Float) = runCatching {
    audio.setStreamVolume(AudioManager.STREAM_MUSIC, (v * maxVolume).roundToInt().coerceIn(0, maxVolume), 0)
  }

  // Full view: hide the system bars and turn sideways for wide videos.
  var videoSize by remember(file.id) { mutableStateOf(player.videoSize) }
  DisposableEffect(player) {
    val listener = object : Player.Listener { override fun onVideoSizeChanged(size: VideoSize) { videoSize = size } }
    player.addListener(listener)
    onDispose { player.removeListener(listener) }
  }
  val wide = videoSize.width > 0 && videoSize.width * videoSize.pixelWidthHeightRatio > videoSize.height
  DisposableEffect(fullView, wide, window) {
    val activity = context.findActivity()
    val bars = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
    // The dialog keeps to the area between the bars; black out what lies beyond it.
    val dim = window?.attributes?.dimAmount
    if (fullView) {
      window?.setDimAmount(1f)
      bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
      bars?.hide(WindowInsetsCompat.Type.systemBars())
      activity?.requestedOrientation =
        if (wide) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }
    onDispose {
      if (fullView) {
        dim?.let { window.setDimAmount(it) }
        bars?.show(WindowInsetsCompat.Type.systemBars())
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
      }
    }
  }

  // Extra controls sit on the picture (top right), coming and going with the player's own.
  var menuOpen by remember { mutableStateOf(false) }
  var flash by remember { mutableStateOf<Pair<androidx.compose.ui.graphics.vector.ImageVector, String>?>(null) }
  LaunchedEffect(flash) { if (flash != null) { delay(900); flash = null } }
  fun poke() { playerView?.showController() } // keep everything up while these are being used
  val overlay: @Composable (Modifier) -> Unit = { modifier ->
    Row(
      modifier
        .fillMaxWidth()
        .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.6f), Color.Transparent)))
        .padding(horizontal = 6.dp, vertical = 4.dp),
      horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.End),
      verticalAlignment = Alignment.CenterVertically
    ) {
      OverlayIcon(if (muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp, if (muted) "Unmute" else "Mute", muted) {
        poke(); muted = !muted; player.volume = if (muted) 0f else 1f
      }
      Surface(
        onClick = {
          poke()
          speed = when (speed) { 1f -> 1.25f; 1.25f -> 1.5f; 1.5f -> 2f; 2f -> 0.5f; 0.5f -> 0.75f; else -> 1f }
          player.setPlaybackSpeed(speed)
          flash = Icons.Default.Speed to "Speed ${speed}×"
        },
        shape = RoundedCornerShape(8.dp),
        color = Color.White.copy(alpha = 0.15f),
        modifier = Modifier.height(28.dp).padding(horizontal = 4.dp)
      ) {
        Box(Modifier.padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
          Text("${speed}×", color = if (speed != 1f) MaterialTheme.colorScheme.primary else Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        }
      }
      OverlayIcon(Icons.Default.AspectRatio, "Picture: ${fit.label}", fit != VideoFit.FIT) {
        poke()
        fit = VideoFit.entries[(fit.ordinal + 1) % VideoFit.entries.size]
        lastFit = fit
        flash = Icons.Default.AspectRatio to fit.label
      }
      OverlayIcon(if (fullView) Icons.Default.FullscreenExit else Icons.Default.Fullscreen, if (fullView) "Exit full view" else "Full view", fullView) {
        poke(); onFullView()
      }
      if (markA != null) OverlayIcon(Icons.Default.Repeat, if (markB == null) "A marked: mark B in ⋮" else "Stop repeat A–B", true) {
        poke(); markA = null; markB = null; flash = Icons.Default.Repeat to "Repeat A–B off"
      }
      OverlayIcon(Icons.Default.Lock, "Lock touches", false) { onLock() }
      Box {
        OverlayIcon(Icons.Default.MoreVert, "More", menuOpen || autoLevel || noiseBoost || looping) { poke(); menuOpen = true }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
          ChoiceItem(if (autoLevel && gain.autoDb > 0) "Auto volume · +${gain.autoDb} dB" else "Auto volume", autoLevel) {
            menuOpen = false; SmartVolume.setAutoLevel(context, !autoLevel)
          }
          ChoiceItem(if (noiseBoost && gain.noiseDb > 0) "Noise boost · +${gain.noiseDb} dB" else "Noise boost", noiseBoost) {
            menuOpen = false; toggleNoise()
          }
          ChoiceItem(
            when {
              markA == null -> "Repeat A–B: mark A here"
              markB == null -> "Repeat A–B: mark B here"
              else -> "Repeat A–B · ${Formatters.duration(markA!!)}–${Formatters.duration(markB!!)} (tap to stop)"
            },
            markA != null
          ) {
            menuOpen = false
            val now = player.currentPosition
            when {
              markA == null -> { markA = now; flash = Icons.Default.Flag to "A at ${Formatters.duration(now)} · now mark B" }
              markB == null -> if (now > markA!! + 1_000) {
                markB = now; player.seekTo(markA!!); flash = Icons.Default.Repeat to "Repeating ${Formatters.duration(markA!!)}–${Formatters.duration(now)}"
              } else flash = Icons.Default.Flag to "B must come after A"
              else -> { markA = null; markB = null; flash = Icons.Default.Repeat to "Repeat A–B off" }
            }
          }
          ChoiceItem(subtitleName?.let { "Subtitles · $it" } ?: "Add subtitles (.srt)…", subtitleName != null) {
            menuOpen = false
            pickSubtitles.launch(arrayOf("application/x-subrip", "text/vtt", "text/plain", "application/octet-stream", "*/*"))
          }
          ChoiceItem(
            when {
              lyricsSearching -> "Song lyrics · looking…"
              lyricsOnVideo -> "Song lyrics · on"
              else -> "Song lyrics"
            },
            lyricsOnVideo
          ) {
            menuOpen = false
            when {
              lyricsOnVideo -> lyricsOnVideo = false
              songLyrics != null -> lyricsOnVideo = true
              !lyricsSearching -> {
                lyricsSearching = true
                lyricsScope.launch {
                  val l = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.storiq.app.data.audio.VideoLyrics.find(context, file) }
                  lyricsSearching = false
                  if (l == null) flash = Icons.Default.Lyrics to "No synced lyrics found for this video"
                  else { songLyrics = l; lyricsOnVideo = true }
                }
              }
            }
          }
          ChoiceItem("Save as audio (keep the song)", false) {
            menuOpen = false
            flash = Icons.Default.MusicNote to "Saving the song as audio…"
            val app = context.applicationContext
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main).launch {
              val r = com.storiq.app.data.MediaOptimizer(app).saveAudio(file)
              android.widget.Toast.makeText(
                app,
                if (r?.outputUri == null) "Couldn't take the sound out of this video"
                else "Saved \"${file.title.substringBeforeLast('.')}.m4a\" (${Formatters.size(r.newBytes)}, the video is ${Formatters.size(file.fileSizeBytes)}) in Music/StorIQ. Delete the video to free the space.",
                android.widget.Toast.LENGTH_LONG
              ).show()
            }
          }
          if (songLyrics != null) ChoiceItem("Share lyrics as picture or clip…", false) {
            menuOpen = false
            if (player.isPlaying) player.pause()
            shareLyrics = true
          }
          ChoiceItem("Loop this video", looping) {
            menuOpen = false
            looping = !looping
            player.repeatMode = if (looping) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
          }
          ChoiceItem(
            "Ear care · " + (hearing.levelDb?.takeIf { it >= 85 }?.let { "$it dB now" } ?: "${(hearing.dose * 100).toInt()}% today"),
            (hearing.levelDb ?: 0) >= 85 || hearing.limitOn
          ) { menuOpen = false; showHearing = true }
        }
      }
    }
  }

  Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
      Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
        AndroidView(
          factory = { ctx ->
            PlayerView(ctx).apply {
              this.player = shown
              setShowNextButton(true)
              setShowPreviousButton(true)
              setShowRewindButton(true)
              setShowFastForwardButton(true)
              setShowSubtitleButton(true)
              keepScreenOn = true
              controllerShowTimeoutMs = 3_000
              setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { controlsShown = it == View.VISIBLE })
              playerView = this
            }
          },
          update = { view ->
            view.resizeMode = fit.mode
            view.useController = !locked
          },
          modifier = (fit.ratio?.let { Modifier.aspectRatio(it) } ?: Modifier.fillMaxSize())
            .pointerInput(file.id) {
              awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val view = playerView
                // The down itself is always handed to the player view first; the moves after it are ours to claim.
                if (view != null && view.isControllerFullyVisible && hitsControl(view, down.position.x, down.position.y)) return@awaitEachGesture
                val w = size.width.toFloat()
                val h = size.height.toFloat()
                val leftHalf = down.position.x < w / 2
                val slop = viewConfiguration.touchSlop
                // 0 undecided · 1 brightness/volume drag · 2 held for 2× · 3 held still (not playing) · -1 not ours
                var mode = 0
                var start = 0f
                var up: PointerInputChange? = null
                while (true) {
                  val remaining = if (mode == 0) 450L - (SystemClock.uptimeMillis() - down.uptimeMillis) else Long.MAX_VALUE
                  val event = if (remaining <= 0) null else withTimeoutOrNull(remaining) { awaitPointerEvent() }
                  if (event == null) {
                    if (player.isPlaying) {
                      mode = 2; boosted = true; player.setPlaybackSpeed(2f)
                    } else mode = 3
                    continue
                  }
                  if (event.changes.count { it.pressed } > 1) { mode = if (mode == 0 || mode == 3) -1 else mode; break }
                  val change = event.changes.firstOrNull { it.id == down.id } ?: break
                  if (!change.pressed) { up = change; break }
                  val d = change.position - down.position
                  when (mode) {
                    0, 3 -> if (!change.isConsumed && abs(d.y) > slop && abs(d.y) > abs(d.x) * 1.5f) {
                      mode = 1
                      start = if (leftHalf) brightness() else volume()
                      dragging = true
                      adjusting = leftHalf to start
                      change.consume()
                    } else if (abs(d.x) > slop || change.isConsumed) mode = -1
                    1 -> {
                      val level = (start - d.y / (h * 0.6f)).coerceIn(0f, 1f)
                      if (leftHalf) setBrightness(level) else setVolume(level)
                      adjusting = leftHalf to level
                      change.consume()
                    }
                    2 -> change.consume()
                  }
                  if (mode == -1) break
                }
                when (mode) {
                  1 -> { dragging = false; up?.consume() }
                  2 -> { player.setPlaybackSpeed(speed); boosted = false; up?.consume() }
                  0 -> if (up != null) {
                    val x = up.position.x
                    val side = when { x < w * 0.35f -> -1; x > w * 0.65f -> 1; else -> 0 }
                    if (up.uptimeMillis - taps.at < 320 && side == taps.side) {
                      if (side == 0) {
                        if (player.isPlaying) player.pause() else player.play()
                        taps.at = 0L
                      } else {
                        taps.streak++
                        val target = (player.currentPosition + side * 10_000L).coerceIn(0L, player.duration.coerceAtLeast(0L))
                        player.seekTo(target)
                        seekHint = side * 10 * taps.streak
                        taps.at = up.uptimeMillis
                      }
                    } else {
                      taps.at = up.uptimeMillis; taps.side = side; taps.streak = 0
                    }
                  }
                }
              }
            }
        )
        // Feedback badges over the picture.
        adjusting?.let { (isBrightness, level) ->
          GestureBadge(
            icon = when {
              isBrightness -> Icons.Default.BrightnessMedium
              level <= 0f -> Icons.AutoMirrored.Filled.VolumeOff
              else -> Icons.AutoMirrored.Filled.VolumeUp
            },
            text = "${if (isBrightness) "Brightness" else "Volume"} ${(level * 100).roundToInt()}%",
            level = level,
            modifier = Modifier.align(Alignment.Center)
          )
        }
        seekHint?.let { s ->
          GestureBadge(
            icon = if (s < 0) Icons.Default.FastRewind else Icons.Default.FastForward,
            text = "${if (s < 0) "−" else "+"}${abs(s)} s",
            level = null,
            modifier = Modifier.align(if (s < 0) Alignment.CenterStart else Alignment.CenterEnd).padding(horizontal = 24.dp)
          )
        }
        if (showResumed) {
          Surface(
            shape = RoundedCornerShape(16.dp),
            color = Color.Black.copy(alpha = 0.7f),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = if (fullView) 120.dp else 96.dp)
          ) {
            Row(Modifier.padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
              Text("Resumed at ${Formatters.duration(resumedAt)}", color = Color.White, fontSize = 11.sp)
              TextButton(
                onClick = { player.seekTo(0); VideoResume.clear(context, resumeKey); showResumed = false },
                contentPadding = PaddingValues(horizontal = 8.dp),
                modifier = Modifier.height(32.dp)
              ) { Text("Start over", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary, maxLines = 1, softWrap = false) }
            }
          }
        }
        if (boosted) {
          GestureBadge(
            icon = Icons.Default.FastForward,
            text = "2× speed",
            level = null,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = if (fullView) 64.dp else 12.dp)
          )
        }
        flash?.let { (icon, text) ->
          GestureBadge(icon = icon, text = text, level = null, modifier = Modifier.align(Alignment.TopCenter).padding(top = 52.dp))
        }
        // Song lyrics along the bottom, the line being sung and the next one.
        val ly = songLyrics
        if (lyricsOnVideo && ly != null) {
          val i = ly.indexAt(videoPos)
          Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
              .padding(start = 24.dp, end = 24.dp, bottom = if (controlsShown) 96.dp else 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
          ) {
            val shadow = androidx.compose.ui.graphics.Shadow(androidx.compose.ui.graphics.Color.Black, blurRadius = 6f)
            Text(
              ly.lines.getOrNull(i)?.text?.ifBlank { "♪" } ?: "",
              fontSize = 18.sp, fontWeight = FontWeight.Bold, color = androidx.compose.ui.graphics.Color.White,
              textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = androidx.compose.ui.text.TextStyle(shadow = shadow)
            )
            ly.lines.getOrNull(i + 1)?.text?.takeIf { it.isNotBlank() }?.let {
              Text(
                it, fontSize = 13.sp, color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.75f),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = androidx.compose.ui.text.TextStyle(shadow = shadow)
              )
            }
          }
        }
        androidx.compose.animation.AnimatedVisibility(
          visible = (controlsShown || menuOpen) && !locked,
          enter = fadeIn(),
          exit = fadeOut(),
          modifier = Modifier.align(Alignment.TopCenter)
        ) {
          overlay(if (fullView) Modifier.windowInsetsPadding(WindowInsets.displayCutout) else Modifier)
        }
      }
    }
    if (locked) LockShield(onUnlock = onLock)
  }
  if (showHearing) {
    ModalBottomSheet(onDismissRequest = { showHearing = false }) { HearingPanel() }
  }
}

/** Swallows every touch while the screen is locked; a tap shows the unlock button for a moment. */
@Composable
private fun BoxScope.LockShield(onUnlock: () -> Unit) {
  var hint by remember { mutableStateOf(true) }
  LaunchedEffect(hint) { if (hint) { delay(2_500); hint = false } }
  Box(
    Modifier
      .matchParentSize()
      .pointerInput(Unit) {
        awaitEachGesture {
          awaitFirstDown().consume()
          hint = true
          do {
            val event = awaitPointerEvent()
            event.changes.forEach { it.consume() }
          } while (event.changes.any { it.pressed })
        }
      }
  ) {
    AnimatedVisibility(
      visible = hint,
      enter = fadeIn(),
      exit = fadeOut(),
      modifier = Modifier.align(Alignment.TopCenter).padding(top = 48.dp)
    ) {
      Surface(
        onClick = onUnlock,
        shape = RoundedCornerShape(16.dp),
        color = Color.Black.copy(alpha = 0.7f)
      ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
          Icon(Icons.Default.LockOpen, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(6.dp))
          Text("Locked · tap to unlock", color = Color.White, fontSize = 11.sp)
        }
      }
    }
  }
}

@Composable
private fun GestureBadge(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, level: Float?, modifier: Modifier) {
  Surface(shape = RoundedCornerShape(12.dp), color = Color.Black.copy(alpha = 0.65f), modifier = modifier) {
    Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, color = Color.White, fontSize = 11.sp)
      }
      if (level != null) {
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(
          progress = { level },
          modifier = Modifier.width(110.dp).height(3.dp),
          color = MaterialTheme.colorScheme.primary,
          trackColor = Color.White.copy(alpha = 0.25f)
        )
      }
    }
  }
}

/** A bare icon on the picture; tinted when its setting is on. */
@Composable
private fun OverlayIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, active: Boolean, onClick: () -> Unit) {
  IconButton(onClick = onClick, modifier = Modifier.size(36.dp)) {
    Icon(icon, contentDescription = label, tint = if (active) MaterialTheme.colorScheme.primary else Color.White, modifier = Modifier.size(20.dp))
  }
}

/** File details: what it is, where it lives, and why StorIQ flagged it. */
@Composable
private fun InfoPanel(file: FileItem) {
  val context = LocalContext.current
  val folder by produceState<String?>(initialValue = null, file.id) {
    value = withContext(Dispatchers.IO) { folderOf(context, file) }
  }
  val megapixels = if (file.width > 0 && file.height > 0) " · %.1f MP".format(file.width * file.height / 1_000_000f) else ""
  val rows = listOfNotNull(
    "Name" to file.title,
    "Size" to file.fileSize,
    (if (file.width > 0) "Resolution" to "${file.width} × ${file.height}$megapixels" else null),
    (if (file.isVideo && file.durationMs > 0) "Length" to Formatters.duration(file.durationMs) else null),
    "Date" to file.date,
    "Type" to file.mimeType.ifBlank { "Unknown" },
    (if (file.origin.isNotBlank()) "Came from" to file.origin else null),
    (if (file.storage.isNotBlank()) "Storage" to file.storage else null),
    (folder?.let { "Folder" to it }),
    (if (file.groupTag.isNotBlank()) "Why it's here" to file.groupTag else null)
  )
  Surface(
    color = Color(0xEE1E1E24),
    shape = RoundedCornerShape(12.dp),
    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)
  ) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      rows.forEach { (k, v) ->
        Row {
          Text(k, color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp, modifier = Modifier.width(92.dp))
          Text(v, color = Color.White, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
      }
    }
  }
}

@Suppress("DEPRECATION")
private fun folderOf(context: Context, file: FileItem): String? {
  file.filePath?.let { return it.substringBeforeLast('/') }
  val uri = file.uri ?: return null
  if (file.source != FileSource.MEDIA_STORE) return null
  val col = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.MediaColumns.RELATIVE_PATH else MediaStore.MediaColumns.DATA
  return runCatching {
    context.contentResolver.query(uri, arrayOf(col), null, null, null)?.use { c ->
      if (c.moveToFirst()) c.getString(0)?.trimEnd('/')?.let { if (col == MediaStore.MediaColumns.DATA) it.substringBeforeLast('/') else it } else null
    }
  }.getOrNull()
}

@Composable
private fun StatusChip(file: FileItem) {
  val (label, color) = when {
    file.isOriginal && file.category == FileCategory.SIMILAR -> "BEST SHOT" to Color(0xFF2E7D32)
    file.isOriginal -> "ORIGINAL" to Color(0xFF2E7D32)
    file.category == FileCategory.DUPLICATE -> "COPY" to Color(0xFFD32F2F)
    file.category == FileCategory.BLURRY -> "BLURRY ${(file.confidenceScore * 100).toInt()}%" to Color(0xFFEF6C00)
    file.category == FileCategory.LARGE_VIDEO -> "HEAVY" to Color(0xFFD32F2F)
    file.bucket != null -> file.bucket.title.uppercase() to Color(0xFF128C7E)
    else -> return
  }
  Surface(shape = RoundedCornerShape(6.dp), color = color) {
    Text(label, color = Color.White, fontSize = 9.sp, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
  }
}

/** Opens the file in the user's gallery / editor / player of choice. */
fun openWith(context: Context, file: FileItem) {
  val uri = file.uri ?: return
  val view = Intent(Intent.ACTION_VIEW).apply {
    setDataAndType(uri, file.mimeType.ifBlank { "*/*" })
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
  }
  runCatching { context.startActivity(Intent.createChooser(view, "Open with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** Opens the system share sheet so the user can back the file up (e.g. Google Drive) before deleting. */
fun shareFile(context: Context, file: FileItem) {
  val uri = file.uri ?: return
  val send = Intent(Intent.ACTION_SEND).apply {
    type = file.mimeType.ifBlank { "*/*" }
    putExtra(Intent.EXTRA_STREAM, uri)
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
  }
  context.startActivity(Intent.createChooser(send, "Back up or share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Shares several media files at once (used for "back up large videos"). */
fun shareFiles(context: Context, files: List<FileItem>) {
  val uris = ArrayList(files.mapNotNull { it.uri }.filter { it.scheme == "content" })
  if (uris.isEmpty()) return
  val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
    type = if (files.all { it.isVideo }) "video/*" else "*/*"
    putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
  }
  context.startActivity(Intent.createChooser(send, "Back up to…").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

package com.storiq.app.ui.screens

import android.content.Context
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

  BackHandler { if (showInfo) showInfo = false else onDismiss() }
  LaunchedEffect(pager.currentPage) { zoomed = false }

  Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
    Box(
      modifier = Modifier
        .fillMaxSize()
        .background(Color.Black)
    ) {
      // Media: swipe left/right between files (disabled while zoomed so panning works).
      HorizontalPager(
        state = pager,
        userScrollEnabled = !zoomed,
        key = { files[it].id },
        modifier = Modifier.fillMaxSize()
      ) { page ->
        val file = files[page]
        val isCurrent = page == pager.currentPage
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          when {
            file.isVideo && file.uri != null && isCurrent ->
              Box(Modifier.fillMaxSize().padding(top = 72.dp, bottom = 120.dp)) { VideoPlayer(file) }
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
        visible = chromeVisible,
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
        }
      }

      // Bottom: details panel + selection bar
      AnimatedVisibility(
        visible = chromeVisible,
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

/** Media3 player: built-in seek bar, ±10 s, playback speed (gear menu), plus mute, loop and fit/fill. */
@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VideoPlayer(file: FileItem) {
  val context = LocalContext.current
  // Player with Auto volume (lifts quiet downloads) and Noise boost on its own audio session.
  val sound = remember(file.id) {
    VideoSound(context).apply {
      player.setMediaItem(MediaItem.fromUri(file.uri!!))
      player.prepare()
      player.playWhenReady = true
    }
  }
  val player = sound.player
  DisposableEffect(sound) { onDispose { sound.release() } }
  LaunchedEffect(sound) {
    SmartVolume.ensureListening(context)
    while (true) {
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
  var fill by remember(file.id) { mutableStateOf(false) }
  var speed by remember(file.id) { mutableFloatStateOf(1f) }

  Column(Modifier.fillMaxSize()) {
    AndroidView(
      factory = { ctx ->
        PlayerView(ctx).apply {
          this.player = player
          setShowNextButton(false)
          setShowPreviousButton(false)
          setShowRewindButton(true)
          setShowFastForwardButton(true)
          controllerShowTimeoutMs = 3_000
        }
      },
      update = { view ->
        view.resizeMode = if (fill) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
      },
      modifier = Modifier.weight(1f).fillMaxWidth()
    )
    // Extra controls the stock player doesn't expose.
    Row(
      Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
      horizontalArrangement = Arrangement.SpaceEvenly,
      verticalAlignment = Alignment.CenterVertically
    ) {
      VideoControl(
        icon = if (muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
        label = if (muted) "Muted" else "Sound",
        active = muted
      ) { muted = !muted; player.volume = if (muted) 0f else 1f }
      VideoControl(
        icon = Icons.Default.AutoFixHigh,
        label = if (autoLevel && gain.autoDb > 0) "+${gain.autoDb} dB" else "Auto vol",
        active = autoLevel
      ) { SmartVolume.setAutoLevel(context, !autoLevel) }
      VideoControl(
        icon = Icons.Default.Hearing,
        label = if (noiseBoost && gain.noiseDb > 0) "Noise +${gain.noiseDb}" else "Noise",
        active = noiseBoost,
        onClick = toggleNoise
      )
      VideoControl(
        icon = Icons.Default.HealthAndSafety,
        label = hearing.levelDb?.takeIf { it >= 85 }?.let { "$it dB" } ?: "Ears ${(hearing.dose * 100).toInt()}%",
        active = (hearing.levelDb ?: 0) >= 85 || hearing.limitOn
      ) { showHearing = true }
      VideoControl(icon = Icons.Default.Speed, label = "${speed}×", active = speed != 1f) {
        speed = when (speed) { 1f -> 1.5f; 1.5f -> 2f; 2f -> 0.5f; else -> 1f }
        player.setPlaybackSpeed(speed)
      }
      VideoControl(icon = Icons.Default.Repeat, label = "Loop", active = looping) {
        looping = !looping
        player.repeatMode = if (looping) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
      }
      VideoControl(
        icon = if (fill) Icons.Default.FitScreen else Icons.Default.ZoomOutMap,
        label = if (fill) "Fit" else "Fill",
        active = fill
      ) { fill = !fill }
    }
  }
  if (showHearing) {
    ModalBottomSheet(onDismissRequest = { showHearing = false }) { HearingPanel() }
  }
}

@Composable
private fun VideoControl(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, active: Boolean, onClick: () -> Unit) {
  val tint = if (active) MaterialTheme.colorScheme.primary else Color.White
  Column(horizontalAlignment = Alignment.CenterHorizontally) {
    IconButton(onClick = onClick, modifier = Modifier.size(36.dp)) { Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(20.dp)) }
    Text(label, color = tint, fontSize = 9.sp, lineHeight = 11.sp)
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

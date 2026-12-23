package com.storiq.app.ui.screens

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.Window
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import com.storiq.app.data.FileItem
import com.storiq.app.data.audio.AudioHub
import com.storiq.app.data.audio.BrowseTree
import com.storiq.app.data.audio.Lyrics
import com.storiq.app.data.audio.ScreenCare
import com.storiq.app.data.audio.songAlbum
import com.storiq.app.data.audio.songArtist
import com.storiq.app.data.audio.songTitle
import com.storiq.app.data.Formatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal tailrec fun Context.findActivity(): Activity? = when (this) {
  is Activity -> this
  is ContextWrapper -> baseContext.findActivity()
  else -> null
}

/** The window this composable is drawn in: a dialog's own window, else the activity's. */
@Composable
internal fun currentWindow(): Window? {
  val view = LocalView.current
  val context = LocalContext.current
  return (view.parent as? DialogWindowProvider)?.window ?: context.findActivity()?.window
}

/**
 * Keeps the screen awake while [active], the way a music player should while words follow the
 * song: on while playing (or paused under 90 s), dimmed after 30 s without a touch, dark in a
 * pocket, and let go on low battery. Returns a modifier that notices touches; put it on the
 * outermost content so any touch brings the brightness back.
 *
 * [stayOn] keeps it awake even when paused (the bedside clock while charging). [fullScreen]
 * views (full-screen lyrics and LEDs, the bedside clock) stay on whatever the "keep the screen on
 * with lyrics" switch says; that switch is for the lyrics in the player.
 */
@Composable
fun rememberKeepAwake(active: Boolean, isPlaying: Boolean, stayOn: Boolean = false, fullScreen: Boolean = false): Modifier {
  val context = LocalContext.current
  remember { ScreenCare.init(context) }
  val view = LocalView.current
  val window = currentWindow()
  val keepOn by ScreenCare.keepOn.collectAsStateWithLifecycle()
  val dimOn by ScreenCare.dim.collectAsStateWithLifecycle()
  val pocket by ScreenCare.pocket.collectAsStateWithLifecycle()
  val lowBattery by ScreenCare.lowBattery.collectAsStateWithLifecycle()
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  val state by lifecycle.currentStateFlow.collectAsStateWithLifecycle()
  val visible = state.isAtLeast(Lifecycle.State.STARTED)

  // Paused for a while: let the screen sleep as usual.
  var pausedLong by remember { mutableStateOf(false) }
  LaunchedEffect(isPlaying) {
    pausedLong = false
    if (!isPlaying) { delay(ScreenCare.PAUSED_AWAKE_MS); pausedLong = true }
  }
  val awake = active && visible && (keepOn || fullScreen) && !lowBattery && (isPlaying || stayOn || !pausedLong)

  DisposableEffect(awake, pocket, window) {
    view.keepScreenOn = awake
    // On the window too: changing a dialog's window flags (over the lock screen, brightness)
    // can drop the view's request.
    if (awake) window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    val guard = awake && pocket
    if (guard) ScreenCare.holdPocketGuard(context)
    onDispose {
      view.keepScreenOn = false
      if (awake) window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
      if (guard) ScreenCare.releasePocketGuard()
    }
  }

  // Dim after 30 s untouched; any touch restores the normal brightness.
  var lastTouch by remember { mutableLongStateOf(System.currentTimeMillis()) }
  var dimmed by remember { mutableStateOf(false) }
  LaunchedEffect(awake, dimOn, lastTouch) {
    dimmed = false
    if (awake && dimOn) { delay(ScreenCare.DIM_AFTER_MS); dimmed = true }
  }
  DisposableEffect(window, dimmed) {
    window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = if (dimmed) 0.04f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE } }
    onDispose {
      window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE } }
    }
  }
  return Modifier.pointerInput(Unit) {
    awaitPointerEventScope {
      while (true) {
        awaitPointerEvent(PointerEventPass.Initial)
        lastTouch = System.currentTimeMillis()
      }
    }
  }
}

/**
 * Lets this screen come back over the lock screen (press power and the lyrics are there, no
 * unlocking) while [active]. Turned off again as soon as it closes, so the rest of the app
 * always needs the phone unlocked.
 */
@Composable
fun ShowOverLockScreen(active: Boolean) {
  val context = LocalContext.current
  remember { ScreenCare.init(context) }
  val allowed by ScreenCare.overLock.collectAsStateWithLifecycle()
  val window = currentWindow()
  val on = active && allowed
  DisposableEffect(on, window) {
    val activity = context.findActivity()
    if (on) setShowWhenLocked(activity, window, true)
    onDispose { if (on) setShowWhenLocked(activity, window, false) }
  }
}

@Suppress("DEPRECATION")
private fun setShowWhenLocked(activity: Activity?, window: Window?, on: Boolean) {
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) activity?.setShowWhenLocked(on)
  else activity?.window?.let { if (on) it.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED) else it.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED) }
  // A dialog has its own window; it follows the flag too.
  if (window != null && window != activity?.window) {
    if (on) window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED) else window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
  }
}

/** True while the phone is locked (checked every second), so locked screens can hide edit tools. */
@Composable
fun rememberPhoneLocked(): Boolean {
  val context = LocalContext.current
  val locked by produceState(false) {
    val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
    while (isActive) {
      value = km?.isKeyguardLocked == true
      delay(1_000)
    }
  }
  return locked
}

/**
 * Bedside clock: a big, dim clock with the date, the song and the line being sung, for a phone
 * on the nightstand. Stays on while charging; comes back over the lock screen.
 */
@Composable
fun BedsideClock(current: FileItem?, title: String, lyrics: Lyrics?, isPlaying: Boolean, player: Player?, onClose: () -> Unit) {
  val context = LocalContext.current
  remember { ScreenCare.init(context) }
  val charging by ScreenCare.charging.collectAsStateWithLifecycle()
  val offset by AudioHub.lyricsOffset.collectAsStateWithLifecycle()
  val locked = rememberPhoneLocked()
  var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
  var position by remember { mutableLongStateOf(0L) }
  LaunchedEffect(player) {
    while (isActive) {
      now = System.currentTimeMillis()
      position = player?.currentPosition ?: 0L
      delay(if (lyrics?.synced == true) 250 else 1_000)
    }
  }
  val landscape = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
  val clock = remember(now / 60_000) {
    SimpleDateFormat(if (android.text.format.DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm", Locale.getDefault()).format(Date(now))
  }
  val date = remember(now / 3_600_000) { SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(Date(now)) }
  val line = lyrics?.takeIf { it.synced }?.let { l -> l.lines.getOrNull(l.indexAt(position + offset))?.text?.ifBlank { "♪" } }
  // Soft, warm text on black: easy on the eyes in a dark room.
  val ink = Color(0xFFB8A27A)
  val faint = Color(0xFF6E6250)
  Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
    ShowOverLockScreen(true)
    val touch = rememberKeepAwake(active = true, isPlaying = isPlaying, stayOn = charging, fullScreen = true)
    DarkBehindWhenSideways()
    Box(Modifier.fillMaxSize().background(Color.Black).then(touch)) {
      Column(
        Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 24.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
      ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
          Icon(Icons.Default.Bedtime, null, Modifier.size(18.dp), tint = faint)
          Spacer(Modifier.width(6.dp))
          Text(
            if (charging) "Charging · ${ScreenCare.battery.value}%" else "Bedside clock",
            fontSize = 12.sp, color = faint, modifier = Modifier.weight(1f)
          )
          IconButton(onClick = onClose) { Icon(Icons.Default.Close, contentDescription = "Close the bedside clock", tint = faint) }
        }
        Spacer(Modifier.weight(1f))
        Text(clock, fontSize = if (landscape) 110.sp else 92.sp, fontWeight = FontWeight.Light, color = ink, lineHeight = if (landscape) 116.sp else 98.sp)
        Text(date, fontSize = 16.sp, color = faint)
        Spacer(Modifier.height(if (landscape) 14.dp else 36.dp))
        if (line != null) {
          Text(line, fontSize = 22.sp, lineHeight = 28.sp, color = ink, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
          Spacer(Modifier.height(10.dp))
        }
        Text(
          (current?.songTitle ?: title).ifBlank { "Nothing playing" },
          fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = faint, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        val sub = listOfNotNull(current?.songAlbum?.ifBlank { null }, current?.songArtist?.ifBlank { null }).joinToString(" · ")
        if (sub.isNotBlank()) Text(sub, fontSize = 12.sp, color = faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) {
          IconButton(onClick = { player?.seekToPrevious() }) { Icon(Icons.Default.SkipPrevious, contentDescription = "Previous", tint = faint, modifier = Modifier.size(30.dp)) }
          IconButton(onClick = { player?.let { if (it.isPlaying) it.pause() else it.play() } }, modifier = Modifier.size(56.dp)) {
            Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = if (isPlaying) "Pause" else "Play", tint = ink, modifier = Modifier.size(38.dp))
          }
          IconButton(onClick = { player?.seekToNext() }) { Icon(Icons.Default.SkipNext, contentDescription = "Next", tint = faint, modifier = Modifier.size(30.dp)) }
        }
        if (locked) Text("Unlock the phone for everything else", fontSize = 10.sp, color = faint.copy(alpha = 0.7f))
      }
    }
  }
}

/**
 * Nothing queued (the app or phone was restarted): one tap carries on with the last song from
 * the same second, in the same queue.
 */
@Composable
fun ResumeBar() {
  val context = LocalContext.current
  // Read once per launch; gone as soon as something plays.
  val session = remember { AudioHub.lastSession(context) }
  val last by produceState<Pair<List<FileItem>, Int>?>(null) {
    value = withContext(Dispatchers.IO) {
      val s = session ?: return@withContext null
      val files = runCatching { BrowseTree(context.applicationContext).resumeList(s.ids) }.getOrDefault(emptyList())
      val i = files.indexOfFirst { it.id == s.currentId }
      if (i < 0) null else files to i
    }
  }
  val pos = session?.positionMs ?: 0L
  var gone by remember { mutableStateOf(false) }
  val (files, index) = last ?: return
  if (gone) return
  val song = files[index]
  Surface(
    color = if (com.storiq.app.ui.theme.Vintage.on) com.storiq.app.ui.theme.Vintage.Walnut else MaterialTheme.colorScheme.secondaryContainer,
    contentColor = if (com.storiq.app.ui.theme.Vintage.on) com.storiq.app.ui.theme.Vintage.Cream else MaterialTheme.colorScheme.onSecondaryContainer
  ) {
    Row(
      Modifier.fillMaxWidth().clickable { AudioHub.resumeQueue(context, files, index, pos) }.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      // The song's cover (a note when it has none), so it reads as "your last song", not a timer.
      AlbumArt(song, Modifier.size(36.dp), corner = 6.dp)
      Spacer(Modifier.width(10.dp))
      Column(Modifier.weight(1f)) {
        Text("Continue ${song.songTitle}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
          "Last played" + (if (pos >= 1_000) " · stopped at ${Formatters.duration(pos)}" else "") +
            song.songAlbum.ifBlank { song.songArtist }.let { if (it.isBlank()) "" else " · $it" },
          fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
      }
      IconButton(onClick = { AudioHub.resumeQueue(context, files, index, pos) }) { Icon(Icons.Default.PlayArrow, contentDescription = "Continue") }
      IconButton(onClick = {
        gone = true
        session?.let { AudioHub.dismissLastSession(context, it) }
      }) { Icon(Icons.Default.Close, contentDescription = "Hide", modifier = Modifier.size(20.dp)) }
    }
  }
}

/**
 * Sideways, a dialog keeps clear of the camera cut-out and the navigation bar, and the screen
 * underneath showed through those strips. Full-screen views black out what's behind them instead.
 */
@Composable
fun DarkBehindWhenSideways() {
  val window = currentWindow()
  val landscape = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
  DisposableEffect(window, landscape) {
    val w = window
    val before = w?.attributes?.dimAmount ?: 0.6f
    if (w != null && landscape) w.setDimAmount(1f)
    onDispose { if (w != null && landscape) w.setDimAmount(before) }
  }
}

package com.storiq.app.ui.screens

import android.Manifest
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import com.storiq.app.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import com.storiq.app.data.FileItem
import com.storiq.app.data.audio.HandsFree
import com.storiq.app.data.audio.ScreenCare
import com.storiq.app.data.audio.SmartVolume
import com.storiq.app.data.audio.VoiceCommands
import com.storiq.app.data.audio.songAlbum
import com.storiq.app.data.audio.songArtist
import com.storiq.app.data.audio.songTitle
import kotlinx.coroutines.launch

/** Starts listening for a voice command, asking for the microphone the first time. */
@Composable
fun rememberVoiceCommand(): () -> Unit {
  val context = LocalContext.current
  val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
    if (granted) VoiceCommands.listen(context)
    else Toast.makeText(context, "Voice commands need the microphone", Toast.LENGTH_LONG).show()
  }
  return {
    if (SmartVolume.hasMicPermission(context)) VoiceCommands.listen(context)
    else ask.launch(Manifest.permission.RECORD_AUDIO)
  }
}

/** "Listening…", what was heard and what StorIQ did; hidden when idle. */
@Composable
fun VoiceStatus(modifier: Modifier = Modifier, large: Boolean = false) {
  val state by VoiceCommands.state.collectAsStateWithLifecycle()
  if (state.phase == VoiceCommands.Phase.IDLE) return
  val listening = state.phase == VoiceCommands.Phase.LISTENING
  val failed = state.phase == VoiceCommands.Phase.FAILED
  Surface(
    shape = RoundedCornerShape(14.dp),
    color = if (failed) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
    modifier = modifier.clickable { if (listening) VoiceCommands.stop() }
  ) {
    Row(Modifier.padding(horizontal = 14.dp, vertical = if (large) 14.dp else 8.dp), verticalAlignment = Alignment.CenterVertically) {
      Icon(
        when { listening -> Icons.Default.Mic; failed -> Icons.Default.MicOff; else -> Icons.Default.CheckCircle },
        null, Modifier.size(if (large) 28.dp else 18.dp)
      )
      Spacer(Modifier.width(10.dp))
      Column(Modifier.weight(1f)) {
        Text(
          when {
            listening -> if (state.heard.isBlank()) "Listening… say \"next\", \"volume 40\", \"play …\"" else "\"${state.heard}\""
            else -> state.reply
          },
          fontSize = if (large) 18.sp else 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis
        )
        if (!listening && state.heard.isNotBlank() && !failed) Text("You said \"${state.heard}\"", fontSize = if (large) 13.sp else 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
      if (listening) Text("Cancel", fontSize = if (large) 14.sp else 11.sp, fontWeight = FontWeight.SemiBold)
    }
  }
}

/** Hands-free settings: headset button, voice, gestures, announcements, conversation, bedtime. */
@Composable
fun HandsFreePanel(onDrive: () -> Unit, onBedside: () -> Unit = {}) {
  val context = LocalContext.current
  remember { HandsFree.init(context) }
  val shake by HandsFree.shake.collectAsStateWithLifecycle()
  val faceDown by HandsFree.faceDown.collectAsStateWithLifecycle()
  val announce by HandsFree.announce.collectAsStateWithLifecycle()
  val conversation by HandsFree.conversation.collectAsStateWithLifecycle()
  val bedtime by HandsFree.bedtime.collectAsStateWithLifecycle()
  val place by SmartVolume.currentPlace.collectAsStateWithLifecycle()
  val ambient by SmartVolume.ambient.collectAsStateWithLifecycle()
  val voice = rememberVoiceCommand()
  val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
    if (granted) HandsFree.setConversation(context, true)
    else Toast.makeText(context, "Conversation awareness needs the microphone to hear voices around you", Toast.LENGTH_LONG).show()
  }
  Column(
    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 20.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp)
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Icon(Icons.Default.TouchApp, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
      Spacer(Modifier.width(8.dp))
      Text("Hands-free", fontWeight = FontWeight.Bold, fontSize = 15.sp)
    }

    Section("Headset button") {
      Hint("1 press: play or pause · 2 presses: next · 3 presses: previous · hold: voice command")
      Hint("Some phones keep \"hold\" for Google Assistant; then tap Voice in the player.")
    }

    Section("Voice commands") {
      Hint("\"next\", \"previous\", \"pause\", \"volume 40\", \"louder\", \"shuffle on\", \"repeat one\", \"play Priyuraali\", \"play Aaha songs\", \"karaoke on\", \"sleep in 30 minutes\", \"what's playing\"")
      OutlinedButton(onClick = voice, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp), modifier = Modifier.height(34.dp)) {
        Icon(Icons.Default.Mic, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Try it", fontSize = 12.sp, maxLines = 1, softWrap = false)
      }
    }

    Section("Gestures") {
      Hint("On the cover: swipe sideways to change song, double-tap to play or pause, hold for a voice command.")
      Toggle("Shake to skip", "Shake the phone twice to play the next song", shake) { HandsFree.setShake(context, it) }
      Toggle("Face down to pause", "Turn the phone over on a table to pause", faceDown) { HandsFree.setFaceDown(context, it) }
    }

    Section("Around you") {
      Hint(
        when {
          !ambient -> "Turn on Noise boost (in the player tools) and StorIQ tells a quiet room from a street or a bus or train, and sets volume and sound to suit."
          place == null -> "Noise boost is on: StorIQ is listening to where you are (with headphones in)."
          else -> "Now: ${place!!.label}. " + when (place) {
            SmartVolume.Place.VEHICLE -> "Bass and voices lifted over the rumble."
            SmartVolume.Place.LOUD, SmartVolume.Place.OUTSIDE -> "Voices lifted a little."
            else -> "Sound as you set it."
          }
        }
      )
      Toggle("Conversation awareness", "Turns the music down while someone talks to you (headphones in)", conversation) { on ->
        if (on && !SmartVolume.hasMicPermission(context)) askMic.launch(Manifest.permission.RECORD_AUDIO)
        else HandsFree.setConversation(context, on)
      }
    }

    CarSection()

    ScreenSection(onBedside)

    Section("More") {
      Toggle("Say each song's name", "\"Priyuraali, from Aaha\" as a song starts (headphones and car only)", announce) { HandsFree.setAnnounce(context, it) }
      Toggle("Bedtime volume", "Quieter from 10 PM to 6 AM", bedtime) { HandsFree.setBedtime(context, it) }
      OutlinedButton(onClick = onDrive, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp), modifier = Modifier.height(34.dp)) {
        Icon(Icons.Default.DirectionsCar, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Driving mode", fontSize = 12.sp, maxLines = 1, softWrap = false)
      }
    }
  }
}

/** Car auto-play: a chosen playlist starts when the car's Bluetooth connects. */
@Composable
private fun CarSection() {
  val context = LocalContext.current
  val car by com.storiq.app.data.audio.AudioHub.car.collectAsStateWithLifecycle()
  val now by com.storiq.app.data.audio.AudioHub.bluetoothName.collectAsStateWithLifecycle()
  val playlists by com.storiq.app.data.audio.MusicLibrary.playlists.collectAsStateWithLifecycle()
  var menu by remember { mutableStateOf(false) }
  fun listLabel(l: String) = if (l == com.storiq.app.data.audio.AudioHub.CAR_FAVOURITES) "Favourites" else l
  Section("Car") {
    Hint(
      car?.let { (d, l) -> "When \"$d\" connects, ${listLabel(l)} starts playing (if music isn't on already)." }
        ?: "Pick a playlist to start by itself when your car's Bluetooth connects. Connect to the car first."
    )
    Hint("Works while StorIQ is open or its music notification is showing.")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Box {
        OutlinedButton(
          onClick = { menu = true }, enabled = now != null || car != null,
          contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp), modifier = Modifier.height(34.dp)
        ) {
          Icon(Icons.Default.DirectionsCar, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp))
          Text(
            when {
              car != null -> listLabel(car!!.second)
              now != null -> "Use \"$now\""
              else -> "No Bluetooth connected"
            },
            fontSize = 12.sp, maxLines = 1
          )
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
          (listOf(com.storiq.app.data.audio.AudioHub.CAR_FAVOURITES) + playlists.keys.sorted()).forEach { l ->
            DropdownMenuItem(
              text = { Text(listLabel(l), fontSize = 13.sp) },
              onClick = {
                val device = car?.first ?: now
                com.storiq.app.data.audio.AudioHub.setCar(context, device, l)
                menu = false
              },
              modifier = Modifier.height(40.dp)
            )
          }
        }
      }
      if (car != null) TextButton(onClick = { com.storiq.app.data.audio.AudioHub.setCar(context, null, null) }, modifier = Modifier.height(34.dp)) {
        Text("Turn off", fontSize = 12.sp, maxLines = 1, softWrap = false)
      }
    }
  }
}

/** Screen & lyrics: keep awake, dim, lock screen, pocket, auto lyrics, bedside clock. */
@Composable
private fun ScreenSection(onBedside: () -> Unit) {
  val context = LocalContext.current
  remember { ScreenCare.init(context) }
  val keepOn by ScreenCare.keepOn.collectAsStateWithLifecycle()
  val dim by ScreenCare.dim.collectAsStateWithLifecycle()
  val overLock by ScreenCare.overLock.collectAsStateWithLifecycle()
  val pocket by ScreenCare.pocket.collectAsStateWithLifecycle()
  val autoLyrics by ScreenCare.autoLyrics.collectAsStateWithLifecycle()
  val bedsideAuto by ScreenCare.bedsideAuto.collectAsStateWithLifecycle()
  val low by ScreenCare.lowBattery.collectAsStateWithLifecycle()
  val scale by ScreenCare.lyricsScale.collectAsStateWithLifecycle()
  Section("Screen & lyrics") {
    Hint("Pinch the lyrics to resize them (now ${(scale * 100).toInt()}%). Scroll them to read ahead; they glide back after 5 s.")
    if (low) Hint("Battery below ${ScreenCare.LOW_BATTERY}%: the lights rest and the screen sleeps as usual until you charge.")
    Toggle("Keep the screen on with lyrics", "While synced lyrics show in the player; sleeps 90 s after you pause. Full-screen views always stay on.", keepOn) { ScreenCare.setKeepOn(it) }
    Toggle("Dim when not touched", "Dims after 30 s; a touch brings it back", dim) { ScreenCare.setDim(it) }
    Toggle("Lyrics over the lock screen", "Full-screen lyrics and the bedside clock come back when you press power, without unlocking", overLock) { ScreenCare.setOverLock(it) }
    Toggle("Pocket guard", "The screen goes dark in a pocket or bag, like during a call", pocket) { ScreenCare.setPocket(it) }
    Toggle("Open lyrics by themselves", "When a song with synced lyrics starts", autoLyrics) { ScreenCare.setAutoLyrics(it) }
    Toggle("Bedside clock at night", "Opens when the phone charges after 9 PM with music on", bedsideAuto) { ScreenCare.setBedsideAuto(it) }
    OutlinedButton(onClick = onBedside, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp), modifier = Modifier.height(34.dp)) {
      Icon(Icons.Default.Bedtime, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Bedside clock", fontSize = 12.sp, maxLines = 1, softWrap = false)
    }
  }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(title, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
    content()
  }
}

@Composable
private fun Hint(text: String) = Text(text, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Toggle(title: String, note: String, checked: Boolean, onChange: (Boolean) -> Unit) {
  Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).padding(end = 8.dp)) {
      Text(title, fontSize = 13.sp)
      Text(note, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    com.storiq.app.ui.components.AppSwitch(checked = checked, onCheckedChange = onChange)
  }
}

/**
 * Driving mode: the song in big letters, huge previous / play / next buttons and a big voice
 * button, easy to hit at a glance. The screen stays on while it's open.
 */
@Composable
fun DrivingMode(current: FileItem?, title: String, isPlaying: Boolean, player: Player?, onClose: () -> Unit) {
  val view = androidx.compose.ui.platform.LocalView.current
  DisposableEffect(Unit) {
    view.keepScreenOn = true
    onDispose { view.keepScreenOn = false }
  }
  val voice = rememberVoiceCommand()
  // The three big buttons need 288 dp + gaps: shrink them on narrow phones so nothing overlaps.
  val width = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
  val k = ((width - 40 - 24) / 288f).coerceIn(0.7f, 1f)
  FullScreenDialog(onDismissRequest = onClose) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
      Column(Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
          Icon(Icons.Default.DirectionsCar, null, tint = MaterialTheme.colorScheme.primary)
          Spacer(Modifier.width(8.dp))
          Text("Driving mode", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
          IconButton(onClick = onClose) { Icon(Icons.Default.Close, contentDescription = "Close driving mode") }
        }
        Spacer(Modifier.weight(1f))
        Text(
          current?.songTitle ?: title.ifBlank { "Nothing playing" },
          fontSize = 30.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
          color = MaterialTheme.colorScheme.primary
        )
        val sub = listOfNotNull(current?.songAlbum?.ifBlank { null }, current?.songArtist?.ifBlank { null }).joinToString(" · ")
        if (sub.isNotBlank()) Text(sub, fontSize = 16.sp, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.weight(1f))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
          BigButton(Icons.Default.SkipPrevious, "Previous", (84 * k).toInt()) { player?.seekToPrevious() }
          BigButton(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, if (isPlaying) "Pause" else "Play", (120 * k).toInt(), filled = true) {
            player?.let { if (it.isPlaying) it.pause() else it.play() }
          }
          BigButton(Icons.Default.SkipNext, "Next", (84 * k).toInt()) { player?.seekToNext() }
        }
        Spacer(Modifier.height(24.dp))
        QuickPlayRow()
        Spacer(Modifier.height(20.dp))
        BigButton(Icons.Default.Mic, "Voice command", (96 * k).toInt(), filled = true, onClick = voice)
        Spacer(Modifier.height(10.dp))
        Text("Tap and say \"next\", \"volume 40\" or \"play …\"", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.weight(1f))
        VoiceStatus(Modifier.fillMaxWidth(), large = true)
        Spacer(Modifier.height(8.dp))
      }
    }
  }
}

@Composable
private fun BigButton(icon: ImageVector, label: String, size: Int, filled: Boolean = false, onClick: () -> Unit) {
  Box(
    Modifier.size(size.dp).clip(CircleShape)
      .background(if (filled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
      .clickable(onClick = onClick),
    contentAlignment = Alignment.Center
  ) {
    Icon(
      icon, contentDescription = label, modifier = Modifier.size((size * 0.5f).dp),
      tint = if (filled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    )
  }
}

/** One tap to start something to drive with: favourites, the most played or everything shuffled. */
@Composable
private fun QuickPlayRow() {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  fun start(pick: (List<FileItem>) -> List<FileItem>, empty: String) {
    scope.launch {
      val songs = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching { pick(com.storiq.app.data.audio.BrowseTree(context).songs()) }.getOrDefault(emptyList())
      }
      if (songs.isEmpty()) Toast.makeText(context, empty, Toast.LENGTH_SHORT).show()
      else com.storiq.app.data.audio.AudioHub.playQueue(context, songs, 0)
    }
  }
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    QuickTile(Icons.Default.Favorite, "Favourites") {
      start({ all -> val fav = com.storiq.app.data.audio.MusicLibrary.favourites.value; all.filter { it.id in fav }.shuffled() }, "No favourites yet")
    }
    QuickTile(Icons.Default.TrendingUp, "Most played") {
      start({ all ->
        val plays = com.storiq.app.data.audio.MusicLibrary.plays.value
        all.filter { (plays[it.id]?.count ?: 0) > 0 }.sortedByDescending { plays[it.id]?.count ?: 0 }.take(50)
      }, "Play some songs first")
    }
    QuickTile(Icons.Default.Shuffle, "Shuffle all") { start({ it.shuffled() }, "No songs found") }
  }
}

@Composable
private fun RowScope.QuickTile(icon: ImageVector, label: String, onClick: () -> Unit) {
  Column(
    Modifier.weight(1f).heightIn(min = 72.dp).clip(RoundedCornerShape(16.dp))
      .background(MaterialTheme.colorScheme.surfaceVariant).clickable(onClick = onClick).padding(vertical = 10.dp, horizontal = 4.dp),
    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
  ) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
    Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
  }
}

/** Car mode from the music list: driving mode on whatever is playing, without opening the player. */
@Composable
fun CarMode(onClose: () -> Unit) {
  val context = LocalContext.current
  LaunchedEffect(Unit) { com.storiq.app.data.audio.AudioHub.connect(context) }
  val c by com.storiq.app.data.audio.AudioHub.controller.collectAsStateWithLifecycle()
  var tick by remember { mutableIntStateOf(0) }
  DisposableEffect(c) {
    val l = object : Player.Listener { override fun onEvents(player: Player, events: Player.Events) { tick++ } }
    c?.addListener(l)
    onDispose { c?.removeListener(l) }
  }
  val current = remember(tick, c) { com.storiq.app.data.audio.AudioHub.currentSongItem() }
  DrivingMode(current, c?.mediaMetadata?.title?.toString().orEmpty(), c?.isPlaying == true, c, onClose)
}

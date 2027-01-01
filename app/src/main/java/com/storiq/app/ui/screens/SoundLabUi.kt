package com.storiq.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.storiq.app.data.audio.Ambience
import com.storiq.app.data.audio.AudioHub
import com.storiq.app.data.audio.HearingBeeps
import com.storiq.app.data.audio.SoundLab
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** True when any Sound lab effect (or a key change, or background sound) is on. */
@Composable
fun rememberSoundLabActive(): Boolean {
  val context = LocalContext.current
  remember { SoundLab.init(context); Ambience.init(context) }
  val earsOn by SoundLab.earsOn.collectAsStateWithLifecycle()
  val balance by SoundLab.balance.collectAsStateWithLifecycle()
  val restore by SoundLab.restore.collectAsStateWithLifecycle()
  val widen by SoundLab.widen.collectAsStateWithLifecycle()
  val room by SoundLab.room.collectAsStateWithLifecycle()
  val eightD by SoundLab.eightD.collectAsStateWithLifecycle()
  val crossfeed by SoundLab.crossfeed.collectAsStateWithLifecycle()
  val fullness by SoundLab.fullness.collectAsStateWithLifecycle()
  val night by SoundLab.night.collectAsStateWithLifecycle()
  val smallBass by SoundLab.smallBass.collectAsStateWithLifecycle()
  val auto by SoundLab.auto.collectAsStateWithLifecycle()
  val key by SoundLab.key.collectAsStateWithLifecycle()
  val amb by Ambience.kind.collectAsStateWithLifecycle()
  return earsOn || balance != 0f || restore || widen || room != SoundLab.Room.OFF || eightD || crossfeed || fullness ||
    night || smallBass || auto || key != 0 || amb != Ambience.Kind.OFF
}

/** Sound lab: your hearing curve, balance, old songs, key change, rooms, 8D, comfort, background sounds. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SoundLabPanel(onHearingTest: () -> Unit) {
  val context = LocalContext.current
  remember { SoundLab.init(context); Ambience.init(context) }
  val ears by SoundLab.ears.collectAsStateWithLifecycle()
  val earsOn by SoundLab.earsOn.collectAsStateWithLifecycle()
  val balance by SoundLab.balance.collectAsStateWithLifecycle()
  val restore by SoundLab.restore.collectAsStateWithLifecycle()
  val widen by SoundLab.widen.collectAsStateWithLifecycle()
  val room by SoundLab.room.collectAsStateWithLifecycle()
  val eightD by SoundLab.eightD.collectAsStateWithLifecycle()
  val crossfeed by SoundLab.crossfeed.collectAsStateWithLifecycle()
  val fullness by SoundLab.fullness.collectAsStateWithLifecycle()
  val night by SoundLab.night.collectAsStateWithLifecycle()
  val smallBass by SoundLab.smallBass.collectAsStateWithLifecycle()
  val auto by SoundLab.auto.collectAsStateWithLifecycle()
  val autoNote by SoundLab.autoNote.collectAsStateWithLifecycle()
  val key by SoundLab.key.collectAsStateWithLifecycle()
  val oldSong by SoundLab.oldSong.collectAsStateWithLifecycle()
  val monoSong by SoundLab.monoSong.collectAsStateWithLifecycle()
  val speaker by AudioHub.onSpeaker.collectAsStateWithLifecycle()
  val amb by Ambience.kind.collectAsStateWithLifecycle()
  val ambLevel by Ambience.level.collectAsStateWithLifecycle()

  Column(
    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 20.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp)
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Icon(Icons.Default.Tune, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
      Spacer(Modifier.width(8.dp))
      Text("Sound lab", fontWeight = FontWeight.Bold, fontSize = 15.sp)
    }

    LabSection("My ears") {
      if (ears == null) {
        LabHint("A 2-minute test with soft beeps in each ear finds the notes you hear less, and StorIQ lifts just those, for each ear. Use headphones in a quiet place.")
        LabButton(Icons.Default.Hearing, "Take the hearing test", onHearingTest)
      } else {
        LabToggle("My hearing curve", "Made from your test: " + earSummary(ears!!), earsOn) { SoundLab.setEarsOn(it) }
        EarBars(ears!!, Modifier.fillMaxWidth().height(70.dp))
        LabButton(Icons.Default.Refresh, "Test again", onHearingTest)
      }
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Balance", fontSize = 13.sp, modifier = Modifier.width(64.dp))
        Text("L", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        CompactSlider(value = (balance + 1f) / 2f, onValueChange = { SoundLab.setBalance(it * 2f - 1f) }, modifier = Modifier.weight(1f).padding(horizontal = 6.dp))
        Text("R", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(8.dp))
        Text(
          when {
            balance == 0f -> "Centre"
            balance < 0 -> "Left ${(-balance * 100).roundToInt()}%"
            else -> "Right ${(balance * 100).roundToInt()}%"
          },
          fontSize = 11.sp, modifier = Modifier.width(62.dp).clickable { SoundLab.setBalance(0f) }
        )
      }
    }

    LabSection("Old film songs") {
      LabToggle(
        "Old song restore",
        if (restore && oldSong) "This song sounds old: clarity lifted, tape hiss held down" else "Brings back clarity and holds down tape hiss; acts only on songs that sound old",
        restore
      ) { SoundLab.setRestore(it) }
      LabToggle(
        "Mono to stereo",
        if (widen && monoSong) "This song is mono: spread into stereo" else "Spreads mono recordings gently across both ears",
        widen
      ) { SoundLab.setWiden(it) }
    }

    LabSection("Singing") {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Key", fontSize = 13.sp, modifier = Modifier.width(64.dp))
        FilledTonalIconButton(onClick = { AudioHub.setKey(key - 1) }, enabled = key > -6, modifier = Modifier.size(32.dp)) {
          Icon(Icons.Default.Remove, contentDescription = "Lower the key", modifier = Modifier.size(18.dp))
        }
        Text(SoundLab.keyLabel(key), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.width(96.dp))
        FilledTonalIconButton(onClick = { AudioHub.setKey(key + 1) }, enabled = key < 6, modifier = Modifier.size(32.dp)) {
          Icon(Icons.Default.Add, contentDescription = "Raise the key", modifier = Modifier.size(18.dp))
        }
        if (key != 0) TextButton(onClick = { AudioHub.setKey(0) }) { Text("Reset", fontSize = 11.sp, maxLines = 1, softWrap = false) }
      }
      LabHint("Moves the song up or down to suit your voice, without changing the speed. Each song remembers its key.")
    }

    LabSection("Space") {
      Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SoundLab.Room.entries.forEach { r ->
          FilterChip(selected = room == r, onClick = { SoundLab.setRoom(r) }, label = { Text(r.label, fontSize = 11.sp) }, modifier = Modifier.height(32.dp))
        }
      }
      LabToggle("8D sound", "The music circles slowly around your head (headphones)", eightD) { SoundLab.setEightD(it) }
    }

    LabSection("Comfort") {
      LabToggle(
        "Crossfeed",
        if (speaker) "For headphones: works when they're plugged in" else "Old songs with the voice in one ear and the band in the other get tiring; this blends them like speakers do",
        crossfeed
      ) { SoundLab.setCrossfeed(it) }
      LabToggle("Fuller at low volume", "Lifts bass and treble as you turn the volume down, so quiet listening still sounds full", fullness) { SoundLab.setFullness(it) }
      LabToggle("Night mode", "Quiet parts louder, sudden loud parts softer", night) { SoundLab.setNight(it) }
      LabToggle("Bass for small earbuds", "Adds the overtones of deep notes, so small earbuds seem to have real bass", smallBass) { SoundLab.setSmallBass(it) }
      LabToggle(
        "Automatic sound per song",
        if (auto && autoNote != null) "Now: $autoNote" else "More bass for fast songs, a clearer voice for slow ones (each song is measured once)",
        auto
      ) { com.storiq.app.data.audio.AudioHub.setAutoSound(context, it) }
    }

    LabSection("Background sounds") {
      Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Ambience.Kind.entries.forEach { k ->
          FilterChip(selected = amb == k, onClick = { Ambience.setKind(k) }, label = { Text(k.label, fontSize = 11.sp) }, modifier = Modifier.height(32.dp))
        }
      }
      if (amb != Ambience.Kind.OFF) Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.VolumeDown, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        CompactSlider(value = ambLevel, onValueChange = { Ambience.setLevel(it) }, modifier = Modifier.weight(1f).padding(horizontal = 6.dp))
        Icon(Icons.Default.VolumeUp, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      LabHint("Plays under the music. When the sleep timer stops the music, it carries on for 30 minutes and then fades away.")
    }
  }
}

private fun earSummary(e: SoundLab.Ears): String {
  fun name(i: Int) = SoundLab.BANDS[i].let { if (it >= 1000) "${(it / 1000).toInt()}k" else "${it.toInt()}" }
  val parts = listOf("left" to e.left, "right" to e.right).mapNotNull { (ear, g) ->
    val i = g.indices.maxByOrNull { g[it] } ?: return@mapNotNull null
    if (g[i] < 1f) null else "$ear +${g[i].let { if (it % 1f == 0f) it.toInt().toString() else it.toString() }} dB at ${name(i)}"
  }
  return if (parts.isEmpty()) "your ears hear evenly, so very little changes" else parts.joinToString(", ")
}

/** Each band's lift, left ear and right ear side by side. */
@Composable
private fun EarBars(e: SoundLab.Ears, modifier: Modifier) {
  val left = MaterialTheme.colorScheme.primary
  val right = MaterialTheme.colorScheme.tertiary
  Row(modifier, horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.Bottom) {
    SoundLab.BANDS.forEachIndexed { i, f ->
      Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.height(48.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
          Box(Modifier.width(8.dp).height((4 + e.left[i] / SoundLab.MAX_EAR_GAIN * 44).dp).clip(RoundedCornerShape(2.dp)).background(left))
          Box(Modifier.width(8.dp).height((4 + e.right[i] / SoundLab.MAX_EAR_GAIN * 44).dp).clip(RoundedCornerShape(2.dp)).background(right))
        }
        Text(if (f >= 1000) "${(f / 1000).toInt()}k" else "${f.toInt()}", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(8.dp).clip(CircleShape).background(left)); Text(" Left", fontSize = 9.sp) }
      Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(8.dp).clip(CircleShape).background(right)); Text(" Right", fontSize = 9.sp) }
    }
  }
}

/**
 * The hearing test: for each ear, six pitches, each in beeps that get louder until you tap
 * "I hear it". The music pauses while it runs and carries on afterwards.
 */
@Composable
fun HearingTestDialog(onClose: () -> Unit) {
  val speaker by AudioHub.onSpeaker.collectAsStateWithLifecycle()
  var step by remember { mutableIntStateOf(-1) } // -1 intro, 0..11 testing, 12 done
  val heard = remember { FloatArray(12) }
  var result by remember { mutableStateOf<SoundLab.Ears?>(null) }
  var beeps by remember { mutableStateOf<HearingBeeps?>(null) }
  val wasPlaying = remember { AudioHub.controller.value?.isPlaying == true }

  fun finish(save: Boolean) {
    beeps?.stop(); beeps = null
    if (save) result?.let { SoundLab.saveEars(it) }
    if (wasPlaying) AudioHub.controller.value?.play()
    onClose()
  }

  // One pitch at a time; if it reaches the top unheard, that counts as the top level.
  LaunchedEffect(step) {
    if (step !in 0..11) return@LaunchedEffect
    delay(400L + (Math.random() * 900).toLong())
    val b = HearingBeeps(SoundLab.BANDS[step % 6], leftEar = step < 6).also { it.start() }
    beeps = b
    while (!b.reachedTop) delay(200)
    delay(1_200)
    if (beeps === b) {
      b.stop(); heard[step] = HearingBeeps.TOP_DB + HearingBeeps.STEP_DB; beeps = null
      step = next(step, heard) { result = it }
    }
  }

  Dialog(onDismissRequest = { finish(save = false) }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
    Surface(Modifier.fillMaxWidth(0.92f), shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
      Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(Icons.Default.Hearing, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
        when {
          step < 0 -> {
            Text("Hearing test", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(
              "Put on your headphones in a quiet place and set the volume to where you usually listen. You'll hear soft beeps, first in the left ear, then the right, getting louder. Tap \"I hear it\" as soon as you hear one. About 2 minutes.",
              fontSize = 12.sp, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (speaker) Text("Headphones aren't plugged in: the test needs them to test each ear.", fontSize = 11.sp, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
              TextButton(onClick = { finish(save = false) }) { Text("Cancel", fontSize = 12.sp, maxLines = 1, softWrap = false) }
              Button(onClick = { AudioHub.controller.value?.pause(); step = 0 }, enabled = !speaker, modifier = Modifier.height(36.dp)) { Text("Start", fontSize = 12.sp, maxLines = 1, softWrap = false) }
            }
          }
          step in 0..11 -> {
            val leftEar = step < 6
            val f = SoundLab.BANDS[step % 6]
            Text(if (leftEar) "Left ear" else "Right ear", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text("${f.toInt()} Hz · ${step + 1} of 12", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LinearProgressIndicator(progress = { step / 12f }, modifier = Modifier.fillMaxWidth().height(3.dp), drawStopIndicator = {})
            Spacer(Modifier.height(4.dp))
            Box(
              Modifier.size(150.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary).clickable(enabled = beeps != null) {
                val b = beeps ?: return@clickable
                heard[step] = b.stop(); beeps = null
                step = next(step, heard) { result = it }
              },
              contentAlignment = Alignment.Center
            ) {
              Text("I hear it", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary)
            }
            Text("Tap as soon as you hear a beep, however faint.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { finish(save = false) }) { Text("Stop the test", fontSize = 11.sp, maxLines = 1, softWrap = false) }
          }
          else -> {
            val r = result
            Text("Your hearing curve", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            if (r != null) {
              Text(earSummary(r).replaceFirstChar { it.uppercase() } + ".", fontSize = 12.sp, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
              EarBars(r, Modifier.fillMaxWidth().height(70.dp))
            }
            Text("StorIQ lifts these notes for each ear. Turn it off any time in Sound lab.", fontSize = 11.sp, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
              TextButton(onClick = { finish(save = false) }) { Text("Don't use", fontSize = 12.sp, maxLines = 1, softWrap = false) }
              Button(onClick = { finish(save = true) }, modifier = Modifier.height(36.dp)) { Text("Use my curve", fontSize = 12.sp, maxLines = 1, softWrap = false) }
            }
          }
        }
      }
    }
  }
}

/** Moves on a pitch; after the last one works out the curve. */
private fun next(step: Int, heard: FloatArray, onDone: (SoundLab.Ears) -> Unit): Int {
  if (step < 11) return step + 1
  onDone(SoundLab.curveFrom(heard.copyOfRange(0, 6), heard.copyOfRange(6, 12)))
  return 12
}

@Composable
private fun LabSection(title: String, content: @Composable ColumnScope.() -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(title, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
    content()
  }
}

@Composable
private fun LabHint(text: String) = Text(text, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun LabToggle(title: String, note: String, checked: Boolean, onChange: (Boolean) -> Unit) {
  Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).padding(end = 8.dp)) {
      Text(title, fontSize = 13.sp)
      Text(note, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    com.storiq.app.ui.components.AppSwitch(checked = checked, onCheckedChange = onChange)
  }
}

@Composable
private fun LabButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
  OutlinedButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp), modifier = Modifier.height(34.dp)) {
    Icon(icon, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text(label, fontSize = 12.sp)
  }
}

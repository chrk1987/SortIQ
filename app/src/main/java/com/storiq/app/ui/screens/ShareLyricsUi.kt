package com.storiq.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.storiq.app.data.audio.AudioHub
import com.storiq.app.data.audio.Lyrics
import com.storiq.app.data.audio.SongClip
import com.storiq.app.data.audio.LyricStyle
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.Palette
import com.storiq.app.ui.components.AppSwitch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_CARD_LINES = 8

/**
 * Share lyrics your way: pick the lines (any lyrics, timed or not), then a picture of them or a
 * video clip of 10 to 60 seconds, with their meaning under each line if you like.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShareLyricsSheet(
  lyrics: Lyrics,
  startLine: Int,
  /** The line as shown on screen (original or English letters). */
  shown: (String) -> String,
  /** The meaning of each line, when translation is on; null otherwise. */
  meaning: List<String?>?,
  meaningLanguage: String,
  offset: Long,
  /** The song (the player's by default) and where it is now. */
  song: com.storiq.app.data.FileItem? = AudioHub.currentSongItem(),
  nowMs: Long = AudioHub.positionNowMs(),
  coverBytes: ByteArray? = AudioHub.cover.value?.takeIf { it.id == song?.id }?.bytes,
  onDismiss: () -> Unit
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var video by remember { mutableStateOf(false) }
  var picked by remember {
    mutableStateOf(listOf(startLine, startLine + 1).filter { lyrics.lines.getOrNull(it)?.text?.isNotBlank() == true }.toSet())
  }
  val hasMeaning = meaning?.any { it != null } == true
  var withMeaning by remember { mutableStateOf(hasMeaning) }
  // Look: shape (pictures), background, text size. A video song's clip starts over its own video.
  var shape by remember { mutableStateOf(LyricStyle.Shape.PORTRAIT) }
  var background by remember { mutableStateOf(if (song?.isVideo == true) LyricStyle.Background.VIDEO else LyricStyle.Background.COVER) }
  var photo by remember { mutableStateOf<android.net.Uri?>(null) }
  var showCover by remember { mutableStateOf(true) }
  var textScale by remember { mutableStateOf(1f) }
  val pickPhoto = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()) { uri ->
    // Your own photo behind: the song cover on top usually gets in the way, so it's turned off (switch it back on below).
    if (uri != null) { photo = uri; background = LyricStyle.Background.PHOTO; showCover = false }
  }
  val duration = song?.durationMs?.takeIf { it > 0 } ?: Long.MAX_VALUE
  // Where the clip starts: a second before the first chosen line (timed lyrics), else where the song is now.
  val first = picked.minOrNull()
  val last = picked.maxOrNull()
  val clipStart = if (lyrics.synced && first != null) (lyrics.lines[first].timeMs - offset - 1_000).coerceAtLeast(0)
  else remember { nowMs }
  // Long enough for the chosen lines (timed lyrics), 10 to 60 s; you can change it.
  val suggested = if (lyrics.synced && last != null) {
    val end = lyrics.lines.getOrNull(last + 1)?.timeMs?.minus(offset) ?: (lyrics.lines[last].timeMs - offset + 5_000)
    ((end - clipStart + 999) / 5_000 * 5_000 + 5_000).coerceIn(SongClip.MIN_MS, SongClip.MAX_MS)
  } else 30_000L
  var length by remember { mutableLongStateOf(30_000L) }
  var lengthTouched by remember { mutableStateOf(false) }
  val clipLength = (if (lengthTouched) length else suggested).coerceAtMost((duration - clipStart).coerceAtLeast(SongClip.MIN_MS))

  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 12.dp).navigationBarsPadding()) {
      Text("Share lyrics", fontSize = 15.sp, fontWeight = FontWeight.Bold)
      Spacer(Modifier.size(8.dp))
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SmallChip("Picture", Icons.Default.Image, selected = !video) { video = false }
        SmallChip("Video clip", Icons.Default.Movie, selected = video) { video = true }
      }
      Text(
        if (video && lyrics.synced) "Tap the lines the clip should start with. Every line in that stretch of the song shows as it's sung."
        else if (video) "These lyrics have no times: the clip starts where the song is now (${clock(clipStart)}) and the lines you tap change evenly across it."
        else "Tap the lines to put on the picture (up to $MAX_CARD_LINES).",
        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp, bottom = 4.dp)
      )
      val list = rememberLazyListState(initialFirstVisibleItemIndex = (startLine - 2).coerceAtLeast(0))
      LazyColumn(state = list, modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp)) {
        itemsIndexed(lyrics.lines) { i, line ->
          if (line.text.isBlank()) return@itemsIndexed
          val on = i in picked
          Row(
            Modifier.fillMaxWidth().clickable {
              picked = when {
                on -> picked - i
                picked.size >= MAX_CARD_LINES -> { Toast.makeText(context, "Up to $MAX_CARD_LINES lines", Toast.LENGTH_SHORT).show(); picked }
                else -> picked + i
              }
            }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Icon(
              if (on) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked, null, Modifier.size(18.dp),
              tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
              if (lyrics.synced) Text(clock((line.timeMs - offset).coerceAtLeast(0)), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
              Text(shown(line.text), fontSize = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
              if (withMeaning) meaning?.getOrNull(i)?.let { Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
          }
        }
      }
      if (hasMeaning) Row(Modifier.fillMaxWidth().clickable { withMeaning = !withMeaning }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
          Text("Add the meaning in $meaningLanguage", fontSize = 13.sp)
          Text("Under each line, smaller", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AppSwitch(checked = withMeaning, onCheckedChange = { withMeaning = it })
      }
      if (video) {
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
          Text("Length", fontSize = 13.sp, modifier = Modifier.weight(1f))
          Text("${clipLength / 1000} s · from ${clock(clipStart)}", fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        val span = (SongClip.MAX_MS - SongClip.MIN_MS).toFloat()
        CompactSlider(
          value = (clipLength - SongClip.MIN_MS) / span,
          onValueChange = { f -> lengthTouched = true; length = (SongClip.MIN_MS + (f * span / 5_000).toLong().coerceIn(0, 10) * 5_000) },
          modifier = Modifier.fillMaxWidth()
        )
      }
      // Look
      Text("Look", fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
      if (!video) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        LyricStyle.Shape.entries.forEach { s -> SmallChip(s.label, Icons.Default.CropFree, selected = shape == s) { shape = s } }
      }
      Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        LyricStyle.Background.entries
          .filter { it != LyricStyle.Background.VIDEO || (video && song?.isVideo == true) }
          .forEach { b ->
            SmallChip(b.label, if (b == LyricStyle.Background.PHOTO) Icons.Default.Image else Icons.Default.Palette, selected = background == b) {
              if (b == LyricStyle.Background.PHOTO) pickPhoto.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
              else background = b
            }
          }
      }
      if (!(video && background == LyricStyle.Background.VIDEO && song?.isVideo == true)) {
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
          Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text("Show the song cover", fontSize = 13.sp)
            Text("The small album picture at the top", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
          com.storiq.app.ui.components.AppSwitch(checked = showCover, onCheckedChange = { showCover = it })
        }
      }
      Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(0.8f to "Small text", 1f to "Normal", 1.25f to "Large text").forEach { (k, label) ->
          SmallChip(label, Icons.Default.FormatSize, selected = textScale == k) { textScale = k }
        }
      }
      Spacer(Modifier.size(8.dp))
      Button(
        onClick = {
          val chosen = picked.sorted()
          if (chosen.isEmpty()) { Toast.makeText(context, "Tap at least one line", Toast.LENGTH_SHORT).show(); return@Button }
          fun meaningOf(i: Int) = if (withMeaning) meaning?.getOrNull(i) else null
          val s = song ?: return@Button
          // A video background only for a video song's clip; otherwise the cover.
          val bg = if (background == LyricStyle.Background.VIDEO && !(video && s.isVideo)) LyricStyle.Background.COVER
            else if (background == LyricStyle.Background.PHOTO && photo == null) LyricStyle.Background.COVER else background
          val style = LyricStyle(shape, bg, photo, textScale, showCover)
          if (!video) {
            makeCard(context, scope, s, coverBytes, chosen.map { shown(lyrics.lines[it].text) }, chosen.map(::meaningOf), style)
          } else {
            val lines = if (lyrics.synced) lyrics.lines.mapIndexed { i, l -> SongClip.Line(l.timeMs - offset, shown(l.text), meaningOf(i)) }
            else SongClip.spread(chosen.map { shown(lyrics.lines[it].text) to meaningOf(it) }, clipStart, clipLength)
            makeClip(context, s, coverBytes, clipStart, clipLength, lines, style)
          }
          onDismiss()
        },
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth()
      ) { Text(if (video) "Make ${clipLength / 1000} s video" else "Share picture", fontSize = 13.sp) }
    }
  }
}

private fun clock(ms: Long): String = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)

private fun makeCard(
  context: android.content.Context, scope: CoroutineScope, song: com.storiq.app.data.FileItem, cover: ByteArray?,
  words: List<String>, meanings: List<String?>, style: LyricStyle
) {
  Toast.makeText(context, "Making a lyrics picture…", Toast.LENGTH_SHORT).show()
  scope.launch {
    val uri = withContext(Dispatchers.IO) { com.storiq.app.data.audio.LyricCard.make(context, song, words, cover, meanings, style) }
    if (uri == null) Toast.makeText(context, "Couldn't make the picture", Toast.LENGTH_SHORT).show()
    else com.storiq.app.data.audio.LyricCard.share(context, uri)
  }
}

private fun makeClip(
  context: android.content.Context, song: com.storiq.app.data.FileItem, cover: ByteArray?,
  start: Long, length: Long, lines: List<SongClip.Line>, style: LyricStyle
) {
  if (SongClip.progress.value != null) { Toast.makeText(context, "A clip is already being made", Toast.LENGTH_SHORT).show(); return }
  Toast.makeText(context, "Making a ${length / 1000} s clip… keep using the app, it'll open when ready", Toast.LENGTH_LONG).show()
  // Not tied to the screen: closing the player doesn't stop the clip.
  val app = context.applicationContext
  CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
    val uri = SongClip.make(app, song, cover, start, length, lines, style)
    if (uri == null) Toast.makeText(app, "Couldn't make the clip", Toast.LENGTH_SHORT).show()
    else SongClip.share(app, uri)
  }
}

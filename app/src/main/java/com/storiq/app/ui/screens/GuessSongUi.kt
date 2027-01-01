package com.storiq.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import com.storiq.app.ui.i18n.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.storiq.app.data.FileItem
import com.storiq.app.data.audio.AudioHub
import com.storiq.app.data.audio.GuessSong
import com.storiq.app.data.audio.songArtist
import com.storiq.app.data.audio.songTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Guess the song from a line of its lyrics: 10 rounds, four choices each, a score at the end. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GuessSongSheet(songs: List<FileItem>, onClose: () -> Unit) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var game by remember { mutableIntStateOf(0) }
  var rounds by remember { mutableStateOf<List<GuessSong.Round>?>(null) }
  var index by remember(game) { mutableIntStateOf(0) }
  var score by remember(game) { mutableIntStateOf(0) }
  var picked by remember(game, index) { mutableStateOf<FileItem?>(null) }
  LaunchedEffect(game) { rounds = null; rounds = withContext(Dispatchers.IO) { GuessSong.rounds(context, songs) } }

  fun play(r: GuessSong.Round) {
    AudioHub.playQueue(context, listOf(r.song), 0)
    r.lineMs?.let { ms -> scope.launch { delay(700); AudioHub.controller.value?.seekTo((ms - 1500).coerceAtLeast(0)) } }
  }

  ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 18.dp)) {
      Text("Guess the song", fontSize = 15.sp, fontWeight = FontWeight.Bold)
      val list = rounds
      when {
        list == null -> Text("Picking lines from your lyrics…", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        list.size < 3 -> Text("Save lyrics for a few more songs first (at least 4 songs with lyrics). Offline lyrics in Music tools gets them for your favourites.",
          fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
        index >= list.size -> {
          Text("$score of ${list.size}", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 10.dp))
          Text(when {
            score == list.size -> "Every one! You know your songs."
            score * 2 >= list.size -> "Nicely done."
            else -> "Play again: the lines change every game."
          }, fontSize = 13.sp)
          Button(onClick = { game++ }, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
            Text("Play again", fontSize = 13.sp, maxLines = 1, softWrap = false)
          }
        }
        else -> {
          val r = list[index]
          Text("${index + 1} of ${list.size} · $score right", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
          Text("“${r.line}”", fontSize = 17.sp, fontStyle = FontStyle.Italic, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp))
          r.choices.forEach { c ->
            val answered = picked != null
            val right = c.id == r.song.id
            val colors = when {
              !answered -> ButtonDefaults.outlinedButtonColors()
              right -> ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f))
              c.id == picked?.id -> ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.18f))
              else -> ButtonDefaults.outlinedButtonColors()
            }
            OutlinedButton(
              onClick = { if (!answered) { picked = c; if (right) score++ } },
              colors = colors, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
            ) {
              Column(Modifier.weight(1f)) {
                Text(c.songTitle.ifBlank { c.title }, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                c.songArtist.takeIf { it.isNotBlank() }?.let { Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
              }
              if (answered && right) Icon(Icons.Default.Check, "Right", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
              else if (answered && c.id == picked?.id) Icon(Icons.Default.Close, "Wrong", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
            }
          }
          if (picked != null) Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { play(r) }, shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f)) {
              Icon(Icons.Default.PlayArrow, null, Modifier.size(16.dp)); Text("Play it", fontSize = 13.sp, maxLines = 1, softWrap = false)
            }
            Button(onClick = { index++ }, shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f)) {
              Text(if (index + 1 < list.size) "Next" else "See score", fontSize = 13.sp, maxLines = 1, softWrap = false)
            }
          }
        }
      }
    }
  }
}

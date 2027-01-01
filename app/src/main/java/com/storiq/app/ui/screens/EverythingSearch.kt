package com.storiq.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.TextSnippet
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.storiq.app.data.AllFiles
import com.storiq.app.data.FileCategory
import com.storiq.app.data.FileItem
import com.storiq.app.data.FileText
import com.storiq.app.data.audio.LyricSearch
import com.storiq.app.data.audio.songArtist
import com.storiq.app.data.audio.songTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** A place in the app that search can open: a tab route or a screen name MainActivity knows. */
data class AppPlace(val label: String, val words: String, val route: String)

val APP_PLACES = listOf(
  AppPlace("Home", "home storage scan", "home"),
  AppPlace("Photos", "photos pictures gallery blurry screenshots whatsapp", "photos"),
  AppPlace("Videos", "videos movies compress trim", "videos"),
  AppPlace("Music", "music songs audio playlists lyrics", "audio"),
  AppPlace("Insights", "insights storage forecast apps usage", "insights"),
  AppPlace("Make smaller", "optimize compress shrink smaller photos videos", "optimize"),
  AppPlace("Settings", "settings theme reminders privacy backup", "settings"),
  AppPlace("All files", "all files documents pdf downloads folders laptop", "all_files"),
  AppPlace("Clean up", "clean up delete free space junk", "cleanup"),
)

/** What every section found for one query. */
class EverythingHits(
  val places: List<AppPlace>,
  val songs: List<FileItem>,
  val lyrics: List<LyricSearch.Hit>,
  val files: List<FileItem>,
  val words: List<Pair<FileItem, String>>,
) {
  val isEmpty get() = places.isEmpty() && songs.isEmpty() && lyrics.isEmpty() && files.isEmpty() && words.isEmpty()
}

internal object EverythingSearch {
  /** True when every typed word is in [text]. */
  fun hit(text: String, q: String): Boolean {
    val words = q.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
    val t = text.lowercase()
    return words.isNotEmpty() && words.all { it in t }
  }

  fun places(q: String) = APP_PLACES.filter { hit(it.label + " " + it.words, q) }

  /** A short piece of [text] around the first word of [q]. */
  fun snippet(text: String, q: String, around: Int = 40): String {
    val w = q.lowercase().split(Regex("\\s+")).firstOrNull { it.isNotBlank() } ?: return text.take(around * 2)
    val i = text.lowercase().indexOf(w).coerceAtLeast(0)
    val from = (i - around).coerceAtLeast(0)
    val to = (i + w.length + around).coerceAtMost(text.length)
    return (if (from > 0) "…" else "") + text.substring(from, to).replace(Regex("\\s+"), " ").trim() + (if (to < text.length) "…" else "")
  }
}

/**
 * One search for everything: places in the app, songs, lines of saved lyrics, file names and the
 * words inside PDFs and photos StorIQ has already read. Everything stays on the phone.
 */
@Composable
fun EverythingSearchScreen(
  files: List<FileItem>,
  allFilesAccess: Boolean,
  onPlace: (String) -> Unit,
  onPlaySong: (List<FileItem>, Int) -> Unit,
  onDismiss: () -> Unit,
) {
  val context = LocalContext.current
  var query by remember { mutableStateOf("") }
  var hits by remember { mutableStateOf<EverythingHits?>(null) }
  var entries by remember { mutableStateOf<List<AllFiles.Entry>?>(null) }
  val songs = remember(files) { files.filter { it.category == FileCategory.AUDIO } }
  val focus = remember { FocusRequester() }

  LaunchedEffect(Unit) {
    runCatching { focus.requestFocus() }
    entries = withContext(Dispatchers.IO) { runCatching { AllFiles.load(context, allFilesAccess) }.getOrDefault(emptyList()) }
  }
  LaunchedEffect(query, entries) {
    val q = query.trim()
    if (q.length < 2) { hits = null; return@LaunchedEffect }
    delay(250)
    hits = withContext(Dispatchers.IO) {
      val all = entries.orEmpty()
      val songHits = songs.filter { EverythingSearch.hit("${it.songTitle} ${it.songArtist} ${it.title}", q) }.take(8)
      val lyricHits = runCatching { LyricSearch.search(context, q, songs, 5) }.getOrDefault(emptyList()).filter { h -> songHits.none { it.id == h.song.id } }
      val fileHits = all.filter { it.type != AllFiles.Type.AUDIO && EverythingSearch.hit(it.item.title, q) }.take(12).map { it.item }
      val known = runCatching { FileText.known(context, all) }.getOrDefault(emptyMap())
      val byId = all.associateBy { it.item.id }
      val wordHits = known.entries.asSequence()
        .filter { (id, text) -> FileText.matches(text, q) && fileHits.none { it.id == id } }
        .mapNotNull { (id, text) -> byId[id]?.let { it.item to EverythingSearch.snippet(text, q) } }
        .take(12).toList()
      EverythingHits(EverythingSearch.places(q), songHits, lyricHits, fileHits, wordHits)
    }
  }

  BackHandler { onDismiss() }
  FullScreenDialog(onDismissRequest = onDismiss) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
      Column(Modifier.fillMaxSize().safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
          Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            OutlinedTextField(
              value = query,
              onValueChange = { query = it },
              singleLine = true,
              placeholder = { Text("Songs, lyrics, files, words in PDFs…", fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
              textStyle = MaterialTheme.typography.bodyMedium,
              leadingIcon = { Icon(Icons.Default.Search, null, Modifier.size(18.dp)) },
              trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Default.Close, "Clear", Modifier.size(18.dp)) } },
              keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
              shape = RoundedCornerShape(24.dp),
              modifier = Modifier.weight(1f).padding(end = 10.dp).focusRequester(focus)
            )
          }
          val h = hits
          when {
            query.trim().length < 2 -> Note("Type at least two letters. Words inside PDFs and photos show up after All files has read them (Find words in files).")
            h == null -> Note("Searching…")
            h.isEmpty -> Note("Nothing found for \"${query.trim()}\".")
            else -> LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(0.dp)) {
              if (h.places.isNotEmpty()) {
                item { Header("In StorIQ") }
                items(h.places, key = { "p" + it.route }) { p -> HitRow(Icons.Default.Settings, p.label, null) { onDismiss(); onPlace(p.route) } }
              }
              if (h.songs.isNotEmpty()) {
                item { Header("Songs") }
                items(h.songs, key = { "s" + it.id }) { s ->
                  HitRow(Icons.Default.MusicNote, s.songTitle.ifBlank { s.title }, s.songArtist.ifBlank { null }) { onDismiss(); onPlaySong(h.songs, h.songs.indexOf(s)) }
                }
              }
              if (h.lyrics.isNotEmpty()) {
                item { Header("Lyrics") }
                items(h.lyrics, key = { "l" + it.song.id }) { l ->
                  HitRow(Icons.Default.Lyrics, l.song.songTitle.ifBlank { l.song.title }, "“${l.line}”") { onDismiss(); onPlaySong(listOf(l.song), 0) }
                }
              }
              if (h.files.isNotEmpty()) {
                item { Header("Files") }
                items(h.files, key = { "f" + it.id }) { f -> HitRow(Icons.Default.Description, f.title, f.fileSize.ifBlank { null }) { openWith(context, f) } }
              }
              if (h.words.isNotEmpty()) {
                item { Header("Words inside files") }
                items(h.words, key = { "w" + it.first.id }) { (f, s) -> HitRow(Icons.Default.TextSnippet, f.title, s) { openWith(context, f) } }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun Note(text: String) {
  Text(text, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp))
}

@Composable
private fun Header(text: String) {
  Text(text, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 4.dp), maxLines = 1)
}

@Composable
private fun HitRow(icon: ImageVector, title: String, sub: String?, onClick: () -> Unit) {
  Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Column(Modifier.weight(1f).padding(start = 12.dp)) {
      Text(title, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
      if (sub != null) Text(sub, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
  }
}

package com.storiq.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import com.storiq.app.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.storiq.app.data.FileItem
import com.storiq.app.data.Formatters
import com.storiq.app.data.smart.SmartRecognition
import kotlinx.coroutines.launch

/**
 * Settings → "Smarter photo recognition": optional on-phone model downloads, with progress, and the
 * background pass that reads photos with it.
 */
@Composable
fun SmartRecognitionCard(
  state: Map<SmartRecognition.Feature, SmartRecognition.FeatureState>,
  indexing: Pair<Int, Int>?,
  onDownload: (SmartRecognition.Feature) -> Unit,
  onCancel: (SmartRecognition.Feature) -> Unit,
  onRemove: (SmartRecognition.Feature) -> Unit
) {
  var confirmRemove by remember { mutableStateOf<SmartRecognition.Feature?>(null) }
  val rec = state[SmartRecognition.Feature.RECOGNITION] ?: SmartRecognition.FeatureState()
  val search = state[SmartRecognition.Feature.SEARCH] ?: SmartRecognition.FeatureState()
  Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
      Text(
        text = "Smarter photo recognition",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
      )
      Text(
        "Optional AI that runs on your phone. It spots people the face check misses, double-checks forwards " +
          "(sarees, jewellery…) and lets you search photos by words. Your photos never leave the phone; only the model is downloaded.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 14.dp)
      )
      SmartRow(
        icon = Icons.Default.AutoAwesome,
        title = "Smarter recognition",
        idle = "${Formatters.size(SmartRecognition.Feature.RECOGNITION.bytes)} download · Wi-Fi recommended",
        ready = indexing?.let { (d, t) -> "On · reading photos $d / $t" } ?: "On · photos with people are kept safe",
        s = rec,
        enabled = true,
        onDownload = { onDownload(SmartRecognition.Feature.RECOGNITION) },
        onCancel = { onCancel(SmartRecognition.Feature.RECOGNITION) },
        onRemove = { confirmRemove = SmartRecognition.Feature.RECOGNITION }
      )
      if (indexing != null) {
        LinearProgressIndicator(
          progress = { if (indexing.second > 0) indexing.first.toFloat() / indexing.second else 0f },
          modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(3.dp),
          drawStopIndicator = {},
          gapSize = 0.dp
        )
      }
      SmartRow(
        icon = Icons.Default.ImageSearch,
        title = "Search photos by words",
        idle = if (rec.ready) "${Formatters.size(SmartRecognition.Feature.SEARCH.bytes)} more · try \"red saree\" or \"gold necklace\""
        else "Needs smarter recognition first",
        ready = "On · search from the Photos screen",
        s = search,
        enabled = rec.ready,
        onDownload = { onDownload(SmartRecognition.Feature.SEARCH) },
        onCancel = { onCancel(SmartRecognition.Feature.SEARCH) },
        onRemove = { confirmRemove = SmartRecognition.Feature.SEARCH }
      )
    }
  }
  confirmRemove?.let { f ->
    AlertDialog(
      onDismissRequest = { confirmRemove = null },
      title = { Text(if (f == SmartRecognition.Feature.RECOGNITION) "Turn off smarter recognition?" else "Turn off photo search?") },
      text = {
        Text(
          if (f == SmartRecognition.Feature.RECOGNITION) "Deletes the model (${Formatters.size(f.bytes)}) and what it learnt about your photos. Photo search is turned off too."
          else "Deletes the search model (${Formatters.size(f.bytes)}). You can download it again any time."
        )
      },
      confirmButton = { TextButton(onClick = { onRemove(f); confirmRemove = null }) { Text("Turn off", maxLines = 1, softWrap = false) } },
      dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text("Keep", maxLines = 1, softWrap = false) } }
    )
  }
}

@Composable
private fun SmartRow(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  title: String,
  idle: String,
  ready: String,
  s: SmartRecognition.FeatureState,
  enabled: Boolean,
  onDownload: () -> Unit,
  onCancel: () -> Unit,
  onRemove: () -> Unit
) {
  Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
      Spacer(Modifier.width(12.dp))
      Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        Text(
          when {
            s.downloading -> "Downloading… ${(s.progress * 100).toInt()}%"
            s.ready -> ready
            s.error != null -> s.error
            else -> idle
          },
          style = MaterialTheme.typography.bodySmall,
          color = if (s.error != null && !s.ready && !s.downloading) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
        )
      }
      val (label, action) = when {
        s.downloading -> "Cancel" to onCancel
        s.ready -> "Turn off" to onRemove
        else -> "Download" to onDownload
      }
      TextButton(onClick = action, enabled = enabled || s.ready || s.downloading, contentPadding = PaddingValues(horizontal = 10.dp)) {
        Text(label, fontSize = 12.sp)
      }
    }
    if (s.downloading) {
      LinearProgressIndicator(
        progress = { s.progress },
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(3.dp),
        drawStopIndicator = {},
        gapSize = 0.dp
      )
    }
  }
}

/**
 * Search photos by words: every photo on the phone (people included), best matches first. Tap to
 * view; tick to delete. Nothing is selected for you.
 */
@Composable
fun PhotoSearchDialog(
  ready: Boolean,
  rec: SmartRecognition.FeatureState,
  search: SmartRecognition.FeatureState,
  indexing: Pair<Int, Int>?,
  onDownload: (SmartRecognition.Feature) -> Unit,
  onSearch: suspend (String) -> List<FileItem>?,
  onDelete: (List<FileItem>) -> Unit,
  onDismiss: () -> Unit
) {
  var query by rememberSaveable { mutableStateOf("") }
  var results by remember { mutableStateOf<List<FileItem>>(emptyList()) }
  var searched by remember { mutableStateOf<String?>(null) }
  var busy by remember { mutableStateOf(false) }
  var selected by remember { mutableStateOf(setOf<String>()) }
  var preview by remember { mutableStateOf<FileItem?>(null) }
  var confirmDelete by remember { mutableStateOf(false) }
  val scope = rememberCoroutineScope()
  val focus = LocalFocusManager.current

  fun run(q: String) {
    if (q.isBlank() || !ready) return
    query = q
    focus.clearFocus()
    busy = true
    scope.launch {
      results = onSearch(q).orEmpty()
      selected = emptySet()
      searched = q
      busy = false
    }
  }

  BackHandler { onDismiss() }
  FullScreenDialog(onDismissRequest = onDismiss) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
      Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
          IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
          OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            enabled = ready,
            singleLine = true,
            placeholder = { Text("red saree, gold necklace, car…", fontSize = 13.sp) },
            textStyle = MaterialTheme.typography.bodyMedium,
            leadingIcon = { Icon(Icons.Default.Search, null, Modifier.size(18.dp)) },
            trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Default.Close, "Clear", Modifier.size(18.dp)) } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { run(query) }),
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.weight(1f).padding(end = 10.dp)
          )
        }
        if (!ready) {
          SearchSetup(rec, search, onDownload)
          return@Column
        }
        Row(
          Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
          horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
          listOf("saree", "gold jewellery", "car", "food", "temple", "document", "beach", "baby").forEach { s ->
            FilterChip(selected = searched == s, onClick = { run(s) }, label = { Text(s, fontSize = 11.sp) }, modifier = Modifier.height(32.dp))
          }
        }
        if (indexing != null) {
          Text(
            "Reading your photos… ${indexing.first} / ${indexing.second}. Results get more complete as it goes.",
            fontSize = 10.sp, lineHeight = 13.sp, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
          )
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
          when {
            busy -> CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp), strokeWidth = 2.dp)
            searched != null && results.isEmpty() -> Text(
              "No photos match \"$searched\".", style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.Center)
            )
            searched == null -> Text(
              "Type what's in the photo: a thing, a colour, a place.\nEverything is searched on your phone.",
              style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.align(Alignment.Center).padding(24.dp)
            )
            else -> Column(Modifier.fillMaxSize()) {
              Text(
                "${results.size} photos · ${Formatters.size(results.sumOf { it.fileSizeBytes })}. Best matches first; tap to view, tick to delete.",
                fontSize = 10.sp, lineHeight = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
              )
              LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                contentPadding = PaddingValues(8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.fillMaxSize()
              ) {
                items(results, key = { it.id }) { f ->
                  SearchTile(f, f.id in selected, onOpen = { preview = f }) {
                    selected = if (f.id in selected) selected - f.id else selected + f.id
                  }
                }
              }
            }
          }
        }
        if (selected.isNotEmpty()) {
          val picked = results.filter { it.id in selected }
          Row(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text("${picked.size} selected · ${Formatters.size(picked.sumOf { it.fileSizeBytes })}", fontSize = 12.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { selected = emptySet() }) { Text("Clear", fontSize = 12.sp, maxLines = 1, softWrap = false) }
            Button(onClick = { confirmDelete = true }, contentPadding = PaddingValues(horizontal = 14.dp), modifier = Modifier.height(36.dp)) {
              Text("Delete", fontSize = 12.sp, maxLines = 1, softWrap = false)
            }
          }
        }
      }
    }
    preview?.let { p ->
      val shown = results.map { it.copy(isSelected = it.id in selected) }
      PhotoFullscreenPreview(
        currentFile = shown.firstOrNull { it.id == p.id } ?: p,
        allFiles = shown,
        onToggleSelection = { id -> selected = if (id in selected) selected - id else selected + id },
        onDismiss = { preview = null }
      )
    }
    if (confirmDelete) {
      val picked = results.filter { it.id in selected }
      AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete ${picked.size} photos?") },
        text = { Text("Frees ${Formatters.size(picked.sumOf { it.fileSizeBytes })}. Android asks you to confirm next.") },
        confirmButton = {
          TextButton(onClick = {
            onDelete(picked)
            results = results.filter { it.id !in selected }
            selected = emptySet()
            confirmDelete = false
          }) { Text("Delete", maxLines = 1, softWrap = false) }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel", maxLines = 1, softWrap = false) } }
      )
    }
  }
}

@Composable
private fun SearchSetup(
  rec: SmartRecognition.FeatureState,
  search: SmartRecognition.FeatureState,
  onDownload: (SmartRecognition.Feature) -> Unit
) {
  Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Text("Search photos by words", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    Text(
      "Find photos by what's in them, such as \"red saree\", \"gold necklace\" or \"beach\". It runs on your phone with an optional AI model; your photos never leave the phone.",
      style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    val step = if (!rec.ready) SmartRecognition.Feature.RECOGNITION to rec else SmartRecognition.Feature.SEARCH to search
    val (feature, s) = step
    val need = if (!rec.ready) SmartRecognition.Feature.RECOGNITION.bytes + SmartRecognition.Feature.SEARCH.bytes else feature.bytes
    when {
      s.downloading -> {
        Text("Downloading… ${(s.progress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
        LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth().height(3.dp), drawStopIndicator = {}, gapSize = 0.dp)
      }
      else -> {
        s.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        Button(onClick = {
          onDownload(feature)
          // Both are needed: queue the text model right after the picture model.
          if (!rec.ready) onDownload(SmartRecognition.Feature.SEARCH)
        }, modifier = Modifier.height(40.dp)) {
          Text("Download ${Formatters.size(need)}", fontSize = 13.sp)
        }
        Text("Wi-Fi recommended. You can turn it off in Settings any time.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
  }
}

@Composable
private fun SearchTile(file: FileItem, picked: Boolean, onOpen: () -> Unit, onPick: () -> Unit) {
  val context = LocalContext.current
  Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant).clickable(onClick = onOpen)) {
    AsyncImage(
      model = coil.request.ImageRequest.Builder(context).data(file.uri).size(320).crossfade(true).build(),
      contentDescription = file.title,
      contentScale = ContentScale.Crop,
      modifier = Modifier.fillMaxSize()
    )
    Box(
      Modifier.align(Alignment.TopEnd).padding(4.dp).size(24.dp).clip(RoundedCornerShape(12.dp))
        .background(if (picked) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.35f))
        .clickable(onClick = onPick),
      contentAlignment = Alignment.Center
    ) {
      if (picked) Icon(Icons.Default.Check, "Selected", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(16.dp))
    }
  }
}

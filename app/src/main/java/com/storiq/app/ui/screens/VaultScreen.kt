package com.storiq.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.storiq.app.data.PrivateVault
import com.storiq.app.data.Formatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val VIDEO_EXT = setOf("mp4", "mkv", "3gp", "webm", "mov", "avi", "m4v")
private fun File.isVideo() = extension.lowercase() in VIDEO_EXT

/**
 * Photos and videos moved out of the gallery. They are hidden, not encrypted: a file manager that
 * shows hidden folders can still see them in Pictures/.StorIQ Vault.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun VaultScreen(
  allFilesAccess: Boolean,
  onRequestAllFilesAccess: () -> Unit,
  onRestored: (Int) -> Unit,
  onBack: () -> Unit
) {
  BackHandler { onBack() }
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var files by remember { mutableStateOf<List<File>?>(null) }
  var reload by remember { mutableIntStateOf(0) }
  var selected by remember { mutableStateOf(emptySet<String>()) }
  var open by remember { mutableStateOf<File?>(null) }
  var busy by remember { mutableStateOf(false) }
  LaunchedEffect(reload, allFilesAccess) {
    files = if (allFilesAccess) withContext(Dispatchers.IO) { PrivateVault.list() } else emptyList()
    selected = selected.filter { s -> files.orEmpty().any { it.path == s } }.toSet()
  }

  Scaffold(
    topBar = {
      val actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
        if (!files.isNullOrEmpty()) TextButton(onClick = {
          selected = if (selected.size == files!!.size) emptySet() else files!!.map { it.path }.toSet()
        }) { Text(if (selected.size == files!!.size) "None" else "All", fontSize = 12.sp) }
      }
      if (LocalCleanUi.current) CleanBackBar("Private vault", onBack, actions) else TopAppBar(
        title = { Text("Private vault", fontWeight = FontWeight.Bold) },
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
        actions = actions
      )
    },
    bottomBar = {
      if (selected.isNotEmpty()) Surface(tonalElevation = 6.dp, color = MaterialTheme.colorScheme.primaryContainer) {
        Row(
          Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
          horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically
        ) {
          Text("${selected.size} selected", fontWeight = FontWeight.Bold, fontSize = 12.sp)
          Button(
            onClick = {
              val pick = files.orEmpty().filter { it.path in selected }
              busy = true
              scope.launch {
                val n = withContext(Dispatchers.IO) { PrivateVault.restore(context, pick) }
                busy = false; selected = emptySet(); reload++
                onRestored(n)
              }
            },
            enabled = !busy,
            shape = RoundedCornerShape(8.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
          ) { Text("Put back in gallery", fontSize = 11.sp) }
        }
      }
    }
  ) { pad ->
    val list = files
    Column(Modifier.fillMaxSize().padding(pad)) {
      Text(
        "Hidden from the gallery and other apps' pickers. Not encrypted: file managers that show hidden folders can still open them. " +
          "Uninstalling StorIQ leaves them in Pictures/.StorIQ Vault.",
        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp)
      )
      when {
        !allFilesAccess -> CenterNote("The vault needs All files access to move files out of the gallery.") {
          Button(onClick = onRequestAllFilesAccess, shape = RoundedCornerShape(8.dp)) { Text("Allow access", fontSize = 12.sp, maxLines = 1, softWrap = false) }
        }
        list == null -> Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp)) }
        list.isEmpty() -> CenterNote("Nothing hidden yet. In Photos, select files and tap Hide.") {}
        else -> {
          Text(
            "${list.size} files · ${Formatters.size(list.sumOf { it.length() })} · tap to view, hold to select",
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 18.dp)
          )
          LazyVerticalGrid(
            columns = GridCells.Adaptive(104.dp),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxSize()
          ) {
            items(list, key = { it.path }) { f ->
              val sel = f.path in selected
              val toggle = { selected = if (sel) selected - f.path else selected + f.path }
              Box(
                Modifier.aspectRatio(1f).clip(RoundedCornerShape(8.dp))
                  .background(MaterialTheme.colorScheme.surfaceVariant)
                  .then(if (sel) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp)) else Modifier)
                  .combinedClickable(
                    onClick = { if (selected.isNotEmpty()) toggle() else open = f },
                    onLongClick = toggle
                  )
              ) {
                AsyncImage(model = f, contentDescription = f.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                if (f.isVideo()) Icon(
                  Icons.Default.PlayCircle, contentDescription = null, tint = Color.White,
                  modifier = Modifier.align(Alignment.Center).size(28.dp)
                )
                if (sel) Icon(
                  Icons.Default.CheckCircle, contentDescription = "Selected", tint = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(20.dp).background(Color.White, RoundedCornerShape(10.dp))
                )
              }
            }
          }
        }
      }
    }
  }

  open?.let { f ->
    FullScreenDialog(onDismissRequest = { open = null }) {
      Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (f.isVideo()) AndroidView(
          factory = { ctx ->
            android.widget.VideoView(ctx).apply {
              setVideoPath(f.absolutePath)
              setMediaController(android.widget.MediaController(ctx).also { it.setAnchorView(this) })
              setOnPreparedListener { start() }
            }
          },
          onRelease = { it.stopPlayback() },
          modifier = Modifier.align(Alignment.Center).fillMaxWidth()
        ) else AsyncImage(model = f, contentDescription = f.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        IconButton(onClick = { open = null }, modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(8.dp)) {
          Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Close", tint = Color.White)
        }
      }
    }
  }
}

@Composable
private fun CenterNote(text: String, action: @Composable () -> Unit) {
  Box(Modifier.fillMaxWidth().height(300.dp), contentAlignment = Alignment.Center) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 32.dp)) {
      Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
      Spacer(Modifier.height(10.dp))
      Text(text, fontSize = 13.sp, textAlign = TextAlign.Center)
      Spacer(Modifier.height(10.dp))
      action()
    }
  }
}

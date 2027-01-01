package com.storiq.app.ui.screens

import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.layout.widthIn
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Laptop
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FiberNew
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.TextSnippet
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.LocationCity
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import com.storiq.app.ui.i18n.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.storiq.app.data.AllFiles
import com.storiq.app.data.FileItem
import com.storiq.app.data.Formatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class Check(val label: String) { NEW("New this week"), DUPLICATE("Duplicates"), LARGE("Large"), OLD("Untouched a year") }

/**
 * Everything on the phone by type and format, with StorIQ's checks: duplicates, large, untouched
 * for a year, new this week. [reloadKey] changes after each scan or cleanup, so the list stays current.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun AllFilesScreen(
  allFilesAccess: Boolean,
  reloadKey: Any?,
  onRequestAllFilesAccess: () -> Unit,
  onDelete: (List<FileItem>) -> Unit,
  onHide: (List<FileItem>) -> Unit,
  onBack: () -> Unit
) {
  BackHandler { onBack() }
  val context = LocalContext.current
  var entries by remember { mutableStateOf<List<AllFiles.Entry>?>(null) }
  var showBin by remember { mutableStateOf(false) }
  var binChanged by remember { mutableIntStateOf(0) }
  if (showBin) RecentlyDeletedDialog(onDismiss = { showBin = false }, onChanged = { binChanged++ })
  // Photos StorIQ already found words in (from its earlier reading), for the words search.
  var photosWithText by remember { mutableStateOf(emptySet<String>()) }
  LaunchedEffect(reloadKey, allFilesAccess, binChanged) {
    entries = withContext(Dispatchers.IO) {
      val list = AllFiles.load(context, allFilesAccess)
      val rows = runCatching { (context.applicationContext as com.storiq.app.StorIQApp).database.analysisCacheDao().all() }.getOrDefault(emptyList())
      photosWithText = rows.filter { (it.textChars ?: 0) >= 40 }.map { it.uri }.toSet()
      AllFiles.withSubjects(list, rows.associate { it.uri to (it.labels to it.faceCount) })
    }
  }
  // Search: by name, and with "Words inside files" by what's written in PDFs, text files and photos.
  var query by rememberSaveable { mutableStateOf("") }
  var words by rememberSaveable { mutableStateOf(false) }
  var texts by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
  var reading by remember { mutableStateOf<Pair<Int, Int>?>(null) }
  LaunchedEffect(words, entries) {
    val list = entries ?: return@LaunchedEffect
    if (!words) return@LaunchedEffect
    val readable = list.filter { com.storiq.app.data.FileText.readable(it, photosWithText) }
    texts = withContext(Dispatchers.IO) { com.storiq.app.data.FileText.known(context, readable) }
    if (texts.size < readable.size) {
      reading = texts.size to readable.size
      val base = texts.size
      withContext(Dispatchers.IO) {
        com.storiq.app.data.FileText.index(context, readable) { d, _ -> reading = (base + d) to readable.size }
      }
      texts = withContext(Dispatchers.IO) { com.storiq.app.data.FileText.known(context, readable) }
      reading = null
    }
  }
  var tab by rememberSaveable { mutableIntStateOf(0) }
  var format by rememberSaveable(tab) { mutableStateOf<String?>(null) }
  var source by rememberSaveable(tab) { mutableStateOf<String?>(null) }
  var subject by rememberSaveable(tab) { mutableStateOf<String?>(null) }
  var check by rememberSaveable { mutableStateOf<Check?>(null) }
  var newestFirst by rememberSaveable { mutableStateOf(false) }
  var selected by remember { mutableStateOf(emptySet<String>()) }
  var wifiSend by remember { mutableStateOf<List<FileItem>?>(null) }
  wifiSend?.let { SendFilesSheet(it, onClose = { wifiSend = null }) }
  var textOf by remember { mutableStateOf<FileItem?>(null) }
  var moreMenu by remember { mutableStateOf(false) }
  var galleryFolders by remember { mutableStateOf(false) }
  var laptop by remember { mutableStateOf(false) }
  if (galleryFolders) GalleryFoldersDialog(onDismiss = { galleryFolders = false })
  if (laptop) LaptopSheet(onClose = { laptop = false })
  var tidy by remember { mutableStateOf(false) }
  if (tidy) TidyDownloadsSheet(onClose = { tidy = false })
  val scanDoc = rememberDocScan()
  textOf?.let { CopyTextDialog(it, onDismiss = { textOf = null }) }
  var shrinkPdfs by remember { mutableStateOf<List<FileItem>?>(null) }
  shrinkPdfs?.let { list ->
    PdfShrinkDialog(list, onDeleteOriginals = { onDelete(it); selected = emptySet() }, onDismiss = { shrinkPdfs = null })
  }
  var confirm by remember { mutableStateOf(false) }
  val types = AllFiles.Type.entries
  val type = types[tab]
  val now = remember(entries) { System.currentTimeMillis() }

  val all = entries.orEmpty()
  val searching = query.isNotBlank()
  val inType = remember(entries, tab, query, words, texts) {
    val q = query.trim()
    if (q.isEmpty()) all.filter { it.type == type }
    else all.filter { e ->
      e.item.title.contains(q, ignoreCase = true) || (words && texts[e.item.id]?.let { com.storiq.app.data.FileText.matches(it, q) } == true)
    }
  }
  val inCheck = remember(inType, check) {
    inType.filter {
      when (check) {
        null -> true
        Check.NEW -> it.isNew(now)
        Check.DUPLICATE -> it.isDuplicate
        Check.LARGE -> it.isLarge()
        Check.OLD -> it.isOld(now)
      }
    }
  }
  val formats = remember(inCheck) { inCheck.groupBy { it.format }.mapValues { (_, l) -> l.size to l.sumOf { it.item.fileSizeBytes } }.entries.sortedByDescending { it.value.second } }
  val sources = remember(inCheck) { inCheck.groupBy { it.source }.mapValues { (_, l) -> l.size }.entries.sortedByDescending { it.value } }
  val subjects = remember(inCheck) { inCheck.mapNotNull { it.subject }.groupingBy { it }.eachCount().entries.sortedBy { AllFiles.SUBJECTS.indexOf(it.key) } }
  val shown = remember(inCheck, format, source, subject, newestFirst) {
    inCheck.filter { (format == null || it.format == format) && (source == null || it.source == source) && (subject == null || it.subject == subject) }
      .let { l -> if (newestFirst) l.sortedByDescending { it.addedMillis } else l.sortedByDescending { it.item.fileSizeBytes } }
  }
  val picked = shown.filter { it.item.id in selected }

  androidx.compose.material3.Scaffold(
    topBar = {
      val actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
        if (allFilesAccess) IconButton(onClick = { showBin = true }) {
          Icon(Icons.Default.RestoreFromTrash, contentDescription = "Recently deleted")
        }
        IconButton(onClick = { newestFirst = !newestFirst }) {
          Icon(Icons.Default.Sort, contentDescription = if (newestFirst) "Sorted by newest; tap for biggest" else "Sorted by biggest; tap for newest")
        }
        androidx.compose.foundation.layout.Box {
          IconButton(onClick = { moreMenu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More") }
          androidx.compose.material3.DropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
            androidx.compose.material3.DropdownMenuItem(text = { Text("Scan a document", fontSize = 13.sp) }, leadingIcon = { Icon(Icons.Default.DocumentScanner, null) },
              onClick = { moreMenu = false; scanDoc() })
            if (allFilesAccess) {
              androidx.compose.material3.DropdownMenuItem(text = { Text("Folders in the gallery", fontSize = 13.sp) }, leadingIcon = { Icon(Icons.Default.PhotoLibrary, null) },
                onClick = { moreMenu = false; galleryFolders = true })
              androidx.compose.material3.DropdownMenuItem(text = { Text("Open on a laptop", fontSize = 13.sp) }, leadingIcon = { Icon(Icons.Default.Laptop, null) },
                onClick = { moreMenu = false; laptop = true })
              androidx.compose.material3.DropdownMenuItem(text = { Text("Tidy Downloads", fontSize = 13.sp) }, leadingIcon = { Icon(Icons.Default.CleaningServices, null) },
                onClick = { moreMenu = false; tidy = true })
            }
          }
        }
      }
      if (LocalCleanUi.current) CleanBackBar("All files", onBack, actions) else TopAppBar(
        title = { Text("All files", fontWeight = FontWeight.Bold) },
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
        actions = actions
      )
    },
    bottomBar = {
      if (picked.isNotEmpty()) Surface(tonalElevation = 6.dp, color = MaterialTheme.colorScheme.primaryContainer) {
        Row(
          Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text("${picked.size} selected · ${Formatters.size(picked.sumOf { it.item.fileSizeBytes })}", fontSize = 12.sp, fontWeight = FontWeight.Bold,
            maxLines = 2, modifier = Modifier.widthIn(max = 120.dp))
          Spacer(Modifier.weight(1f))
          // Actions scroll sideways on narrow phones instead of squeezing.
          Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
          if (picked.all { it.format == "PDF" } && picked.size <= 20) {
            TextButton(onClick = { shrinkPdfs = picked.map { it.item } }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
              Text("Smaller", fontSize = 11.sp, maxLines = 1, softWrap = false)
            }
          }
          if (picked.all { it.type == AllFiles.Type.PHOTO || it.type == AllFiles.Type.VIDEO }) {
            TextButton(onClick = { onHide(picked.map { it.item }); selected = emptySet() }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
              Text("Hide", fontSize = 11.sp, maxLines = 1, softWrap = false)
            }
          }
          TextButton(onClick = { shareFiles(context, picked.map { it.item }) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
            Text("Share", fontSize = 11.sp, maxLines = 1, softWrap = false)
          }
          picked.singleOrNull()?.item?.takeIf { com.storiq.app.data.TextReader.canRead(it) || com.storiq.app.data.VoiceText.canRead(it) }?.let { one ->
            TextButton(onClick = { textOf = one }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
              Text("Text", fontSize = 11.sp, maxLines = 1, softWrap = false)
            }
          }
          TextButton(onClick = { wifiSend = picked.map { it.item } }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
            Text("Send", fontSize = 11.sp, maxLines = 1, softWrap = false)
          }
          Button(onClick = { confirm = true }, shape = RoundedCornerShape(8.dp), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
            Text("Delete", fontSize = 11.sp, maxLines = 1, softWrap = false)
          }
          }
        }
      }
    }
  ) { pad ->
    Column(Modifier.fillMaxSize().padding(pad)) {
      val list = entries
      if (list == null) {
        Box(Modifier.fillMaxWidth().height(240.dp), contentAlignment = Alignment.Center) {
          Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(Modifier.size(28.dp))
            Spacer(Modifier.height(8.dp))
            Text("Reading every file on the phone…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
        return@Column
      }
      Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.material3.OutlinedTextField(
          value = query, onValueChange = { query = it; selected = emptySet() }, singleLine = true,
          placeholder = { Text(if (words) "Name or words inside" else "Search by name", fontSize = 12.sp) },
          textStyle = MaterialTheme.typography.bodySmall,
          leadingIcon = { Icon(Icons.Default.Search, null, Modifier.size(18.dp)) },
          trailingIcon = if (query.isNotEmpty()) ({ IconButton(onClick = { query = "" }) { Icon(Icons.Default.Close, contentDescription = "Clear", modifier = Modifier.size(18.dp)) } }) else null,
          modifier = Modifier.weight(1f).heightIn(min = 48.dp)
        )
        Spacer(Modifier.width(6.dp))
        SmallChip("Words inside", Icons.Default.TextSnippet, selected = words) { words = !words }
      }
      if (words) Text(
        reading?.let { (d, t) -> "Reading the words in PDFs, notes and photos with text… $d of $t (once; kept on the phone)" }
          ?: "Searches the words in PDFs (first pages), text files and photos with writing, read on your phone.",
        fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 18.dp)
      )
      if (!searching) ScrollableTabRow(selectedTabIndex = tab, edgePadding = 12.dp) {
        types.forEachIndexed { i, t ->
          val n = list.count { it.type == t }
          Tab(selected = tab == i, onClick = { tab = i; selected = emptySet() }, text = { Text("${t.title} ${"%,d".format(n)}", fontSize = 12.sp) })
        }
      }
      Text(
        (if (searching) "${"%,d".format(inType.size)} found" else "${"%,d".format(inType.size)} ${type.title.lowercase()}") +
          " · ${Formatters.size(inType.sumOf { it.item.fileSizeBytes })}",
        fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 8.dp)
      )
      if (!allFilesAccess && (type == AllFiles.Type.DOCUMENT || type == AllFiles.Type.ARCHIVE || type == AllFiles.Type.OTHER)) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
          Text("Android shows other apps' documents only with All files access.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
          TextButton(onClick = onRequestAllFilesAccess) { Text("Allow", fontSize = 11.sp, maxLines = 1, softWrap = false) }
        }
      }
      // Checks
      Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Check.entries.forEach { c ->
          val n = inType.count {
            when (c) { Check.NEW -> it.isNew(now); Check.DUPLICATE -> it.isDuplicate; Check.LARGE -> it.isLarge(); Check.OLD -> it.isOld(now) }
          }
          val icon = when (c) { Check.NEW -> Icons.Default.FiberNew; Check.DUPLICATE -> Icons.Default.ContentCopy; Check.LARGE -> Icons.Default.Storage; Check.OLD -> Icons.Default.History }
          SmallChip("${c.label} $n", icon, selected = check == c) { check = if (check == c) null else c; selected = emptySet() }
        }
      }
      // Formats
      if (formats.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        formats.forEach { (f, v) ->
          SmallChip("$f ${v.first} · ${Formatters.size(v.second)}", Icons.AutoMirrored.Filled.InsertDriveFile, selected = format == f) { format = if (format == f) null else f }
        }
      }
      // What photos show (from the AI the scan already ran)
      if (subjects.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        subjects.forEach { (s, n) ->
          val icon = when (s) {
            "People" -> Icons.Default.Face; "Pets" -> Icons.Default.Pets; "Food" -> Icons.Default.Restaurant
            "Vehicles" -> Icons.Default.DirectionsCar; "Nature" -> Icons.Default.Landscape; else -> Icons.Default.LocationCity
          }
          SmallChip("$s $n", icon, selected = subject == s) { subject = if (subject == s) null else s }
        }
      }
      // Sources
      if (sources.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        sources.take(20).forEach { (s, n) ->
          SmallChip("$s $n", Icons.Default.FolderZip, selected = source == s) { source = if (source == s) null else s }
        }
      }
      Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
          "${"%,d".format(shown.size)} shown · ${Formatters.size(shown.sumOf { it.item.fileSizeBytes })} · ${if (newestFirst) "newest first" else "biggest first"}",
          fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f)
        )
        // A folder or app picked: send everything in it in one go.
        if (source != null && shown.isNotEmpty()) TextButton(onClick = { wifiSend = shown.map { it.item } }) { Text("Send all", fontSize = 11.sp, maxLines = 1, softWrap = false) }
        if (shown.isNotEmpty()) TextButton(onClick = {
          val ids = shown.map { it.item.id }.toSet()
          selected = if (ids.all { it in selected }) selected - ids else selected + ids
        }) { Text(if (shown.all { it.item.id in selected }) "Select none" else "Select all", fontSize = 11.sp) }
      }
      LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 12.dp)) {
        items(shown, key = { it.item.id }) { e ->
          val sel = e.item.id in selected
          Row(
            Modifier.fillMaxWidth()
              .combinedClickable(
                onClick = { if (selected.isNotEmpty()) selected = if (sel) selected - e.item.id else selected + e.item.id else openWith(context, e.item) },
                onLongClick = { selected = if (sel) selected - e.item.id else selected + e.item.id }
              )
              .padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
              when (e.type) {
                AllFiles.Type.PHOTO, AllFiles.Type.VIDEO -> FileThumbnail(e.item, Modifier.fillMaxSize())
                else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                  Icon(
                    when (e.type) {
                      AllFiles.Type.AUDIO -> Icons.Default.MusicNote
                      AllFiles.Type.DOCUMENT -> Icons.Default.Description
                      AllFiles.Type.ARCHIVE -> if (e.format.startsWith("APK") || e.format == "XAPK") Icons.Default.Android else Icons.Default.FolderZip
                      else -> Icons.AutoMirrored.Filled.InsertDriveFile
                    },
                    contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp)
                  )
                  Text(e.format.take(5), fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
              }
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
              Text(e.item.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
              Text(
                "${e.item.fileSize} · ${e.item.date} · ${e.source}",
                fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
              )
              if (e.isDuplicate) Text(e.duplicateOf, fontSize = 10.sp, color = MaterialTheme.colorScheme.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(
              if (sel) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
              contentDescription = if (sel) "Selected" else "Not selected",
              tint = if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
              modifier = Modifier.size(22.dp).combinedClickable(onClick = { selected = if (sel) selected - e.item.id else selected + e.item.id })
            )
          }
        }
        if (shown.isEmpty()) item {
          Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
            Text("Nothing here.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
      }
    }
  }

  if (confirm) AlertDialog(
    onDismissRequest = { confirm = false },
    title = { Text("Delete ${picked.size} files?", fontSize = 15.sp, fontWeight = FontWeight.Bold) },
    text = {
      Text(
        "${Formatters.size(picked.sumOf { it.item.fileSizeBytes })} selected." +
          (if (picked.any { it.item.source == com.storiq.app.data.FileSource.FILE_SYSTEM }) " Documents and other files go to Recently deleted (top right) for ${com.storiq.app.data.RecycleBin.KEEP_DAYS} days, so you can put them back." else ""),
        fontSize = 13.sp
      )
    },
    confirmButton = { TextButton(onClick = { confirm = false; onDelete(picked.map { it.item }); selected = emptySet() }) { Text("Delete", maxLines = 1, softWrap = false) } },
    dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel", maxLines = 1, softWrap = false) } }
  )
}


/** Makes smaller copies of big PDFs one by one, then offers to delete the originals. */
@Composable
internal fun PdfShrinkDialog(files: List<FileItem>, onDeleteOriginals: (List<FileItem>) -> Unit, onDismiss: () -> Unit) {
  val context = LocalContext.current
  var status by remember { mutableStateOf("Starting…") }
  var results by remember { mutableStateOf<List<Pair<FileItem, com.storiq.app.data.PdfShrink.Result?>>?>(null) }
  LaunchedEffect(files) {
    results = withContext(Dispatchers.IO) {
      files.mapIndexed { i, f ->
        f to com.storiq.app.data.PdfShrink.shrink(context, f) { p, n -> status = "${i + 1} of ${files.size}: page ${p + 1} of $n" }
      }
    }
  }
  val r = results
  val made = r.orEmpty().filter { it.second?.uri != null }
  AlertDialog(
    onDismissRequest = { if (r != null) onDismiss() },
    title = { Text(if (r == null) "Making smaller copies" else if (made.isEmpty()) "Already small" else "Smaller copies saved", fontSize = 15.sp, fontWeight = FontWeight.Bold) },
    text = {
      Column {
        if (r == null) {
          LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 8.dp))
          Text(status, fontSize = 13.sp)
        } else {
          if (made.isNotEmpty()) Text(
            "Saved ${Formatters.size(made.sumOf { it.second!!.saved })} in Documents/StorIQ. Pages are pictures in the copy, so its text can't be selected. Check a copy, then delete the originals.",
            fontSize = 13.sp, modifier = Modifier.padding(bottom = 8.dp)
          )
          r.forEach { (f, res) ->
            Text(f.title, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
              when {
                res == null -> "Couldn't read it (locked or damaged)"
                res.uri == null -> "Already small: a copy wouldn't save much"
                else -> "${Formatters.size(res.before)} → ${Formatters.size(res.after)}"
              },
              fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 4.dp)
            )
          }
        }
      }
    },
    confirmButton = {
      if (r != null && made.isNotEmpty()) TextButton(onClick = { onDeleteOriginals(made.map { it.first }); onDismiss() }) {
        Text("Delete originals", fontSize = 13.sp, maxLines = 1, softWrap = false)
      } else if (r != null) TextButton(onClick = onDismiss) { Text("OK", fontSize = 13.sp, maxLines = 1, softWrap = false) }
    },
    dismissButton = {
      if (r != null && made.isNotEmpty()) TextButton(onClick = onDismiss) { Text("Keep both", fontSize = 13.sp, maxLines = 1, softWrap = false) }
    }
  )
}

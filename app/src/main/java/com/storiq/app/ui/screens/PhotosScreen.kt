package com.storiq.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import com.storiq.app.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.ui.layout.ContentScale
import coil.compose.SubcomposeAsyncImage
import com.storiq.app.data.FileCategory
import com.storiq.app.data.FileItem
import com.storiq.app.data.Formatters

@Composable
fun PhotosScreen(
  files: List<FileItem>,
  initialCategory: FileCategory = FileCategory.DUPLICATE,
  allFilesAccess: Boolean = false,
  onRequestAllFilesAccess: () -> Unit = {},
  onToggleSelection: (String) -> Unit,
  onSelectAll: (FileCategory, Boolean) -> Unit = { _, _ -> },
  onSelectWhatsAppBucket: (com.storiq.app.data.WhatsAppBucket, Boolean) -> Unit = { _, _ -> },
  waSorting: Pair<Int, Int>? = null,
  keptTopics: Set<String> = emptySet(),
  clearedTopics: Map<String, Int> = emptyMap(),
  onKeepTopic: (String, Boolean) -> Unit = { _, _ -> },
  onOpenSearch: (() -> Unit)? = null,
  /** Joins selected document photos into one PDF. */
  onMakePdf: ((List<FileItem>) -> Unit)? = null,
  /** One PDF per month of the selected document photos. */
  onMakePdfByMonth: ((List<FileItem>) -> Unit)? = null,
  /** Saves levelled copies of the selected tilted photos. */
  onStraighten: ((List<FileItem>) -> Unit)? = null,
  /** Moves selected photos and videos into the private vault. */
  onHide: ((List<FileItem>) -> Unit)? = null,
  /** "Not blurry" and the like: kept, and the check learns. */
  onFine: ((List<FileItem>) -> Unit)? = null,
  onOpenVault: (() -> Unit)? = null,
  /** Review these files one at a time, swiping to delete or keep. */
  onSwipe: ((String, List<FileItem>) -> Unit)? = null,
  /** Screenshots: save their words as a note, then delete them. */
  onSaveWords: ((List<FileItem>) -> Unit)? = null,
  /** Similar shots: join them into one collage. */
  onCollage: ((List<FileItem>) -> Unit)? = null,
  onNavigateToCleanup: () -> Unit
) {
  val categories = listOf(
    "Duplicates" to FileCategory.DUPLICATE,
    "Similar" to FileCategory.SIMILAR,
    "Blurry" to FileCategory.BLURRY,
    "Screenshots" to FileCategory.SCREENSHOT,
    "One-time" to FileCategory.ONE_TIME_SHOT,
    "ID cards" to FileCategory.ID_PHOTO,
    "Old tickets" to FileCategory.EXPIRED_TICKET,
    "Dark" to FileCategory.DARK_PHOTO,
    "Overexposed" to FileCategory.OVEREXPOSED,
    "Low-res" to FileCategory.LOW_RES,
    "Finger" to FileCategory.FINGER_PHOTO,
    "Hazy" to FileCategory.HAZY_PHOTO,
    "Grainy" to FileCategory.GRAINY_PHOTO,
    "Tilted" to FileCategory.TILTED_PHOTO,
    "Eyes closed" to FileCategory.EYES_CLOSED,
    "Screens" to FileCategory.SCREEN_PHOTO,
    "Floor & ceiling" to FileCategory.FLOOR_SHOT,
    "Smaller copies" to FileCategory.RESIZED_COPY,
    "Edited copies" to FileCategory.EDITED_COPY,
    "Documents" to FileCategory.DOCUMENT_PHOTO,
    "Memes" to FileCategory.MEME_TEXT,
    "Forwards" to FileCategory.PRODUCT_PHOTO,
    "WhatsApp" to FileCategory.WHATSAPP_MEDIA,
    "Other apps" to FileCategory.OTHER_APPS_MEDIA,
    "Downloads" to FileCategory.DOWNLOADS_CACHE,
    "Large old files" to FileCategory.LARGE_OLD_FILE,
    "Hidden app media" to FileCategory.HIDDEN_APP_MEDIA,
    "Thumbnail cache" to FileCategory.THUMB_CACHE,
    "Empty folders" to FileCategory.EMPTY_FOLDER,
    "Chat backups" to FileCategory.OLD_CHAT_BACKUP,
    "Leftover folders" to FileCategory.APP_LEFTOVER,
    "Broken files" to FileCategory.BROKEN_FILE,
    "RAW copies" to FileCategory.RAW_PAIR,
    "Made by StorIQ" to FileCategory.STORIQ_OUTPUT
  )
  var selectedTab by remember(initialCategory) {
    mutableStateOf(categories.indexOfFirst { it.second == initialCategory }.coerceAtLeast(0))
  }

  val activeCategory = categories[selectedTab].second
  // Inside the WhatsApp tab, chips narrow the list to one junk bucket (null = all WhatsApp media).
  var waBucket by remember { mutableStateOf<com.storiq.app.data.WhatsAppBucket?>(null) }
  val bucketActive = activeCategory == FileCategory.WHATSAPP_MEDIA && waBucket != null
  // Storage filter (Phone / SD card / USB): shown only when files come from more than one place.
  val storages = files.map { it.storage }.filter { it.isNotBlank() }.distinct().sorted()
  var storageFilter by remember { mutableStateOf<String?>(null) }
  if (storageFilter != null && storageFilter !in storages) storageFilter = null
  // Forwards (and WhatsApp's forwards bucket): chips narrow the list to one topic or to sellers' catalogues.
  val topicsShown = activeCategory == FileCategory.PRODUCT_PHOTO || activeCategory == FileCategory.OTHER_APPS_MEDIA ||
    (bucketActive && waBucket == com.storiq.app.data.WhatsAppBucket.PRODUCTS)
  var topicFilter by remember(activeCategory, waBucket) { mutableStateOf<String?>(null) }
  // "Came from" filter (Camera, WhatsApp, Screenshot…). Not in the WhatsApp tab: its own chips already split it.
  val originShown = activeCategory != FileCategory.WHATSAPP_MEDIA
  var originFilter by remember(activeCategory) { mutableStateOf<String?>(null) }
  // Screenshots: which app they were taken in (from the file name).
  val shotsByApp = activeCategory == FileCategory.SCREENSHOT || activeCategory == FileCategory.ONE_TIME_SHOT
  var shotApp by remember(activeCategory) { mutableStateOf<String?>(null) }
  val shotContext = androidx.compose.ui.platform.LocalContext.current
  val inSource = files.filter {
    it.category == activeCategory && (!bucketActive || it.bucket == waBucket) && (storageFilter == null || it.storage == storageFilter)
  }
  if (originFilter != null && inSource.none { it.origin == originFilter }) originFilter = null
  val filteredFiles = inSource.filter {
    (!shotsByApp || shotApp == null || (com.storiq.app.data.ScreenshotApps.appOf(shotContext, it.title) ?: OTHER_APP) == shotApp) &&
    (!originShown || originFilter == null || it.origin == originFilter) &&
      (!topicsShown || topicFilter == null || when (topicFilter) {
        SELLER_CHIP -> it.seller.isNotEmpty()
        REPEAT_CHIP -> it.repeats > 0
        else -> it.topic == topicFilter
      })
  }
  val selectedCount = files.count { it.isSelected }
  val selectedBytes = files.filter { it.isSelected }.sumOf { it.fileSizeBytes }
  val selectable = filteredFiles.filter { !it.isOriginal }
  val allSelected = selectable.isNotEmpty() && selectable.all { it.isSelected }

  var previewFile by remember { mutableStateOf<FileItem?>(null) }
  val clean = LocalCleanUi.current
  val currentPreviewFile = files.find { it.id == previewFile?.id } ?: previewFile

  Box(modifier = Modifier.fillMaxSize()) {
    Column(modifier = Modifier.fillMaxSize()) {
      // Header Bar
      if (clean) CleanTitleBar("Photos") {
        if (onSwipe != null && selectable.isNotEmpty()) IconButton(onClick = { onSwipe(categories[selectedTab].first, selectable) }) {
          Icon(Icons.Default.Swipe, contentDescription = "Swipe to review")
        }
        if (onOpenVault != null) IconButton(onClick = onOpenVault) {
          Icon(Icons.Default.Lock, contentDescription = "Private vault")
        }
        if (onOpenSearch != null) IconButton(onClick = onOpenSearch) {
          Icon(Icons.Default.ImageSearch, contentDescription = "Search photos by words")
        }
      } else Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text("Photos Cleanup", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Row(verticalAlignment = Alignment.CenterVertically) {
          if (selectedCount > 0) {
            Badge(
              containerColor = MaterialTheme.colorScheme.primaryContainer,
              contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            ) {
              Text("$selectedCount selected", modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp), fontSize = 11.sp)
            }
          }
          if (onSwipe != null && selectable.isNotEmpty()) {
            IconButton(onClick = { onSwipe(categories[selectedTab].first, selectable) }, modifier = Modifier.size(36.dp)) {
              Icon(Icons.Default.Swipe, contentDescription = "Swipe to review", modifier = Modifier.size(20.dp))
            }
          }
          if (onOpenVault != null) {
            IconButton(onClick = onOpenVault, modifier = Modifier.size(36.dp)) {
              Icon(Icons.Default.Lock, contentDescription = "Private vault", modifier = Modifier.size(20.dp))
            }
          }
          if (onOpenSearch != null) {
            IconButton(onClick = onOpenSearch, modifier = Modifier.size(36.dp)) {
              Icon(Icons.Default.ImageSearch, contentDescription = "Search photos by words", modifier = Modifier.size(22.dp))
            }
          }
        }
      }

      // Tabs
      if (clean) SlimTabs(
        categories.map { it.first }, selectedTab, { selectedTab = it },
        counts = categories.map { (_, c) -> files.count { it.category == c } }
      ) else ScrollableTabRow(
        selectedTabIndex = selectedTab,
        edgePadding = 12.dp,
        modifier = Modifier.fillMaxWidth()
      ) {
        categories.forEachIndexed { index, (title, _) ->
          Tab(
            selected = selectedTab == index,
            onClick = { selectedTab = index },
            text = {
              val n = files.count { it.category == categories[index].second }
              Text(if (n > 0) "$title ($n)" else title, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
            }
          )
        }
      }

      LazyColumn(
        modifier = Modifier
          .fillMaxWidth()
          .weight(1f)
          .padding(horizontal = if (clean) 0.dp else 10.dp, vertical = if (clean) 2.dp else 6.dp),
        verticalArrangement = Arrangement.spacedBy(if (clean) 0.dp else 8.dp)
      ) {
        if (activeCategory == FileCategory.EMPTY_FOLDER && !allFilesAccess) {
          item { Padded {
            AccessBanner(
              title = "Empty folders needs All files access",
              body = "To find folders left empty by removed apps and old downloads, Android requires \"All files access\".",
              action = "Enable",
              onClick = onRequestAllFilesAccess
            )
          } }
        }
        if (activeCategory == FileCategory.LARGE_OLD_FILE && !allFilesAccess) {
          item { Padded {
            AccessBanner(
              title = "Large old files needs All files access",
              body = "To find big backups, archives and documents you haven't touched in 6 months, Android requires \"All files access\".",
              action = "Enable",
              onClick = onRequestAllFilesAccess
            )
          } }
        }
        if (activeCategory == FileCategory.DOWNLOADS_CACHE && !allFilesAccess) {
          item { Padded {
            AccessBanner(
              title = "Downloads scanning is off",
              body = "Android only lets cleaners see APKs and archives in Downloads with \"All files access\". Enable it to find leftover installers.",
              action = "Enable",
              onClick = onRequestAllFilesAccess
            )
          } }
        }
        // Clean layout: storage, WhatsApp groups and topics are small dropdowns in one row.
        if (clean && (storages.size > 1 || activeCategory == FileCategory.WHATSAPP_MEDIA || topicsShown)) {
          if (activeCategory == FileCategory.WHATSAPP_MEDIA && waSorting != null) item { Padded { SortingNote(waSorting) } }
          item {
            FilterRow {
              if (storages.size > 1) {
                val inTab = files.filter { it.category == activeCategory }
                MenuDropdown(storageFilter ?: "All storage", storageFilter != null, "Choose storage") { close ->
                  ChoiceItem("All storage (${inTab.size})", storageFilter == null) { close(); storageFilter = null }
                  storages.forEach { st -> ChoiceItem("$st (${inTab.count { it.storage == st }})", storageFilter == st) { close(); storageFilter = st } }
                }
              }
              if (activeCategory == FileCategory.WHATSAPP_MEDIA) WhatsAppBucketDropdown(files, waBucket) { waBucket = it }
              if (topicsShown) {
                val inScope = inSource.filter { originFilter == null || it.origin == originFilter }
                TopicDropdown(inScope, topicFilter, keptTopics, clearedTopics, onKeep = { t, keep ->
                  onKeepTopic(t, keep)
                  if (keep) topicFilter = null
                }) { topicFilter = it }
              }
            }
          }
        }
        if (storages.size > 1 && !clean) {
          item { Padded {
            val inTab = files.filter { it.category == activeCategory }
            Row(
              modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
              horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              FilterChip(selected = storageFilter == null, onClick = { storageFilter = null },
                label = { Text("All storage (${inTab.size})", fontSize = 11.sp) })
              storages.forEach { s ->
                FilterChip(selected = storageFilter == s, onClick = { storageFilter = s },
                  label = { Text("$s (${inTab.count { it.storage == s }})", fontSize = 11.sp) })
              }
            }
          } }
        }
        if (activeCategory in setOf(FileCategory.DOCUMENT_PHOTO, FileCategory.MEME_TEXT, FileCategory.PRODUCT_PHOTO) || (activeCategory == FileCategory.SCREENSHOT && waSorting != null)) {
          item { Padded {
            Text(
              (waSorting?.let { (d, t) -> "Sorting photos on your phone… $d / $t. More appear as it goes. " } ?: "") +
                "Found on your phone by on-device AI across all storage. Photos with people are never included; nothing is selected for you.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              fontSize = if (clean) 11.sp else MaterialTheme.typography.bodySmall.fontSize,
              modifier = Modifier.padding(horizontal = 4.dp)
            )
          } }
        }
        if (activeCategory == FileCategory.TILTED_PHOTO || activeCategory == FileCategory.GRAINY_PHOTO) {
          item { Padded {
            Text(
              if (activeCategory == FileCategory.TILTED_PHOTO)
                "Camera photos whose horizon or walls lean. Select and tap Straighten to save a levelled copy in Pictures/StorIQ; the original stays."
              else "Dark camera photos full of grain, measured on your phone. Keep the ones that matter; nothing is selected for you.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              fontSize = if (clean) 11.sp else MaterialTheme.typography.bodySmall.fontSize,
              modifier = Modifier.padding(horizontal = 4.dp)
            )
          } }
        }
        if (activeCategory == FileCategory.ID_PHOTO || activeCategory == FileCategory.EXPIRED_TICKET) {
          item { Padded {
            Text(
              if (activeCategory == FileCategory.ID_PHOTO)
                "Read on your phone by on-device AI: photos showing an Aadhaar or PAN number, passport, licence, voter ID or bank card. " +
                  "Anyone who opens your gallery can see them: select and tap Hide to move them into the private vault."
              else "Tickets and passes whose travel or event date has passed, read on your phone. Nothing is selected for you.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              fontSize = if (clean) 11.sp else MaterialTheme.typography.bodySmall.fontSize,
              modifier = Modifier.padding(horizontal = 4.dp)
            )
          } }
        }
        // Clean layout: sources are a dropdown in the count line.
        if (originShown && !clean) {
          item { OriginChips(inSource, originFilter) { originFilter = it } }
        }
        if (shotsByApp) {
          item {
            val apps = remember(inSource) {
              inSource.groupBy { com.storiq.app.data.ScreenshotApps.appOf(shotContext, it.title) ?: OTHER_APP }
                .map { (app, l) -> Triple(app, l.size, l.sumOf { it.fileSizeBytes }) }.sortedByDescending { it.second }
            }
            if (apps.size > 1 || apps.firstOrNull()?.first != OTHER_APP) Row(
              Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
              horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              apps.forEach { (app, n, _) ->
                SmallChip("$app $n", Icons.Default.Apps, selected = shotApp == app) { shotApp = if (shotApp == app) null else app }
              }
            }
          }
        }
        if (activeCategory == FileCategory.WHATSAPP_MEDIA && !clean) {
          item { Padded { WhatsAppBucketChips(files = files, selected = waBucket, sorting = waSorting, onSelect = { waBucket = it }) } }
        }
        if (topicsShown && !clean) {
          item { Padded {
            val inScope = inSource.filter { originFilter == null || it.origin == originFilter }
            TopicChips(inScope, topicFilter, keptTopics, clearedTopics, onKeep = { t, keep ->
              onKeepTopic(t, keep)
              if (keep) topicFilter = null
            }) { topicFilter = it }
          } }
        }
        if (filteredFiles.isEmpty()) {
          item {
            Box(
              modifier = Modifier
                .fillMaxWidth()
                .height(200.dp),
              contentAlignment = Alignment.Center
            ) {
              Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                  Icons.Default.CheckCircle,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.size(48.dp)
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text("No items found in this category!", style = MaterialTheme.typography.titleSmall)
                Text("Your storage is clean here.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
            }
          }
        } else {
          val selectAll: (Boolean) -> Unit = { on ->
            when {
              // A topic, source or storage chip is on: tick (or untick) just the photos shown.
              (topicsShown && topicFilter != null) || originFilter != null || storageFilter != null || (shotsByApp && shotApp != null) -> selectable.filter { it.isSelected != on }.forEach { onToggleSelection(it.id) }
              bucketActive -> onSelectWhatsAppBucket(waBucket!!, on)
              else -> onSelectAll(activeCategory, on)
            }
          }
          val hint = when {
            bucketActive -> waBucket!!.hint
            clean && activeCategory == FileCategory.WHATSAPP_MEDIA -> files.filter { it.category == FileCategory.WHATSAPP_MEDIA && it.bucket != null }
              .takeIf { it.isNotEmpty() }
              ?.let { "${it.size} likely-junk files · ${Formatters.size(it.sumOf { f -> f.fileSizeBytes })}. Photos with people and documents are never included." }
              ?: activeCategory.selectAllHint
            else -> activeCategory.selectAllHint
          }
          item {
            if (clean) ListCountRow(
              text = "${"%,d".format(filteredFiles.size)} ${if (filteredFiles.all { it.isImage }) "photos" else "files"} · ${Formatters.size(filteredFiles.sumOf { it.fileSizeBytes })}",
              allSelected = allSelected, onSelectAll = selectAll,
              hint = hint.takeIf { it != FileCategory.LARGE_OLD_FILE.selectAllHint },
              extra = { if (originShown) SourceDropdown(inSource, originFilter) { originFilter = it } }
            ) else SelectAllRow(label = hint, allSelected = allSelected, onSelectAll = selectAll)
          }

          items(filteredFiles, key = { it.id }) { file ->
            PhotoFileCard(
              file = file,
              onToggle = { onToggleSelection(file.id) },
              onPreview = { previewFile = file }
            )
          }
        }

        item {
          Spacer(modifier = Modifier.height(if (selectedCount > 0) 56.dp else 8.dp))
        }
      }
    }

    var sendList by remember { mutableStateOf<List<FileItem>?>(null) }
    sendList?.let { SendFilesSheet(it, onClose = { sendList = null }) }
    // Clean Action Bar at bottom if selected
    if (selectedCount > 0) {
      Surface(
        tonalElevation = 6.dp,
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier
          .align(Alignment.BottomCenter)
          .fillMaxWidth()
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(
            text = "$selectedCount selected · ${Formatters.size(selectedBytes)}",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            maxLines = 2,
            modifier = Modifier.widthIn(max = 110.dp)
          )
          Spacer(Modifier.weight(1f))
          // Actions scroll sideways on narrow phones instead of squeezing the count.
          Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
          val picked = files.filter { it.isSelected }
          val docs = picked.filter { it.isImage && it.category == FileCategory.DOCUMENT_PHOTO }
          if (onMakePdf != null && activeCategory == FileCategory.DOCUMENT_PHOTO && docs.isNotEmpty()) {
            TextButton(onClick = { onMakePdf(docs) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
              Text("PDF", fontSize = 11.sp, maxLines = 1, softWrap = false)
            }
            // Bills from several months: one PDF per month.
            val monthFmt = remember { java.text.SimpleDateFormat("yyyyMM", java.util.Locale.US) }
            if (onMakePdfByMonth != null && docs.map { monthFmt.format(java.util.Date(it.dateMillis)) }.distinct().size > 1) {
              TextButton(onClick = { onMakePdfByMonth(docs) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                Text("By month", fontSize = 11.sp, maxLines = 1, softWrap = false)
              }
            }
          }
          val shots = picked.filter { it.isImage && (it.category == FileCategory.SCREENSHOT || it.category == FileCategory.ONE_TIME_SHOT) }
          if (onSaveWords != null && shots.isNotEmpty() && (activeCategory == FileCategory.SCREENSHOT || activeCategory == FileCategory.ONE_TIME_SHOT)) {
            TextButton(onClick = { onSaveWords(shots) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
              Text("Keep words", fontSize = 11.sp, maxLines = 1, softWrap = false)
            }
          }
          val alike = picked.filter { it.isImage && (it.category == FileCategory.SIMILAR || it.category == FileCategory.DUPLICATE) }
          if (onCollage != null && alike.size in 2..9 && (activeCategory == FileCategory.SIMILAR || activeCategory == FileCategory.DUPLICATE)) {
            TextButton(onClick = { onCollage(alike) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
              Text("Collage", fontSize = 11.sp, maxLines = 1, softWrap = false)
            }
          }
          val tilted = picked.filter { it.isImage && it.category == FileCategory.TILTED_PHOTO }
          if (onStraighten != null && activeCategory == FileCategory.TILTED_PHOTO && tilted.isNotEmpty()) {
            TextButton(onClick = { onStraighten(tilted) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
              Text("Straighten", fontSize = 11.sp, maxLines = 1, softWrap = false)
            }
          }
          com.storiq.app.data.PhotoTuning.Check.of(activeCategory)?.let { check ->
            val these = picked.filter { it.category == activeCategory }
            if (onFine != null && these.isNotEmpty()) TextButton(onClick = { onFine(these) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
              Text("Not ${check.label}", fontSize = 11.sp)
            }
          }
          val media = picked.filter { it.isImage || it.isVideo }
          if (onHide != null && media.isNotEmpty()) {
            TextButton(onClick = { onHide(media) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
              Text("Hide", fontSize = 11.sp, maxLines = 1, softWrap = false)
            }
          }
          TextButton(onClick = { sendList = files.filter { it.isSelected } }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
            Text("Send", fontSize = 11.sp, maxLines = 1, softWrap = false)
          }
          Button(
            onClick = onNavigateToCleanup,
            shape = RoundedCornerShape(8.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            modifier = Modifier.testTag("photos_clean_btn")
          ) {
            Text("Clean Selected", fontSize = 11.sp, maxLines = 1, softWrap = false)
          }
          }
        }
      }
    }

    // Fullscreen Preview Modal
    if (previewFile != null && currentPreviewFile != null) {
      PhotoFullscreenPreview(
        currentFile = currentPreviewFile,
        allFiles = filteredFiles,
        onToggleSelection = onToggleSelection,
        onDismiss = { previewFile = null }
      )
    }
  }
}

val MaterialMatrixColorPrimaryContainer: Color
  @Composable get() = MaterialTheme.colorScheme.primaryContainer

@Composable
fun PhotoFileCard(
  file: FileItem,
  onToggle: () -> Unit,
  onPreview: () -> Unit
) {
  if (LocalCleanUi.current) {
    CleanFileRow(
      file, onOpen = onPreview, onToggle = onToggle, subtitle = fileLine(file),
      detail = listOfNotNull(
        file.resolution.ifBlank { null },
        file.groupTag.ifBlank { null }?.let {
          it + (if (file.category == FileCategory.OTHER_APPS_MEDIA && file.topic.isNotEmpty()) " · ${file.topic}" else "") +
            (if (file.repeats > 0 && file.bucket != com.storiq.app.data.WhatsAppBucket.REPEATS) " · came ${file.repeats} times" else "")
        },
        if (file.confidenceScore < 1.0f) "Blur ${(file.confidenceScore * 100).toInt()}%" else null
      ).joinToString(" · "),
      detailColor = MaterialTheme.colorScheme.secondary
    ) {
      if (file.isOriginal) Surface(color = MaterialTheme.colorScheme.primary, shape = RoundedCornerShape(bottomEnd = 6.dp), modifier = Modifier.align(Alignment.TopStart)) {
        Text("KEEP", fontSize = 7.sp, color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp))
      }
    }
    return
  }
  Card(
    shape = RoundedCornerShape(12.dp),
    colors = CardDefaults.cardColors(
      containerColor = if (file.isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
      else MaterialTheme.colorScheme.surface
    ),
    border = if (file.isSelected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onPreview)
      .testTag("file_card_${file.id}")
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(10.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      Box(
        modifier = Modifier
          .size(56.dp)
          .clip(RoundedCornerShape(8.dp))
          .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
      ) {
        FileThumbnail(file = file, modifier = Modifier.fillMaxSize())
        if (file.isOriginal) {
          Surface(
            color = MaterialTheme.colorScheme.primary,
            shape = RoundedCornerShape(bottomEnd = 6.dp),
            modifier = Modifier.align(Alignment.TopStart)
          ) {
            Text(
              text = "KEEP",
              style = MaterialTheme.typography.labelSmall,
              fontSize = 7.sp,
              color = MaterialTheme.colorScheme.onPrimary,
              modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp)
            )
          }
        }
        Surface(
          color = Color.Black.copy(alpha = 0.6f),
          shape = RoundedCornerShape(topStart = 6.dp),
          modifier = Modifier.align(Alignment.BottomEnd)
        ) {
          Icon(
            Icons.Default.ZoomIn,
            contentDescription = "Tap to preview",
            tint = Color.White,
            modifier = Modifier
              .size(14.dp)
              .padding(1.dp)
          )
        }
      }

      Spacer(modifier = Modifier.width(10.dp))

      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = file.title,
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.Bold,
          fontSize = 12.sp,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(1.dp))
        Text(
          text = fileLine(file),
          style = MaterialTheme.typography.bodySmall,
          fontSize = 10.sp,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
          Surface(
            shape = RoundedCornerShape(4.dp),
            color = MaterialTheme.colorScheme.surfaceVariant
          ) {
            Text(
              text = file.resolution,
              style = MaterialTheme.typography.labelSmall,
              fontSize = 9.sp,
              modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
          if (file.groupTag.isNotEmpty()) {
            Spacer(modifier = Modifier.width(6.dp))
            Text(
              text = file.groupTag +
                (if (file.category == FileCategory.OTHER_APPS_MEDIA && file.topic.isNotEmpty()) " · ${file.topic}" else "") +
                (if (file.repeats > 0 && file.bucket != com.storiq.app.data.WhatsAppBucket.REPEATS) " · came ${file.repeats} times" else ""),
              maxLines = 1,
              overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
              style = MaterialTheme.typography.labelSmall,
              fontSize = 9.sp,
              color = MaterialTheme.colorScheme.secondary,
              fontWeight = FontWeight.SemiBold
            )
          }
          if (file.confidenceScore < 1.0f) {
            Spacer(modifier = Modifier.width(6.dp))
            Text(
              text = "Blur: ${(file.confidenceScore * 100).toInt()}%",
              style = MaterialTheme.typography.labelSmall,
              fontSize = 9.sp,
              color = MaterialTheme.colorScheme.error,
              fontWeight = FontWeight.SemiBold
            )
          }
        }
      }

      Checkbox(
        checked = file.isSelected,
        onCheckedChange = { onToggle() },
        modifier = Modifier.testTag("checkbox_${file.id}")
      )
    }
  }
}

/** Access token for Google Drive thumbnails, provided by the Drive screen. */
val LocalDriveToken = androidx.compose.runtime.staticCompositionLocalOf<String?> { null }

/** Real thumbnail for images/videos (Coil); category icon for audio, APKs and archives. */
@Composable
fun FileThumbnail(file: FileItem, modifier: Modifier = Modifier) {
  val fallback: @Composable () -> Unit = {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      Icon(
        imageVector = when {
          file.category == FileCategory.DOWNLOADS_CACHE -> Icons.Default.Android
          file.category == FileCategory.EMPTY_FOLDER -> Icons.Default.FolderOff
          file.category == FileCategory.APP_LEFTOVER -> Icons.Default.FolderDelete
          file.category == FileCategory.BROKEN_FILE -> Icons.Default.BrokenImage
          file.category == FileCategory.OLD_CHAT_BACKUP -> Icons.Default.Backup
          file.category == FileCategory.LARGE_OLD_FILE -> when (file.groupTag) {
            "Archive" -> Icons.Default.FolderZip
            "Document" -> Icons.Default.Description
            "Installer" -> Icons.Default.Android
            else -> Icons.AutoMirrored.Filled.InsertDriveFile
          }
          file.source == com.storiq.app.data.FileSource.GOOGLE_DRIVE && !file.isVideo -> Icons.Default.CloudQueue
          file.mimeType.startsWith("audio/") -> Icons.Default.Mic
          file.category == FileCategory.WHATSAPP_MEDIA -> Icons.AutoMirrored.Filled.Chat
          file.isVideo -> Icons.Default.VideoFile
          else -> Icons.Default.Image
        },
        contentDescription = null,
        tint = if (file.category == FileCategory.WHATSAPP_MEDIA) Color(0xFF25D366) else MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(24.dp)
      )
    }
  }
  if (file.source == com.storiq.app.data.FileSource.GOOGLE_DRIVE && file.remoteThumbnail != null) {
    val token = LocalDriveToken.current
    val request = coil.request.ImageRequest.Builder(androidx.compose.ui.platform.LocalContext.current)
      .data(file.remoteThumbnail)
      .apply { if (token != null) addHeader("Authorization", "Bearer $token") }
      .crossfade(true)
      .build()
    SubcomposeAsyncImage(
      model = request,
      contentDescription = file.title,
      contentScale = ContentScale.Crop,
      modifier = modifier,
      loading = { fallback() },
      error = { fallback() }
    )
  } else if ((file.isImage || file.isVideo) && file.uri != null) {
    SubcomposeAsyncImage(
      model = file.uri,
      contentDescription = file.title,
      contentScale = ContentScale.Crop,
      modifier = modifier,
      loading = { fallback() },
      error = { fallback() }
    )
  } else {
    Box(modifier = modifier) { fallback() }
  }
}

/** "All" + one chip per non-empty WhatsApp junk bucket, with counts and sizes. */
@OptIn(ExperimentalMaterial3Api::class)
private const val SELLER_CHIP = "\u0000seller"
private const val REPEAT_CHIP = "\u0000repeat"

/**
 * Topic chips for forwards: All · topics (the ones the user clears most first) · sellers' catalogues ·
 * came more than once · topics the user always keeps. With one topic chosen, it can be kept for good.
 */
@Composable
private fun TopicChips(
  files: List<FileItem>,
  selected: String?,
  kept: Set<String>,
  cleared: Map<String, Int>,
  onKeep: (String, Boolean) -> Unit,
  onSelect: (String?) -> Unit
) {
  val byTopic = files.filter { it.topic.isNotEmpty() }.groupBy { it.topic }
  val labels = com.storiq.app.data.PhotoTopics.Topic.entries.map { it.label }
  // Learnt from the user: topics they clear most come first, then the biggest.
  val order = labels.filter { it in byTopic }
    .sortedWith(compareByDescending<String> { cleared[it] ?: 0 }.thenByDescending { byTopic.getValue(it).size })
  val sellers = files.filter { it.seller.isNotEmpty() }
  val repeats = files.filter { it.repeats > 0 }
  val keptShown = labels.filter { it in kept }
  if (files.isEmpty() || (byTopic.isEmpty() && sellers.isEmpty() && repeats.isEmpty() && keptShown.isEmpty())) return
  fun size(l: List<FileItem>) = Formatters.size(l.sumOf { it.fileSizeBytes })
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(
      modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
      FilterChip(selected = selected == null, onClick = { onSelect(null) }, label = { Text("All (${files.size})", fontSize = 11.sp) }, modifier = Modifier.height(32.dp))
      order.forEach { t ->
        val list = byTopic.getValue(t)
        FilterChip(
          selected = selected == t, onClick = { onSelect(t) },
          label = { Text("$t ${list.size} · ${size(list)}", fontSize = 11.sp) },
          modifier = Modifier.height(32.dp)
        )
      }
      if (sellers.isNotEmpty()) {
        val n = sellers.map { it.seller }.distinct().size
        FilterChip(
          selected = selected == SELLER_CHIP, onClick = { onSelect(SELLER_CHIP) },
          label = { Text("Sellers' catalogues ${sellers.size}" + if (n > 1) " · $n sellers" else "", fontSize = 11.sp) },
          leadingIcon = { Icon(Icons.Default.Storefront, null, Modifier.size(15.dp)) },
          modifier = Modifier.height(32.dp)
        )
      }
      if (repeats.isNotEmpty()) {
        FilterChip(
          selected = selected == REPEAT_CHIP, onClick = { onSelect(REPEAT_CHIP) },
          label = { Text("Came more than once ${repeats.size} · ${size(repeats)}", fontSize = 11.sp) },
          modifier = Modifier.height(32.dp)
        )
      }
      keptShown.forEach { t ->
        FilterChip(
          selected = false, onClick = { onKeep(t, false) },
          label = { Text("$t · always kept", fontSize = 11.sp) },
          leadingIcon = { Icon(Icons.Default.Lock, "Suggest $t again", Modifier.size(14.dp)) },
          modifier = Modifier.height(32.dp)
        )
      }
    }
    if (selected != null && selected in labels) {
      Text(
        "Always keep $selected · stop suggesting these",
        fontSize = 11.sp,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clickable { onKeep(selected, true) }.padding(horizontal = 4.dp, vertical = 4.dp)
      )
    }
  }
}

/** Size, date, where the file came from and (when not the phone) which storage it is on. */
internal fun fileLine(file: FileItem): String =
  listOfNotNull(
    file.fileSize, file.date, file.origin.ifBlank { null },
    file.storage.takeIf { it.isNotBlank() && it != "Phone" && it != file.origin }
  ).joinToString(" • ")

/** "Came from" chips (Camera, WhatsApp, Screenshot…), shown only when the list mixes sources. */
@Composable
internal fun OriginChips(files: List<FileItem>, selected: String?, onSelect: (String?) -> Unit) {
  val byOrigin = files.filter { it.origin.isNotBlank() }.groupBy { it.origin }
  if (byOrigin.size < 2) return
  androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    item {
      FilterChip(selected = selected == null, onClick = { onSelect(null) },
        label = { Text("All sources (${files.size})", fontSize = 11.sp) }, modifier = Modifier.height(32.dp))
    }
    byOrigin.entries.sortedByDescending { it.value.size }.forEach { (origin, list) ->
      item(key = origin) {
        FilterChip(selected = selected == origin, onClick = { onSelect(if (selected == origin) null else origin) },
          label = { Text("$origin ${list.size} · ${Formatters.size(list.sumOf { it.fileSizeBytes })}", fontSize = 11.sp) },
          modifier = Modifier.height(32.dp))
      }
    }
  }
}

@Composable
private fun WhatsAppBucketChips(
  files: List<FileItem>,
  selected: com.storiq.app.data.WhatsAppBucket?,
  sorting: Pair<Int, Int>?,
  onSelect: (com.storiq.app.data.WhatsAppBucket?) -> Unit
) {
  val wa = files.filter { it.category == FileCategory.WHATSAPP_MEDIA }
  val byBucket = wa.filter { it.bucket != null }.groupBy { it.bucket!! }
  val junkBytes = byBucket.values.flatten().sumOf { it.fileSizeBytes }
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    if (sorting != null) {
      val (d, t) = sorting
      Text("Sorting photos on your phone… $d / $t. Groups appear when done; you can keep using the app.",
        fontSize = 10.sp, lineHeight = 13.sp, color = MaterialTheme.colorScheme.primary)
      LinearProgressIndicator(
        progress = { if (t > 0) d.toFloat() / t else 0f },
        modifier = Modifier.fillMaxWidth().height(3.dp),
        drawStopIndicator = {},
        gapSize = 0.dp
      )
    }
    if (byBucket.isNotEmpty()) {
      Text(
        "${byBucket.values.sumOf { it.size }} likely-junk files · ${Formatters.size(junkBytes)}. Photos with people and documents are never included.",
        fontSize = 10.sp,
        lineHeight = 13.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant
      )
    }
    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      item {
        FilterChip(
          selected = selected == null,
          onClick = { onSelect(null) },
          label = { Text("All (${wa.size})", fontSize = 11.sp) }
        )
      }
      com.storiq.app.data.WhatsAppBucket.entries.forEach { b ->
        val list = byBucket[b].orEmpty()
        if (list.isNotEmpty()) item {
          FilterChip(
            selected = selected == b,
            onClick = { onSelect(if (selected == b) null else b) },
            label = { Text("${b.title} (${list.size} · ${Formatters.size(list.sumOf { it.fileSizeBytes })})", fontSize = 11.sp) }
          )
        }
      }
    }
  }
}

/** "Sorting photos on your phone… 120 / 400" with a thin progress bar. */
@Composable
private fun SortingNote(sorting: Pair<Int, Int>) {
  val (d, t) = sorting
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text("Sorting photos on your phone… $d / $t. Groups appear when done.", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
    LinearProgressIndicator(
      progress = { if (t > 0) d.toFloat() / t else 0f },
      modifier = Modifier.fillMaxWidth().height(3.dp), drawStopIndicator = {}, gapSize = 0.dp
    )
  }
}

/** Clean layout: WhatsApp's junk groups as one dropdown ("All WhatsApp ▾"). */
@Composable
private fun WhatsAppBucketDropdown(
  files: List<FileItem>,
  selected: com.storiq.app.data.WhatsAppBucket?,
  onSelect: (com.storiq.app.data.WhatsAppBucket?) -> Unit
) {
  val wa = files.filter { it.category == FileCategory.WHATSAPP_MEDIA }
  val byBucket = wa.filter { it.bucket != null }.groupBy { it.bucket!! }
  MenuDropdown(selected?.title ?: "All WhatsApp", selected != null, "Choose a WhatsApp group") { close ->
    ChoiceItem("All WhatsApp (${wa.size})", selected == null) { close(); onSelect(null) }
    com.storiq.app.data.WhatsAppBucket.entries.forEach { b ->
      val list = byBucket[b].orEmpty()
      if (list.isNotEmpty()) ChoiceItem("${b.title} · ${list.size} · ${Formatters.size(list.sumOf { it.fileSizeBytes })}", selected == b) { close(); onSelect(b) }
    }
  }
}

/** Clean layout: forwards' topics as one dropdown, with "always keep" in the same menu. */
@Composable
private fun TopicDropdown(
  files: List<FileItem>,
  selected: String?,
  kept: Set<String>,
  cleared: Map<String, Int>,
  onKeep: (String, Boolean) -> Unit,
  onSelect: (String?) -> Unit
) {
  val byTopic = files.filter { it.topic.isNotEmpty() }.groupBy { it.topic }
  val labels = com.storiq.app.data.PhotoTopics.Topic.entries.map { it.label }
  val order = labels.filter { it in byTopic }
    .sortedWith(compareByDescending<String> { cleared[it] ?: 0 }.thenByDescending { byTopic.getValue(it).size })
  val sellers = files.filter { it.seller.isNotEmpty() }
  val repeats = files.filter { it.repeats > 0 }
  val keptShown = labels.filter { it in kept }
  if (files.isEmpty() || (byTopic.isEmpty() && sellers.isEmpty() && repeats.isEmpty() && keptShown.isEmpty())) return
  fun size(l: List<FileItem>) = Formatters.size(l.sumOf { it.fileSizeBytes })
  val label = when (selected) {
    null -> "All topics"
    SELLER_CHIP -> "Sellers' catalogues"
    REPEAT_CHIP -> "Came more than once"
    else -> selected
  }
  MenuDropdown(label, selected != null, "Choose a topic") { close ->
    ChoiceItem("All topics (${files.size})", selected == null) { close(); onSelect(null) }
    order.forEach { t -> val l = byTopic.getValue(t); ChoiceItem("$t · ${l.size} · ${size(l)}", selected == t) { close(); onSelect(t) } }
    if (sellers.isNotEmpty()) ChoiceItem("Sellers' catalogues · ${sellers.size}", selected == SELLER_CHIP) { close(); onSelect(SELLER_CHIP) }
    if (repeats.isNotEmpty()) ChoiceItem("Came more than once · ${repeats.size} · ${size(repeats)}", selected == REPEAT_CHIP) { close(); onSelect(REPEAT_CHIP) }
    if (selected != null && selected in labels) {
      HorizontalDivider()
      DropdownMenuItem(
        text = { Text("Always keep $selected · stop suggesting these", fontSize = 13.sp, color = MaterialTheme.colorScheme.primary) },
        leadingIcon = { Icon(Icons.Default.Lock, null, Modifier.size(18.dp)) },
        onClick = { close(); onKeep(selected, true) }
      )
    }
    if (keptShown.isNotEmpty()) {
      HorizontalDivider()
      keptShown.forEach { t ->
        DropdownMenuItem(
          text = { Text("$t · always kept (tap to suggest again)", fontSize = 13.sp) },
          leadingIcon = { Icon(Icons.Default.LockOpen, null, Modifier.size(18.dp)) },
          onClick = { close(); onKeep(t, false) }
        )
      }
    }
  }
}

/** Screenshots whose file name doesn't say the app. */
private const val OTHER_APP = "Other"

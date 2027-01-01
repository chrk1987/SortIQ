package com.storiq.app.data

import android.app.Application
import android.app.LocaleManager
import android.content.IntentSender
import android.os.Build
import android.os.LocaleList
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.storiq.app.StorIQApp
import com.storiq.app.data.db.CleanupHistoryEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface UiEvent {
  data class ConfirmWithSystem(val sender: IntentSender) : UiEvent
  data class Message(val text: String) : UiEvent
}

class StorIQViewModel(app: Application) : AndroidViewModel(app) {

  private val deps = app as StorIQApp
  private val scanner = deps.scanner
  private val deleter = deps.deleter
  private val settingsRepo = deps.settings
  private val historyDao = deps.database.historyDao()
  private val optimizer = deps.optimizer

  private val _storageSummary = MutableStateFlow(StorageSummary())
  val storageSummary: StateFlow<StorageSummary> = _storageSummary.asStateFlow()

  private val _files = MutableStateFlow<List<FileItem>>(emptyList())
  val files: StateFlow<List<FileItem>> = _files.asStateFlow()

  // Forwards: topics the user always keeps, and how many of each topic they have cleared (shown first).
  private val topicPrefs = TopicPrefs(app)
  private val _keptTopics = MutableStateFlow(topicPrefs.keptTopics())
  val keptTopics: StateFlow<Set<String>> = _keptTopics.asStateFlow()
  private val _clearedTopics = MutableStateFlow(topicPrefs.clearedCounts())
  val clearedTopics: StateFlow<Map<String, Int>> = _clearedTopics.asStateFlow()

  /**
   * "Always keep" a forwards topic: its pictures leave the suggestions now and on every scan.
   * Undoing shows them again from the next scan.
   */
  fun setTopicKept(topic: String, kept: Boolean) {
    topicPrefs.setKept(topic, kept)
    _keptTopics.value = topicPrefs.keptTopics()
    if (kept) {
      _files.update { list ->
        list.mapNotNull { f ->
          when {
            f.topic != topic || f.repeats > 0 -> f
            f.category == FileCategory.PRODUCT_PHOTO -> null
            f.bucket == WhatsAppBucket.PRODUCTS -> f.copy(bucket = null, groupTag = "WhatsApp image", topic = "", seller = "", isSelected = false)
            else -> f.copy(topic = "", seller = "")
          }
        }
      }
      viewModelScope.launch { events.send(UiEvent.Message("$topic pictures won't be suggested again. Undo from the kept chip.")) }
    } else {
      viewModelScope.launch { events.send(UiEvent.Message("$topic pictures will be suggested again from the next scan.")) }
    }
  }

  val cleanupHistory: StateFlow<List<CleanupHistoryEntry>> = historyDao.observeAll()
    .map { list ->
      list.map {
        CleanupHistoryEntry(
          id = it.id.toString(),
          timestamp = Formatters.dateTime(it.timestampMillis),
          itemsCount = it.itemsCount,
          spaceFreed = Formatters.size(it.bytesFreed),
          description = it.description,
          bytesFreed = it.bytesFreed,
          timestampMillis = it.timestampMillis
        )
      }
    }
    .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

  private val _optimizable = MutableStateFlow<List<FileItem>>(emptyList())
  val optimizable: StateFlow<List<FileItem>> = _optimizable.asStateFlow()

  private val _optimizeProgress = MutableStateFlow<OptimizeProgress?>(null)
  val optimizeProgress: StateFlow<OptimizeProgress?> = _optimizeProgress.asStateFlow()
  private var optimizeJob: Job? = null

  private val _isScanning = MutableStateFlow(false)
  val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

  private val _scanProgress = MutableStateFlow(ScanProgress("", 0f))
  val scanProgress: StateFlow<ScanProgress> = _scanProgress.asStateFlow()

  private val _isDeleting = MutableStateFlow(false)
  val isDeleting: StateFlow<Boolean> = _isDeleting.asStateFlow()

  private val _mediaAccess = MutableStateFlow(scanner.mediaAccessLevel())
  val mediaAccess: StateFlow<MediaAccess> = _mediaAccess.asStateFlow()

  private val _allFilesAccess = MutableStateFlow(scanner.hasAllFilesAccess())
  val allFilesAccess: StateFlow<Boolean> = _allFilesAccess.asStateFlow()

  private val _volumes = MutableStateFlow<List<StorageVolumeInfo>>(emptyList())
  val volumes: StateFlow<List<StorageVolumeInfo>> = _volumes.asStateFlow()

  val settings: StateFlow<AppSettings> = settingsRepo.settings
    .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

  private val events = Channel<UiEvent>(Channel.BUFFERED)
  val uiEvents = events.receiveAsFlow()

  private var scanJob: Job? = null
  private var pendingCleanup: List<FileItem> = emptyList()
  private var pendingTrash = false

  // Live update when an SD card / USB OTG drive is inserted or removed (Android 11+).
  private val volumeCallback: Any? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      object : android.os.storage.StorageManager.StorageVolumeCallback() {
        override fun onStateChanged(volume: android.os.storage.StorageVolume) {
          refreshDeviceStorage()
          if (volume.state == android.os.Environment.MEDIA_MOUNTED && _mediaAccess.value != MediaAccess.NONE) startScan()
        }
      }
    } else null

  init {
    refreshDeviceStorage()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      runCatching {
        app.getSystemService(android.os.storage.StorageManager::class.java).registerStorageVolumeCallback(
          app.mainExecutor, volumeCallback as android.os.storage.StorageManager.StorageVolumeCallback
        )
      }
    }
  }

  // ---------------------------------------------------------------- auto refresh

  /**
   * New photos, screenshots, downloads or deleted files anywhere on the phone: Android's media index
   * changes, and the lists refresh quietly a few seconds after things settle (no scanning screen).
   */
  private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
  private var lastQuietRefresh = 0L
  private val quietRefresh = Runnable { refreshQuietly() }
  private val mediaObserver = object : android.database.ContentObserver(mainHandler) {
    override fun onChange(selfChange: Boolean) {
      if (!_storageSummary.value.hasScanned) return
      mainHandler.removeCallbacks(quietRefresh)
      // 5 s after the last change, and at most every 20 s while a burst (a big download) goes on.
      val wait = maxOf(AUTO_REFRESH_SETTLE_MS, lastQuietRefresh + AUTO_REFRESH_MIN_GAP_MS - android.os.SystemClock.elapsedRealtime())
      mainHandler.postDelayed(quietRefresh, wait)
    }
  }

  init {
    runCatching {
      app.contentResolver.registerContentObserver(android.provider.MediaStore.Files.getContentUri("external"), true, mediaObserver)
    }.onFailure { Log.w(TAG, "Couldn't watch the media index", it) }
  }

  /** A full scan without the scanning screen; skipped while a scan, cleanup or optimisation runs (retried after). */
  private fun refreshQuietly() {
    if (_mediaAccess.value == MediaAccess.NONE) return
    if (scanJob?.isActive == true || _optimizeProgress.value != null || pendingCleanup.isNotEmpty()) {
      mainHandler.postDelayed(quietRefresh, AUTO_REFRESH_MIN_GAP_MS); return
    }
    lastQuietRefresh = android.os.SystemClock.elapsedRealtime()
    sortJob?.cancel() // resumes after; finished work is saved
    scanJob = viewModelScope.launch {
      try {
        scanAndApply { }
        refreshDeviceStorage()
        Log.i(TAG, "Auto refresh: ${_files.value.size} items")
        withContext(Dispatchers.IO) { BigFileAlert.check(getApplication()) }
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(TAG, "Auto refresh failed", e)
      }
      startWhatsAppSorting() // reads the new photos with the on-phone checks
    }
  }

  override fun onCleared() {
    mainHandler.removeCallbacks(quietRefresh)
    runCatching { getApplication<Application>().contentResolver.unregisterContentObserver(mediaObserver) }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      runCatching {
        getApplication<Application>().getSystemService(android.os.storage.StorageManager::class.java)
          .unregisterStorageVolumeCallback(volumeCallback as android.os.storage.StorageManager.StorageVolumeCallback)
      }
    }
    super.onCleared()
  }

  // ---------------------------------------------------------------- permissions & storage

  /** Call on resume / after permission dialogs. Starts the first scan automatically once access is granted. */
  fun onPermissionsChanged() {
    val before = _mediaAccess.value
    val beforeFiles = _allFilesAccess.value
    _mediaAccess.value = scanner.mediaAccessLevel()
    _allFilesAccess.value = scanner.hasAllFilesAccess()
    refreshDeviceStorage()
    val gainedAccess = before != _mediaAccess.value || beforeFiles != _allFilesAccess.value
    if (_mediaAccess.value == MediaAccess.NONE) return
    viewModelScope.launch {
      restoreJob.join()
      when {
        !_storageSummary.value.hasScanned || gainedAccess -> { checkedRestored = true; startScan() }
        // Opened with the saved lists: scan again (quietly) only if something on the phone changed since.
        !checkedRestored -> {
          checkedRestored = true
          val now = withContext(Dispatchers.IO) { ScanSnapshot.generation(getApplication()) }
          if (restoredGeneration < 0 || now != restoredGeneration) refreshQuietly() else startWhatsAppSorting()
        }
      }
    }
  }

  /** Current free bytes on phone storage (blocking; call off the main thread). */
  fun freeBytesNow(): Long = scanner.deviceStorage().second

  fun refreshDeviceStorage() {
    viewModelScope.launch(Dispatchers.IO) {
      val (total, free) = scanner.deviceStorage()
      StorageTrend.record(getApplication(), total, free)
      runCatching { AppGrowth.record(getApplication()) }
      SpaceWidget.refresh(getApplication())
      _storageSummary.update { it.copy(totalBytes = total, freeBytes = free) }
      _volumes.value = scanner.storageVolumes()
    }
  }

  // ---------------------------------------------------------------- scanning

  /** (done, total) while WhatsApp forwards are being sorted in the background; null when idle. */
  private val _waSorting = MutableStateFlow<Pair<Int, Int>?>(null)
  val waSorting: StateFlow<Pair<Int, Int>?> = _waSorting.asStateFlow()
  private var sortJob: kotlinx.coroutines.Job? = null

  /** Scans, shows the result and saves it with the media index's change counter from before the scan. */
  private suspend fun scanAndApply(onProgress: (ScanProgress) -> Unit) {
    val app = getApplication<Application>()
    val generation = withContext(Dispatchers.IO) { ScanSnapshot.generation(app) }
    val result = scanner.scan(onProgress)
    applyScan(result)
    withContext(Dispatchers.IO) { ScanSnapshot.save(app, result, generation) }
  }

  /** The last scan, read from the phone at start so the app opens without scanning again. */
  private var restoredGeneration = -1L
  private var checkedRestored = false
  private val restoreJob = viewModelScope.launch {
    withContext(Dispatchers.IO) { BigFileAlert.check(getApplication()) } // remembers where we start
    val saved = withContext(Dispatchers.IO) { ScanSnapshot.load(getApplication()) } ?: return@launch
    if (_storageSummary.value.hasScanned) return@launch // a scan already finished
    applyScan(saved.result)
    restoredGeneration = saved.generation
    refreshDeviceStorage()
  }

  private fun applyScan(result: ScanResult) {
    val previousSelection = _files.value.filter { it.isSelected }.map { it.id }.toSet()
    _files.value = result.files.map { if (it.id in previousSelection) it.copy(isSelected = true) else it }
    val previousOpt = _optimizable.value.filter { it.isSelected }.map { it.id }.toSet()
    _optimizable.value = result.optimizable.map { if (it.id in previousOpt) it.copy(isSelected = true) else it }
    _storageSummary.value = result.summary
  }

  /**
   * After a scan: analyse received WhatsApp media on the phone without blocking the UI, then rebuild
   * the lists from cache so the junk buckets appear. Progress is saved, so it resumes after interruptions.
   */
  private fun startWhatsAppSorting() {
    if (sortJob?.isActive == true) return
    sortJob = viewModelScope.launch {
      try {
        val analysed = scanner.sortMedia { done, total -> _waSorting.value = done to total }
        _waSorting.value = null
        // Optional smarter recognition: fingerprints for new photos, then the lists use them.
        val smart = try {
          scanner.smartIndex { done, total -> _smartIndexing.value = done to total }
        } finally {
          _smartIndexing.value = null
        }
        if ((analysed > 0 || smart > 0) && scanJob?.isActive != true) scanAndApply { }
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(TAG, "Media sorting failed", e)
      } finally {
        _waSorting.value = null
      }
    }
  }

  // ---------------------------------------------------------------- smarter photo recognition (optional)

  /** (done, total) while the smarter model reads photos; null when idle. */
  private val _smartIndexing = MutableStateFlow<Pair<Int, Int>?>(null)
  val smartIndexing: StateFlow<Pair<Int, Int>?> = _smartIndexing.asStateFlow()
  val smartModels = com.storiq.app.data.smart.SmartRecognition.state

  init {
    com.storiq.app.data.smart.SmartRecognition.refresh(app)
  }

  fun downloadSmart(feature: com.storiq.app.data.smart.SmartRecognition.Feature) {
    com.storiq.app.data.smart.SmartRecognition.download(getApplication(), feature) {
      // The picture model is here: read the photos with it, then rebuild the lists.
      if (feature == com.storiq.app.data.smart.SmartRecognition.Feature.RECOGNITION) {
        viewModelScope.launch(Dispatchers.Main) { startWhatsAppSorting() }
      }
    }
  }

  fun cancelSmart(feature: com.storiq.app.data.smart.SmartRecognition.Feature) =
    com.storiq.app.data.smart.SmartRecognition.cancel(feature)

  /** Deletes a model. Without the picture model, search can't work either, so both go with it. */
  fun removeSmart(feature: com.storiq.app.data.smart.SmartRecognition.Feature) {
    val sr = com.storiq.app.data.smart.SmartRecognition
    viewModelScope.launch {
      sortJob?.cancel()
      if (feature == com.storiq.app.data.smart.SmartRecognition.Feature.RECOGNITION) {
        sr.remove(getApplication(), com.storiq.app.data.smart.SmartRecognition.Feature.SEARCH)
        sr.remove(getApplication(), com.storiq.app.data.smart.SmartRecognition.Feature.RECOGNITION)
        withContext(Dispatchers.IO) { deps.database.photoVectorDao().clear() }
        if (scanJob?.isActive != true) scanAndApply { }
      } else sr.remove(getApplication(), feature)
    }
  }

  /** Photos matching typed words, best first; null when the search model isn't downloaded. */
  suspend fun searchPhotos(query: String): List<FileItem>? = withContext(Dispatchers.Default) {
    val text = com.storiq.app.data.smart.ClipText.get(getApplication()) ?: return@withContext null
    val q = query.trim()
    if (q.isEmpty()) return@withContext emptyList()
    scanner.searchPhotos(text.embed("a photo of $q"))
  }

  /** Delete (or move to trash) files picked outside the cleanup lists, e.g. from photo search. */
  fun deleteFiles(items: List<FileItem>) = executeCleanupItems(items)

  private val _audioRefreshing = MutableStateFlow(false)
  val audioRefreshing: StateFlow<Boolean> = _audioRefreshing.asStateFlow()

  /**
   * Re-reads only the songs: picks up music added or deleted since the last scan, keeps the
   * current selection, and drops deleted songs from the player's queue.
   * @param announce show "2 new songs, 1 removed" (off for the silent refresh when the tab opens).
   */
  fun refreshAudio(announce: Boolean = true) {
    if (_audioRefreshing.value) return
    viewModelScope.launch {
      _audioRefreshing.value = true
      try {
        val fresh = scanner.scanAudio()
        val old = _files.value.filter { it.category == FileCategory.AUDIO }
        val oldIds = old.map { it.id }.toSet()
        val freshIds = fresh.map { it.id }.toSet()
        val added = fresh.count { it.id !in oldIds }
        val removed = oldIds - freshIds
        val selected = old.filter { it.isSelected }.map { it.id }.toSet()
        _files.update { list ->
          list.filter { it.category != FileCategory.AUDIO } + fresh.map { if (it.id in selected) it.copy(isSelected = true) else it }
        }
        com.storiq.app.data.audio.AudioHub.removeFromQueue(removed)
        if (announce) {
          val parts = listOfNotNull(
            if (added > 0) "$added new song${if (added == 1) "" else "s"}" else null,
            if (removed.isNotEmpty()) "${removed.size} removed" else null
          )
          events.send(UiEvent.Message(if (parts.isEmpty()) "Songs are up to date (${fresh.size})." else "Refreshed: " + parts.joinToString(", ") + "."))
        }
      } catch (e: Exception) {
        Log.w(TAG, "Audio refresh failed", e)
      } finally {
        _audioRefreshing.value = false
      }
    }
  }

  fun startScan() {
    if (_mediaAccess.value == MediaAccess.NONE || scanJob?.isActive == true) return
    sortJob?.cancel() // resumes after the scan; finished work is already saved
    scanJob = viewModelScope.launch {
      _isScanning.value = true
      var ok = false
      try {
        scanAndApply { _scanProgress.value = it }
        _volumes.value = withContext(Dispatchers.IO) { scanner.storageVolumes() }
        ok = true
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Scan failed", e)
        events.send(UiEvent.Message("Scan failed: ${e.localizedMessage ?: "unknown error"}"))
      } finally {
        _isScanning.value = false
      }
      if (ok) startWhatsAppSorting()
    }
  }

  // ---------------------------------------------------------------- selection

  fun toggleFileSelection(fileId: String) {
    _files.update { list -> list.map { if (it.id == fileId) it.copy(isSelected = !it.isSelected) else it } }
  }

  fun selectAllInCategory(category: FileCategory, select: Boolean) {
    _files.update { list ->
      list.map { if (it.category == category && !(select && it.isOriginal)) it.copy(isSelected = select) else it }
    }
  }

  /** Select / clear one WhatsApp junk bucket. */
  fun selectAllInBucket(bucket: com.storiq.app.data.WhatsAppBucket, select: Boolean) {
    _files.update { list ->
      list.map { if (it.category == FileCategory.WHATSAPP_MEDIA && it.bucket == bucket) it.copy(isSelected = select) else it }
    }
  }

  /** Files renamed in place (e.g. song names cleaned): id → new file name. */
  fun applyRenames(renamed: Map<String, String>) {
    if (renamed.isEmpty()) return
    _files.update { list -> list.map { f -> renamed[f.id]?.let { f.copy(title = it) } ?: f } }
  }

  fun clearSelection() {
    _files.update { list -> list.map { if (it.isSelected) it.copy(isSelected = false) else it } }
  }

  /** Selects only items that are safe to remove (duplicate copies, weaker similar shots, clearly blurry, old screenshots, installers). */
  fun applyAiPlan(): Long {
    var total = 0L
    _files.update { list ->
      list.map { item ->
        val select = StorageScanner.isSafeSuggestion(item)
        if (select) total += item.fileSizeBytes
        item.copy(isSelected = select)
      }
    }
    return total
  }

  /** Selects the safest files that free [goal] bytes (see SpaceGoal). */
  fun selectForGoal(goal: Long): SpaceGoal.Pick {
    val pick = SpaceGoal.pick(_files.value, goal)
    val ids = pick.items.map { it.id }.toHashSet()
    _files.update { list -> list.map { it.copy(isSelected = it.id in ids) } }
    viewModelScope.launch {
      events.send(UiEvent.Message(
        (if (pick.reached) "Picked ${pick.items.size} files: ${Formatters.size(pick.bytes)}." else "Only ${Formatters.size(pick.bytes)} can be freed safely: all picked.") +
          (if (pick.extra > 0) " ${pick.extra} are likely-unwanted photos: look them over." else "")
      ))
    }
    return pick
  }

  /** Human-readable breakdown of what the safe plan contains, used for the AI assistant and its offline fallback. */
  fun planBreakdown(): List<Triple<String, Int, Long>> {
    val safe = _files.value.filter { StorageScanner.isSafeSuggestion(it) }
    fun row(label: String, cat: FileCategory) =
      safe.filter { it.category == cat }.let { Triple(label, it.size, it.sumOf { f -> f.fileSizeBytes }) }
    return listOf(
      row("Duplicate copies", FileCategory.DUPLICATE),
      row("Weaker similar / burst shots", FileCategory.SIMILAR),
      row("Clearly blurry photos", FileCategory.BLURRY),
      row("Screenshots older than 30 days", FileCategory.SCREENSHOT),
      row("Installers & incomplete downloads", FileCategory.DOWNLOADS_CACHE)
    ).filter { it.second > 0 }
  }

  fun storageContextForAi(): String {
    val s = _storageSummary.value
    val f = _files.value
    fun cat(c: FileCategory) = f.filter { it.category == c }.let { "${it.size} files (${Formatters.size(it.sumOf { x -> x.fileSizeBytes })})" }
    return buildString {
      append("Device storage: ${Formatters.gb(s.usedBytes)} used of ${Formatters.gb(s.totalBytes)}, ${Formatters.gb(s.freeBytes)} free. ")
      append("Photos: ${s.photosCount} (${Formatters.size(s.photosBytes)}). Videos: ${s.videosCount} (${Formatters.size(s.videosBytes)}). ")
      append("Duplicates: ${cat(FileCategory.DUPLICATE)}. Similar: ${cat(FileCategory.SIMILAR)}. Blurry: ${cat(FileCategory.BLURRY)}. ")
      append("Screenshots: ${cat(FileCategory.SCREENSHOT)}. Large videos: ${cat(FileCategory.LARGE_VIDEO)}. ")
      append("WhatsApp media: ${cat(FileCategory.WHATSAPP_MEDIA)}. Downloads/installers: ${cat(FileCategory.DOWNLOADS_CACHE)}. ")
      append("Safe reclaimable total: ${Formatters.size(s.potentialCleanupBytes)}.")
    }
  }

  // ---------------------------------------------------------------- deletion

  fun setMoveToTrash(trash: Boolean) = viewModelScope.launch { settingsRepo.setMoveToTrash(trash) }

  /** Deletes one song (from its ⋮ menu); if it is playing, the player moves to the next song. */
  fun deleteSong(file: FileItem) = executeCleanupItems(listOf(file))

  fun executeCleanup(selectedIds: List<String>) {
    executeCleanupItems(_files.value.filter { it.id in selectedIds })
  }

  /** Files now safely on Drive: deleted for good (not trashed), so the space is freed at once. */
  fun deleteBackedUp(ids: List<String>) = executeCleanupItems(_files.value.filter { it.id in ids }, allowTrash = false)

  /** Phone files confirmed to be on Drive already (they may not be in any cleanup list). */
  fun deletePhoneCopies(items: List<FileItem>) = executeCleanupItems(items, allowTrash = false)

  private fun executeCleanupItems(items: List<FileItem>, allowTrash: Boolean = true) {
    if (items.isEmpty() || _isDeleting.value) return
    val trash = allowTrash && settings.value.moveToTrash && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    viewModelScope.launch {
      _isDeleting.value = true
      try {
        val sender = withContext(Dispatchers.IO) { deleter.systemRequest(items, trash) }
        if (sender != null) {
          pendingCleanup = items
          pendingTrash = trash
          events.send(UiEvent.ConfirmWithSystem(sender))
          return@launch // finished in onSystemDeleteResult
        }
        val removed = withContext(Dispatchers.IO) { deleter.deleteDirect(items, mediaAlreadyHandled = false) }
        finalizeCleanup(items, removed, trash = false)
      } catch (e: Exception) {
        Log.e(TAG, "Cleanup failed", e)
        events.send(UiEvent.Message("Cleanup failed: ${e.localizedMessage}"))
      }
      _isDeleting.value = false
    }
  }

  fun onSystemDeleteResult(approved: Boolean) {
    val items = pendingCleanup
    val trash = pendingTrash
    pendingCleanup = emptyList()
    viewModelScope.launch {
      try {
        if (approved && items.isNotEmpty()) {
          val removed = withContext(Dispatchers.IO) { deleter.deleteDirect(items, mediaAlreadyHandled = true) }
          finalizeCleanup(items, removed, trash)
        } else {
          events.send(UiEvent.Message("Cleanup cancelled. Nothing was deleted."))
        }
      } finally {
        _isDeleting.value = false
      }
    }
  }

  private suspend fun finalizeCleanup(requested: List<FileItem>, removed: List<FileItem>, trash: Boolean) {
    runCatching { PhotoTuning.deleted(getApplication(), removed) }
    runCatching { CleanLearning.record(getApplication(), removed) }
    if (removed.isEmpty()) {
      events.send(UiEvent.Message("No files could be deleted."))
      return
    }
    val removedIds = removed.map { it.id }.toSet()
    val bytes = removed.sumOf { it.fileSizeBytes }
    topicPrefs.addCleared(removed.filter { it.topic.isNotEmpty() }.groupingBy { it.topic }.eachCount())
    _clearedTopics.value = topicPrefs.clearedCounts()

    _files.update { list -> pruneSingletonGroups(list.filter { it.id !in removedIds }) }
    // Deleted songs must not stay in the player's queue (they would show but never play).
    com.storiq.app.data.audio.AudioHub.removeFromQueue(removedIds)
    _optimizable.update { list -> list.filter { it.id !in removedIds } }
    val (total, free) = withContext(Dispatchers.IO) { scanner.deviceStorage() }
    _storageSummary.update { s ->
      val photos = removed.filter { it.isImage }
      val videos = removed.filter { it.isVideo }
      s.copy(
        totalBytes = total,
        freeBytes = free,
        photosCount = (s.photosCount - photos.size).coerceAtLeast(0),
        photosBytes = (s.photosBytes - photos.sumOf { it.fileSizeBytes }).coerceAtLeast(0),
        videosCount = (s.videosCount - videos.size).coerceAtLeast(0),
        videosBytes = (s.videosBytes - videos.sumOf { it.fileSizeBytes }).coerceAtLeast(0),
        potentialCleanupBytes = _files.value.filter { StorageScanner.isSafeSuggestion(it) }.sumOf { it.fileSizeBytes }
      )
    }
    val categories = removed.groupBy { it.category }.keys.joinToString(", ") { it.label() }
    historyDao.insert(
      CleanupHistoryEntity(
        timestampMillis = System.currentTimeMillis(),
        itemsCount = removed.size,
        bytesFreed = bytes,
        description = (if (trash) "Moved to trash: " else "Deleted: ") + categories
      )
    )
    deps.database.analysisCacheDao().deleteByUris(removed.mapNotNull { it.uri?.toString() })
    deps.database.photoVectorDao().deleteByUris(removed.mapNotNull { it.uri?.toString() })
    val failed = requested.size - removed.size
    val msg = buildString {
      append(if (trash) "Moved ${removed.size} items to trash (${Formatters.size(bytes)}). Space is freed when the trash is emptied."
      else "Freed ${Formatters.size(bytes)} by removing ${removed.size} items.")
      if (failed > 0) append(" $failed could not be removed.")
    }
    events.send(UiEvent.Message(msg))
    refreshDeviceStorage()
  }

  /** After deleting copies, a duplicate/similar group with one file left is no longer a group. */
  private fun pruneSingletonGroups(list: List<FileItem>): List<FileItem> {
    val grouped = setOf(FileCategory.DUPLICATE, FileCategory.SIMILAR)
    val counts = list.filter { it.category in grouped }.groupingBy { it.category to it.groupTag }.eachCount()
    return list.filter { it.category !in grouped || (counts[it.category to it.groupTag] ?: 0) > 1 }
  }

  // ---------------------------------------------------------------- optimize (compress / convert)

  fun toggleOptimize(id: String) = _optimizable.update { l -> l.map { if (it.id == id) it.copy(isSelected = !it.isSelected) else it } }

  /** Selects exactly these files in Optimize (from a "compress these" suggestion). */
  fun selectOnlyOptimize(ids: Set<String>) = _optimizable.update { l -> l.map { it.copy(isSelected = it.id in ids) } }

  /** [onlyMime] = one image type (the PNG or GIF tab); null = the Photos tab (everything but PNGs and GIFs). */
  fun selectOptimize(videos: Boolean, select: Boolean, onlyMime: String? = null) = _optimizable.update { l ->
    l.map {
      val match = if (videos) it.isVideo
        else it.isImage && (if (onlyMime != null) it.mimeType == onlyMime else it.mimeType != "image/png" && it.mimeType != "image/gif")
      if (match) it.copy(isSelected = select) else it
    }
  }

  /** Selects every WhatsApp video in Optimize and starts shrinking them. */
  fun shrinkWhatsAppVideos() {
    _optimizable.update { l -> l.map { it.copy(isSelected = it.isVideo && it.origin.startsWith("WhatsApp")) } }
    startOptimize()
  }

  fun estimateSaving(item: FileItem): Long =
    optimizer.estimateSaving(item, settings.value.photoLevel, settings.value.videoLevel)

  /** Saves trimmed copies (blank start/end cut off) of these videos to Movies/StorIQ; the originals stay. */
  fun trimVideos(items: List<FileItem>) {
    if (items.isEmpty() || _optimizeProgress.value != null) return
    viewModelScope.launch {
      events.send(UiEvent.Message("Trimming ${items.size} ${if (items.size == 1) "video" else "videos"}… this takes a moment"))
      var done = 0; var saved = 0L
      items.forEachIndexed { i, item ->
        _optimizeProgress.value = OptimizeProgress("Trimming ${item.title}", i, items.size, i.toFloat() / items.size)
        val range = VideoChecks.keepRange(getApplication(), item.id, item.durationMs) ?: return@forEachIndexed
        val r = runCatching { optimizer.trimVideo(item, range.first, range.second) }.getOrNull()
        if (r?.outputUri != null) { done++; saved += r.savedBytes }
      }
      _optimizeProgress.value = null
      events.send(UiEvent.Message(
        if (done == 0) "Couldn't trim these videos."
        else "Saved $done trimmed ${if (done == 1) "copy" else "copies"} to Movies/StorIQ (${Formatters.size(saved)} smaller). " +
          "Play them, then delete the originals here if they look right."
      ))
    }
  }

  /** Joins these document photos into one PDF in Documents/StorIQ. The photos stay selected so they can be cleaned after. */
  fun makePdf(items: List<FileItem>) {
    val photos = items.filter { it.isImage }.sortedBy { it.dateMillis }
    if (photos.isEmpty()) return
    viewModelScope.launch {
      events.send(UiEvent.Message("Making a PDF of ${photos.size} ${if (photos.size == 1) "page" else "pages"}…"))
      val name = "Documents " + java.text.SimpleDateFormat("yyyy-MM-dd HHmm", java.util.Locale.US).format(java.util.Date())
      val r = withContext(Dispatchers.IO) { DocumentPdf.make(getApplication(), photos, name) }
      events.send(UiEvent.Message(
        if (r == null) "Couldn't make the PDF."
        else "Saved \"$name.pdf\" (${r.second} ${if (r.second == 1) "page" else "pages"}) to Documents/StorIQ. " +
          "The photos are still selected: tap Clean to free their space."
      ))
    }
  }

  /** Saves the words in these screenshots as a note, then deletes the ones whose words were saved. */
  fun saveWordsAndDelete(items: List<FileItem>) {
    val shots = items.filter { it.isImage }
    if (shots.isEmpty() || _optimizeProgress.value != null) return
    viewModelScope.launch {
      val (uri, saved) = withContext(Dispatchers.IO) {
        PhotoKeepsakes.saveWords(getApplication(), shots) { i, n ->
          _optimizeProgress.value = OptimizeProgress("Reading the words in screenshots", i, n, if (n > 0) i.toFloat() / n else 0f)
        }
      }
      _optimizeProgress.value = null
      if (uri == null) {
        events.send(UiEvent.Message("No words found in these screenshots. Nothing was deleted."))
        return@launch
      }
      val kept = shots.size - saved.size
      events.send(UiEvent.Message("Saved the words of ${saved.size} screenshots to Documents/StorIQ." +
        (if (kept > 0) " $kept with no words stay." else "")))
      executeCleanupItems(saved)
    }
  }

  /** Joins these similar photos into one collage in Pictures/StorIQ; the photos stay selected to clean. */
  fun makeCollage(items: List<FileItem>) {
    val photos = items.filter { it.isImage }
    if (photos.size < 2) return
    viewModelScope.launch {
      events.send(UiEvent.Message("Making a collage of ${minOf(photos.size, 9)} photos…"))
      val uri = withContext(Dispatchers.IO) { PhotoKeepsakes.collage(getApplication(), photos) }
      events.send(UiEvent.Message(
        if (uri == null) "Couldn't make the collage."
        else "Saved the collage to Pictures/StorIQ. The photos are still selected: tap Clean to free their space."
      ))
    }
  }

  /** Saves a levelled copy of each tilted photo in Pictures/StorIQ; the originals stay. */
  fun straighten(items: List<FileItem>) {
    val photos = items.filter { it.isImage }
    if (photos.isEmpty() || _optimizeProgress.value != null) return
    viewModelScope.launch {
      var done = 0
      photos.forEachIndexed { i, item ->
        _optimizeProgress.value = OptimizeProgress("Straightening ${item.title}", i, photos.size, i.toFloat() / photos.size)
        if (runCatching { optimizer.straighten(item) }.getOrNull() != null) done++
      }
      _optimizeProgress.value = null
      events.send(UiEvent.Message(
        if (done == 0) "Couldn't straighten these photos."
        else "Saved $done straightened ${if (done == 1) "copy" else "copies"} to Pictures/StorIQ. " +
          "Check them, then delete the tilted originals here if you like them."
      ))
    }
  }

  /** One PDF per month for these document photos (bills and receipts by month), in Documents/StorIQ. */
  fun makePdfByMonth(items: List<FileItem>) {
    val months = items.filter { it.isImage }.groupBy {
      java.text.SimpleDateFormat("yyyy-MM MMMM", java.util.Locale.getDefault()).format(java.util.Date(it.dateMillis))
    }.toSortedMap()
    if (months.isEmpty()) return
    viewModelScope.launch {
      events.send(UiEvent.Message("Making ${months.size} monthly ${if (months.size == 1) "PDF" else "PDFs"}…"))
      val made = withContext(Dispatchers.IO) {
        months.count { (month, photos) -> DocumentPdf.make(getApplication(), photos, "Documents $month") != null }
      }
      events.send(UiEvent.Message(
        if (made == 0) "Couldn't make the PDFs."
        else "Saved $made monthly ${if (made == 1) "PDF" else "PDFs"} to Documents/StorIQ. " +
          "The photos are still selected: tap Clean to free their space."
      ))
    }
  }

  /** Moves these phone files to the same folders on the SD card. */
  fun moveToSd(items: List<FileItem>) {
    if (items.isEmpty() || _optimizeProgress.value != null) return
    viewModelScope.launch {
      val moved = withContext(Dispatchers.IO) {
        SdCard.move(getApplication(), items) { i ->
          _optimizeProgress.value = OptimizeProgress("Moving to SD card", i, items.size, i.toFloat() / items.size)
        }
      }
      _optimizeProgress.value = null
      events.send(UiEvent.Message(
        if (moved.isEmpty()) "Couldn't move files to the SD card."
        else "Moved ${moved.size} files (${Formatters.size(moved.sumOf { it.fileSizeBytes })}) to the SD card." +
          (if (moved.size < items.size) " ${items.size - moved.size} stayed on the phone." else "")
      ))
      if (moved.isNotEmpty()) startScan()
    }
  }

  /** Moves these photos and videos into the private vault and out of the gallery. */
  /** "Not blurry" (or dark, grainy…): out of that check for good, and the check learns from them. */
  fun markFine(items: List<FileItem>) {
    if (items.isEmpty()) return
    PhotoTuning.notThis(getApplication(), items)
    val ids = items.map { it.id }.toSet()
    _files.update { list -> list.filter { it.id !in ids } }
    viewModelScope.launch {
      events.send(UiEvent.Message("Kept ${items.size}. StorIQ will learn what you count as fine."))
    }
  }

  fun hideInVault(items: List<FileItem>) {
    val media = items.filter { it.isImage || it.isVideo }
    if (media.isEmpty()) return
    viewModelScope.launch {
      val moved = withContext(Dispatchers.IO) { PrivateVault.hide(getApplication(), media) }.toSet()
      if (moved.isNotEmpty()) _files.update { list -> list.filter { it.id !in moved } }
      events.send(UiEvent.Message(
        if (moved.isEmpty()) "Couldn't move these files to the vault."
        else "Hid ${moved.size} ${if (moved.size == 1) "file" else "files"} in the vault." +
          (if (moved.size < media.size) " ${media.size - moved.size} couldn't be moved." else "")
      ))
    }
  }

  fun startOptimize() {
    val selected = _optimizable.value.filter { it.isSelected }
    if (selected.isEmpty() || optimizeJob?.isActive == true) return
    val s = settings.value
    optimizeJob = viewModelScope.launch {
      val results = mutableListOf<OptimizeResult>()
      try {
        selected.forEachIndexed { i, item ->
          val base = i.toFloat() / selected.size
          _optimizeProgress.value = OptimizeProgress("Compressing ${item.title}", i, selected.size, base)
          val r = if (item.isVideo) {
            optimizer.compressVideo(item, s.videoLevel) { p ->
              _optimizeProgress.value = OptimizeProgress("Compressing ${item.title}", i, selected.size, base + p / selected.size)
            }
          } else if (item.mimeType == "image/gif") optimizer.gifToVideo(item)
          else optimizer.compressPhoto(item, s.photoLevel, s.imageFormat)
          if (r != null) results += r
        }
      } catch (e: kotlinx.coroutines.CancellationException) {
        events.trySend(UiEvent.Message("Compression stopped. ${results.count { it.outputUri != null }} files were finished."))
      } finally {
        _optimizeProgress.value = null
      }
      val done = results.filter { it.outputUri != null && it.savedBytes > 0 }
      val skipped = results.size - done.size
      val failed = selected.size - results.size
      _optimizable.update { l -> l.filter { item -> done.none { it.original.id == item.id } }.map { it.copy(isSelected = false) } }
      if (done.isNotEmpty()) {
        historyDao.insert(
          CleanupHistoryEntity(
            timestampMillis = System.currentTimeMillis(),
            itemsCount = done.size,
            bytesFreed = done.sumOf { it.savedBytes },
            description = "Compressed photos & videos (${s.photoLevel.displayName}/${s.videoLevel.displayName})" +
              if (s.deleteOriginalsAfterCompress) "" else " · originals kept"
          )
        )
      }
      events.send(
        UiEvent.Message(
          buildString {
            append("Compressed ${done.size} files, saving ${Formatters.size(done.sumOf { it.savedBytes })}.")
            if (skipped > 0) append(" $skipped already optimal.")
            if (failed > 0) append(" $failed failed.")
            if (done.isNotEmpty() && !s.deleteOriginalsAfterCompress) append(" Originals kept. Space is freed when you delete them.")
          }
        )
      )
      if (done.isNotEmpty() && s.deleteOriginalsAfterCompress) {
        executeCleanupItems(done.map { it.original })
      } else {
        refreshDeviceStorage()
      }
    }
  }

  fun cancelOptimize() {
    optimizeJob?.cancel()
  }

  fun setPhotoLevel(v: CompressionLevel) = viewModelScope.launch { settingsRepo.setPhotoLevel(v) }
  fun setVideoLevel(v: CompressionLevel) = viewModelScope.launch { settingsRepo.setVideoLevel(v) }
  fun setImageFormat(v: OutputImageFormat) = viewModelScope.launch { settingsRepo.setImageFormat(v) }
  fun setDeleteOriginals(v: Boolean) = viewModelScope.launch { settingsRepo.setDeleteOriginals(v) }
  fun setAppLock(v: Boolean) = viewModelScope.launch { settingsRepo.setAppLock(v) }

  // ---------------------------------------------------------------- settings

  fun setThemeMode(mode: AppThemeMode) = viewModelScope.launch { settingsRepo.setThemeMode(mode) }
  fun setColorTheme(theme: AppColorTheme) = viewModelScope.launch { settingsRepo.setColorTheme(theme) }

  fun setLanguage(lang: AppLanguage) = viewModelScope.launch {
    settingsRepo.setLanguage(lang)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      getApplication<Application>().getSystemService(LocaleManager::class.java)
        .applicationLocales = LocaleList.forLanguageTags(lang.code)
    }
  }

  fun upgradeToPremium() = viewModelScope.launch { settingsRepo.setPremium(true) }

  fun clearHistory() = viewModelScope.launch { historyDao.clear() }

  private companion object {
    const val TAG = "StorIQViewModel"
    const val AUTO_REFRESH_SETTLE_MS = 5_000L
    const val AUTO_REFRESH_MIN_GAP_MS = 20_000L
  }
}

fun FileCategory.label(): String = when (this) {
  FileCategory.DUPLICATE -> "duplicates"
  FileCategory.SIMILAR -> "similar photos"
  FileCategory.BLURRY -> "blurry photos"
  FileCategory.SCREENSHOT -> "screenshots"
  FileCategory.LARGE_VIDEO -> "large videos"
  FileCategory.WHATSAPP_MEDIA -> "WhatsApp media"
  FileCategory.DOWNLOADS_CACHE -> "downloads"
  FileCategory.DARK_PHOTO -> "dark photos"
  FileCategory.SHORT_VIDEO -> "short clips"
  FileCategory.SCREEN_RECORDING -> "screen recordings"
  FileCategory.LARGE_PHOTO -> "large photos"
  FileCategory.OVEREXPOSED -> "overexposed photos"
  FileCategory.LOW_RES -> "low-resolution images"
  FileCategory.OTHER_APPS_MEDIA -> "other apps' media"
  FileCategory.DOCUMENT_PHOTO -> "document photos"
  FileCategory.MEME_TEXT -> "memes & quotes"
  FileCategory.PRODUCT_PHOTO -> "product photos"
  FileCategory.AUDIO -> "audio files"
  FileCategory.LARGE_OLD_FILE -> "large old files"
  FileCategory.EMPTY_FOLDER -> "empty folders"
  FileCategory.FINGER_PHOTO -> "finger-over-lens photos"
  FileCategory.HAZY_PHOTO -> "hazy photos"
  FileCategory.EYES_CLOSED -> "eyes-closed photos"
  FileCategory.SCREEN_PHOTO -> "photos of screens"
  FileCategory.FLOOR_SHOT -> "floor and ceiling shots"
  FileCategory.RESIZED_COPY -> "smaller copies"
  FileCategory.DARK_VIDEO -> "dark videos"
  FileCategory.ONE_TIME_SHOT -> "one-time screenshots"
  FileCategory.EDITED_COPY -> "edited copies"
  FileCategory.VIDEO_COPY -> "video copies"
  FileCategory.TRIM_VIDEO -> "videos to trim"
  FileCategory.BLURRY_VIDEO -> "blurry videos"
  FileCategory.HIDDEN_APP_MEDIA -> "hidden app media"
  FileCategory.THUMB_CACHE -> "thumbnail cache"
  FileCategory.ALL_FILES -> "files"
  FileCategory.ID_PHOTO -> "ID card photos"
  FileCategory.EXPIRED_TICKET -> "expired tickets"
  FileCategory.TILTED_PHOTO -> "tilted photos"
  FileCategory.GRAINY_PHOTO -> "grainy photos"
  FileCategory.OLD_CHAT_BACKUP -> "old chat backups"
  FileCategory.APP_LEFTOVER -> "leftover app folders"
  FileCategory.BROKEN_FILE -> "broken files"
  FileCategory.RAW_PAIR -> "RAW copies"
  FileCategory.STORIQ_OUTPUT -> "files StorIQ made"
}

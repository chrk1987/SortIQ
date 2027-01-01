package com.storiq.app.data

import android.Manifest
import android.app.usage.StorageStatsManager
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.ContextCompat
import com.storiq.app.data.db.AnalysisCacheDao
import com.storiq.app.data.db.AnalysisCacheEntity
import com.storiq.app.data.db.PhotoVectorEntity
import com.storiq.app.data.smart.ClipImage
import com.storiq.app.data.smart.ClipScores
import com.storiq.app.data.smart.ClipVectors
import com.storiq.app.data.smart.SmartRecognition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext

data class ScanResult(val files: List<FileItem>, val summary: StorageSummary, val optimizable: List<FileItem>)

enum class VolumeKind { INTERNAL, SD_CARD, USB }

data class StorageVolumeInfo(
  val label: String,
  val totalBytes: Long,
  val freeBytes: Long,
  val isRemovable: Boolean,
  val kind: VolumeKind = if (isRemovable) VolumeKind.SD_CARD else VolumeKind.INTERNAL,
  /** MediaStore volume name (e.g. "external_primary", "1234-ABCD"); used to attribute scanned media. */
  val mediaVolume: String? = null
)

class StorageScanner(
  private val context: Context,
  private val cacheDao: AnalysisCacheDao,
  private val vectorDao: com.storiq.app.data.db.PhotoVectorDao
) {
  private val resolver = context.contentResolver
  /** MediaStore volume name → "Phone" / "SD card" / "USB drive"; refreshed at every scan. */
  private var volumeLabels: Map<String, String> = emptyMap()

  private data class RawMedia(
    val id: Long,
    val uri: Uri,
    val name: String,
    val size: Long,
    val dateMillis: Long,
    val dateModified: Long,
    val width: Int,
    val height: Int,
    val mime: String,
    val path: String,
    val durationMs: Long,
    val kind: Kind,
    val volume: String = "",
    val artist: String = "",
    val album: String = "",
    /** The app that saved the file, as Android recorded it (Android 10+); "" when unknown. */
    val owner: String = "",
    /** In a folder the gallery skips (a .nomedia file, e.g. WhatsApp with "Media visibility" off). */
    val hidden: Boolean = false
  ) {
    val key: String get() = uri.toString()
    val isScreenshot: Boolean
      get() = path.contains("screenshot", ignoreCase = true) || name.startsWith("Screenshot", ignoreCase = true)
    val isWhatsApp: Boolean get() = path.contains("whatsapp", ignoreCase = true)
    /** WhatsApp keeps copies of what you send in a "Sent" sub-folder. */
    val isWaSent: Boolean get() = isWhatsApp && path.split('/', '\\').any { it.equals("Sent", ignoreCase = true) }
    val isWaStickerOrGif: Boolean
      get() = isWhatsApp && (path.contains("Stickers", true) || path.contains("Animated Gifs", true) || mime == "image/gif")
    val isCamera: Boolean get() = path.contains("DCIM", ignoreCase = true)
    val isScreenRecording: Boolean
      get() = SCREEN_REC_HINTS.any { path.contains(it, ignoreCase = true) || name.contains(it, ignoreCase = true) }
    val isStorIQOutput: Boolean get() = path.contains("StorIQ", ignoreCase = true)
    /** Saved by another social / messaging app (matched on a whole folder name). */
    val otherApp: String?
      get() = path.split('/', '\\').firstNotNullOfOrNull { seg -> OTHER_APP_FOLDERS[seg.lowercase()] }
    val isLowRes: Boolean get() = width > 0 && height > 0 && width.toLong() * height < LOW_RES_PIXELS
  }

  private enum class Kind { IMAGE, VIDEO, AUDIO }

  // ---------------------------------------------------------------- permissions

  fun hasMediaAccess(): Boolean = mediaAccessLevel() != MediaAccess.NONE

  fun mediaAccessLevel(): MediaAccess {
    fun granted(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
    return when {
      Build.VERSION.SDK_INT >= 33 && granted(Manifest.permission.READ_MEDIA_IMAGES) && granted(Manifest.permission.READ_MEDIA_VIDEO) -> MediaAccess.FULL
      Build.VERSION.SDK_INT >= 34 && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> MediaAccess.PARTIAL
      Build.VERSION.SDK_INT < 33 && granted(Manifest.permission.READ_EXTERNAL_STORAGE) -> MediaAccess.FULL
      else -> MediaAccess.NONE
    }
  }

  fun hasAllFilesAccess(): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
    else ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

  // ---------------------------------------------------------------- device storage

  fun deviceStorage(): Pair<Long, Long> = runCatching {
    val ssm = context.getSystemService(StorageStatsManager::class.java)
    ssm.getTotalBytes(StorageManager.UUID_DEFAULT) to ssm.getFreeBytes(StorageManager.UUID_DEFAULT)
  }.getOrElse {
    val stat = StatFs(Environment.getDataDirectory().path)
    stat.totalBytes to stat.availableBytes
  }

  /** Phone storage plus any mounted SD card or USB OTG drive. */
  fun storageVolumes(): List<StorageVolumeInfo> {
    val (total, free) = deviceStorage()
    val result = mutableListOf(
      StorageVolumeInfo("Phone storage", total, free, false, VolumeKind.INTERNAL, MediaStore.VOLUME_EXTERNAL_PRIMARY)
    )
    runCatching {
      val sm = context.getSystemService(StorageManager::class.java)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        sm.storageVolumes
          .filter { it.isRemovable && it.state == Environment.MEDIA_MOUNTED }
          .forEach { vol ->
            val dir = vol.directory ?: return@forEach
            val st = StatFs(dir.path)
            val desc = vol.getDescription(context).orEmpty()
            val usb = desc.contains("usb", ignoreCase = true) || desc.contains("otg", ignoreCase = true)
            result += StorageVolumeInfo(
              label = desc.ifBlank { if (usb) "USB drive" else "SD card" },
              totalBytes = st.totalBytes,
              freeBytes = st.availableBytes,
              isRemovable = true,
              kind = if (usb) VolumeKind.USB else VolumeKind.SD_CARD,
              mediaVolume = vol.mediaStoreVolumeName
            )
          }
      } else {
        // externalMediaDirs[0] is primary; others live on removable volumes.
        context.externalMediaDirs.drop(1).filterNotNull().mapNotNull { dir ->
          generateSequence(dir) { it.parentFile }.firstOrNull { it.parentFile?.path == "/storage" }
        }.forEach { dir ->
          val st = StatFs(dir.path)
          result += StorageVolumeInfo("SD card", st.totalBytes, st.availableBytes, true, VolumeKind.SD_CARD, dir.name.lowercase())
        }
      }
    }.onFailure { Log.w(TAG, "Volume enumeration failed", it) }
    return result
  }

  // ---------------------------------------------------------------- scan

  suspend fun scan(onProgress: (ScanProgress) -> Unit): ScanResult = withContext(Dispatchers.IO) {
    onProgress(ScanProgress("Reading your media library…", 0.02f))
    volumeLabels = storageVolumes().mapNotNull { v ->
      v.mediaVolume?.let { it.lowercase() to when (v.kind) { VolumeKind.INTERNAL -> "Phone"; VolumeKind.SD_CARD -> "SD card"; VolumeKind.USB -> "USB drive" } }
    }.toMap()
    // Photos, videos and audio the gallery hides (folders with .nomedia) are still on the phone and
    // still take space: read them too, measured once (Android never measured them) and cached.
    val hiddenAll = if (hasAllFilesAccess()) HiddenMedia.measure(context, queryHidden()) { done, total ->
      onProgress(ScanProgress("Reading photos and videos the gallery hides… $done of $total", 0.04f))
    } else emptyList()
    val images = queryMedia(Kind.IMAGE) + hiddenAll.filter { it.kind == Kind.IMAGE }
    val videos = queryMedia(Kind.VIDEO) + hiddenAll.filter { it.kind == Kind.VIDEO }
    val audio = queryMedia(Kind.AUDIO) + hiddenAll.filter { it.kind == Kind.AUDIO }
    val documentsBytes = queryDocumentsBytes()
    coroutineContext.ensureActive()

    onProgress(ScanProgress("Checking Downloads for installers & archives…", 0.08f))
    val downloads = if (hasAllFilesAccess()) scanDownloads() else emptyList()
    onProgress(ScanProgress("Looking for large files you haven't touched in months…", 0.10f))
    val oldFiles = if (hasAllFilesAccess()) scanLargeOldFiles(downloads.map { it.id }.toSet()) else emptyList()
    val emptyFolders = if (hasAllFilesAccess()) scanEmptyFolders() else emptyList()
    val hiddenAppMedia = if (hasAllFilesAccess()) scanHiddenAppMedia() else emptyList()
    val thumbCaches = if (hasAllFilesAccess()) scanThumbCaches() else emptyList()
    val strayInstallers = if (hasAllFilesAccess()) scanStrayInstallers() else emptyList()
    val chatBackups = if (hasAllFilesAccess()) scanChatBackups() else emptyList()
    val appLeftovers = if (hasAllFilesAccess()) scanAppLeftovers() else emptyList()
    val chatFiles = if (hasAllFilesAccess()) scanChatFiles(hiddenAppMedia.map { it.id }.toSet()) else emptyList()
    val brokenFiles = if (hasAllFilesAccess()) scanBrokenFiles() else emptyList()
    val rawPairs = if (hasAllFilesAccess()) findRawPairs() else emptyList()
    val storiqOutputs = if (hasAllFilesAccess()) findStorIQOutputs() else emptyList()

    val cache = cacheDao.all().associateBy { it.uri }.toMutableMap()
    // Topics the user chose to always keep: never suggested.
    val keptTopics = TopicPrefs(context).keptTopics()
    // Photo checks moved by the user's choices (PhotoTuning), and photos they said were fine.
    val tBlur = PhotoTuning.threshold(context, PhotoTuning.Check.BLURRY)
    val tDark = PhotoTuning.threshold(context, PhotoTuning.Check.DARK)
    val tHazy = PhotoTuning.threshold(context, PhotoTuning.Check.HAZY)
    val tGrain = PhotoTuning.threshold(context, PhotoTuning.Check.GRAINY)
    val tTilt = PhotoTuning.threshold(context, PhotoTuning.Check.TILTED)
    val fine = PhotoTuning.Check.entries.associateWith { PhotoTuning.keptIds(context, it) }
    fun fine(c: PhotoTuning.Check, m: RawMedia) = m.key in fine.getValue(c)
    // Optional smarter recognition (downloaded by the user): fingerprints made by smartIndex().
    val clip = if (SmartRecognition.isReady(context, SmartRecognition.Feature.RECOGNITION)) ClipScores.get(context) else null
    val vectorRows = if (clip == null) emptyMap() else vectorDao.all().associateBy { it.uri }
    val vectors = HashMap<String, FloatArray?>()
    fun vectorOf(m: RawMedia): FloatArray? = vectors.getOrPut(m.key) {
      vectorRows[m.key]?.takeIf { it.sizeBytes == m.size && it.dateModified == m.dateModified }?.let { ClipVectors.unpack(it.vec) }
    }
    val personMemo = HashMap<String, Boolean>()
    /** The model sees a person (the face check can miss small, turned or hidden faces): treat like a face. */
    fun personLike(m: RawMedia): Boolean = clip != null && m.kind == Kind.IMAGE &&
      personMemo.getOrPut(m.key) { vectorOf(m)?.let { clip.personProb(it) >= ClipScores.PERSON_MIN } ?: false }
    fun cached(m: RawMedia): AnalysisCacheEntity? =
      cache[m.key]?.takeIf { it.sizeBytes == m.size && it.dateModified == m.dateModified }
    val updates = java.util.concurrent.ConcurrentHashMap<String, AnalysisCacheEntity>()
    fun entryFor(m: RawMedia) = updates[m.key] ?: cached(m) ?: AnalysisCacheEntity(m.key, m.size, m.dateModified)

    // ---- 1. exact duplicates (same size, then same content hash)
    onProgress(ScanProgress("Finding exact duplicates with SHA-256…", 0.12f))
    val visual = images + videos
    val sizeCollisions = visual.filter { it.size > 0 }.groupBy { it.kind to it.size }.values.filter { it.size > 1 }.flatten()
    val hashed = AtomicInteger()
    parallelForEach(sizeCollisions) { m ->
      val e = entryFor(m)
      if (e.contentHash == null) {
        val h = ImageAnalyzer.contentHash(resolver, m.uri, m.size)
        updates[m.key] = e.copy(contentHash = h)
      }
      val done = hashed.incrementAndGet()
      if (done % 10 == 0) onProgress(ScanProgress("Finding exact duplicates with SHA-256… ($done/${sizeCollisions.size})", 0.12f + 0.18f * done / sizeCollisions.size))
    }
    val duplicateGroups: List<List<RawMedia>> = sizeCollisions
      .mapNotNull { m -> entryFor(m).contentHash?.let { it to m } }
      .groupBy({ it.first }, { it.second })
      .values.filter { it.size > 1 }
    val duplicateIds = duplicateGroups.flatten().map { it.key }.toSet()

    // ---- 2. visual features for photos (perceptual hash + sharpness)
    val analysable = images.filter { !it.isScreenshot && it.key !in duplicateIds }
    val analysed = AtomicInteger()
    parallelForEach(analysable) { m ->
      val e = entryFor(m)
      if (e.dHash == null || e.sharpness == null || e.brightness == null || e.focusSharpness == null || e.highlightShare == null ||
        e.contrast == null || e.finger == null) {
        val f = ImageAnalyzer.visualFeatures(resolver, m.uri)
        if (f != null) updates[m.key] = e.copy(
          dHash = f.dHash, sharpness = f.sharpness, brightness = f.brightness,
          focusSharpness = f.focus, highlightShare = f.highlights, contrast = f.contrast, finger = f.finger
        )
      }
      // Tilt and grain: camera photos only, read once.
      if (m.isCamera) entryFor(m).let { e2 ->
        if (e2.tilt == null || e2.noise == null) {
          val tilt = e2.tilt ?: ImageAnalyzer.loadThumbnail(resolver, m.uri)?.let { b -> try { ImageAnalyzer.tilt(b) } finally { b.recycle() } } ?: 0.0
          val dark = (e2.brightness ?: 255.0) in DARK_THRESHOLD..GRAIN_DARK
          val noise = e2.noise ?: if (dark && m.mime.startsWith("image/jp")) ImageAnalyzer.noise(resolver, m.uri) else -1.0
          updates[m.key] = e2.copy(tilt = tilt, noise = noise)
        }
      }
      val done = analysed.incrementAndGet()
      if (done % 20 == 0 || done == analysable.size) {
        onProgress(ScanProgress("Analysing photo similarity & sharpness… ($done/${analysable.size})", 0.30f + 0.6f * done / analysable.size.coerceAtLeast(1)))
      }
    }

    onProgress(ScanProgress("Grouping similar shots…", 0.92f))
    // ---- 3. similar clusters: photos taken close together with near-identical dHash
    val sorted = analysable.filter { entryFor(it).dHash != null }.sortedBy { it.dateMillis }
    val similarGroups = mutableListOf<List<RawMedia>>()
    var current = mutableListOf<RawMedia>()
    for (m in sorted) {
      val anchor = current.firstOrNull()
      if (anchor != null &&
        m.dateMillis - current.last().dateMillis <= SIMILAR_WINDOW_MS &&
        ImageAnalyzer.hamming(entryFor(anchor).dHash!!, entryFor(m).dHash!!) <= SIMILAR_HAMMING
      ) {
        current.add(m)
      } else {
        if (current.size > 1) similarGroups += current
        current = mutableListOf(m)
      }
    }
    if (current.size > 1) similarGroups += current
    // Camera bursts ("…_BURST001.jpg", "Burst" folders): one group per burst, even when the frames
    // differ too much to look alike (fast motion). Overlapping similar groups are merged into it.
    val burstGroupKeys = HashSet<String>()
    run {
      val bursts = analysable.filter { burstKey(it) != null }.groupBy { burstKey(it)!! }.values.filter { it.size > 1 }
      bursts.forEach { frames ->
        val keys = frames.map { it.key }.toHashSet()
        val touching = similarGroups.filter { g -> g.any { it.key in keys } }
        similarGroups.removeAll(touching.toSet())
        val merged = (frames + touching.flatten()).distinctBy { it.key }.sortedBy { it.dateMillis }
        similarGroups += merged
        burstGroupKeys += merged.first().key
      }
    }
    val similarIds = similarGroups.flatten().map { it.key }.toSet()

    // ---- 3a. eyes open or closed in similar shots, to keep the one where nobody blinked
    val eyePool = similarGroups.flatten().filter { entryFor(it).eyesOpen == null }
    if (eyePool.isNotEmpty()) {
      onProgress(ScanProgress("Checking eyes in similar shots…", 0.93f))
      PhotoFaces().use { faces ->
        eyePool.forEach { m ->
          val bmp = ImageAnalyzer.loadThumbnail(resolver, m.uri, 640) ?: return@forEach
          val eyes = try { faces.eyesOpen(bmp) } finally { bmp.recycle() }
          if (eyes != null) updates[m.key] = entryFor(m).copy(eyesOpen = eyes)
        }
      }
    }
    // Single camera photos with people: a blink spoils a shot that has no better twin.
    val singleEyePool = images.filter {
      it.isCamera && it.key !in similarIds && it.key !in duplicateIds && (entryFor(it).faceCount ?: 0) > 0 && entryFor(it).eyesOpen == null
    }.sortedByDescending { it.dateMillis }.take(EYE_CHECKS_PER_SCAN)
    if (singleEyePool.isNotEmpty()) {
      onProgress(ScanProgress("Looking for closed eyes… (${singleEyePool.size})", 0.935f))
      PhotoFaces().use { faces ->
        singleEyePool.forEach { m ->
          coroutineContext.ensureActive()
          val bmp = ImageAnalyzer.loadThumbnail(resolver, m.uri, 640) ?: return@forEach
          val eyes = try { faces.eyesOpen(bmp) } finally { bmp.recycle() }
          if (eyes != null) updates[m.key] = entryFor(m).copy(eyesOpen = eyes)
        }
      }
    }

    // ---- 3a2. the same picture saved at different sizes (an edited, shared or downloaded smaller copy), any folder,
    // any time apart. The biggest copy stays; smaller copies are listed. Only clear-cut matches: same shape, near-identical hash.
    val resizedOf = HashMap<String, RawMedia>()
    run {
      val pool = analysable.filter { it.key !in similarIds && !it.isWaSent && !it.isWaStickerOrGif && it.width > 0 && it.height > 0 && entryFor(it).dHash != null }
        .filter { java.lang.Long.bitCount(entryFor(it).dHash!!) in 8..56 }
      pool.groupBy { Math.round(100.0 * maxOf(it.width, it.height) / minOf(it.width, it.height)) }.values.forEach { same ->
        if (same.size < 2) return@forEach
        val bySize = same.sortedByDescending { it.width.toLong() * it.height }
        bySize.forEachIndexed { i, small ->
          if (small.key in resizedOf) return@forEachIndexed
          val big = bySize.take(i).firstOrNull { b ->
            b.key !in resizedOf && b.width.toLong() * b.height >= RESIZED_PIXELS * small.width.toLong() * small.height &&
              (b.width >= b.height) == (small.width >= small.height) &&
              ImageAnalyzer.hamming(entryFor(b).dHash!!, entryFor(small).dHash!!) <= RESIZED_HAMMING
          }
          if (big != null) resizedOf[small.key] = big
        }
      }
    }

    // ---- 3a2b. edited copies: an app saved a cropped or filtered version, keeping the original's
    // capture time (to the second). Different file, same moment, and a different folder, name or shape.
    val editedOf = HashMap<String, RawMedia>()
    run {
      val pool = images.filter { it.key !in duplicateIds && it.key !in similarIds && it.key !in resizedOf && !it.isScreenshot &&
        !it.isWaSent && !it.isWaStickerOrGif && it.dateMillis > 0 && it.width > 0 }
      pool.groupBy { it.dateMillis / 1000 }.values.filter { it.size in 2..4 }.forEach { same ->
        // The original: from the camera, then the earliest written.
        val original = same.sortedWith(compareByDescending<RawMedia> { it.isCamera && !looksEdited(it) }.thenBy { it.dateModified }).first()
        same.filter { it !== original }.forEach { e ->
          val differs = e.folderName() != original.folderName() || looksEdited(e) ||
            kotlin.math.abs(e.width.toDouble() / e.height - original.width.toDouble() / original.height) > 0.02
          if (differs) editedOf[e.key] = original
        }
      }
    }

    // ---- 3a3. dark videos: three frames sampled; all of them almost black means a pocket recording.
    // The result is cached in the video's brightness column.
    val videoPool = videos.filter { it.isCamera && !it.isScreenRecording && entryFor(it).brightness == null }
      .sortedByDescending { it.dateMillis }.take(VIDEO_CHECKS_PER_SCAN)
    if (videoPool.isNotEmpty()) {
      onProgress(ScanProgress("Checking videos for pocket recordings… (${videoPool.size})", 0.94f))
      videoPool.forEach { m ->
        coroutineContext.ensureActive()
        videoBrightness(m)?.let { updates[m.key] = entryFor(m).copy(brightness = it) }
      }
    }

    // ---- 3a4. the same video saved twice (re-encoded, so bytes differ: compare frames), and
    // blank seconds at the start or end of long camera videos that could be trimmed.
    val videoCopyOf = HashMap<String, RawMedia>()
    val trims = HashMap<String, Pair<Long, Long>>()
    val blurryVideos = HashMap<String, Double>()
    run {
      fun stamp(m: RawMedia) = "${m.size}:${m.dateModified}"
      var budget = VIDEO_CHECKS_PER_SCAN
      val byDur = videos.filter { it.durationMs > 3_000 && it.key !in duplicateIds && it.size > 0 }.sortedBy { it.durationMs }
      val candidates = byDur.filterIndexed { i, m ->
        (i > 0 && m.durationMs - byDur[i - 1].durationMs <= 1_000) || (i < byDur.lastIndex && byDur[i + 1].durationMs - m.durationMs <= 1_000)
      }
      if (candidates.isNotEmpty()) onProgress(ScanProgress("Comparing videos…", 0.945f))
      val fps = HashMap<String, LongArray>()
      candidates.forEach { m ->
        coroutineContext.ensureActive()
        val info = VideoChecks.get(context, m.key, stamp(m))
        val fp = info?.fp ?: if (budget-- > 0) VideoChecks.fingerprint(context, m.uri, m.durationMs)?.also {
          VideoChecks.put(context, m.key, VideoChecks.Info(stamp(m), it, info?.cutStartMs ?: -1, info?.cutEndMs ?: -1))
        } else null
        if (fp != null) fps[m.key] = fp
      }
      val withFp = candidates.filter { it.key in fps }
      val used = HashSet<String>()
      withFp.forEachIndexed { i, a ->
        if (a.key in used) return@forEachIndexed
        val group = mutableListOf(a)
        for (j in i + 1 until withFp.size) {
          val b = withFp[j]
          if (b.durationMs - a.durationMs > 1_000) break
          if (b.key !in used && VideoChecks.sameVideo(fps.getValue(a.key), fps.getValue(b.key))) group += b
        }
        if (group.size > 1) {
          // Keep the camera original, then the sharpest, then the biggest.
          val keep = group.sortedWith(
            compareByDescending<RawMedia> { it.isCamera }.thenByDescending { it.width.toLong() * it.height }.thenByDescending { it.size }
          ).first()
          group.forEach { used += it.key; if (it !== keep) videoCopyOf[it.key] = keep }
        }
      }
      var trimBudget = TRIM_CHECKS_PER_SCAN
      val trimPool = videos.filter {
        it.isCamera && !it.isScreenRecording && it.durationMs >= TRIM_MIN_VIDEO_MS && it.key !in videoCopyOf && it.key !in duplicateIds &&
          (entryFor(it).brightness ?: 255.0) >= DARK_VIDEO_LUMA
      }.sortedByDescending { it.dateMillis }
      if (trimPool.isNotEmpty()) onProgress(ScanProgress("Looking for blank starts and ends in videos…", 0.95f))
      trimPool.forEach { m ->
        coroutineContext.ensureActive()
        val info = VideoChecks.get(context, m.key, stamp(m))
        var cuts = info?.takeIf { it.cutStartMs >= 0 }?.let { it.cutStartMs to it.cutEndMs }
        if (cuts == null && trimBudget-- > 0) {
          cuts = VideoChecks.edges(context, m.uri, m.durationMs) ?: (0L to 0L)
          VideoChecks.put(context, m.key, VideoChecks.Info(stamp(m), info?.fp, cuts.first, cuts.second))
        }
        if (cuts != null && cuts.first + cuts.second >= TRIM_MIN_MS) trims[m.key] = cuts
      }
      // Camera videos out of focus or shaken all the way through (three frames all soft).
      var blurBudget = BLUR_CHECKS_PER_SCAN
      val blurPool = videos.filter {
        it.isCamera && !it.isScreenRecording && it.durationMs >= 3_000 && it.key !in videoCopyOf && it.key !in duplicateIds &&
          (entryFor(it).brightness ?: 255.0) >= DARK_VIDEO_LUMA
      }.sortedByDescending { it.dateMillis }
      if (blurPool.isNotEmpty()) onProgress(ScanProgress("Looking for blurry videos…", 0.955f))
      blurPool.forEach { m ->
        coroutineContext.ensureActive()
        val info = VideoChecks.get(context, m.key, stamp(m))
        var sharp = info?.sharp?.takeIf { it >= 0 }
        if (sharp == null && blurBudget-- > 0) {
          sharp = VideoChecks.sharpness(context, m.uri, m.durationMs) ?: Double.MAX_VALUE
          VideoChecks.put(context, m.key, VideoChecks.Info(stamp(m), info?.fp, info?.cutStartMs ?: -1, info?.cutEndMs ?: -1, sharp.coerceAtMost(1e6)))
        }
        if (sharp != null && sharp < BLURRY_VIDEO_SHARPNESS) blurryVideos[m.key] = sharp
      }
      VideoChecks.save(context, videos.map { it.key }.toSet())
    }

    // ---- 3b. WhatsApp junk buckets and image types use ML features cached by sortMedia(), which runs after the scan
    // so results appear immediately. Files not analysed yet simply get no bucket (treated as personal).

    // Sent photos that match a camera photo (WhatsApp re-encodes, so compare perceptual hashes, not bytes).
    val cameraHashes = images.filter { it.isCamera }.mapNotNull { m -> entryFor(m).dHash?.let { it to m.dateMillis } }
    val sentCopiesOfCamera = images.filter { it.isWaSent }.filter { sent ->
      val h = entryFor(sent).dHash ?: return@filter false
      cameraHashes.any { (ch, date) -> ImageAnalyzer.hamming(h, ch) <= SENT_MATCH_HAMMING && date <= sent.dateMillis + DAY_MS }
    }.map { it.key }.toSet()

    // Batch forwards: many received images arriving within moments of each other.
    val batchKeys = mutableSetOf<String>()
    run {
      var run = mutableListOf<RawMedia>()
      images.filter { it.isWhatsApp && !it.isWaSent && !it.isWaStickerOrGif }.sortedBy { it.dateMillis }.forEach { m ->
        if (run.isNotEmpty() && m.dateMillis - run.last().dateMillis > BATCH_GAP_MS) {
          if (run.size >= BATCH_MIN) run.forEach { batchKeys += it.key }
          run = mutableListOf()
        }
        run += m
      }
      if (run.size >= BATCH_MIN) run.forEach { batchKeys += it.key }
    }

    // Catalogue sellers: the same mobile number printed on several forwarded images.
    // Only forwarded pictures count: a number in chat screenshots, bills or payment receipts is a
    // person or a shop you paid, not a catalogue.
    val sellerCounts = (cache.values.asSequence() + updates.values.asSequence())
      .filter { e ->
        val l = e.labels.orEmpty()
        (e.faceCount ?: 1) == 0 && !WhatsAppClassifier.isScreenshot(l) && !WhatsAppClassifier.isDocument(l) &&
          PhotoTopics.Clue.PAYMENT !in PhotoTopics.parseClues(e.textClues)
      }
      .mapNotNull { it.seller?.takeIf { s -> s.isNotBlank() } }.groupingBy { it }.eachCount()

    /** What a photo without people is about (null: not a recognised forward). */
    fun forwardOf(m: RawMedia): Forward? {
      val e = entryFor(m)
      if ((e.faceCount ?: return null) > 0) return null
      if (personLike(m)) return null
      // Text not read yet (or being read again): it might be a payment or a bill, so no topic for now.
      val clues = PhotoTopics.parseClues(e.textClues ?: return null)
      val seller = e.seller?.takeIf { (sellerCounts[it] ?: 0) >= SELLER_MIN }
      val picture = !PhotoTopics.looksLikeCameraPhoto(m.name, m.width, m.height)
      var topic = PhotoTopics.topicFor(e.labels.orEmpty(), clues, picture)
      // Topic from picture labels alone (no deciding words): the smarter model may drop or correct it.
      val personal = PhotoTopics.Clue.PAYMENT in clues || PhotoTopics.Clue.QR_UPI in clues
      if (clip != null && !personal && PhotoTopics.topicFor("", clues) == null) vectorOf(m)?.let { v ->
        val (kind, sure) = clip.kind(v)
        topic = ClipScores.secondOpinion(topic, kind, sure, picture)
      }
      topic = topic ?: if (seller != null && !personal) PhotoTopics.Topic.SALE else return null
      return Forward(topic, clues, seller)
    }

    /** Documents, payment QR codes and close-ups of hands or skin stay out, unless plainly an advert. */
    fun keepAsPersonal(m: RawMedia, labels: String, fwd: Forward?): Boolean {
      if (personLike(m)) return true
      val clues = PhotoTopics.parseClues(entryFor(m).textClues)
      if (PhotoTopics.Clue.QR_UPI in clues || PhotoTopics.Clue.PAYMENT in clues) return true
      if (WhatsAppClassifier.isDocument(labels) && !(fwd?.isBrochure ?: false)) return true
      if (WhatsAppClassifier.isPersonal(labels) && !PhotoTopics.isWornForSale(fwd?.topic, fwd?.clues.orEmpty(), fwd?.seller != null)) return true
      return false
    }

    // Extra copies of the same forward (key → how many times the picture is on the phone); filled in 3c.
    val repeatOf = HashMap<String, Int>()

    /** One bucket per file. A detected face keeps the file out of every bucket except "Sent copies". */
    fun bucketFor(m: RawMedia): Pair<WhatsAppBucket, String>? {
      if (m.isWaSent) return WhatsAppBucket.SENT_COPY to when {
        m.key in sentCopiesOfCamera -> "Copy of a photo in your camera"
        m.kind == Kind.VIDEO -> "Video you sent"
        else -> "Photo you sent"
      }
      if (m.isWaStickerOrGif) return WhatsAppBucket.STICKERS_GIFS to "Sticker or GIF"
      val e = entryFor(m)
      val faces = e.faceCount ?: return null // not analysed (yet): treat as personal
      if (faces > 0 || personLike(m)) return null
      if (m.kind == Kind.IMAGE) {
        val labels = e.labels.orEmpty()
        val fwd = forwardOf(m)
        // Documents (bills, certificates, IDs), payment QR codes and personal close-ups are kept out
        // of every bucket, like photos of people, unless they're plainly an advert.
        if (keepAsPersonal(m, labels, fwd)) return null
        repeatOf[m.key]?.let { return WhatsAppBucket.REPEATS to "Came $it times · the clearest copy is kept" }
        if (fwd != null && fwd.topic.label in keptTopics) return null
        if (WhatsAppClassifier.isScreenshot(labels)) return WhatsAppBucket.SCREENSHOTS to "Screenshot someone sent you"
        if (fwd != null) return WhatsAppBucket.PRODUCTS to fwd.tag
        if (WhatsAppClassifier.isTextHeavy(e.textChars ?: 0)) return WhatsAppBucket.WISHES_MEMES to "Mostly text: wish, quote or meme"
        if (m.key in batchKeys) return WhatsAppBucket.BATCH to "Received with many others at once"
      }
      if (m.kind == Kind.VIDEO) return WhatsAppBucket.SHORT_VIDEOS to "Short clip without people"
      if (System.currentTimeMillis() - m.dateMillis > YEAR_MS) return WhatsAppBucket.OLD to "Received over a year ago"
      return null
    }

    /**
     * Image type for photos outside WhatsApp, on any storage (phone, SD card, USB).
     * Faces and personal close-ups are never typed. Camera photos are memories, so only documents are
     * surfaced from the camera; everything else (Downloads, Pictures, browser saves…) can be typed.
     */
    fun typeFor(m: RawMedia): Pair<FileCategory, String>? {
      val e = entryFor(m)
      val faces = e.faceCount ?: return null
      if (faces > 0 || personLike(m)) return null
      val labels = e.labels.orEmpty()
      val text = e.textChars ?: 0
      val fwd = if (m.isCamera) null else forwardOf(m)
      if (WhatsAppClassifier.isPersonal(labels) && !PhotoTopics.isWornForSale(fwd?.topic, fwd?.clues.orEmpty(), fwd?.seller != null)) return null
      val clues = PhotoTopics.parseClues(e.textClues)
      if (PhotoTopics.Clue.QR_UPI in clues || PhotoTopics.Clue.PAYMENT in clues) return null
      if ((WhatsAppClassifier.isDocument(labels) && !(fwd?.isBrochure ?: false)) || (m.isCamera && text >= DOC_TEXT_CHARS))
        return FileCategory.DOCUMENT_PHOTO to "Photo of a document: bill, receipt, ID or note"
      if (m.isCamera) return null
      if (WhatsAppClassifier.isScreenshot(labels)) return FileCategory.SCREENSHOT to DETECTED_SCREENSHOT_TAG
      if (fwd != null && fwd.topic.label in keptTopics) return null
      if (fwd != null) return FileCategory.PRODUCT_PHOTO to fwd.tag
      if (WhatsAppClassifier.isTextHeavy(text)) return FileCategory.MEME_TEXT to "Mostly text: meme, quote or wish"
      return null
    }

    // ---- 3c. the same forward saved again: from another chat, another app or days later. WhatsApp
    // recompresses each time, so bytes differ; compare the picture itself, any time apart.
    // Camera photos, people, screenshots, documents and payments never count.
    run {
      val pool = images.filter { m ->
        val e = entryFor(m)
        val h = e.dHash
        m.key !in duplicateIds && m.key !in similarIds && (!m.isCamera || m.isWhatsApp) && !m.isScreenshot && !m.isWaSent &&
          !m.isWaStickerOrGif && !m.isStorIQOutput && m.width > 0 && m.height > 0 &&
          h != null && java.lang.Long.bitCount(h) in 8..56 && e.faceCount == 0 && e.textClues != null && e.textHash != null &&
          !WhatsAppClassifier.isScreenshot(e.labels.orEmpty()) && !WhatsAppClassifier.isDocument(e.labels.orEmpty()) &&
          !PhotoTopics.looksLikeCameraPhoto(m.name, m.width, m.height) &&
          !keepAsPersonal(m, e.labels.orEmpty(), forwardOf(m))
      }
      val hashes = pool.map { entryFor(it).dHash!! }
      val texts = pool.map { entryFor(it).textChars ?: 0 }
      val textHashes = pool.map { entryFor(it).textHash ?: 0L }
      fun same(i: Int, j: Int): Boolean {
        val a = pool[i]; val b = pool[j]
        val shape = a.width.toDouble() / a.height - b.width.toDouble() / b.height
        // Pictures with words must say exactly the same thing: same-layout receipts or posters differ only in their text.
        if (textHashes[i] != textHashes[j]) return false
        return kotlin.math.abs(shape) < REPEAT_SHAPE &&
          ImageAnalyzer.hamming(hashes[i], hashes[j]) <= REPEAT_HAMMING
      }
      val groups = mutableListOf<MutableList<Int>>()
      pool.indices.forEach { i ->
        val g = groups.firstOrNull { g -> same(g.first(), i) }
        if (g != null) g += i else groups += mutableListOf(i)
      }
      groups.filter { it.size > 1 }.forEach { g ->
        val copies = g.map { pool[it] }
        // Keep the clearest copy (most pixels, then biggest file), then the first one received.
        val keep = copies.sortedWith(
          compareByDescending<RawMedia> { it.width.toLong() * it.height }.thenByDescending { it.size }.thenBy { it.dateMillis }
        ).first()
        copies.filter { it !== keep }.forEach { repeatOf[it.key] = copies.size }
      }
    }

    // ---- 4. build categorised items (one category per file, by priority)
    val items = mutableListOf<FileItem>()
    duplicateGroups.forEachIndexed { gi, group ->
      // Keep the copy from the best source (the camera first, WhatsApp's sent copies last), then the oldest.
      val keep = group.sortedWith(
        compareBy<RawMedia> { keepRank(it.origin, it.storageLabel) }.thenBy { it.dateMillis }
      ).first()
      group.forEach { m ->
        items += m.toItem(FileCategory.DUPLICATE, isOriginal = m === keep, groupTag = "Duplicate set ${gi + 1} · ${group.size} copies")
      }
    }
    similarGroups.forEachIndexed { gi, group ->
      // Keep the shot where everyone's eyes are open (when there are faces), then the sharpest.
      val withFaces = group.filter { (entryFor(it).eyesOpen ?: -1.0) >= 0 }
      val pool = if (withFaces.size == group.size) {
        val open = withFaces.filter { entryFor(it).eyesOpen!! >= EYES_OPEN }
        open.ifEmpty { listOf(withFaces.maxBy { entryFor(it).eyesOpen!! }) }
      } else group
      val best = pool.maxBy { entryFor(it).sharpness ?: 0.0 }
      val burst = group.first().key in burstGroupKeys
      group.forEach { m ->
        items += m.toItem(
          FileCategory.SIMILAR, isOriginal = m === best,
          groupTag = if (burst) "Burst ${gi + 1} · ${group.size} shots" else "Similar set ${gi + 1} · ${group.size} photos"
        )
      }
    }
    val claimed = duplicateIds + similarIds
    images.filter { it.key !in claimed }.forEach { m ->
      val sharp = entryFor(m).sharpness
      val bright = entryFor(m).brightness
      // A sharp subject (portrait with a soft background) or lights in the dark mean it was on purpose.
      val focus = entryFor(m).focusSharpness ?: 0.0
      val lit = entryFor(m).highlightShare ?: 0.0
      val type = if (m.isScreenshot || m.isWhatsApp || m.otherApp != null) null else typeFor(m)
      val clues = PhotoTopics.parseClues(entryFor(m).textClues)
      val idKind = PhotoTopics.idKind(clues)
      val ticketDay = PhotoTopics.ticketDate(clues)
      when {
        // An ID card photo matters more than where it came from: suggest the vault, never deletion.
        idKind != null -> items += m.toItem(FileCategory.ID_PHOTO, groupTag = idKind)
        ticketDay != null && ticketDay < System.currentTimeMillis() - ONE_DAY_MS ->
          items += m.toItem(FileCategory.EXPIRED_TICKET, groupTag = "Ticket dated " +
            java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.getDefault()).format(java.util.Date(ticketDay)))
        m.isScreenshot && System.currentTimeMillis() - m.dateMillis > ONE_TIME_AGE_MS && oneTimeKind(entryFor(m)) != null ->
          items += m.toItem(FileCategory.ONE_TIME_SHOT, groupTag = oneTimeKind(entryFor(m))!!)
        m.isScreenshot -> items += m.toItem(FileCategory.SCREENSHOT, groupTag = if (isOld(m)) "Older than 30 days" else "Recent")
        // Messaging apps recompress media, so quality checks would flag them unfairly.
        m.isWhatsApp -> {
          val b = bucketFor(m)
          val fwd = if (b?.first == WhatsAppBucket.PRODUCTS || b?.first == WhatsAppBucket.REPEATS) forwardOf(m) else null
          items += m.toItem(FileCategory.WHATSAPP_MEDIA, groupTag = b?.second ?: "WhatsApp image", bucket = b?.first, forward = fwd)
        }
        // Telegram, ShareChat, Instagram…: the same topics as WhatsApp forwards (people, documents and payments excluded).
        m.otherApp != null -> items += m.toItem(
          FileCategory.OTHER_APPS_MEDIA, groupTag = "${m.otherApp} image",
          forward = forwardOf(m)?.takeIf { f -> f.topic.label !in keptTopics && !keepAsPersonal(m, entryFor(m).labels.orEmpty(), f) }
        )
        bright != null && bright < tDark && lit < NIGHT_LIGHTS_SHARE && !fine(PhotoTuning.Check.DARK, m) ->
          items += m.toItem(FileCategory.DARK_PHOTO, groupTag = "Very dark · likely accidental").copy(measure = bright)
        bright != null && bright > BRIGHT_THRESHOLD ->
          items += m.toItem(FileCategory.OVEREXPOSED, groupTag = "Almost all white · overexposed")
        // A finger over the lens, in camera photos only (a skin-toned corner elsewhere may be on purpose).
        m.isCamera && (entryFor(m).finger ?: 0.0) >= FINGER_SHARE ->
          items += m.toItem(FileCategory.FINGER_PHOTO, groupTag = "Finger over the lens")
        sharp != null && sharp < tBlur && focus < FOCUS_THRESHOLD && !fine(PhotoTuning.Check.BLURRY, m) -> {
          val confidence = (0.5 + 0.5 * (1.0 - focus / FOCUS_THRESHOLD)).toFloat().coerceIn(0.5f, 0.99f)
          items += m.toItem(FileCategory.BLURRY, confidence = confidence, groupTag = "Low sharpness").copy(measure = sharp)
        }
        // Hazy: almost no contrast and no sharp detail anywhere (a smudged or fogged lens).
        m.isCamera && bright != null && bright in 35.0..225.0 && (entryFor(m).contrast ?: 255.0) < tHazy && focus < FOCUS_THRESHOLD * 2 && !fine(PhotoTuning.Check.HAZY, m) ->
          items += m.toItem(FileCategory.HAZY_PHOTO, groupTag = "Hazy · very low contrast").copy(measure = entryFor(m).contrast ?: Double.NaN)
        // Grainy: a dark camera photo full of noise (night shots without enough light).
        m.isCamera && (entryFor(m).noise ?: -1.0) >= tGrain && !fine(PhotoTuning.Check.GRAINY, m) ->
          items += m.toItem(FileCategory.GRAINY_PHOTO, groupTag = "Grainy · low light").copy(measure = entryFor(m).noise ?: Double.NaN)
        type != null -> items += m.toItem(type.first, groupTag = type.second, forward = if (type.first == FileCategory.PRODUCT_PHOTO) forwardOf(m) else null)
        // Leaning horizon or walls: a straightened copy can be saved, the original stays.
        m.isCamera && kotlin.math.abs(entryFor(m).tilt ?: 0.0) >= tTilt && !fine(PhotoTuning.Check.TILTED, m) ->
          items += m.toItem(FileCategory.TILTED_PHOTO, groupTag = "Tilted · about ${"%.0f".format(kotlin.math.abs(entryFor(m).tilt!!))}°").copy(measure = kotlin.math.abs(entryFor(m).tilt!!))
        // A blink in a photo with no better twin (similar sets already keep the open-eyes shot).
        m.isCamera && (entryFor(m).eyesOpen ?: -1.0) in 0.0..EYES_SHUT ->
          items += m.toItem(FileCategory.EYES_CLOSED, groupTag = "Eyes closed")
        m.key in editedOf -> editedOf.getValue(m.key).let { o ->
          items += m.toItem(FileCategory.EDITED_COPY, groupTag = "Edited copy · original ${o.name} in ${o.folderName()}")
        }
        m.key in resizedOf -> resizedOf.getValue(m.key).let { big ->
          items += m.toItem(FileCategory.RESIZED_COPY, groupTag = "Smaller copy · ${big.width}×${big.height} kept in ${big.folderName()}")
        }
        m.isCamera && isScreenPhoto(entryFor(m)) ->
          items += m.toItem(FileCategory.SCREEN_PHOTO, groupTag = "Photo of a screen")
        m.isCamera && isFloorShot(entryFor(m)) ->
          items += m.toItem(FileCategory.FLOOR_SHOT, groupTag = "Floor, ceiling or wall · likely accidental")
        m.isLowRes && !m.isStorIQOutput ->
          items += m.toItem(FileCategory.LOW_RES, groupTag = "Under 0.3 MP · ${m.width}×${m.height}")
      }
    }
    videos.filter { it.key !in claimed }.forEach { m ->
      when {
        m.key in videoCopyOf -> videoCopyOf.getValue(m.key).let { k ->
          items += m.toItem(FileCategory.VIDEO_COPY, groupTag = "Copy · ${k.name} kept in ${k.folderName()}")
        }
        m.key in trims -> trims.getValue(m.key).let { (a, b) ->
          val parts = listOfNotNull(
            if (a > 0) "first ${a / 1000} s" else null,
            if (b > 0) "last ${b / 1000} s" else null
          )
          items += m.toItem(FileCategory.TRIM_VIDEO, groupTag = "Blank " + parts.joinToString(" and "))
        }
        m.key in blurryVideos -> items += m.toItem(FileCategory.BLURRY_VIDEO, groupTag = "Soft all the way through")
        m.size >= LARGE_VIDEO_BYTES -> items += m.toItem(FileCategory.LARGE_VIDEO)
        m.isScreenRecording -> items += m.toItem(FileCategory.SCREEN_RECORDING, groupTag = "Screen recording")
        m.isCamera && (entryFor(m).brightness ?: 255.0) < DARK_VIDEO_LUMA ->
          items += m.toItem(FileCategory.DARK_VIDEO, groupTag = "Almost black all through · pocket recording")
        m.durationMs in 1..SHORT_VIDEO_MS && !m.isWhatsApp ->
          items += m.toItem(FileCategory.SHORT_VIDEO, groupTag = "Under 3 seconds · likely accidental")
        m.isWhatsApp -> {
          val b = bucketFor(m)
          items += m.toItem(FileCategory.WHATSAPP_MEDIA, groupTag = b?.second ?: "WhatsApp video", bucket = b?.first)
        }
        m.otherApp != null -> items += m.toItem(FileCategory.OTHER_APPS_MEDIA, groupTag = "${m.otherApp} video")
      }
    }
    audio.filter { it.isWhatsApp }.forEach { m ->
      val voice = m.path.contains("voice", true)
      val old = voice && System.currentTimeMillis() - m.dateMillis > VOICE_OLD_MS
      items += m.toItem(
        FileCategory.WHATSAPP_MEDIA,
        groupTag = when { old -> "Voice note · ${Formatters.date(m.dateMillis)}"; voice -> "WhatsApp voice note"; else -> "WhatsApp audio" },
        bucket = if (old) WhatsAppBucket.OLD_VOICE else null
      )
    }
    // Everything else that plays: browsable in Videos → Audio, never a cleanup suggestion.
    // Hidden audio outside WhatsApp (app sound packs, game sounds) is never shown as songs.
    audio.filter { !it.isWhatsApp && !it.hidden && it.size > 0 }.forEach { m -> items += m.toItem(FileCategory.AUDIO, groupTag = audioKind(m)) }
    if (repeatOf.isNotEmpty()) items.replaceAll { if (it.id in repeatOf) it.copy(repeats = repeatOf.getValue(it.id)) else it }
    items += downloads
    items += oldFiles
    items += emptyFolders
    items += hiddenAppMedia
    items += thumbCaches
    items += strayInstallers
    items += chatBackups
    items += appLeftovers
    items += chatFiles
    items += brokenFiles
    items += rawPairs
    items += storiqOutputs

    // ---- compression candidates (Optimize tab): sizeable photos/videos that are not already junk
    val junkIds = items.filter { isSafeSuggestion(it) }.map { it.id }.toSet()
    val optimizable = buildList {
      images.filter { !it.isStorIQOutput && it.key !in junkIds && it.mime != "image/gif" &&
        (it.size >= PHOTO_COMPRESS_MIN || (it.mime == "image/png" && it.size >= PNG_COMPRESS_MIN)) }
        .forEach { add(it.toItem(FileCategory.LARGE_PHOTO, groupTag = if (it.mime == "image/png") "PNG · convert" else "Large photo")) }
      // Saved GIFs (not WhatsApp's stickers): much smaller as a short video.
      images.filter { it.mime == "image/gif" && !it.isStorIQOutput && !it.isWaStickerOrGif && it.key !in junkIds && it.size >= GIF_CONVERT_MIN }
        .forEach { add(it.toItem(FileCategory.LARGE_PHOTO, groupTag = "GIF · to video")) }
      // WhatsApp videos add up (often many GB), so smaller ones count there too.
      videos.filter { !it.isStorIQOutput && it.key !in junkIds && it.size >= (if (it.isWhatsApp) WA_VIDEO_COMPRESS_MIN else VIDEO_COMPRESS_MIN) }
        .forEach { add(it.toItem(FileCategory.LARGE_VIDEO)) }
    }.sortedByDescending { it.fileSizeBytes }

    // ---- 5. persist analysis cache, pruning files that no longer exist
    val present = (images + videos).map { it.key }.toSet()
    cacheDao.upsertAll(updates.values.toList())
    val stale = cache.keys.filter { it !in present }
    stale.chunked(500).forEach { cacheDao.deleteByUris(it) }

    // ---- 6. summary
    val (total, free) = deviceStorage()
    val reclaimable = items.filter { isSafeSuggestion(it) }.sumOf { it.fileSizeBytes }
    val flaggedVisual = items.count { it.source == FileSource.MEDIA_STORE && isSafeSuggestion(it) && !it.mimeType.startsWith("audio/") }
    val summary = StorageSummary(
      totalBytes = total,
      freeBytes = free,
      photosCount = images.size,
      photosBytes = images.sumOf { it.size },
      videosCount = videos.size,
      videosBytes = videos.sumOf { it.size },
      audioBytes = audio.sumOf { it.size },
      documentsBytes = documentsBytes,
      whatsappBytes = (images + videos + audio).filter { it.isWhatsApp }.sumOf { it.size },
      downloadsBytes = downloads.sumOf { it.fileSizeBytes },
      potentialCleanupBytes = reclaimable,
      protectedCount = (images.size + videos.size - flaggedVisual).coerceAtLeast(0),
      mediaBytesByVolume = (images + videos + audio).groupBy { it.volume }.mapValues { (_, v) -> v.sumOf { it.size } },
      hasScanned = true,
      lastScanMillis = System.currentTimeMillis()
    )
    onProgress(ScanProgress("Scan complete!", 1f))
    // Keep duplicate/similar groups together (biggest groups first, the kept file on top); others by size.
    val grouped = setOf(FileCategory.DUPLICATE, FileCategory.SIMILAR)
    val groupBytes = items.filter { it.category in grouped }.groupBy { it.category to it.groupTag }
      .mapValues { (_, v) -> v.sumOf { it.fileSizeBytes } }
    val ordered = items.sortedWith(
      compareByDescending<FileItem> { if (it.category in grouped) groupBytes[it.category to it.groupTag] ?: 0L else it.fileSizeBytes }
        .thenBy { if (it.category in grouped) it.groupTag else "" }
        .thenByDescending { it.isOriginal }
    )
    ScanResult(ordered, summary, optimizable)
  }

  // ---------------------------------------------------------------- smarter recognition (optional model)

  /** Photos with no fingerprint yet (or changed since): forward candidates first, then the rest, newest first. */
  private suspend fun smartPending(): List<RawMedia> {
    val have = vectorDao.all().associateBy { it.uri }
    val cache = cacheDao.all().associateBy { it.uri }
    val images = queryMedia(Kind.IMAGE).filter { it.size > 0 && !it.isStorIQOutput && !it.isWaStickerOrGif && it.mime != "image/gif" }
    // Fingerprints of photos that are gone.
    val present = images.map { it.key }.toHashSet()
    have.keys.filter { it !in present }.chunked(500).forEach { vectorDao.deleteByUris(it) }
    return images.filter { m -> have[m.key]?.let { it.sizeBytes == m.size && it.dateModified == m.dateModified } != true }
      .sortedWith(
        compareByDescending<RawMedia> { m -> cache[m.key]?.faceCount == 0 && (!m.isCamera || m.isWhatsApp) }
          .thenByDescending { it.isWhatsApp }
          .thenByDescending { it.dateMillis }
      )
  }

  suspend fun smartPendingCount(): Int = withContext(Dispatchers.IO) {
    if (!SmartRecognition.isReady(context, SmartRecognition.Feature.RECOGNITION)) 0 else smartPending().size
  }

  /**
   * Background pass with the optional picture model: one fingerprint per photo, saved every
   * [SAVE_EVERY] so it resumes after the phone locks. Returns how many photos were done.
   */
  suspend fun smartIndex(onProgress: (done: Int, total: Int) -> Unit): Int = withContext(Dispatchers.IO) {
    val model = ClipImage.get(context) ?: return@withContext 0
    val pending = smartPending()
    if (pending.isEmpty()) return@withContext 0
    var done = 0
    var saved = 0
    pending.chunked(SAVE_EVERY).forEach { chunk ->
      coroutineContext.ensureActive()
      val batch = chunk.mapNotNull { m ->
        val bmp = ImageAnalyzer.loadThumbnail(resolver, m.uri, SMART_EDGE)
        val row = bmp?.let {
          try {
            runCatching { PhotoVectorEntity(m.key, m.size, m.dateModified, ClipVectors.pack(model.embed(it))) }.getOrNull()
          } finally {
            it.recycle()
          }
        }
        onProgress(++done, pending.size)
        row
      }
      if (batch.isNotEmpty()) vectorDao.upsertAll(batch)
      saved += batch.size
    }
    saved
  }

  /**
   * Photos that best match words typed by the user (search needs both models). Every photo with a
   * fingerprint is searched, people included: this is for finding, not for suggesting.
   */
  suspend fun searchPhotos(query: FloatArray, limit: Int = SEARCH_LIMIT): List<FileItem> = withContext(Dispatchers.IO) {
    val byKey = queryMedia(Kind.IMAGE).associateBy { it.key }
    // Only photos still on the phone take part, so gone files don't skew the average.
    val rows = vectorDao.all().filter { it.uri in byKey }
    val scores = FloatArray(rows.size) { ClipScores.match(query, ClipVectors.unpack(rows[it].vec)) }
    ClipScores.pickMatches(scores, limit).mapNotNull { i ->
      byKey[rows[i].uri]?.toItem(FileCategory.SIMILAR, groupTag = "Search match")
    }
  }

  /** Photos (any storage) and received WhatsApp clips that still need on-device ML analysis. */
  suspend fun mlPendingCount(): Int = withContext(Dispatchers.IO) { mlPending().size }

  private suspend fun mlPending(): List<RawMedia> {
    // Clue rules changed since these photos were read: read their text again.
    val prefs = context.getSharedPreferences("storiq_ml", Context.MODE_PRIVATE)
    if (prefs.getInt("clues_version", 1) != PhotoTopics.CLUES_VERSION) {
      cacheDao.resetClues()
      prefs.edit().putInt("clues_version", PhotoTopics.CLUES_VERSION).apply()
    }
    val cache = cacheDao.all().associateBy { it.uri }
    val hidden = if (hasAllFilesAccess()) HiddenMedia.measure(context, queryHidden().filter { it.kind != Kind.AUDIO }) { _, _ -> } else emptyList()
    return (queryMedia(Kind.IMAGE) + queryMedia(Kind.VIDEO) + hidden).filter {
      val wanted = when (it.kind) {
        // Screenshots-folder files, sent copies, stickers, GIFs and StorIQ's own output are already classified.
        // Screenshots only once they're a week old: their text tells one-time ones (OTPs, payments, deliveries).
        Kind.IMAGE -> it.size > 0 && (!it.isScreenshot || System.currentTimeMillis() - it.dateMillis > ONE_TIME_AGE_MS) && !it.isWaSent && !it.isWaStickerOrGif && !it.isStorIQOutput && it.mime != "image/gif"
        Kind.VIDEO -> it.isWhatsApp && !it.isWaSent && it.durationMs in 1..WA_SHORT_VIDEO_MS
        Kind.AUDIO -> false
      }
      val c = cache[it.key]?.takeIf { c -> c.sizeBytes == it.size && c.dateModified == it.dateModified }
      // Not analysed yet; or a forward-able photo analysed before its text clues were kept.
      // WhatsApp folders copied into DCIM by a phone backup are still forwards: read their text too.
      // Text rules changed (ID cards, tickets): every photo's text is read once more, camera shots and faces too.
      wanted && (c?.faceCount == null || (it.kind == Kind.IMAGE && c.textClues == null))
    }.sortedWith(compareByDescending<RawMedia> { it.isWhatsApp }.thenByDescending { it.dateMillis }) // WhatsApp first, newest first
  }

  /**
   * Background pass after a scan: faces / labels / text for photos on every storage and received
   * WhatsApp clips, all on the phone.
   * Saves every [SAVE_EVERY] files so a locked phone or closed app resumes instead of starting over.
   * Returns how many files were analysed (0 = nothing new; models may still be downloading).
   */
  suspend fun sortMedia(onProgress: (done: Int, total: Int) -> Unit): Int = withContext(Dispatchers.IO) {
    val pending = mlPending()
    if (pending.isEmpty()) return@withContext 0
    val cache = cacheDao.all().associateBy { it.uri }
    val classifier = WhatsAppClassifier()
    val done = AtomicInteger()
    val analysed = AtomicInteger()
    try {
      pending.chunked(SAVE_EVERY).forEach { chunk ->
        val batch = java.util.concurrent.ConcurrentHashMap<String, AnalysisCacheEntity>()
        parallelForEach(chunk) { m ->
          val bmp = ImageAnalyzer.loadThumbnail(resolver, m.uri, WhatsAppClassifier.ML_EDGE)
          if (bmp != null) {
            try {
              val base = cache[m.key]?.takeIf { it.sizeBytes == m.size && it.dateModified == m.dateModified }
                ?: AnalysisCacheEntity(m.key, m.size, m.dateModified)
              if (base.faceCount == 0) {
                // Seen before: only the text and QR side is new.
                classifier.readText(bmp)?.let { t ->
                  batch[m.key] = if (t.faceCount > 0) base.copy(faceCount = t.faceCount, textClues = t.clues)
                  else base.copy(textChars = t.textChars, textClues = t.clues, seller = t.seller, textHash = t.textHash)
                }
              } else classifier.analyse(bmp)?.let { f ->
                batch[m.key] = base.copy(
                  faceCount = f.faceCount, textChars = f.textChars, labels = f.labels,
                  // With faces only the private signals (ID card, ticket) are kept: the photo stays personal.
                  textClues = f.clues, seller = if (f.faceCount > 0) null else f.seller,
                  textHash = if (f.faceCount > 0) null else f.textHash
                )
              }
            } finally {
              bmp.recycle()
            }
          }
          onProgress(done.incrementAndGet(), pending.size)
        }
        if (batch.isNotEmpty()) cacheDao.upsertAll(batch.values.toList())
        analysed.addAndGet(batch.size)
        // Models not downloaded yet: stop early rather than grinding through every file for nothing.
        if (batch.isEmpty() && done.get() >= SAVE_EVERY) return@withContext analysed.get().also {
          Log.w(TAG, "Media ML: models unavailable, will retry on next scan")
        }
      }
    } finally {
      classifier.close()
    }
    Log.i(TAG, "Media ML: analysed ${analysed.get()} of ${pending.size}")
    analysed.get()
  }

  // ---------------------------------------------------------------- queries

  private fun collectionFor(kind: Kind): Uri {
    val vol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.VOLUME_EXTERNAL else "external"
    return when (kind) {
      Kind.IMAGE -> MediaStore.Images.Media.getContentUri(vol)
      Kind.VIDEO -> MediaStore.Video.Media.getContentUri(vol)
      Kind.AUDIO -> MediaStore.Audio.Media.getContentUri(vol)
    }
  }

  @Suppress("DEPRECATION")
  private fun queryMedia(kind: Kind): List<RawMedia> {
    val collection = collectionFor(kind)
    val pathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.MediaColumns.RELATIVE_PATH else MediaStore.MediaColumns.DATA
    val projection = buildList {
      add(MediaStore.MediaColumns._ID)
      add(MediaStore.MediaColumns.DISPLAY_NAME)
      add(MediaStore.MediaColumns.SIZE)
      add(MediaStore.MediaColumns.DATE_MODIFIED)
      add(MediaStore.MediaColumns.DATE_ADDED)
      add(MediaStore.MediaColumns.MIME_TYPE)
      add(pathCol)
      if (kind != Kind.AUDIO) {
        add(MediaStore.MediaColumns.WIDTH)
        add(MediaStore.MediaColumns.HEIGHT)
        add(MediaStore.Images.ImageColumns.DATE_TAKEN)
      }
      if (kind != Kind.IMAGE) add(MediaStore.Video.VideoColumns.DURATION)
      if (kind == Kind.AUDIO) {
        add(MediaStore.Audio.AudioColumns.ARTIST)
        add(MediaStore.Audio.AudioColumns.ALBUM)
      }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(MediaStore.MediaColumns.VOLUME_NAME)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && kind != Kind.AUDIO) add(MediaStore.MediaColumns.OWNER_PACKAGE_NAME)
    }.toTypedArray()

    val out = ArrayList<RawMedia>()
    runCatching {
      resolver.query(collection, projection, null, null, null)?.use { c ->
        val idI = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
        val nameI = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
        val sizeI = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
        val modI = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
        val addI = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
        val mimeI = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
        val pathI = c.getColumnIndexOrThrow(pathCol)
        val wI = c.getColumnIndex(MediaStore.MediaColumns.WIDTH)
        val hI = c.getColumnIndex(MediaStore.MediaColumns.HEIGHT)
        val takenI = c.getColumnIndex(MediaStore.Images.ImageColumns.DATE_TAKEN)
        val durI = c.getColumnIndex(MediaStore.Video.VideoColumns.DURATION)
        val artistI = if (kind == Kind.AUDIO) c.getColumnIndex(MediaStore.Audio.AudioColumns.ARTIST) else -1
        val albumI = if (kind == Kind.AUDIO) c.getColumnIndex(MediaStore.Audio.AudioColumns.ALBUM) else -1
        val volI = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) c.getColumnIndex(MediaStore.MediaColumns.VOLUME_NAME) else -1
        val ownerI = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) c.getColumnIndex(MediaStore.MediaColumns.OWNER_PACKAGE_NAME) else -1
        while (c.moveToNext()) {
          val id = c.getLong(idI)
          val modified = c.getLong(modI)
          val taken = if (takenI >= 0) c.getLong(takenI) else 0L
          val date = when {
            taken > 0 -> taken
            modified > 0 -> modified * 1000
            else -> c.getLong(addI) * 1000
          }
          out += RawMedia(
            id = id,
            uri = ContentUris.withAppendedId(collection, id),
            name = c.getString(nameI) ?: "Unnamed",
            size = c.getLong(sizeI),
            dateMillis = date,
            dateModified = modified,
            width = if (wI >= 0) c.getInt(wI) else 0,
            height = if (hI >= 0) c.getInt(hI) else 0,
            mime = c.getString(mimeI) ?: "",
            path = c.getString(pathI) ?: "",
            durationMs = if (durI >= 0) c.getLong(durI) else 0L,
            kind = kind,
            volume = if (volI >= 0) c.getString(volI).orEmpty() else MediaStore.VOLUME_EXTERNAL_PRIMARY,
            artist = if (artistI >= 0) c.getString(artistI).orEmpty().takeUnless { it == "<unknown>" }.orEmpty() else "",
            album = if (albumI >= 0) c.getString(albumI).orEmpty() else "",
            owner = if (ownerI >= 0) c.getString(ownerI).orEmpty() else ""
          )
        }
      }
    }.onFailure { Log.w(TAG, "Media query failed for $kind", it) }
    return out
  }

  /**
   * Photos, videos and audio in folders the gallery skips (.nomedia): Android lists them as plain
   * files (media type "none"), with no size in pixels or length. Folders starting with a dot
   * (thumbnail caches, viewed statuses, StorIQ's vault) stay out.
   */
  @Suppress("DEPRECATION")
  private fun queryHidden(): List<RawMedia> {
    val uri = MediaStore.Files.getContentUri("external")
    val pathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.MediaColumns.RELATIVE_PATH else MediaStore.MediaColumns.DATA
    val projection = buildList {
      add(MediaStore.MediaColumns._ID); add(MediaStore.MediaColumns.DISPLAY_NAME); add(MediaStore.MediaColumns.SIZE)
      add(MediaStore.MediaColumns.DATE_MODIFIED); add(MediaStore.MediaColumns.DATE_ADDED); add(MediaStore.MediaColumns.MIME_TYPE); add(pathCol)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) { add(MediaStore.MediaColumns.VOLUME_NAME); add(MediaStore.MediaColumns.OWNER_PACKAGE_NAME) }
    }.toTypedArray()
    val sel = "${MediaStore.Files.FileColumns.MEDIA_TYPE}=0 AND ${MediaStore.MediaColumns.SIZE}>0 AND " +
      "(${MediaStore.MediaColumns.MIME_TYPE} LIKE 'image/%' OR ${MediaStore.MediaColumns.MIME_TYPE} LIKE 'video/%' OR ${MediaStore.MediaColumns.MIME_TYPE} LIKE 'audio/%') AND " +
      "$pathCol NOT LIKE '%/.%' AND $pathCol NOT LIKE '.%'"
    val out = ArrayList<RawMedia>()
    runCatching {
      resolver.query(uri, projection, sel, null, null)?.use { c ->
        val idI = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
        val nameI = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
        val sizeI = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
        val modI = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
        val addI = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
        val mimeI = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
        val pathI = c.getColumnIndexOrThrow(pathCol)
        val volI = c.getColumnIndex(MediaStore.MediaColumns.VOLUME_NAME)
        val ownerI = c.getColumnIndex(MediaStore.MediaColumns.OWNER_PACKAGE_NAME)
        while (c.moveToNext()) {
          val mime = c.getString(mimeI) ?: continue
          val kind = when { mime.startsWith("image/") -> Kind.IMAGE; mime.startsWith("video/") -> Kind.VIDEO; else -> Kind.AUDIO }
          val id = c.getLong(idI)
          val modified = c.getLong(modI)
          out += RawMedia(
            id = id, uri = ContentUris.withAppendedId(uri, id), name = c.getString(nameI) ?: "Unnamed", size = c.getLong(sizeI),
            dateMillis = if (modified > 0) modified * 1000 else c.getLong(addI) * 1000, dateModified = modified,
            width = 0, height = 0, mime = mime, path = c.getString(pathI) ?: "", durationMs = 0L, kind = kind,
            volume = if (volI >= 0) c.getString(volI).orEmpty() else MediaStore.VOLUME_EXTERNAL_PRIMARY,
            owner = if (ownerI >= 0) c.getString(ownerI).orEmpty() else "", hidden = true
          )
        }
      }
    }.onFailure { Log.w(TAG, "Hidden media query failed", it) }
    return out
  }

  /** Measures hidden media (pixels, length) once, cached by file version; a time budget per scan. */
  private object HiddenMedia {
    private const val CACHE = "hidden_media.json"
    private const val BUDGET_MS = 25_000L

    fun measure(context: Context, items: List<RawMedia>, onProgress: (Int, Int) -> Unit): List<RawMedia> {
      if (items.isEmpty()) return items
      val file = java.io.File(context.filesDir, CACHE)
      val old = runCatching { org.json.JSONObject(file.readText()) }.getOrDefault(org.json.JSONObject())
      val keep = org.json.JSONObject()
      val start = android.os.SystemClock.elapsedRealtime()
      var measured = 0
      val out = items.mapIndexed { i, m ->
        val stamp = "${m.size}:${m.dateModified}"
        val hit = old.optString(m.key).split('|').takeIf { it.size == 4 && it[0] == stamp }
        val dims = hit?.let { Triple(it[1].toInt(), it[2].toInt(), it[3].toLong()) }
          ?: if (android.os.SystemClock.elapsedRealtime() - start < BUDGET_MS) {
            if (i % 200 == 0) onProgress(i, items.size)
            measured++
            read(context, m)
          } else null
        if (dims == null) m else {
          keep.put(m.key, "$stamp|${dims.first}|${dims.second}|${dims.third}")
          m.copy(width = dims.first, height = dims.second, durationMs = dims.third)
        }
      }
      if (measured > 0 || keep.length() != old.length()) runCatching { file.writeText(keep.toString()) }
      return out
    }

    private fun read(context: Context, m: RawMedia): Triple<Int, Int, Long> = runCatching {
      when (m.kind) {
        Kind.IMAGE -> {
          val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
          context.contentResolver.openInputStream(m.uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, o) }
          Triple(o.outWidth.coerceAtLeast(0), o.outHeight.coerceAtLeast(0), 0L)
        }
        else -> {
          val r = android.media.MediaMetadataRetriever()
          try {
            r.setDataSource(context, m.uri)
            fun num(k: Int) = r.extractMetadata(k)?.toLongOrNull() ?: 0L
            Triple(
              num(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt(),
              num(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt(),
              num(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
            )
          } finally { r.release() }
        }
      }
    }.getOrDefault(Triple(0, 0, 0L))
  }

  private fun queryDocumentsBytes(): Long = runCatching {
    val uri = MediaStore.Files.getContentUri("external")
    resolver.query(
      uri, arrayOf(MediaStore.Files.FileColumns.SIZE),
      // Photos/videos/audio the gallery hides are counted with their own kind, not here.
      "${MediaStore.Files.FileColumns.MEDIA_TYPE}=? AND ${MediaStore.Files.FileColumns.MIME_TYPE} IS NOT NULL AND " +
        "${MediaStore.Files.FileColumns.MIME_TYPE} NOT LIKE 'image/%' AND ${MediaStore.Files.FileColumns.MIME_TYPE} NOT LIKE 'video/%' AND " +
        "${MediaStore.Files.FileColumns.MIME_TYPE} NOT LIKE 'audio/%'",
      arrayOf(MediaStore.Files.FileColumns.MEDIA_TYPE_NONE.toString()), null
    )?.use { c ->
      var sum = 0L
      while (c.moveToNext()) sum += c.getLong(0)
      sum
    } ?: 0L
  }.getOrDefault(0L)

  /**
   * Files apps keep under Android/media that the gallery never shows (folders with .nomedia, dot
   * folders): Telegram downloads, WhatsApp's viewed statuses and trash, Instagram drafts…
   * Anything the media library indexes is left out (the other checks cover it). 100 KB and up.
   */
  @Suppress("DEPRECATION")
  private fun scanHiddenAppMedia(): List<FileItem> = runCatching {
    val root = File(Environment.getExternalStorageDirectory(), "Android/media")
    val apps = root.listFiles()?.filter { it.isDirectory && it.name != context.packageName } ?: return emptyList()
    val indexed = HashSet<String>()
    context.contentResolver.query(
      MediaStore.Files.getContentUri("external"), arrayOf(MediaStore.MediaColumns.DATA),
      "${MediaStore.MediaColumns.DATA} LIKE ?", arrayOf("%/Android/media/%"), null
    )?.use { c -> while (c.moveToNext()) c.getString(0)?.let { indexed += it } }
    val pm = context.packageManager
    val out = mutableListOf<FileItem>()
    apps.forEach { dir ->
      val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(dir.name, 0)).toString() }.getOrDefault(dir.name)
      dir.walkTopDown().maxDepth(8).filter { it.isFile && it.length() >= HIDDEN_MIN_BYTES && it.absolutePath !in indexed && it.name != ".nomedia" }
        .forEach { f ->
          val ext = f.extension.lowercase()
          val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
          val sub = f.parentFile?.name.orEmpty()
          out += FileItem(
            id = "file:${f.absolutePath}", title = f.name, category = FileCategory.HIDDEN_APP_MEDIA,
            fileSize = Formatters.size(f.length()), fileSizeBytes = f.length(),
            date = Formatters.date(f.lastModified()), dateMillis = f.lastModified(),
            groupTag = "$label · $sub", filePath = f.absolutePath, uri = Uri.fromFile(f), mimeType = mime,
            source = FileSource.FILE_SYSTEM, storage = "Phone", folder = sub
          )
        }
    }
    out.sortedByDescending { it.fileSizeBytes }
  }.onFailure { Log.w(TAG, "Hidden app media scan failed", it) }.getOrDefault(emptyList())

  /**
   * Gallery thumbnail caches (DCIM/.thumbnails and the like): small copies of every photo that the
   * gallery rebuilds when needed. One item per folder; deleting it empties the folder.
   */
  private fun scanThumbCaches(): List<FileItem> = runCatching {
    val root = Environment.getExternalStorageDirectory()
    val dirs = buildList {
      listOf("DCIM", "Pictures").forEach { top ->
        val t = File(root, top)
        add(File(t, ".thumbnails"))
        t.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }?.forEach { add(File(it, ".thumbnails")) }
      }
    }.filter { it.isDirectory }.distinctBy { it.absolutePath }
    dirs.mapNotNull { d ->
      val files = d.walkTopDown().maxDepth(4).filter { it.isFile }.toList()
      val bytes = files.sumOf { it.length() }
      if (bytes < THUMB_CACHE_MIN) return@mapNotNull null
      val newest = files.maxOf { it.lastModified() }
      val where = d.parentFile?.relativeTo(root)?.path.orEmpty()
      FileItem(
        id = "file:${d.absolutePath}", title = "$where/.thumbnails", category = FileCategory.THUMB_CACHE,
        fileSize = Formatters.size(bytes), fileSizeBytes = bytes,
        date = Formatters.date(newest), dateMillis = newest,
        groupTag = "${files.size} cached thumbnails · rebuilt when needed", filePath = d.absolutePath,
        mimeType = "inode/directory", source = FileSource.FILE_SYSTEM, storage = "Phone", folder = where
      )
    }.sortedByDescending { it.fileSizeBytes }
  }.onFailure { Log.w(TAG, "Thumbnail cache scan failed", it) }.getOrDefault(emptyList())

  @Suppress("DEPRECATION")
  private fun scanDownloads(): List<FileItem> {
    val root = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
    if (!root.exists()) return emptyList()
    val out = mutableListOf<FileItem>()
    val all = root.walkTopDown().maxDepth(4).filter { it.isFile }.toList()
    // The same file downloaded twice ("report (1).pdf"): same size, then same bytes. The oldest copy stays.
    // Photos, videos and songs are left to the media duplicate check.
    val extraCopies = all.filter { it.length() > 0 && it.extension.lowercase() !in ALL_MEDIA_EXT }
      .groupBy { it.length() }.values.filter { it.size > 1 }
      .flatMap { same -> same.mapNotNull { f -> ImageAnalyzer.fileHash(f)?.let { it to f } }.groupBy({ it.first }, { it.second }).values }
      .filter { it.size > 1 }
      .flatMap { copies -> copies.sortedBy { it.lastModified() }.drop(1) }
      .map { it.absolutePath }.toSet()
    all.forEach { f ->
      val ext = f.extension.lowercase()
      val tag = when {
        f.absolutePath in extraCopies -> DUPLICATE_DOWNLOAD
        ext == "apk" -> installerTag(f)
        ext in INSTALLER_EXT -> "Installer package"
        ext in ARCHIVE_EXT -> "Archive"
        ext in PARTIAL_EXT -> "Incomplete download"
        f.length() >= LARGE_VIDEO_BYTES && ext !in MEDIA_EXT -> "Large download"
        else -> null
      } ?: return@forEach
      out += FileItem(
        id = "file:${f.absolutePath}",
        title = f.name,
        category = FileCategory.DOWNLOADS_CACHE,
        fileSize = Formatters.size(f.length()),
        fileSizeBytes = f.length(),
        date = Formatters.date(f.lastModified()),
        dateMillis = f.lastModified(),
        groupTag = tag,
        filePath = f.absolutePath,
        uri = Uri.fromFile(f),
        mimeType = if (ext in INSTALLER_EXT) "application/vnd.android.package-archive" else "application/octet-stream",
        source = FileSource.FILE_SYSTEM
      )
    }
    return out
  }

  /**
   * An .apk is only needed until the app is installed. Tells whether the app is already on the
   * phone (same or newer version): then the installer is safe to delete.
   */
  private fun installerTag(f: java.io.File): String = runCatching {
    val pm = context.packageManager
    val apk = pm.getPackageArchiveInfo(f.absolutePath, 0) ?: return "Installer package"
    val installed = runCatching { pm.getPackageInfo(apk.packageName, 0) }.getOrNull() ?: return "Installer · app not installed"
    @Suppress("DEPRECATION")
    fun code(p: android.content.pm.PackageInfo) =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) p.longVersionCode else p.versionCode.toLong()
    when {
      code(installed) > code(apk) -> INSTALLER_OLDER
      else -> INSTALLER_INSTALLED
    }
  }.getOrDefault("Installer package")

  /**
   * Installers (.apk) outside Download: Bluetooth, WhatsApp Documents, Telegram and the like. Only
   * ones whose app is already installed are listed (the same or a newer version): then they're
   * not needed any more.
   */
  @Suppress("DEPRECATION")
  private fun scanStrayInstallers(): List<FileItem> = runCatching {
    val root = Environment.getExternalStorageDirectory()
    val skip = setOf("Download", "Android")
    root.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith('.') && it.name !in skip }
      .flatMap { top -> top.walkTopDown().maxDepth(6).onEnter { !it.name.startsWith('.') }.filter { it.isFile && it.extension.equals("apk", true) }.toList() }
      .plus(
        // WhatsApp keeps received documents under Android/media.
        listOf("com.whatsapp/WhatsApp", "com.whatsapp.w4b/WhatsApp Business", "org.telegram.messenger/Telegram")
          .map { java.io.File(root, "Android/media/$it") }.filter { it.isDirectory }
          .flatMap { d -> d.walkTopDown().maxDepth(6).filter { it.isFile && it.extension.equals("apk", true) }.toList() }
      )
      .mapNotNull { f ->
        val tag = installerTag(f)
        if (tag != INSTALLER_INSTALLED && tag != INSTALLER_OLDER) return@mapNotNull null
        FileItem(
          id = "file:${f.absolutePath}", title = f.name, category = FileCategory.DOWNLOADS_CACHE,
          fileSize = Formatters.size(f.length()), fileSizeBytes = f.length(),
          date = Formatters.date(f.lastModified()), dateMillis = f.lastModified(),
          groupTag = tag, filePath = f.absolutePath, uri = Uri.fromFile(f),
          mimeType = "application/vnd.android.package-archive", source = FileSource.FILE_SYSTEM,
          folder = f.parentFile?.name.orEmpty(), storage = "Phone"
        )
      }
  }.onFailure { Log.w(TAG, "Installer scan failed", it) }.getOrDefault(emptyList())

  /**
   * WhatsApp's daily chat backups (msgstore-2026-12-01.1.db.crypt14…). WhatsApp writes one a day
   * and keeps a week or more; only the newest is ever used to restore, and msgstore.db.crypt14
   * (the latest) is never listed. So every dated one except the newest is safe to delete.
   */
  @Suppress("DEPRECATION")
  internal fun scanChatBackups(roots: List<java.io.File> = chatBackupFolders()): List<FileItem> = runCatching {
    roots.filter { it.isDirectory }.flatMap { dir ->
      val dated = dir.listFiles().orEmpty().filter { it.isFile && OLD_BACKUP.matches(it.name) }.sortedByDescending { it.name }
      val app = if (dir.absolutePath.contains("w4b") || dir.absolutePath.contains("Business")) "WhatsApp Business" else "WhatsApp"
      dated.drop(1).map { f ->
        FileItem(
          id = "file:${f.absolutePath}", title = f.name, category = FileCategory.OLD_CHAT_BACKUP,
          fileSize = Formatters.size(f.length()), fileSizeBytes = f.length(),
          date = Formatters.date(f.lastModified()), dateMillis = f.lastModified(),
          groupTag = "Older $app chat backup · the newest is kept", filePath = f.absolutePath, uri = Uri.fromFile(f),
          mimeType = "application/octet-stream", source = FileSource.FILE_SYSTEM, folder = app, storage = "Phone"
        )
      }
    }.sortedByDescending { it.dateMillis }
  }.onFailure { Log.w(TAG, "Chat backup scan failed", it) }.getOrDefault(emptyList())

  @Suppress("DEPRECATION")
  private fun chatBackupFolders(): List<java.io.File> {
    val root = Environment.getExternalStorageDirectory()
    return listOf(
      "Android/media/com.whatsapp/WhatsApp/Databases", "Android/media/com.whatsapp.w4b/WhatsApp Business/Databases",
      "WhatsApp/Databases", "WhatsApp Business/Databases"
    ).map { java.io.File(root, it) }
  }

  /**
   * Folders apps leave behind under Android/media and Android/obb after they're uninstalled: no
   * app will ever use them again. One item per folder.
   */
  @Suppress("DEPRECATION")
  private fun scanAppLeftovers(): List<FileItem> = runCatching {
    val root = Environment.getExternalStorageDirectory()
    val pm = context.packageManager
    fun installed(pkg: String) = runCatching { pm.getPackageInfo(pkg, 0); true }.getOrDefault(false)
    listOf("Android/media", "Android/obb").flatMap { base ->
      java.io.File(root, base).listFiles().orEmpty().filter { it.isDirectory && it.name.contains('.') && !installed(it.name) }.mapNotNull { d ->
        val files = d.walkTopDown().filter { it.isFile }.toList()
        val bytes = files.sumOf { it.length() }
        if (files.isEmpty()) return@mapNotNull null
        val newest = files.maxOf { it.lastModified() }
        FileItem(
          id = "file:${d.absolutePath}", title = d.name, category = FileCategory.APP_LEFTOVER,
          fileSize = Formatters.size(bytes), fileSizeBytes = bytes,
          date = Formatters.date(newest), dateMillis = newest,
          groupTag = "${files.size} files left by an app that's no longer installed", filePath = d.absolutePath,
          mimeType = "inode/directory", source = FileSource.FILE_SYSTEM, storage = "Phone", folder = base
        )
      }
    }.sortedByDescending { it.fileSizeBytes }
  }.onFailure { Log.w(TAG, "Leftover folder scan failed", it) }.getOrDefault(emptyList())

  /**
   * Files that can't be used: 0-byte files, photos and videos that won't open (the media library
   * found no size or length and the file doesn't start like any picture or video), and saves that
   * never finished (".pending-" files older than two days).
   */
  @Suppress("DEPRECATION")
  private fun scanBrokenFiles(): List<FileItem> = runCatching {
    val root = Environment.getExternalStorageDirectory()
    val now = System.currentTimeMillis()
    val out = LinkedHashMap<String, FileItem>()
    fun add(f: File, tag: String) { if (f.isFile) fileItem(f, FileCategory.BROKEN_FILE, tag).let { out[it.id] = it } }
    val c = MediaStore.MediaColumns.DATA
    val sizeCol = MediaStore.MediaColumns.SIZE
    // 0 bytes, anywhere the media library looks.
    context.contentResolver.query(
      MediaStore.Files.getContentUri("external"), arrayOf(c),
      "$sizeCol = 0 AND $c NOT LIKE ? AND $c NOT LIKE ?", arrayOf("%/Android/data/%", "%/Android/obb/%"), null
    )?.use { cur -> while (cur.moveToNext()) cur.getString(0)?.let { File(it) }?.takeIf { !it.name.startsWith('.') && it.length() == 0L }?.let { add(it, BROKEN_EMPTY) } }
    // Photos with no size and videos with no length: open the first bytes to be sure.
    val suspects = ArrayList<File>()
    context.contentResolver.query(
      MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(c),
      "(${MediaStore.Images.Media.WIDTH} IS NULL OR ${MediaStore.Images.Media.WIDTH} = 0) AND $sizeCol > 0", null, null
    )?.use { cur -> while (cur.moveToNext()) cur.getString(0)?.let { suspects += File(it) } }
    context.contentResolver.query(
      MediaStore.Video.Media.EXTERNAL_CONTENT_URI, arrayOf(c),
      "(${MediaStore.Video.Media.DURATION} IS NULL OR ${MediaStore.Video.Media.DURATION} = 0) AND $sizeCol > 0", null, null
    )?.use { cur -> while (cur.moveToNext()) cur.getString(0)?.let { suspects += File(it) } }
    suspects.filter { it.isFile && wontOpen(it) }.forEach { add(it, BROKEN_WONT_OPEN) }
    // Saves that never finished.
    findPendingLeftovers(root, now).forEach { add(it, BROKEN_UNFINISHED) }
    out.values.sortedByDescending { it.fileSizeBytes }
  }.onFailure { Log.w(TAG, "Broken files scan failed", it) }.getOrDefault(emptyList())

  @Suppress("DEPRECATION")
  private fun findRawPairs(): List<FileItem> = runCatching {
    rawPairs(Environment.getExternalStorageDirectory()).map { fileItem(it, FileCategory.RAW_PAIR, RAW_PAIR_TAG) }.sortedByDescending { it.fileSizeBytes }
  }.onFailure { Log.w(TAG, "RAW pairs scan failed", it) }.getOrDefault(emptyList())

  @Suppress("DEPRECATION")
  private fun findStorIQOutputs(): List<FileItem> = runCatching {
    storiqOutputs(Environment.getExternalStorageDirectory(), System.currentTimeMillis())
      .map { (f, tag) -> fileItem(f, FileCategory.STORIQ_OUTPUT, tag) }.sortedByDescending { it.fileSizeBytes }
  }.onFailure { Log.w(TAG, "StorIQ files scan failed", it) }.getOrDefault(emptyList())

  /**
   * Folders with no files anywhere inside them. Only the outermost empty folder is listed
   * (deleting it removes the empty ones inside). Android/, hidden folders and the standard
   * folders (DCIM, Music, Download…) are left alone, and so are folders changed this week.
   */
  @Suppress("DEPRECATION")
  private fun scanEmptyFolders(): List<FileItem> {
    val root = Environment.getExternalStorageDirectory()
    val recent = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
    val out = mutableListOf<FileItem>()
    // Returns true when [dir] holds no files at any depth.
    fun isEmptyTree(dir: java.io.File, depth: Int): Boolean {
      val children = dir.listFiles() ?: return false
      if (depth > 12) return false
      var empty = true
      val emptyKids = mutableListOf<java.io.File>()
      for (c in children) {
        if (c.isFile) empty = false
        else if (c.name.startsWith('.')) empty = false // hidden: may hold app data
        else if (isEmptyTree(c, depth + 1)) emptyKids += c else empty = false
      }
      if (!empty) {
        // This folder has files: its empty subfolders are the ones to report.
        emptyKids.filter { it.lastModified() < recent }.forEach { d ->
          out += FileItem(
            id = "file:${d.absolutePath}",
            title = d.name,
            category = FileCategory.EMPTY_FOLDER,
            fileSize = "Empty",
            fileSizeBytes = 0L,
            date = Formatters.date(d.lastModified()),
            dateMillis = d.lastModified(),
            groupTag = "Empty folder",
            filePath = d.absolutePath,
            folder = d.parentFile?.let { p -> if (p == root) "Phone storage" else p.name }.orEmpty(),
            mimeType = "inode/directory",
            source = FileSource.FILE_SYSTEM,
            storage = "Phone"
          )
        }
      }
      return empty
    }
    runCatching {
      root.listFiles()?.forEach { top ->
        if (!top.isDirectory || top.name.startsWith('.') || top.name in KEEP_FOLDERS) return@forEach
        if (isEmptyTree(top, 1)) {
          if (top.lastModified() < recent) out += FileItem(
            id = "file:${top.absolutePath}", title = top.name, category = FileCategory.EMPTY_FOLDER,
            fileSize = "Empty", fileSizeBytes = 0L, date = Formatters.date(top.lastModified()), dateMillis = top.lastModified(),
            groupTag = "Empty folder", filePath = top.absolutePath, folder = "Phone storage",
            mimeType = "inode/directory", source = FileSource.FILE_SYSTEM, storage = "Phone"
          )
        }
      }
      // Empty subfolders inside the standard folders are fine to list too.
      KEEP_FOLDERS.map { java.io.File(root, it) }.filter { it.isDirectory }.forEach { isEmptyTree(it, 1) }
    }.onFailure { Log.w(TAG, "Empty folder scan failed", it) }
    return out.sortedBy { it.filePath }
  }

  /**
   * Large (50 MB+) non-media files not modified for 6+ months anywhere on the phone's storage:
   * old backups, archives, disk images, PDFs, game data… Photos, videos and music are left to their
   * own tabs. Files already listed under Downloads ([skip]) aren't repeated.
   */
  @Suppress("DEPRECATION")
  private fun scanLargeOldFiles(skip: Set<String>): List<FileItem> {
    val root = Environment.getExternalStorageDirectory()
    val androidDir = java.io.File(root, "Android")
    val cutoff = System.currentTimeMillis() - OLD_FILE_MS
    val out = mutableListOf<FileItem>()
    runCatching {
      root.walkTopDown()
        .onEnter { d -> d != androidDir && !d.name.startsWith('.') }
        .maxDepth(10)
        .filter { it.isFile }
        .forEach { f ->
          val ext = f.extension.lowercase()
          if (ext in ALL_MEDIA_EXT) return@forEach
          val size = f.length()
          if (size < OLD_FILE_BYTES || f.lastModified() > cutoff) return@forEach
          val id = "file:${f.absolutePath}"
          if (id in skip) return@forEach
          out += FileItem(
            id = id,
            title = f.name,
            category = FileCategory.LARGE_OLD_FILE,
            fileSize = Formatters.size(size),
            fileSizeBytes = size,
            date = Formatters.date(f.lastModified()),
            dateMillis = f.lastModified(),
            groupTag = when (ext) {
              in INSTALLER_EXT -> "Installer"
              in ARCHIVE_EXT -> "Archive"
              "pdf", "doc", "docx", "ppt", "pptx", "xls", "xlsx", "epub" -> "Document"
              "iso", "img", "bin", "bak", "backup", "db", "ab" -> "Backup / disk image"
              else -> "Other file"
            },
            filePath = f.absolutePath,
            folder = f.parentFile?.name.orEmpty(),
            uri = Uri.fromFile(f),
            mimeType = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream",
            source = FileSource.FILE_SYSTEM,
            storage = "Phone"
          )
        }
    }.onFailure { Log.w(TAG, "Old files scan failed", it) }
    return out.sortedByDescending { it.fileSizeBytes }
  }

  /** Frames of one camera burst share this key; null when the file isn't part of a burst. */
  private fun burstKey(m: RawMedia): String? {
    val n = m.name.substringBeforeLast('.')
    BURST_NAME.find(n)?.let { return m.path + "|" + n.substring(0, it.range.first).lowercase() }
    // A "Burst" folder holds many bursts: frames of one burst are taken within the same few seconds.
    if (m.path.contains("burst", ignoreCase = true)) return m.path.lowercase() + "|" + m.dateMillis / 10_000
    return null
  }

  /** Names editing apps give their saves ("…_edited", "…-01", Snapseed, PicsArt, Lightroom…). */
  private fun looksEdited(m: RawMedia): Boolean =
    EDIT_HINTS.any { m.name.contains(it, ignoreCase = true) || m.path.contains(it, ignoreCase = true) }

  /** What a one-time screenshot shows, from the words read in it; null for anything else. */
  private fun oneTimeKind(e: AnalysisCacheEntity): String? {
    val c = PhotoTopics.parseClues(e.textClues)
    return when {
      PhotoTopics.Clue.OTP in c -> "OTP or verification code"
      PhotoTopics.Clue.DELIVERY in c -> "Order or delivery update"
      PhotoTopics.Clue.PAYMENT in c || PhotoTopics.Clue.QR_UPI in c -> "Payment or bank message"
      else -> null
    }
  }

  private fun RawMedia.folderName(): String =
    path.trimEnd('/').substringBeforeLast('/', "").substringAfterLast('/').ifEmpty { "another folder" }

  /** ML Kit label names with their confidence, from the cached "Name:0.83,…" string. */
  private fun labelMap(e: AnalysisCacheEntity): Map<String, Double> = e.labels.orEmpty().split(',').mapNotNull { part ->
    val name = part.substringBefore(':').trim()
    if (name.isEmpty()) null else name.lowercase() to (part.substringAfter(':', "0").toDoubleOrNull() ?: 0.0)
  }.toMap()

  /** A camera photo of a monitor, TV or laptop screen (no people). */
  private fun isScreenPhoto(e: AnalysisCacheEntity): Boolean {
    if (e.faceCount != 0) return false
    val l = labelMap(e)
    return SCREEN_LABELS.any { (l[it] ?: 0.0) >= 0.7 }
  }

  /** Nothing in the picture but a floor, ceiling or wall: a shot taken by accident. */
  private fun isFloorShot(e: AnalysisCacheEntity): Boolean {
    if (e.faceCount != 0 || (e.textChars ?: 0) > 10) return false
    val l = labelMap(e)
    if (l.isEmpty() || l.keys.none { it in SURFACE_LABELS }) return false
    return l.keys.all { it in SURFACE_LABELS || it in PLAIN_LABELS }
  }

  /** The brightest of three frames (20%, 50%, 80% through), 0..255; null when the video can't be read. */
  private fun videoBrightness(m: RawMedia): Double? = runCatching {
    val r = android.media.MediaMetadataRetriever()
    try {
      r.setDataSource(context, m.uri)
      val dur = m.durationMs.takeIf { it > 0 } ?: r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
      listOf(0.2, 0.5, 0.8).mapNotNull { f ->
        val us = (dur * f * 1000).toLong()
        val frame = if (Build.VERSION.SDK_INT >= 27)
          r.getScaledFrameAtTime(us, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 160)
        else r.getFrameAtTime(us, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        frame?.let { bmp -> try { ImageAnalyzer.brightness(bmp) } finally { bmp.recycle() } }
      }.maxOrNull()
    } finally {
      r.release()
    }
  }.onFailure { Log.w(TAG, "Video frames failed: ${it.javaClass.simpleName}") }.getOrNull()

  private fun RawMedia.toItem(
    category: FileCategory,
    isOriginal: Boolean = false,
    groupTag: String = "",
    confidence: Float = 1f,
    bucket: WhatsAppBucket? = null,
    forward: Forward? = null
  ) = FileItem(
    id = key,
    title = name,
    category = category,
    fileSize = Formatters.size(size),
    fileSizeBytes = size,
    date = Formatters.date(dateMillis),
    resolution = if (width > 0 && height > 0) "$width x $height" else mime.substringAfter('/').uppercase(),
    duration = Formatters.duration(durationMs),
    confidenceScore = confidence,
    isOriginal = isOriginal,
    groupTag = groupTag,
    uri = uri,
    mimeType = mime,
    dateMillis = dateMillis,
    source = FileSource.MEDIA_STORE,
    width = width,
    height = height,
    durationMs = durationMs,
    bucket = bucket,
    topic = forward?.topic?.label.orEmpty(),
    seller = forward?.seller.orEmpty(),
    artist = artist,
    album = album,
    folder = path.removeSuffix(name).trimEnd('/').substringAfterLast('/'),
    storage = storageLabel,
    origin = if (kind == Kind.AUDIO) "" else origin
  )

  /** Where the file came from: its folder, else the app Android says saved it. */
  private val RawMedia.origin: String
    get() = originOf(path, name, kind == Kind.VIDEO, storageLabel, ownerOrigin(owner) { appName(it) })

  private val appNames = java.util.concurrent.ConcurrentHashMap<String, String>()

  /** An installed app's name ("" when it is gone or hidden from StorIQ). */
  private fun appName(pkg: String): String? = appNames.getOrPut(pkg) {
    runCatching {
      val pm = context.packageManager
      pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault("")
  }.ifBlank { null }

  private val RawMedia.storageLabel: String
    get() = volumeLabels[volume.lowercase()] ?: if (volume.isBlank() || volume == "external" || volume == MediaStore.VOLUME_EXTERNAL_PRIMARY) "Phone" else "SD card"

  /** Quick audio-only re-read of the media library (new, renamed or deleted songs). */
  suspend fun scanAudio(): List<FileItem> = withContext(Dispatchers.IO) {
    queryMedia(Kind.AUDIO).filter { !it.isWhatsApp && it.size > 0 }.map { it.toItem(FileCategory.AUDIO, groupTag = audioKind(it)) }
  }

  private fun audioKind(m: RawMedia): String {
    val p = (m.path + "/" + m.name).lowercase()
    return when {
      "call" in p && ("record" in p || "rec" in p.split('/', '_', ' ', '-')) -> AUDIO_CALL
      "record" in p || "voice" in p || "sound recorder" in p -> AUDIO_RECORDING
      "ringtone" in p || "notification" in p || "alarm" in p -> AUDIO_TONE
      else -> AUDIO_MUSIC
    }
  }

  private fun isOld(m: RawMedia) = System.currentTimeMillis() - m.dateMillis > OLD_MS

  private suspend fun <T> parallelForEach(items: List<T>, block: suspend (T) -> Unit) = coroutineScope {
    if (items.isEmpty()) return@coroutineScope
    val chunkSize = (items.size + PARALLELISM - 1) / PARALLELISM
    items.chunked(chunkSize).map { chunk ->
      async(Dispatchers.IO) {
        chunk.forEach {
          ensureActive()
          runCatching { block(it) }.onFailure { e -> Log.w(TAG, "Analysis failed", e) }
        }
      }
    }.awaitAll()
  }

  companion object {
    const val BROKEN_EMPTY = "Empty file (0 bytes)"
    const val BROKEN_WONT_OPEN = "Won't open"
    const val BROKEN_UNFINISHED = "Save that never finished"
    const val RAW_PAIR_TAG = "RAW copy · the JPG stays"
    private val RAW_EXT = setOf("dng", "cr2", "cr3", "nef", "arw", "raf", "orf", "rw2", "pef", "srw")
    private val JPG_EXT = setOf("jpg", "jpeg", "heic", "heif")
    private val PICTURE_EXT = setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp")
    private val VIDEO_EXT = setOf("mp4", "m4v", "mov", "3gp", "mkv", "webm", "avi")

    internal fun fileItem(f: File, category: FileCategory, tag: String): FileItem {
      val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "application/octet-stream"
      return FileItem(
        id = "file:${f.absolutePath}", title = f.name, category = category,
        fileSize = Formatters.size(f.length()), fileSizeBytes = f.length(),
        date = Formatters.date(f.lastModified()), dateMillis = f.lastModified(),
        groupTag = tag, filePath = f.absolutePath, uri = Uri.fromFile(f), mimeType = mime,
        source = FileSource.FILE_SYSTEM, folder = f.parentFile?.name.orEmpty(), storage = "Phone"
      )
    }

    /**
     * True when a photo or video file doesn't start like any picture or video (all zeros, a web
     * page saved as .jpg, a cut-off copy). Any known picture format counts for any picture name:
     * phones often save PNG or HEIC under .jpg.
     */
    internal fun wontOpen(f: File): Boolean {
      val ext = f.extension.lowercase()
      val isPicture = ext in PICTURE_EXT
      if (!isPicture && ext !in VIDEO_EXT) return false
      val b = ByteArray(12)
      val n = runCatching { f.inputStream().use { input -> var r = 0; while (r < 12) { val k = input.read(b, r, 12 - r); if (k < 0) break; r += k }; r } }.getOrElse { return false }
      if (n < 8) return true
      fun u(i: Int) = b[i].toInt() and 0xFF
      fun ascii(i: Int, s: String) = i + s.length <= n && s.indices.all { u(i + it) == s[it].code }
      val iso = ascii(4, "ftyp") || ascii(4, "moov") || ascii(4, "mdat") || ascii(4, "wide") || ascii(4, "free") || ascii(4, "skip")
      val picture = (u(0) == 0xFF && u(1) == 0xD8) || (u(0) == 0x89 && ascii(1, "PNG")) || ascii(0, "GIF8") ||
        (ascii(0, "RIFF") && ascii(8, "WEBP")) || ascii(0, "BM") || iso
      val video = iso || (u(0) == 0x1A && u(1) == 0x45 && u(2) == 0xDF && u(3) == 0xA3) || ascii(0, "RIFF")
      return if (isPicture) !picture else !video
    }

    /** ".pending-…" files older than two days in the usual media folders: saves an app never finished. */
    internal fun findPendingLeftovers(root: File, now: Long): List<File> =
      listOf("DCIM", "Pictures", "Movies", "Download", "Music", "Documents", "Recordings").map { File(root, it) }.filter { it.isDirectory }
        .flatMap { d -> d.walkTopDown().maxDepth(5).filter { it.isFile && it.name.startsWith(".pending-") && now - it.lastModified() > 2 * DAY_MS }.toList() }

    /** The shot a file belongs to: "PXL_20240101_123456789.RAW-02.ORIGINAL" and "…RAW-01.MP.COVER" match. */
    internal fun shotKey(name: String): String =
      name.substringBeforeLast('.').lowercase().replace(Regex("\\.raw-\\d+.*$"), "").replace(Regex("_raw$"), "")

    /** RAW photos in DCIM and Pictures that have a JPG (or HEIC) of the same shot in the same folder. */
    internal fun rawPairs(root: File): List<File> =
      listOf("DCIM", "Pictures").map { File(root, it) }.filter { it.isDirectory }.flatMap { top ->
        top.walkTopDown().maxDepth(5).onEnter { it == top || !it.name.startsWith('.') }.filter { it.isDirectory }.flatMap { dir ->
          val kids = dir.listFiles().orEmpty().filter { it.isFile }
          val jpgs = kids.filter { it.extension.lowercase() in JPG_EXT }.map { shotKey(it.name) }.toSet()
          kids.filter { it.extension.lowercase() in RAW_EXT && shotKey(it.name) in jpgs }
        }.toList()
      }

    /**
     * Files StorIQ made more than a month ago, told apart by their names (the same folders also
     * hold smaller copies of your photos, which are never listed): lyric cards, song clips,
     * trip videos and year-in-music cards. Your sing videos are kept out.
     */
    internal fun storiqOutputs(root: File, now: Long): List<Pair<File, String>> {
      val kinds = listOf(
        Regex("^Lyrics - .+ - \\d{9,}\\.png$") to "Lyric cards",
        Regex("^Clip - .+ - \\d{9,}\\.mp4$") to "Song clips",
        Regex("^Trip - .+ - \\d{9,}\\.mp4$") to "Trip videos",
        Regex("^My \\d{4} in music - \\d{9,}\\.png$") to "Year in music cards"
      )
      return listOf("Pictures/StorIQ", "Movies/StorIQ").map { File(root, it) }.filter { it.isDirectory }
        .flatMap { it.listFiles().orEmpty().toList() }
        .filter { it.isFile && now - it.lastModified() > 30 * DAY_MS }
        .mapNotNull { f -> kinds.firstOrNull { it.first.matches(f.name) }?.let { f to "Made by StorIQ · ${it.second}" } }
    }
    /**
     * Documents and files received in Telegram (PDFs, zips, documents…), in its old
     * top-level folder and under Android/media. Photos, videos and installers are covered by the
     * other checks. Shown with "Telegram, Instagram & Other Apps"; review only, never auto-picked.
     */
    @Suppress("DEPRECATION")
    internal fun scanChatFiles(skipIds: Set<String>, root: java.io.File = Environment.getExternalStorageDirectory()): List<FileItem> = runCatching {
      val media = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "mp4", "mkv", "mov", "3gp", "webm", "apk", "mp3", "m4a", "ogg", "opus", "flac", "wav", "aac")
      CHAT_FILE_FOLDERS.map { java.io.File(root, it) }.filter { it.isDirectory }
        .flatMap { d -> d.walkTopDown().maxDepth(4).onEnter { it == d || !it.name.startsWith('.') }.filter { it.isFile }.toList() }
        .filter { f -> f.length() >= HIDDEN_MIN_BYTES && f.name != ".nomedia" && f.extension.lowercase() !in media && "file:${f.absolutePath}" !in skipIds }
        .distinctBy { it.absolutePath }
        .map { f ->
          val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "application/octet-stream"
          FileItem(
            id = "file:${f.absolutePath}", title = f.name, category = FileCategory.OTHER_APPS_MEDIA,
            fileSize = Formatters.size(f.length()), fileSizeBytes = f.length(),
            date = Formatters.date(f.lastModified()), dateMillis = f.lastModified(),
            groupTag = "Telegram file", filePath = f.absolutePath, uri = Uri.fromFile(f), mimeType = mime,
            source = FileSource.FILE_SYSTEM, folder = f.parentFile?.name.orEmpty(), storage = "Phone"
          )
        }.sortedByDescending { it.fileSizeBytes }
    }.onFailure { Log.w(TAG, "Chat files scan failed", it) }.getOrDefault(emptyList())

    private const val TAG = "StorageScanner"
    private const val PARALLELISM = 4
    const val LARGE_VIDEO_BYTES = 100L * 1024 * 1024
    private const val SIMILAR_WINDOW_MS = 3 * 60 * 1000L
    private const val SIMILAR_HAMMING = 10
    // Laplacian variance on a ~256px thumbnail; median real photo ≈ 3000, so <150 is the blurriest ~0.5%.
    private const val BLUR_THRESHOLD = 150.0
    /** Eyes this open (0..1) count as open, for picking the best similar shot. */
    private const val EYES_OPEN = 0.5
    /** Single photos: someone's eyes this shut (0..1) count as a blink. */
    private const val EYES_SHUT = 0.15
    /** Faces checked for blinks per scan (cached, so later scans continue where this one stopped). */
    private const val EYE_CHECKS_PER_SCAN = 400
    /** Same picture at different sizes: near-identical hash and shape, at least this many times the pixels. */
    private const val RESIZED_HAMMING = 2
    private const val RESIZED_PIXELS = 1.5
    /** A video whose brightest sampled frame is still this dark was recorded in a pocket or bag. */
    private const val DARK_VIDEO_LUMA = 16.0
    /** Videos sampled for darkness per scan (cached). */
    private const val VIDEO_CHECKS_PER_SCAN = 150
    /** Videos checked for blank edges per scan (10 frames each; cached). */
    private const val TRIM_CHECKS_PER_SCAN = 60
    /** Videos checked for blur per scan (3 frames each; cached). */
    private const val BLUR_CHECKS_PER_SCAN = 60
    /** The sharpest of three frames (Laplacian variance at 256 px) below this: blurry all through. Far stricter than photos (150): video frames are softer. */
    private const val BLURRY_VIDEO_SHARPNESS = 40.0
    private const val HIDDEN_MIN_BYTES = 100L * 1024
    /** Where Telegram keeps received documents and files. */
    internal val CHAT_FILE_FOLDERS = listOf(
      "Telegram/Telegram Documents", "Telegram/Telegram Files",
      "Android/media/org.telegram.messenger/Telegram/Telegram Documents",
      "Android/media/org.telegram.messenger/Telegram/Telegram Files"
    )
    private const val GIF_CONVERT_MIN = 1024L * 1024
    private const val THUMB_CACHE_MIN = 1024L * 1024
    private const val TRIM_MIN_VIDEO_MS = 20_000L
    /** Worth trimming: at least this much blank in all. */
    private const val TRIM_MIN_MS = 5_000L
    /** A finger patch covering at least this share of the picture. */
    private const val FINGER_SHARE = 0.08
    /** Brightness spread (3rd-97th percentile) below this is hazy. */
    private const val HAZY_CONTRAST = 45.0
    /** The sharpest region must also be soft: then nothing in the photo is in focus. */
    private const val FOCUS_THRESHOLD = 320.0
    /** Dark photos with more than this share of lit pixels are night scenes, not pocket shots. */
    private const val NIGHT_LIGHTS_SHARE = 0.015
    const val OLD_MS = 30L * 24 * 60 * 60 * 1000
    const val DUPLICATE_DOWNLOAD = "Duplicate download"
    private const val ONE_TIME_AGE_MS = 7L * 24 * 60 * 60 * 1000
    private const val ONE_DAY_MS = 24L * 60 * 60 * 1000
    /** WhatsApp voice notes older than this are grouped for review. */
    private const val VOICE_OLD_MS = 182L * ONE_DAY_MS
    /** Mean brightness under which a photo's grain is measured. */
    private const val GRAIN_DARK = 70.0
    /** Noise sigma (0..255) at full resolution above which a dark photo looks grainy. */
    private const val GRAIN_SIGMA = 6.0
    private val BURST_NAME = Regex("""[_-]?BURST\d*""", RegexOption.IGNORE_CASE)
    private val EDIT_HINTS = listOf("edited", "_edit", "-edit", "snapseed", "picsart", "lightroom", "vsco", "photo editor", "photoeditor", "collage", "retouch")
    private val SCREEN_LABELS = setOf("monitor", "television", "computer", "display device", "screen", "laptop", "screenshot", "web page")
    private val SURFACE_LABELS = setOf("floor", "flooring", "tile", "ceiling", "carpet", "wall", "concrete", "hardwood", "laminate flooring", "asphalt")
    private val PLAIN_LABELS = setOf("pattern", "wood", "rectangle", "line", "material property", "font", "darkness", "shadow", "symmetry")
    private const val DARK_THRESHOLD = 14.0 // mean luma 0..255
    private const val BRIGHT_THRESHOLD = 245.0 // near-white frame
    private const val WA_SHORT_VIDEO_MS = 60_000L
    private const val SAVE_EVERY = 50
    /** Thumbnail size for the smarter model (it looks at 224×224). */
    private const val SMART_EDGE = 320
    private const val SEARCH_LIMIT = 120
    private const val SENT_MATCH_HAMMING = 4
    private const val BATCH_GAP_MS = 90_000L
    private const val BATCH_MIN = 8
    /** The same mobile number on this many forwarded images makes them a seller's catalogue. */
    private const val SELLER_MIN = 4
    /** Same forward saved again: dHash bits that may differ after WhatsApp recompresses it. */
    private const val REPEAT_HAMMING = 4
    /** …and the width/height ratio must match this closely. */
    private const val REPEAT_SHAPE = 0.03
    private const val DAY_MS = 86_400_000L
    private const val YEAR_MS = 365L * DAY_MS
    private const val LOW_RES_PIXELS = 300_000L // ≈ 640×480
    /** Camera photos with this much recognised text are treated as documents (notes, bills, boards). */
    private const val DOC_TEXT_CHARS = 200
    /** groupTag for screenshots found by ML outside the Screenshots folder (never auto-suggested). */
    const val DETECTED_SCREENSHOT_TAG = "Looks like a screenshot · saved image"
    const val AUDIO_MUSIC = "Music"
    const val AUDIO_RECORDING = "Recordings"
    const val AUDIO_CALL = "Call recordings"
    const val AUDIO_TONE = "Ringtones & alerts"
    /** Folder name (lowercase) → app name shown to the user. */
    private val OTHER_APP_FOLDERS = mapOf(
      "telegram" to "Telegram", "telegram images" to "Telegram", "telegram video" to "Telegram",
      "instagram" to "Instagram", "facebook" to "Facebook", "messenger" to "Messenger",
      "snapchat" to "Snapchat", "twitter" to "X / Twitter", "sharechat" to "ShareChat",
      "moj" to "Moj", "josh" to "Josh", "signal" to "Signal", "viber" to "Viber",
      "discord" to "Discord", "threads" to "Threads", "pinterest" to "Pinterest",
      "reddit" to "Reddit", "tiktok" to "TikTok", "likee" to "Likee", "snaptube" to "Snaptube"
    )
    private const val SHORT_VIDEO_MS = 3_000L
    private const val PHOTO_COMPRESS_MIN = 1_500_000L
    private const val PNG_COMPRESS_MIN = 300_000L
    private const val VIDEO_COMPRESS_MIN = 30L * 1024 * 1024
    private const val WA_VIDEO_COMPRESS_MIN = 10L * 1024 * 1024
    /**
     * Where a photo or video came from, judged by its folder (Android keeps no other record that
     * works for every app). [path] is the folder path (RELATIVE_PATH) or the full file path.
     * Files moved by hand into another folder fall back to the storage they are on.
     */
    fun originOf(path: String, name: String, isVideo: Boolean, storage: String, ownerApp: String? = null): String {
      val segments = path.split('/', '\\').filter { it.isNotBlank() }
      fun has(vararg names: String) = segments.any { seg -> names.any { seg.equals(it, ignoreCase = true) } }
      val whatsApp = path.contains("whatsapp", ignoreCase = true)
      return when {
        whatsApp -> (if (path.contains("whatsapp business", ignoreCase = true)) "WhatsApp Business" else "WhatsApp") +
          if (has("Sent")) " (sent)" else ""
        path.contains("StorIQ", ignoreCase = true) -> "Saved by StorIQ"
        isVideo && SCREEN_REC_HINTS.any { path.contains(it, ignoreCase = true) || name.contains(it, ignoreCase = true) } -> "Screen recording"
        !isVideo && (path.contains("screenshot", ignoreCase = true) || name.startsWith("Screenshot", ignoreCase = true)) -> "Screenshot"
        else -> segments.firstNotNullOfOrNull { OTHER_APP_FOLDERS[it.lowercase()] }
          ?: ownerApp
          ?: when {
            has("Bluetooth") -> "Bluetooth"
            has("DCIM") -> "Camera"
            has("Download", "Downloads") -> "Downloads"
            storage.isBlank() || storage == "Phone" -> "Phone storage"
            else -> storage
          }
      }
    }

    /**
     * Which copy of an exact duplicate to keep, lowest first: the camera's, then one in the user's
     * own folders, screenshots, StorIQ's saved files, downloads, other apps, WhatsApp, and last
     * WhatsApp's copies of what you sent (the photo is still in the chat and wherever it came from).
     */
    fun keepRank(origin: String, storage: String = "Phone"): Int = when {
      origin == "Camera" -> 0
      origin == GALLERY_EDIT || origin == "Phone storage" || origin == storage || origin == "SD card" || origin == "USB drive" -> 1
      origin == "Screenshot" || origin == "Screen recording" -> 2
      origin == "Saved by StorIQ" -> 3
      origin == "Downloads" || origin == "Bluetooth" -> 4
      origin.startsWith("WhatsApp") -> if (origin.endsWith("(sent)")) 7 else 6
      else -> 5 // another app
    }

    const val GALLERY_EDIT = "Gallery (edited)"

    /**
     * What the app Android recorded as saving a file says about where it came from, or null when
     * it says nothing: file managers, phone-clone and backup tools only copy or move files.
     * [appName] gives an installed app's name (null when unknown).
     */
    fun ownerOrigin(pkg: String, appName: (String) -> String?): String? {
      val p = pkg.lowercase()
      // The app's own name part: com.oplus.camera, com.android.camera2, com.miui.gallery, com.coloros.gallery3d
      // (not com.camerasideas.instashot, a video editor).
      val last = p.substringAfterLast('.')
      return when {
        p.isBlank() || p == "null" || p == "android" -> null
        p.startsWith("com.storiq.app") -> "Saved by StorIQ"
        Regex("[a-z]*camera\\d*").matches(last) -> "Camera"
        Regex("gallery\\d*[a-z]*").matches(last) -> GALLERY_EDIT
        p == "com.android.providers.downloads" -> "Downloads"
        "bluetooth" in p -> "Bluetooth"
        p.startsWith("com.android.providers.") || p == "com.android.shell" || p == "com.android.externalstorage" ||
          "documentsui" in p || "filemanager" in p || "fileexplorer" in p || "myfiles" in p || p == "com.google.android.apps.nbu.files" ||
          "backup" in p || "clone" in p -> null
        else -> appName(pkg)
      }
    }

    private val SCREEN_REC_HINTS = listOf("screenrecord", "screen record", "screen_record", "screen-record", "screencast")
    private val INSTALLER_EXT = setOf("apk", "apks", "xapk", "apkm")
    /** A dated WhatsApp backup: msgstore-2026-12-01.1.db.crypt14 (not msgstore.db.crypt14). */
    private val OLD_BACKUP = Regex("""msgstore-\d{4}-\d{2}-\d{2}\.\d+\.db(\.crypt\d+)?""")
    const val INSTALLER_INSTALLED = "Installer · app already installed"
    const val INSTALLER_OLDER = "Installer · newer version installed"
    /** Standard folders Android or the phone recreate: never reported as empty themselves. */
    private val KEEP_FOLDERS = setOf(
      "Android", "DCIM", "Pictures", "Movies", "Music", "Download", "Documents", "Alarms", "Ringtones",
      "Notifications", "Podcasts", "Audiobooks", "Recordings"
    )
    private val ARCHIVE_EXT = setOf("zip", "rar", "7z", "tar", "gz", "tgz")
    private val PARTIAL_EXT = setOf("tmp", "part", "crdownload", "download")
    const val OLD_FILE_BYTES = 50L * 1024 * 1024
    const val OLD_FILE_MS = 180L * 24 * 60 * 60 * 1000
    private val ALL_MEDIA_EXT = setOf(
      "jpg", "jpeg", "png", "heic", "heif", "webp", "gif", "bmp", "dng", "raw",
      "mp4", "mkv", "mov", "avi", "3gp", "webm", "m4v", "ts", "wmv", "flv",
      "mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "amr", "wma"
    )
    private val MEDIA_EXT = setOf("mp4", "mkv", "mov", "avi", "jpg", "jpeg", "png", "heic", "webp", "mp3", "m4a")

    /** Items the app considers safe to recommend for deletion without risking memories. */
    fun isSafeSuggestion(item: FileItem): Boolean = when (item.category) {
      FileCategory.DUPLICATE, FileCategory.SIMILAR -> !item.isOriginal
      FileCategory.BLURRY -> item.confidenceScore >= 0.75f
      FileCategory.SCREENSHOT -> item.groupTag != DETECTED_SCREENSHOT_TAG && System.currentTimeMillis() - item.dateMillis > OLD_MS
      FileCategory.THUMB_CACHE, FileCategory.OLD_CHAT_BACKUP -> true
      FileCategory.APP_LEFTOVER -> false
      FileCategory.BROKEN_FILE -> item.groupTag == BROKEN_EMPTY || item.groupTag == BROKEN_UNFINISHED
      FileCategory.RAW_PAIR, FileCategory.STORIQ_OUTPUT -> false
      FileCategory.DOWNLOADS_CACHE -> item.groupTag == INSTALLER_INSTALLED || item.groupTag == INSTALLER_OLDER || item.groupTag == DUPLICATE_DOWNLOAD ||
        item.groupTag == "Installer package" || item.groupTag == "Incomplete download"
      FileCategory.LARGE_VIDEO, FileCategory.WHATSAPP_MEDIA, FileCategory.DARK_PHOTO,
      FileCategory.SHORT_VIDEO, FileCategory.SCREEN_RECORDING, FileCategory.LARGE_PHOTO,
      FileCategory.OVEREXPOSED, FileCategory.LOW_RES, FileCategory.OTHER_APPS_MEDIA,
      FileCategory.DOCUMENT_PHOTO, FileCategory.MEME_TEXT, FileCategory.PRODUCT_PHOTO, FileCategory.AUDIO,
      FileCategory.LARGE_OLD_FILE, FileCategory.EMPTY_FOLDER, FileCategory.FINGER_PHOTO, FileCategory.HAZY_PHOTO,
      FileCategory.EYES_CLOSED, FileCategory.SCREEN_PHOTO, FileCategory.FLOOR_SHOT, FileCategory.RESIZED_COPY,
      FileCategory.DARK_VIDEO, FileCategory.ONE_TIME_SHOT, FileCategory.EDITED_COPY,
      FileCategory.VIDEO_COPY, FileCategory.TRIM_VIDEO, FileCategory.BLURRY_VIDEO, FileCategory.HIDDEN_APP_MEDIA, FileCategory.ALL_FILES,
      FileCategory.ID_PHOTO, FileCategory.EXPIRED_TICKET, FileCategory.TILTED_PHOTO, FileCategory.GRAINY_PHOTO -> false
    }
  }
}

enum class MediaAccess { NONE, PARTIAL, FULL }

/** A forward recognised by [PhotoTopics]: its topic, its clue tags and (for a catalogue) the seller's number. */
internal data class Forward(val topic: PhotoTopics.Topic, val clues: Set<String>, val seller: String?) {
  /** A paper-like picture that is still a forward: a property brochure or a seller's catalogue page (not a bill). */
  val isBrochure: Boolean get() = (topic == PhotoTopics.Topic.PROPERTY && PhotoTopics.Clue.PROPERTY in clues) || seller != null
  val tag: String get() = topic.label + (seller?.let { " · seller ${PhotoTopics.maskPhone(it)}" } ?: "")
}

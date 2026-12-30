package com.storiq.app.data

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The last scan's lists, saved on the phone, so opening the app shows them at once instead of
 * scanning again. With it is the media index's change counter (Android 11+): when nothing changed
 * since, no scan runs at all; otherwise a quiet refresh runs in the background.
 */
object ScanSnapshot {
  private const val TAG = "StorIQSnapshot"
  private const val FILE = "last_scan.json"
  private const val VERSION = 1

  data class Saved(val result: ScanResult, val generation: Long)

  /** The media index's change counter, or -1 where Android doesn't have one (before 11). */
  fun generation(context: Context): Long =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
      runCatching { MediaStore.getGeneration(context, MediaStore.VOLUME_EXTERNAL_PRIMARY) }.getOrDefault(-1L)
    else -1L

  /** Blocking. */
  fun save(context: Context, result: ScanResult, generation: Long) = runCatching {
    val s = result.summary
    val o = JSONObject()
      .put("v", VERSION).put("gen", generation)
      .put("summary", JSONObject()
        .put("total", s.totalBytes).put("free", s.freeBytes)
        .put("pc", s.photosCount).put("pb", s.photosBytes).put("vc", s.videosCount).put("vb", s.videosBytes)
        .put("ab", s.audioBytes).put("db", s.documentsBytes).put("wb", s.whatsappBytes).put("dl", s.downloadsBytes)
        .put("clean", s.potentialCleanupBytes).put("prot", s.protectedCount).put("last", s.lastScanMillis)
        .put("vol", JSONObject(s.mediaBytesByVolume as Map<*, *>)))
      .put("files", JSONArray().also { a -> result.files.forEach { a.put(item(it)) } })
      .put("opt", JSONArray().also { a -> result.optimizable.forEach { a.put(item(it)) } })
    val tmp = File(context.filesDir, "$FILE.tmp")
    tmp.writeText(o.toString())
    tmp.renameTo(File(context.filesDir, FILE))
    runCatching { WeekWidget.remember(context, result.files) }
  }.onFailure { Log.w(TAG, "Save failed", it) }

  /** Blocking. Null when there is none, or it is from an older app version. */
  fun load(context: Context): Saved? = runCatching {
    val f = File(context.filesDir, FILE)
    if (!f.exists()) return null
    val o = JSONObject(f.readText())
    if (o.optInt("v") != VERSION) return null
    val s = o.getJSONObject("summary")
    val vol = s.optJSONObject("vol")
    val summary = StorageSummary(
      totalBytes = s.optLong("total"), freeBytes = s.optLong("free"),
      photosCount = s.optInt("pc"), photosBytes = s.optLong("pb"), videosCount = s.optInt("vc"), videosBytes = s.optLong("vb"),
      audioBytes = s.optLong("ab"), documentsBytes = s.optLong("db"), whatsappBytes = s.optLong("wb"), downloadsBytes = s.optLong("dl"),
      potentialCleanupBytes = s.optLong("clean"), protectedCount = s.optInt("prot"),
      mediaBytesByVolume = vol?.keys()?.asSequence()?.associateWith { vol.optLong(it) }.orEmpty(),
      hasScanned = true, lastScanMillis = s.optLong("last")
    )
    fun list(name: String) = o.optJSONArray(name)?.let { a -> (0 until a.length()).mapNotNull { item(a.getJSONObject(it)) } }.orEmpty()
    Saved(ScanResult(list("files"), summary, list("opt")), o.optLong("gen", -1L))
  }.onFailure { Log.w(TAG, "Load failed", it) }.getOrNull()

  private fun item(f: FileItem) = JSONObject().apply {
    put("id", f.id); put("t", f.title); put("c", f.category.name); put("fs", f.fileSize); put("fb", f.fileSizeBytes)
    put("d", f.date); put("dm", f.dateMillis); put("mt", f.mimeType); put("src", f.source.name)
    if (f.resolution.isNotEmpty()) put("res", f.resolution)
    if (f.duration.isNotEmpty()) put("dur", f.duration)
    if (f.confidenceScore != 1f) put("cs", f.confidenceScore.toDouble())
    if (f.isOriginal) put("orig", true)
    if (f.groupTag.isNotEmpty()) put("g", f.groupTag)
    f.uri?.let { put("u", it.toString()) }
    f.filePath?.let { put("p", it) }
    if (f.width != 0) put("w", f.width)
    if (f.height != 0) put("h", f.height)
    if (f.durationMs != 0L) put("ms", f.durationMs)
    f.remoteId?.let { put("rid", it) }
    f.remoteThumbnail?.let { put("rt", it) }
    f.bucket?.let { put("b", it.name) }
    if (f.topic.isNotEmpty()) put("tp", f.topic)
    if (f.seller.isNotEmpty()) put("sl", f.seller)
    if (f.repeats != 0) put("rp", f.repeats)
    if (f.storage.isNotEmpty()) put("st", f.storage)
    if (f.folder.isNotEmpty()) put("fo", f.folder)
    if (f.origin.isNotEmpty()) put("or", f.origin)
    if (f.artist.isNotEmpty()) put("ar", f.artist)
    if (f.album.isNotEmpty()) put("al", f.album)
    if (!f.measure.isNaN() && !f.measure.isInfinite()) put("me", f.measure)
  }

  private fun item(o: JSONObject): FileItem? = runCatching {
    FileItem(
      id = o.getString("id"), title = o.getString("t"), category = FileCategory.valueOf(o.getString("c")),
      fileSize = o.optString("fs"), fileSizeBytes = o.optLong("fb"), date = o.optString("d"),
      resolution = o.optString("res"), duration = o.optString("dur"),
      confidenceScore = o.optDouble("cs", 1.0).toFloat(), isOriginal = o.optBoolean("orig"),
      groupTag = o.optString("g"), uri = o.optString("u").takeIf { it.isNotEmpty() }?.let(Uri::parse),
      filePath = o.optString("p").takeIf { it.isNotEmpty() }, mimeType = o.optString("mt"),
      dateMillis = o.optLong("dm"), source = FileSource.valueOf(o.optString("src", FileSource.MEDIA_STORE.name)),
      width = o.optInt("w"), height = o.optInt("h"), durationMs = o.optLong("ms"),
      remoteId = o.optString("rid").takeIf { it.isNotEmpty() }, remoteThumbnail = o.optString("rt").takeIf { it.isNotEmpty() },
      bucket = o.optString("b").takeIf { it.isNotEmpty() }?.let { WhatsAppBucket.valueOf(it) },
      topic = o.optString("tp"), seller = o.optString("sl"), repeats = o.optInt("rp"),
      storage = o.optString("st"), folder = o.optString("fo"), origin = o.optString("or"),
      artist = o.optString("ar"), album = o.optString("al"), measure = o.optDouble("me", Double.NaN)
    )
  }.getOrNull() // a category from a newer or older version: skipped
}

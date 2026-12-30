package com.storiq.app.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.File

/**
 * Every file on the phone's shared storage, by type and format (JPG, HEIC, MP4, PDF, DOCX, ZIP…),
 * with StorIQ's checks applied: exact duplicates, large, untouched for a year, new this week.
 * Documents and other non-media files are only listed with All files access (Android 11+).
 */
object AllFiles {
  private const val TAG = "StorIQAllFiles"
  private const val DAY_MS = 24L * 60 * 60 * 1000
  const val NEW_DAYS = 7
  const val OLD_DAYS = 365
  /** Hashing stops here: bigger files count as copies only with the same name and size. */
  private const val HASH_MAX = 200L * 1024 * 1024
  private const val DUP_MIN = 10L * 1024

  enum class Type(val title: String) {
    PHOTO("Photos"), VIDEO("Videos"), AUDIO("Audio"), DOCUMENT("Documents"), ARCHIVE("Archives & apps"), OTHER("Other")
  }

  data class Entry(
    val item: FileItem,
    val type: Type,
    /** Upper-case format, e.g. "JPG", "PDF"; "?" when the file has no extension. */
    val format: String,
    /** Where it came from: WhatsApp, Camera, Downloads, Screenshots… */
    val source: String,
    val addedMillis: Long,
    /** "Copy of <name> in <folder>" for every copy after the first; "" otherwise. */
    val duplicateOf: String = "",
    /** What a photo shows (People, Pets, Food…), from the on-device AI already run on it; null if unknown. */
    val subject: String? = null
  ) {
    val isDuplicate get() = duplicateOf.isNotEmpty()
    fun isNew(now: Long) = now - addedMillis < NEW_DAYS * DAY_MS
    fun isOld(now: Long) = item.dateMillis > 0 && now - item.dateMillis > OLD_DAYS * DAY_MS
    fun isLarge() = item.fileSizeBytes >= largeFor(type)
  }

  fun largeFor(type: Type): Long = when (type) {
    Type.PHOTO -> 10L * 1024 * 1024
    Type.AUDIO, Type.DOCUMENT -> 20L * 1024 * 1024
    else -> 100L * 1024 * 1024
  }

  private val DOC_EXT = setOf(
    "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp", "txt", "rtf", "csv", "epub", "md", "pages", "numbers", "key", "vcf", "ics"
  )
  private val ARCHIVE_EXT = setOf("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "apk", "xapk", "apks", "apkm", "obb", "iso")

  internal fun typeOf(mime: String, ext: String): Type = when {
    mime.startsWith("image/") -> Type.PHOTO
    mime.startsWith("video/") -> Type.VIDEO
    mime.startsWith("audio/") -> Type.AUDIO
    ext in DOC_EXT || mime == "application/pdf" || mime.startsWith("text/") || mime.contains("officedocument") || mime.contains("msword") -> Type.DOCUMENT
    ext in ARCHIVE_EXT || mime.contains("zip") || mime.contains("archive") || mime == "application/vnd.android.package-archive" -> Type.ARCHIVE
    else -> Type.OTHER
  }

  /** Subjects, in the order they win when a photo has several. */
  val SUBJECTS = listOf("People", "Pets", "Food", "Vehicles", "Nature", "Buildings")
  private val PET = setOf("dog", "cat", "pet", "bird", "fish", "horse", "puppy", "kitten", "rabbit")
  private val FOOD = setOf("food", "dish", "cuisine", "fast food", "dessert", "cake", "fruit", "vegetable", "bread", "pizza", "drink", "tableware", "cookie", "juice")
  private val VEHICLE = setOf("car", "vehicle", "bicycle", "motorcycle", "bus", "train", "truck", "boat", "aircraft", "airplane", "wheel")
  private val NATURE = setOf("sky", "mountain", "beach", "sea", "lake", "river", "flower", "plant", "tree", "sunset", "cloud", "grass", "forest", "waterfall", "garden", "leaf", "rock")
  private val BUILDING = setOf("building", "skyscraper", "tower", "bridge", "temple", "church", "monument", "city", "house", "castle")

  /** A photo's subject from its image labels ("Label:confidence,…") and face count. */
  internal fun subjectOf(labels: String?, faceCount: Int?): String? {
    if ((faceCount ?: 0) > 0) return "People"
    val names = labels.orEmpty().split(',').mapNotNull { l ->
      val name = l.substringBefore(':').trim().lowercase()
      val conf = l.substringAfter(':', "1").toFloatOrNull() ?: 1f
      name.takeIf { it.isNotEmpty() && conf >= 0.6f }
    }
    fun any(set: Set<String>) = names.any { it in set }
    return when {
      any(PET) -> "Pets"
      any(FOOD) -> "Food"
      any(VEHICLE) -> "Vehicles"
      any(NATURE) -> "Nature"
      any(BUILDING) -> "Buildings"
      else -> null
    }
  }

  /** Adds subjects to photos from the analysis already saved by the scan (nothing is read again). */
  fun withSubjects(entries: List<Entry>, cache: Map<String, Pair<String?, Int?>>): List<Entry> = entries.map { e ->
    if (e.type != Type.PHOTO) e
    else cache[e.item.uri.toString()]?.let { (l, f) -> subjectOf(l, f)?.let { s -> e.copy(subject = s) } } ?: e
  }

  internal fun formatOf(name: String): String {
    val ext = name.substringAfterLast('.', "").lowercase()
    return when (ext) {
      "" -> "?"
      "jpeg", "jpe" -> "JPG"
      "tif" -> "TIFF"
      "htm" -> "HTML"
      else -> ext.uppercase()
    }
  }

  /** Where a file came from, from its folder path (relative to the storage root). */
  internal fun sourceOf(path: String): String {
    val p = path.lowercase()
    return when {
      "whatsapp" in p -> "WhatsApp"
      "telegram" in p -> "Telegram"
      "instagram" in p -> "Instagram"
      "screenshot" in p -> "Screenshots"
      "screenrecord" in p || "screen record" in p -> "Screen recordings"
      p.startsWith("dcim/camera") || p.startsWith("dcim/100") -> "Camera"
      p.startsWith("download") -> "Downloads"
      p.startsWith("documents") -> "Documents"
      "bluetooth" in p -> "Bluetooth"
      "recordings" in p || "callrecord" in p || "call record" in p -> "Recordings"
      p.startsWith("music") -> "Music"
      p.startsWith("movies") -> "Movies"
      p.startsWith("pictures") -> "Pictures"
      p.startsWith("dcim") -> "Camera"
      p.startsWith("android/media/") -> "Apps"
      else -> path.substringBefore('/').ifBlank { "Phone" }
    }
  }

  /** Android/media/<package>/…: the package (null for anything else). */
  internal fun packageOf(path: String): String? {
    val parts = path.trim('/').split('/')
    return if (parts.size >= 3 && parts[0].equals("android", true) && parts[1].equals("media", true)) parts[2].takeIf { '.' in it } else null
  }

  private val labels = HashMap<String, String>()
  private var pm: android.content.pm.PackageManager? = null

  /** The app's name for files it keeps in Android/media (Instagram, Telegram…); WhatsApp stays "WhatsApp". */
  private fun appName(path: String): String? {
    val pkg = packageOf(path) ?: return null
    if ("whatsapp" in pkg) return null
    return synchronized(labels) {
      labels.getOrPut(pkg) {
        runCatching { pm!!.let { it.getApplicationLabel(it.getApplicationInfo(pkg, 0)).toString() } }.getOrNull()
          ?: pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
      }
    }
  }

  /** Reads the whole index. Blocking: call off the main thread. */
  @Suppress("DEPRECATION")
  fun load(context: Context, allFilesAccess: Boolean): List<Entry> = runCatching {
    val resolver = context.contentResolver
    pm = context.packageManager
    val files = MediaStore.Files.getContentUri("external")
    val q = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    val projection = buildList {
      add(MediaStore.MediaColumns._ID); add(MediaStore.MediaColumns.DISPLAY_NAME); add(MediaStore.MediaColumns.SIZE)
      add(MediaStore.MediaColumns.DATE_MODIFIED); add(MediaStore.MediaColumns.DATE_ADDED); add(MediaStore.MediaColumns.MIME_TYPE)
      add(MediaStore.Files.FileColumns.MEDIA_TYPE); add(MediaStore.MediaColumns.DATA)
      if (q) add(MediaStore.MediaColumns.RELATIVE_PATH)
    }.toTypedArray()
    val root = Environment.getExternalStorageDirectory().absolutePath.trimEnd('/') + "/"
    val out = ArrayList<Entry>()
    resolver.query(files, projection, "${MediaStore.MediaColumns.SIZE}>0", null, null)?.use { c ->
      val idI = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
      val nameI = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
      val sizeI = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
      val modI = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
      val addI = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
      val mimeI = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
      val typeI = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
      val dataI = c.getColumnIndex(MediaStore.MediaColumns.DATA)
      val relI = c.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
      while (c.moveToNext()) {
        val name = c.getString(nameI) ?: continue
        val data = if (dataI >= 0) c.getString(dataI).orEmpty() else ""
        val rel = (if (relI >= 0) c.getString(relI) else null) ?: data.removePrefix(root).substringBeforeLast('/', "")
        // Thumbnail caches, viewed statuses, the vault and other dot folders: not the user's files.
        if (rel.startsWith(".") || rel.contains("/.") || name.startsWith(".")) continue
        val id = c.getLong(idI)
        val ext = name.substringAfterLast('.', "").lowercase()
        val mime = c.getString(mimeI)?.takeIf { it.isNotBlank() }
          ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        val type = typeOf(mime, ext)
        val mediaType = c.getInt(typeI)
        val size = c.getLong(sizeI)
        val modified = c.getLong(modI) * 1000
        // Media the gallery shows: its own collection, so deleting goes through the system prompt (trash too).
        val uri: Uri = when (mediaType) {
          MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE -> ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
          MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO -> ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
          MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO -> ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
          else -> ContentUris.withAppendedId(files, id)
        }
        val isMedia = type == Type.PHOTO || type == Type.VIDEO || type == Type.AUDIO
        val item = FileItem(
          id = if (isMedia) uri.toString() else "file:${data.ifBlank { uri.toString() }}",
          title = name, category = FileCategory.ALL_FILES,
          fileSize = Formatters.size(size), fileSizeBytes = size,
          date = Formatters.date(modified), dateMillis = modified,
          groupTag = rel.trimEnd('/'),
          uri = uri, mimeType = mime,
          // Non-media files are deleted as files (needs All files access); media through MediaStore.
          source = if (isMedia || data.isBlank() || !allFilesAccess) FileSource.MEDIA_STORE else FileSource.FILE_SYSTEM,
          filePath = data.ifBlank { null },
          folder = rel.trimEnd('/').substringAfterLast('/'),
          storage = "Phone"
        )
        out += Entry(item, type, formatOf(name), appName(rel) ?: sourceOf(rel), c.getLong(addI) * 1000)
      }
    }
    markDuplicates(out, allFilesAccess)
  }.onFailure { Log.w(TAG, "All files failed", it) }.getOrDefault(emptyList())

  /**
   * Exact copies: same size, then the same content (SHA-256; same name for files over 200 MB).
   * The oldest copy is kept; every later one says which file it copies.
   */
  private val hashes = HashMap<String, String>()

  /** Content hash, remembered per file version while the app runs. */
  @Synchronized private fun hashOf(path: String, size: Long, modified: Long): String? {
    val key = "$path|$size|$modified"
    return hashes[key] ?: ImageAnalyzer.fileHash(File(path))?.also { hashes[key] = it }
  }

  private fun markDuplicates(list: MutableList<Entry>, canRead: Boolean): List<Entry> {
    if (!canRead) return list
    val bySize = list.withIndex().filter { it.value.item.fileSizeBytes >= DUP_MIN }.groupBy { it.value.item.fileSizeBytes }.values.filter { it.size > 1 }
    for (same in bySize) {
      val groups = same.groupBy { (_, e) ->
        if (e.item.fileSizeBytes > HASH_MAX) "name:" + e.item.title.lowercase()
        else e.item.filePath?.let { hashOf(it, e.item.fileSizeBytes, e.item.dateMillis) } ?: "id:" + e.item.id
      }.values.filter { it.size > 1 }
      for (copies in groups) {
        val sorted = copies.sortedBy { it.value.item.dateMillis }
        val keep = sorted.first().value
        sorted.drop(1).forEach { (i, e) ->
          list[i] = e.copy(duplicateOf = "Copy of ${keep.item.title} in ${keep.item.groupTag.ifBlank { "storage" }}")
        }
      }
    }
    return list
  }
}

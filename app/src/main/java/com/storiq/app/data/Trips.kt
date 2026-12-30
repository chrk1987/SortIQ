package com.storiq.app.data

import android.content.ContentUris
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Trips: camera photos taken away from home, grouped by days. Each photo's place is read from its
 * own details (the location the camera saved), on the phone. Home is where most days' photos are
 * taken; days 40 km or more away, next to each other, make a trip. Place names come from Android's
 * Geocoder (which may look them up online); without one the trip is named by its dates.
 */
object Trips {
  private const val TAG = "StorIQTrips"
  private const val AWAY_KM = 40.0
  private const val MIN_PHOTOS = 6

  data class Spot(val lat: Double, val lon: Double)
  data class Photo(val item: FileItem, val spot: Spot?)
  data class Trip(val name: String, val from: Long, val to: Long, val photos: List<FileItem>, val center: Spot)

  private val lock = Any()
  private fun cacheFile(context: Context) = File(context.filesDir, "photo_places.json")
  private fun namesFile(context: Context) = File(context.filesDir, "trip_names.json")

  internal fun km(a: Spot, b: Spot): Double {
    val r = 6371.0
    val dLat = Math.toRadians(b.lat - a.lat); val dLon = Math.toRadians(b.lon - a.lon)
    val h = sin(dLat / 2).pow(2) + cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2).pow(2)
    return 2 * r * asin(sqrt(h))
  }

  /** Camera photos, newest first (not screenshots or app saves). Blocking. */
  @Suppress("DEPRECATION")
  private fun cameraPhotos(context: Context): List<FileItem> = runCatching {
    val uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val cols = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_TAKEN, MediaStore.Images.Media.DISPLAY_NAME,
      MediaStore.Images.Media.SIZE, MediaStore.Images.Media.MIME_TYPE, MediaStore.Images.Media.DATA)
    val out = ArrayList<FileItem>()
    context.contentResolver.query(uri, cols, "${MediaStore.Images.Media.DATE_TAKEN} > 0", null, "${MediaStore.Images.Media.DATE_TAKEN} DESC")?.use { c ->
      while (c.moveToNext()) {
        val path = c.getString(5).orEmpty()
        if (!path.contains("/DCIM/", ignoreCase = true) || path.contains("/.") || path.contains("screenshot", true)) continue
        val taken = c.getLong(1); val size = c.getLong(3)
        val u = ContentUris.withAppendedId(uri, c.getLong(0))
        out += FileItem(
          id = u.toString(), title = c.getString(2).orEmpty(), category = FileCategory.ALL_FILES,
          fileSize = Formatters.size(size), fileSizeBytes = size, date = Formatters.date(taken), dateMillis = taken,
          uri = u, mimeType = c.getString(4).orEmpty().ifBlank { "image/jpeg" }, origin = "Camera"
        )
      }
    }
    out
  }.getOrDefault(emptyList())

  /** The place a photo was taken, from its own details. Needs the photo-location permission on Android 10+. */
  private fun spotOf(context: Context, item: FileItem): Spot? = runCatching {
    var u = item.uri ?: return null
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) u = MediaStore.setRequireOriginal(u)
    context.contentResolver.openInputStream(u)?.use { s ->
      val ll = FloatArray(2)
      if (android.media.ExifInterface(s).getLatLong(ll) && !(ll[0] == 0f && ll[1] == 0f)) Spot(ll[0].toDouble(), ll[1].toDouble()) else null
    }
  }.getOrNull()

  /** Reads places for photos not read before (kept for next time). Blocking. [progress] gets (done, todo). */
  fun load(context: Context, progress: (Int, Int) -> Unit = { _, _ -> }): List<Photo> {
    val photos = cameraPhotos(context)
    val cache = synchronized(lock) { runCatching { JSONObject(cacheFile(context).readText()) }.getOrDefault(JSONObject()) }
    fun key(f: FileItem) = "${f.id}|${f.fileSizeBytes}"
    val todo = photos.filter { !cache.has(key(it)) }
    todo.forEachIndexed { i, f ->
      if (Thread.currentThread().isInterrupted) return@forEachIndexed
      cache.put(key(f), spotOf(context, f)?.let { "${it.lat},${it.lon}" } ?: "")
      if ((i + 1) % 50 == 0) { progress(i + 1, todo.size); synchronized(lock) { runCatching { cacheFile(context).writeText(cache.toString()) } } }
    }
    synchronized(lock) { runCatching { cacheFile(context).writeText(cache.toString()) } }
    progress(todo.size, todo.size)
    return photos.map { f ->
      val v = cache.optString(key(f))
      Photo(f, v.split(',').takeIf { it.size == 2 }?.let { (a, b) -> a.toDoubleOrNull()?.let { la -> b.toDoubleOrNull()?.let { lo -> Spot(la, lo) } } })
    }
  }

  private fun dayOf(ms: Long): Long { val c = Calendar.getInstance().apply { timeInMillis = ms }; return c.get(Calendar.YEAR) * 1000L + c.get(Calendar.DAY_OF_YEAR) }

  /** Home: the ~2 km area with photos on the most different days. */
  internal fun home(photos: List<Photo>): Spot? {
    val cells = HashMap<Pair<Long, Long>, MutableSet<Long>>()
    val sum = HashMap<Pair<Long, Long>, DoubleArray>()
    photos.forEach { p ->
      val s = p.spot ?: return@forEach
      val cell = Math.round(s.lat * 50) to Math.round(s.lon * 50)
      cells.getOrPut(cell) { HashSet() } += dayOf(p.item.dateMillis)
      sum.getOrPut(cell) { DoubleArray(3) }.let { it[0] += s.lat; it[1] += s.lon; it[2] += 1.0 }
    }
    val best = cells.maxByOrNull { it.value.size }?.key ?: return null
    val t = sum.getValue(best)
    return Spot(t[0] / t[2], t[1] / t[2])
  }

  /**
   * Groups photos into trips: days whose photos are mostly 40 km+ from home, next to each other
   * (one quiet day in between is fine), with at least 6 photos. Names are filled in by [name].
   */
  internal fun group(photos: List<Photo>, home: Spot): List<Trip> {
    val byDay = photos.filter { it.spot != null }.groupBy { dayOf(it.item.dateMillis) }
    val awayDays = byDay.filter { (_, ps) -> ps.count { km(it.spot!!, home) >= AWAY_KM } * 2 > ps.size }.keys.sorted()
    val trips = ArrayList<Trip>()
    var run = ArrayList<Long>()
    fun close() {
      if (run.isEmpty()) return
      val days = run.toSet()
      // Every photo of those days, with or without a place (the same trip).
      val ps = photos.filter { dayOf(it.item.dateMillis) in days }.sortedBy { it.item.dateMillis }
      val placed = ps.mapNotNull { it.spot }.filter { km(it, home) >= AWAY_KM }
      if (ps.size >= MIN_PHOTOS && placed.isNotEmpty()) {
        val center = Spot(placed.map { it.lat }.average(), placed.map { it.lon }.average())
        trips += Trip("", ps.first().item.dateMillis, ps.last().item.dateMillis, ps.map { it.item }, center)
      }
      run = ArrayList()
    }
    awayDays.forEach { d ->
      val last = run.lastOrNull()
      if (last != null && !closeDays(last, d)) close()
      run.add(d)
    }
    close()
    return trips.sortedByDescending { it.from }
  }

  /** Same or next day or one day between (day keys are year*1000 + day of year). */
  private fun closeDays(a: Long, b: Long): Boolean {
    val ya = a / 1000; val yb = b / 1000
    val gap = if (ya == yb) b - a else (b % 1000) + (365 - a % 1000) + (yb - ya - 1) * 365
    return gap <= 2
  }

  /** Trip names: the town or district from the Geocoder, kept for next time; else the dates. */
  fun name(context: Context, trips: List<Trip>): List<Trip> {
    val names = runCatching { JSONObject(namesFile(context).readText()) }.getOrDefault(JSONObject())
    val geo = if (android.location.Geocoder.isPresent()) android.location.Geocoder(context, java.util.Locale.getDefault()) else null
    val out = trips.map { t ->
      val k = "%.2f,%.2f".format(java.util.Locale.US, t.center.lat, t.center.lon)
      var place = names.optString(k)
      if (place.isBlank() && geo != null) {
        place = runCatching {
          @Suppress("DEPRECATION")
          geo.getFromLocation(t.center.lat, t.center.lon, 1)?.firstOrNull()?.let { a -> a.locality ?: a.subAdminArea ?: a.adminArea ?: a.countryName }
        }.onFailure { Log.d(TAG, "No place name: ${it.message}") }.getOrNull().orEmpty()
        if (place.isNotBlank()) names.put(k, place)
      }
      t.copy(name = place.ifBlank { "Trip" } + ", " + dates(t.from, t.to))
    }
    runCatching { namesFile(context).writeText(names.toString()) }
    return out
  }

  internal fun dates(from: Long, to: Long): String {
    val a = Calendar.getInstance().apply { timeInMillis = from }; val b = Calendar.getInstance().apply { timeInMillis = to }
    val mon = java.text.SimpleDateFormat("MMM", java.util.Locale.getDefault())
    val y = if (b.get(Calendar.YEAR) != Calendar.getInstance().get(Calendar.YEAR)) " ${b.get(Calendar.YEAR)}" else ""
    return when {
      a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR) && a.get(Calendar.YEAR) == b.get(Calendar.YEAR) -> "${a.get(Calendar.DAY_OF_MONTH)} ${mon.format(a.time)}$y"
      a.get(Calendar.MONTH) == b.get(Calendar.MONTH) -> "${a.get(Calendar.DAY_OF_MONTH)}–${b.get(Calendar.DAY_OF_MONTH)} ${mon.format(a.time)}$y"
      else -> "${a.get(Calendar.DAY_OF_MONTH)} ${mon.format(a.time)} – ${b.get(Calendar.DAY_OF_MONTH)} ${mon.format(b.time)}$y"
    }
  }

  /** Everything: places, home, trips, names. Blocking. */
  fun find(context: Context, progress: (Int, Int) -> Unit = { _, _ -> }): List<Trip> {
    val photos = load(context, progress)
    val home = home(photos) ?: return emptyList()
    return name(context, group(photos, home))
  }
}

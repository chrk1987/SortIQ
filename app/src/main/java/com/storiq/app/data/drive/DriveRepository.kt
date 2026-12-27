package com.storiq.app.data.drive

import android.util.Log
import com.storiq.app.data.FileCategory
import com.storiq.app.data.FileItem
import com.storiq.app.data.FileSource
import com.storiq.app.data.Formatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class DriveQuota(
  val email: String,
  val usedBytes: Long,
  val limitBytes: Long,
  val trashBytes: Long,
  /** Files in Drive (including trash). The rest of [usedBytes] is Gmail + Google Photos. */
  val driveBytes: Long = 0L
) {
  val otherServicesBytes: Long get() = (usedBytes - driveBytes).coerceAtLeast(0L)
}

data class DriveScanResult(
  val quota: DriveQuota?, val items: List<FileItem>, val photoCount: Int, val videoCount: Int, val mediaBytes: Long,
  /** Fingerprints (MD5) of every photo and video on Drive, by file size: to find phone files already backed up. */
  val fingerprints: Map<Long, Set<String>> = emptyMap()
)

class DriveAuthException(message: String) : Exception(message)

/**
 * Google Drive v3 REST client (images & videos only).
 * Duplicates use Drive's own md5Checksum, so nothing is downloaded to find them.
 */
class DriveRepository {

  suspend fun quota(token: String): DriveQuota? = withContext(Dispatchers.IO) {
    runCatching {
      val json = get(token, "$API/about?fields=user(emailAddress),storageQuota")
      val q = json.getJSONObject("storageQuota")
      DriveQuota(
        email = json.optJSONObject("user")?.optString("emailAddress").orEmpty(),
        usedBytes = q.optString("usage", "0").toLong(),
        limitBytes = q.optString("limit", "0").toLongOrNull() ?: 0L,
        trashBytes = q.optString("usageInDriveTrash", "0").toLong(),
        driveBytes = q.optString("usageInDrive", "0").toLongOrNull() ?: 0L
      )
    }.onFailure { if (it is DriveAuthException) throw it; Log.w(TAG, "quota failed", it) }.getOrNull()
  }

  suspend fun scan(token: String, onProgress: (String) -> Unit): DriveScanResult = withContext(Dispatchers.IO) {
    val quota = quota(token)
    val all = mutableListOf<RemoteFile>()
    var pageToken: String? = null
    val q = URLEncoder.encode("(mimeType contains 'image/' or mimeType contains 'video/') and trashed = false and 'me' in owners", "UTF-8")
    val fields = URLEncoder.encode(
      "nextPageToken,files(id,name,mimeType,size,md5Checksum,createdTime,thumbnailLink," +
        "imageMediaMetadata(width,height),videoMediaMetadata(width,height,durationMillis))", "UTF-8"
    )
    do {
      val url = "$API/files?q=$q&fields=$fields&pageSize=1000&spaces=drive" + (pageToken?.let { "&pageToken=$it" } ?: "")
      val json = get(token, url)
      val files = json.optJSONArray("files")
      Log.i(TAG, "files.list page: ${files?.length() ?: 0} media files, more=${json.has("nextPageToken")}")
      if (files != null) for (i in 0 until files.length()) all += RemoteFile.from(files.getJSONObject(i))
      pageToken = json.optString("nextPageToken").ifBlank { null }
      onProgress("Reading Google Drive… ${all.size} photos & videos")
    } while (pageToken != null)

    onProgress("Finding duplicates on Drive…")
    val items = mutableListOf<FileItem>()
    val dupGroups = all.filter { !it.md5.isNullOrBlank() && it.size > 0 }.groupBy { it.md5 }.values.filter { it.size > 1 }
    val dupIds = dupGroups.flatten().map { it.id }.toSet()
    dupGroups.forEachIndexed { gi, group ->
      val keep = group.minBy { it.createdMillis }
      group.forEach { items += it.toItem(FileCategory.DUPLICATE, isOriginal = it === keep, tag = "Drive duplicate set ${gi + 1} · ${group.size} copies") }
    }
    all.filter { it.id !in dupIds }.forEach { f ->
      when {
        f.isVideo && f.size >= LARGE_VIDEO -> items += f.toItem(FileCategory.LARGE_VIDEO, tag = "Large video")
        f.isVideo && f.durationMs in 1..3000 -> items += f.toItem(FileCategory.SHORT_VIDEO, tag = "Under 3 seconds")
        !f.isVideo && f.name.contains("screenshot", ignoreCase = true) -> items += f.toItem(FileCategory.SCREENSHOT, tag = "Screenshot")
        !f.isVideo && f.size >= LARGE_PHOTO -> items += f.toItem(FileCategory.LARGE_PHOTO, tag = "Large photo")
      }
    }
    val grouped = items.filter { it.category == FileCategory.DUPLICATE }.groupBy { it.groupTag }.mapValues { (_, v) -> v.sumOf { it.fileSizeBytes } }
    val ordered = items.sortedWith(
      compareByDescending<FileItem> { if (it.category == FileCategory.DUPLICATE) grouped[it.groupTag] ?: 0 else it.fileSizeBytes }
        .thenBy { it.groupTag }
        .thenByDescending { it.isOriginal }
    )
    DriveScanResult(
      quota = quota,
      items = ordered,
      photoCount = all.count { !it.isVideo },
      videoCount = all.count { it.isVideo },
      mediaBytes = all.sumOf { it.size },
      fingerprints = all.filter { !it.md5.isNullOrBlank() && it.size > 0 }
        .groupBy({ it.size }, { it.md5!!.lowercase() }).mapValues { (_, v) -> v.toSet() }
    )
  }

  /** Moves files to Drive trash (recoverable for 30 days) or deletes them permanently. Returns ids that succeeded. */
  suspend fun remove(token: String, ids: List<String>, permanently: Boolean): List<String> = coroutineScope {
    val gate = Semaphore(4)
    ids.map { id ->
      async(Dispatchers.IO) {
        gate.withPermit {
          runCatching {
            val conn = (URL("$API/files/$id").openConnection() as HttpURLConnection)
            conn.setRequestProperty("Authorization", "Bearer $token")
            if (permanently) {
              conn.requestMethod = "DELETE"
            } else {
              conn.requestMethod = "POST"
              conn.setRequestProperty("X-HTTP-Method-Override", "PATCH")
              conn.setRequestProperty("Content-Type", "application/json")
              conn.doOutput = true
              conn.outputStream.use { it.write("""{"trashed":true}""".toByteArray()) }
            }
            val code = conn.responseCode
            conn.disconnect()
            if (code == 401) throw DriveAuthException("Google sign-in expired")
            if (code in 200..299) id else null
          }.onFailure { Log.w(TAG, "remove $id failed", it) }.getOrNull()
        }
      }
    }.awaitAll().filterNotNull()
  }

  /** Id of the "StorIQ Backup" folder in My Drive, created on first use. */
  suspend fun backupFolder(token: String): String = withContext(Dispatchers.IO) {
    val q = URLEncoder.encode("name='$BACKUP_FOLDER' and mimeType='application/vnd.google-apps.folder' and trashed=false and 'root' in parents", "UTF-8")
    get(token, "$API/files?q=$q&fields=files(id)&spaces=drive").optJSONArray("files")?.optJSONObject(0)?.optString("id")
      ?.takeIf { it.isNotBlank() }?.let { return@withContext it }
    val conn = URL("$API/files?fields=id").openConnection() as HttpURLConnection
    try {
      conn.requestMethod = "POST"
      conn.setRequestProperty("Authorization", "Bearer $token")
      conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
      conn.doOutput = true
      conn.outputStream.use {
        it.write(JSONObject().put("name", BACKUP_FOLDER).put("mimeType", "application/vnd.google-apps.folder").toString().toByteArray())
      }
      if (conn.responseCode == 401) throw DriveAuthException("Google sign-in expired")
      if (conn.responseCode !in 200..299) throw IllegalStateException("Couldn't create the backup folder (${conn.responseCode})")
      JSONObject(conn.inputStream.bufferedReader().readText()).getString("id")
    } finally {
      conn.disconnect()
    }
  }

  /**
   * Uploads one phone file into [folderId] (resumable upload, streamed, so big videos are fine).
   * Returns true only when Drive reports the same size and MD5 as the file read from the phone.
   */
  suspend fun upload(
    token: String, resolver: android.content.ContentResolver, item: FileItem, folderId: String,
    onBytes: (Long) -> Unit
  ): Boolean = withContext(Dispatchers.IO) {
    val uri = item.uri ?: return@withContext false
    val size = item.fileSizeBytes
    // 1. Start a resumable session.
    val start = URL("$UPLOAD_API/files?uploadType=resumable&fields=id,size,md5Checksum").openConnection() as HttpURLConnection
    val session = try {
      start.requestMethod = "POST"
      start.setRequestProperty("Authorization", "Bearer $token")
      start.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
      start.setRequestProperty("X-Upload-Content-Type", item.mimeType.ifBlank { "application/octet-stream" })
      start.setRequestProperty("X-Upload-Content-Length", size.toString())
      start.doOutput = true
      start.outputStream.use {
        it.write(JSONObject().put("name", item.title).put("parents", org.json.JSONArray().put(folderId)).toString().toByteArray())
      }
      if (start.responseCode == 401) throw DriveAuthException("Google sign-in expired")
      if (start.responseCode !in 200..299) return@withContext false
      start.getHeaderField("Location") ?: return@withContext false
    } finally {
      start.disconnect()
    }
    // 2. Stream the file, hashing it on the way.
    val md5 = java.security.MessageDigest.getInstance("MD5")
    val put = URL(session).openConnection() as HttpURLConnection
    try {
      put.requestMethod = "PUT"
      put.setRequestProperty("Content-Type", item.mimeType.ifBlank { "application/octet-stream" })
      put.setFixedLengthStreamingMode(size)
      put.doOutput = true
      put.connectTimeout = 30_000
      put.readTimeout = 120_000
      val input = resolver.openInputStream(uri) ?: return@withContext false
      var sent = 0L
      input.use { ins ->
        put.outputStream.use { out ->
          val buf = ByteArray(256 * 1024)
          while (true) {
            val n = ins.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            md5.update(buf, 0, n)
            sent += n
            onBytes(sent)
          }
        }
      }
      if (sent != size) return@withContext false
      if (put.responseCode == 401) throw DriveAuthException("Google sign-in expired")
      if (put.responseCode !in 200..299) return@withContext false
      val o = JSONObject(put.inputStream.bufferedReader().readText())
      val local = md5.digest().joinToString("") { "%02x".format(it) }
      o.optString("size").toLongOrNull() == size && o.optString("md5Checksum").equals(local, ignoreCase = true)
    } catch (e: DriveAuthException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "upload ${item.title} failed", e)
      false
    } finally {
      put.disconnect()
    }
  }

  /** Empties the user's Drive trash so the quota is actually freed. */
  suspend fun emptyTrash(token: String): Boolean = withContext(Dispatchers.IO) {
    runCatching {
      val conn = (URL("$API/files/trash").openConnection() as HttpURLConnection)
      conn.requestMethod = "DELETE"
      conn.setRequestProperty("Authorization", "Bearer $token")
      val ok = conn.responseCode in 200..299
      conn.disconnect()
      ok
    }.getOrDefault(false)
  }

  suspend fun revoke(token: String) = withContext(Dispatchers.IO) {
    runCatching {
      val conn = URL("https://oauth2.googleapis.com/revoke?token=$token").openConnection() as HttpURLConnection
      conn.requestMethod = "POST"
      conn.doOutput = true
      conn.outputStream.use { }
      conn.responseCode
      conn.disconnect()
    }
  }

  private fun get(token: String, url: String): JSONObject {
    val conn = URL(url).openConnection() as HttpURLConnection
    conn.setRequestProperty("Authorization", "Bearer $token")
    conn.connectTimeout = 15_000
    conn.readTimeout = 30_000
    try {
      val code = conn.responseCode
      val errorBody = if (code !in 200..299) conn.errorStream?.bufferedReader()?.readText().orEmpty() else ""
      if (code !in 200..299) {
        // Google's error JSON (reason + message) explains 403s such as "API not enabled" or "insufficient scopes".
        Log.w(TAG, "GET ${url.substringAfter(API).substringBefore('?')} -> HTTP $code: ${errorBody.take(400)}")
      }
      if (code == 401) throw DriveAuthException("Google sign-in expired")
      if (code == 403) {
        val reason = runCatching { JSONObject(errorBody).getJSONObject("error").getString("message") }.getOrDefault(errorBody.take(200))
        throw DriveAuthException("Drive access denied: $reason")
      }
      if (code !in 200..299) throw IllegalStateException("Drive API error $code")
      return JSONObject(conn.inputStream.bufferedReader().readText())
    } finally {
      conn.disconnect()
    }
  }

  private data class RemoteFile(
    val id: String, val name: String, val mime: String, val size: Long, val md5: String?,
    val createdMillis: Long, val thumb: String?, val width: Int, val height: Int, val durationMs: Long
  ) {
    val isVideo get() = mime.startsWith("video/")

    fun toItem(cat: FileCategory, isOriginal: Boolean = false, tag: String) = FileItem(
      id = "drive:$id",
      title = name,
      category = cat,
      fileSize = Formatters.size(size),
      fileSizeBytes = size,
      date = Formatters.date(createdMillis),
      resolution = if (width > 0) "$width x $height" else mime.substringAfter('/').uppercase(),
      duration = Formatters.duration(durationMs),
      isOriginal = isOriginal,
      groupTag = tag,
      mimeType = mime,
      dateMillis = createdMillis,
      source = FileSource.GOOGLE_DRIVE,
      width = width,
      height = height,
      durationMs = durationMs,
      remoteId = id,
      remoteThumbnail = thumb
    )

    companion object {
      private val iso = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US).apply {
        timeZone = java.util.TimeZone.getTimeZone("UTC")
      }

      fun from(o: JSONObject): RemoteFile {
        val img = o.optJSONObject("imageMediaMetadata")
        val vid = o.optJSONObject("videoMediaMetadata")
        return RemoteFile(
          id = o.getString("id"),
          name = o.optString("name", "Untitled"),
          mime = o.optString("mimeType"),
          size = o.optString("size", "0").toLongOrNull() ?: 0L,
          md5 = o.optString("md5Checksum").ifBlank { null },
          createdMillis = runCatching { synchronized(iso) { iso.parse(o.optString("createdTime").take(19))!!.time } }.getOrDefault(0L),
          thumb = o.optString("thumbnailLink").ifBlank { null },
          width = img?.optInt("width") ?: vid?.optInt("width") ?: 0,
          height = img?.optInt("height") ?: vid?.optInt("height") ?: 0,
          durationMs = vid?.optString("durationMillis")?.toLongOrNull() ?: 0L
        )
      }
    }
  }

  private companion object {
    const val TAG = "DriveRepository"
    const val API = "https://www.googleapis.com/drive/v3"
    const val UPLOAD_API = "https://www.googleapis.com/upload/drive/v3"
    const val BACKUP_FOLDER = "StorIQ Backup"
    const val LARGE_VIDEO = 100L * 1024 * 1024
    const val LARGE_PHOTO = 5L * 1024 * 1024
  }
}

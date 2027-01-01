package com.storiq.app.data.audio

import android.content.Context
import android.net.Uri
import android.util.Log
import com.storiq.app.data.FileItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Moves your music to a new phone in one go: every song, its lyrics, and your playlists,
 * favourites and settings. The new phone opens Receive (StorIQ shows a QR code); this phone
 * scans it and sends everything straight over Wi-Fi. Songs the new phone already has are skipped.
 */
object PhoneMove {
  private const val TAG = "StorIQMove"
  const val BACKUP_EXT = ".storiq-backup"

  data class Progress(
    val done: Int, val total: Int, val bytes: Long, val totalBytes: Long, val current: String,
    val skipped: Int = 0, val failed: Int = 0, val finished: Boolean = false, val error: String? = null,
  )

  private val _state = MutableStateFlow<Progress?>(null)
  val state: StateFlow<Progress?> = _state.asStateFlow()
  @Volatile private var stopAsked = false

  fun stop() { stopAsked = true }
  fun clear() { if (_state.value?.finished == true) _state.value = null }

  /**
   * The receive link from the new phone's QR code: (address, key), or null if it isn't one. When
   * the new phone asks for a PIN, the QR code carries it and it rides along as "key&pin=1234".
   */
  internal fun parse(link: String): Pair<String, String>? {
    val m = Regex("""^(https?://[\w.\-]+:\d+)/\?k=([A-Za-z0-9]+(?:&pin=\d{4})?)$""").find(link.trim()) ?: return null
    return m.groupValues[1] to m.groupValues[2]
  }

  /** Sends [songs] (with lyrics) and the music backup to [link]. Blocking: run off the main thread. */
  fun send(context: Context, link: String, songs: List<FileItem>) {
    val (base, key) = parse(link) ?: run { _state.value = Progress(0, 0, 0, 0, "", finished = true, error = "That isn't a StorIQ receive code"); return }
    stopAsked = false
    val list = songs.filter { it.uri != null }
    val total = list.size + 1
    val totalBytes = list.sumOf { it.fileSizeBytes }
    var p = Progress(0, total, 0, totalBytes, "")
    _state.value = p
    fun put(name: String, size: Long, open: () -> java.io.InputStream?): String? {
      val conn = URL("$base/up?k=$key&name=" + URLEncoder.encode(name, "UTF-8").replace("+", "%20")).openConnection() as HttpURLConnection
      return try {
        conn.requestMethod = "PUT"
        conn.doOutput = true
        conn.connectTimeout = 8_000
        conn.readTimeout = 60_000
        conn.setFixedLengthStreamingMode(size)
        conn.outputStream.use { out ->
          open()?.use { input ->
            val buf = ByteArray(256 * 1024)
            while (true) {
              if (stopAsked) throw java.io.InterruptedIOException("Stopped")
              val n = input.read(buf); if (n < 0) break
              out.write(buf, 0, n)
              p = p.copy(bytes = p.bytes + n); _state.value = p
            }
          } ?: throw java.io.IOException("Can't read $name")
        }
        if (conn.responseCode != 200) throw java.io.IOException(conn.errorStream?.bufferedReader()?.readText() ?: "Error ${conn.responseCode}")
        conn.inputStream.bufferedReader().readText()
      } finally { conn.disconnect() }
    }
    fun putText(name: String, text: String) { val b = text.toByteArray(); put(name, b.size.toLong()) { b.inputStream() } }
    try {
      for (f in list) {
        if (stopAsked) break
        p = p.copy(current = f.songTitle); _state.value = p
        val size = f.fileSizeBytes.takeIf { it > 0 } ?: runCatching { context.contentResolver.openAssetFileDescriptor(f.uri!!, "r")?.use { it.length } }.getOrNull() ?: 0L
        val answer = runCatching { put(SongShare.safeName(f.title), size) { context.contentResolver.openInputStream(f.uri!!) } }
          .onFailure { Log.w(TAG, "Not sent: ${f.title}", it) }.getOrNull()
        if (answer == null && !stopAsked) {
          // The new phone gone? Stop rather than failing every song.
          if (runCatching { URL("$base/?k=$key").openConnection().apply { connectTimeout = 4_000 }.getInputStream().close() }.isFailure) {
            p = p.copy(finished = true, error = "Lost the new phone. Same Wi-Fi? Start again: songs already sent are skipped."); _state.value = p; return
          }
          p = p.copy(failed = p.failed + 1)
        } else if (answer == "already") {
          p = p.copy(skipped = p.skipped + 1, bytes = p.bytes) // counted as done
        }
        (LyricsStore.loadForSong(context, f) ?: f.uri?.let { LyricsReader.sidecar(context, it) })?.let { lrc ->
          runCatching { putText(SongShare.safeName(f.title).substringBeforeLast('.') + ".lrc", lrc) }
        }
        p = p.copy(done = p.done + 1); _state.value = p
      }
      if (!stopAsked) {
        p = p.copy(current = "Playlists, favourites and settings"); _state.value = p
        val tmp = File(context.cacheDir, "StorIQ music$BACKUP_EXT")
        runCatching {
          MusicBackup.export(context, Uri.fromFile(tmp), songs)
          put(tmp.name, tmp.length()) { tmp.inputStream() }
        }.onFailure { Log.w(TAG, "Backup not sent", it); p = p.copy(failed = p.failed + 1) }
        tmp.delete()
        p = p.copy(done = total)
      }
      p = p.copy(finished = true, current = "", error = if (stopAsked) "Stopped. Start again any time: songs already sent are skipped." else null)
      _state.value = p
    } catch (e: Exception) {
      _state.value = p.copy(finished = true, error = e.message ?: "Stopped")
    }
  }
}

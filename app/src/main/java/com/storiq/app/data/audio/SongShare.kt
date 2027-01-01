package com.storiq.app.data.audio

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.util.Log
import com.storiq.app.data.FileItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Moves files between phones over Wi-Fi, far faster than Bluetooth. StorIQ serves a page on your
 * Wi-Fi (or your hotspot) and the other phone scans a QR code: any phone, no app needed.
 * - Send: songs (with their lyrics as .lrc files) or any files, one by one or all in one .zip.
 *   Single files resume where they stopped if the Wi-Fi drops.
 * - Receive: the other phone picks files in its browser and they land in StorIQ Received folders.
 * Only phones on the same network with the secret link can reach it; it stops when you close it.
 */
object SongShare {
  private const val TAG = "StorIQSend"

  data class State(
    val url: String,
    val songs: Int,
    val bytes: Long,
    val sentBytes: Long,
    val downloads: Int,
    val receiving: Boolean = false,
    val received: Int = 0,
    val receivedBytes: Long = 0,
    val lastReceived: String = "",
    val onlySongs: Boolean = true,
    val skipped: Int = 0,
    val backupWaiting: Boolean = false,
    /** The PIN a typed or sent link asks for ("" when PINs are off). */
    val pin: String = "",
  ) {
    /** What the QR code shows: the link with the PIN, so scanning in person needs no typing. */
    val qrUrl: String get() = com.storiq.app.data.LinkPin.qrUrl(url, pin)
  }

  private val _state = MutableStateFlow<State?>(null)
  val state: StateFlow<State?> = _state.asStateFlow()

  private var socket: ServerSocket? = null
  private var pool = Executors.newFixedThreadPool(4)
  @Volatile private var key = ""
  @Volatile private var pin = ""
  @Volatile private var files: List<FileItem> = emptyList()
  @Volatile private var receiving = false
  private var appContext: Context? = null

  /** Starts sending [list] (songs or any files). Null when the phone has no Wi-Fi or hotspot address. Blocking. */
  fun start(context: Context, list: List<FileItem>): State? {
    val f = list.filter { it.uri != null }
    val onlySongs = f.all { it.mimeType.startsWith("audio/") }
    return open(context, f, false)?.copy(songs = f.size, bytes = f.sumOf { it.fileSizeBytes }, onlySongs = onlySongs)?.also { _state.value = it }
  }

  /** Starts receiving: the other phone uploads files from its browser. Null without Wi-Fi or hotspot. */
  fun startReceiving(context: Context): State? = open(context, emptyList(), true)?.copy(receiving = true)?.also { _state.value = it }

  private fun open(context: Context, list: List<FileItem>, receive: Boolean): State? {
    stop()
    val app = context.applicationContext
    appContext = app
    val ip = localIp(app) ?: return null
    files = list
    receiving = receive
    key = java.util.UUID.randomUUID().toString().replace("-", "").take(12)
    pin = com.storiq.app.data.LinkPin.newPin(app)
    if (pool.isShutdown) pool = Executors.newFixedThreadPool(4)
    val s = ServerSocket(0)
    socket = s
    Thread({
      while (!s.isClosed) {
        val client = runCatching { s.accept() }.getOrNull() ?: break
        pool.execute { runCatching { client.use { handle(it) } }.onFailure { Log.d(TAG, "Request ended: ${it.message}") } }
      }
    }, "StorIQ-send").apply { isDaemon = true; start() }
    return State("http://$ip:${s.localPort}/?k=$key", 0, 0, 0, 0, pin = pin)
  }

  fun stop() {
    runCatching { socket?.close() }
    socket = null
    pool.shutdownNow()
    key = ""
    files = emptyList()
    receiving = false
    _state.value = null
  }

  internal fun localIp(context: Context): String? = runCatching {
    val cm = context.getSystemService(ConnectivityManager::class.java)
    val lp = cm.getLinkProperties(cm.activeNetwork)
    lp?.linkAddresses?.map { it.address }?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress && !it.isLinkLocalAddress }?.hostAddress
      ?.takeIf { cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true }
      // Hotspot on: the phone's own Wi-Fi has no active network, so look at the interfaces.
      ?: java.net.NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback && (it.name.startsWith("wlan") || it.name.startsWith("ap") || it.name.startsWith("swlan")) }
        .flatMap { it.inetAddresses.toList() }.firstOrNull { it is Inet4Address }?.hostAddress
  }.getOrNull()

  /** The file name a song downloads as (its own name, made safe). */
  internal fun safeName(title: String): String = title.replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1F]"), "_").trim().ifBlank { "song" }

  /** First byte asked for by a "Range: bytes=N-" header (a resumed download), or 0. */
  internal fun rangeStart(header: String?): Long =
    header?.let { Regex("bytes=(\\d+)-").find(it)?.groupValues?.get(1)?.toLongOrNull() } ?: 0L

  /** A parsed request: method, path, query, headers (lower-case names) and the stream the body follows in. */
  internal class Request(val method: String, val path: String, val query: Map<String, String>, val headers: Map<String, String>, val body: InputStream)

  /** Reads the request line and headers byte by byte, so the body is left untouched in the stream. */
  internal fun readRequest(input: InputStream): Request? {
    val bin = if (input is BufferedInputStream) input else BufferedInputStream(input, 64 * 1024)
    fun line(): String? {
      val sb = StringBuilder()
      while (true) {
        val c = bin.read()
        if (c < 0) return if (sb.isEmpty()) null else sb.toString()
        if (c == '\n'.code) return sb.toString().trimEnd('\r')
        if (sb.length > 8192) return null
        sb.append(c.toChar())
      }
    }
    val first = line() ?: return null
    val headers = HashMap<String, String>()
    while (true) {
      val l = line() ?: break
      if (l.isEmpty()) break
      val i = l.indexOf(':')
      if (i > 0) headers[l.substring(0, i).trim().lowercase()] = l.substring(i + 1).trim()
    }
    val parts = first.split(' ')
    val target = parts.getOrNull(1).orEmpty()
    val q = target.substringAfter('?', "").split('&').mapNotNull { kv ->
      val k = kv.substringBefore('=', ""); if (k.isEmpty()) null else k to runCatching { URLDecoder.decode(kv.substringAfter('='), "UTF-8") }.getOrDefault("")
    }.toMap()
    return Request(parts.getOrNull(0).orEmpty(), target.substringBefore('?'), q, headers, bin)
  }

  private fun handle(client: Socket) {
    client.soTimeout = 30_000
    val req = readRequest(client.getInputStream()) ?: return
    if (key.isEmpty() || req.query["k"] != key) return text(client, "403 Forbidden", "text/plain", "This link has ended. Ask for a new QR code.")
    com.storiq.app.data.LinkPin.gate(req.path, req.query, req.headers, key, pin)?.let { (status, type, body) -> return text(client, status, type, body) }
    if (receiving) {
      when {
        req.method == "GET" && req.path == "/" -> text(client, "200 OK", "text/html; charset=utf-8", RECEIVE_PAGE)
        req.method == "PUT" && req.path == "/up" -> receive(client, req)
        else -> text(client, "404 Not Found", "text/plain", "")
      }
      return
    }
    if (req.method != "GET") return text(client, "405 Method Not Allowed", "text/plain", "")
    val list = files
    when (req.path) {
      "/" -> text(client, "200 OK", "text/html; charset=utf-8", PAGE)
      "/list" -> {
        val a = org.json.JSONArray()
        list.forEachIndexed { i, s ->
          val song = s.mimeType.startsWith("audio/")
          a.put(org.json.JSONObject().put("i", i).put("t", if (song) s.songTitle else s.title)
            .put("a", if (song) s.songArtist else "").put("s", com.storiq.app.data.Formatters.size(s.fileSizeBytes)))
        }
        text(client, "200 OK", "application/json; charset=utf-8",
          org.json.JSONObject().put("songs", list.all { it.mimeType.startsWith("audio/") }).put("files", a).toString())
      }
      "/song" -> {
        val item = req.query["i"]?.toIntOrNull()?.let { list.getOrNull(it) } ?: return text(client, "404 Not Found", "text/plain", "")
        sendFile(client, item, rangeStart(req.headers["range"]), attachment = true)
        done()
        appContext?.let { TransferLog.add(it, TransferLog.Entry(System.currentTimeMillis(), true, item.title, item.fileSizeBytes, item.uri?.toString().orEmpty(), item.mimeType)) }
      }
      "/lrc" -> {
        val song = req.query["i"]?.toIntOrNull()?.let { list.getOrNull(it) } ?: return text(client, "404 Not Found", "text/plain", "")
        val lrc = lyricsOf(song) ?: return text(client, "404 Not Found", "text/plain", "")
        val name = safeName(song.title.substringBeforeLast('.')) + ".lrc"
        val bytes = lrc.toByteArray(Charsets.UTF_8)
        val out = client.getOutputStream()
        out.write(header("200 OK", "text/plain; charset=utf-8", bytes.size.toLong(), name))
        out.write(bytes); out.flush()
      }
      "/all.zip" -> sendZip(client, pick(list, req.query["i"]))
      else -> text(client, "404 Not Found", "text/plain", "")
    }
  }

  /** The files ticked on the page ("0,3,5"), or all of them. */
  internal fun <T> pick(list: List<T>, which: String?): List<T> {
    val idx = which?.split(',')?.mapNotNull { it.trim().toIntOrNull() }?.filter { it in list.indices }?.distinct()
    return if (idx.isNullOrEmpty()) list else idx.sorted().map { list[it] }
  }

  private fun lyricsOf(song: FileItem): String? = appContext?.let { c ->
    if (!song.mimeType.startsWith("audio/")) return null
    LyricsStore.loadForSong(c, song) ?: song.uri?.let { LyricsReader.sidecar(c, it) }
  }

  /**
   * Streams one file. With [from] > 0 (the browser resuming a broken download, or an audio player
   * seeking) it answers 206 and starts at that byte. [onBytes] counts what went out.
   */
  internal fun sendFile(client: Socket, item: FileItem, from: Long, attachment: Boolean, context: Context? = appContext, onBytes: (Int) -> Unit = ::countSent) {
    val ctx = context ?: return
    val uri = item.uri ?: return
    val size = item.fileSizeBytes.takeIf { it > 0 }
      ?: runCatching { ctx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull()?.takeIf { it > 0 }
    val start = if (size != null && from in 1 until size) from else 0L
    val input = ctx.contentResolver.openInputStream(uri) ?: return
    input.use {
      var skip = start
      while (skip > 0) { val n = it.skip(skip); if (n <= 0) break; skip -= n }
      val out = client.getOutputStream()
      val type = item.mimeType.ifBlank { "application/octet-stream" }
      out.write(
        if (start > 0 && size != null) header("206 Partial Content", type, size - start, safeName(item.title), attachment, "bytes $start-${size - 1}/$size")
        else header("200 OK", type, size, safeName(item.title), attachment)
      )
      copy(it, out, onBytes)
      out.flush()
    }
  }

  /**
   * Every file (and each song's lyrics) in one .zip, written as it goes. Songs and photos are
   * already compressed, so they're stored as they are: fast, and the phone doesn't work hard.
   */
  private fun sendZip(client: Socket, list: List<FileItem>) {
    val ctx = appContext ?: return
    val out = client.getOutputStream()
    out.write(header("200 OK", "application/zip", null, if (list.all { it.mimeType.startsWith("audio/") }) "StorIQ songs.zip" else "StorIQ files.zip"))
    val zip = ZipOutputStream(out)
    zip.setLevel(0)
    val used = HashSet<String>()
    fun unique(name: String): String {
      var n = name; var i = 1
      while (!used.add(n.lowercase())) { n = name.substringBeforeLast('.') + " ($i)." + name.substringAfterLast('.', ""); i++ }
      return n
    }
    for (item in list) {
      val uri = item.uri ?: continue
      val name = unique(safeName(item.title))
      runCatching {
        ctx.contentResolver.openInputStream(uri)?.use { input ->
          zip.putNextEntry(ZipEntry(name))
          copy(input, zip, ::countSent)
          zip.closeEntry()
        }
      }.onFailure { Log.w(TAG, "Zip skipped ${item.title}", it); if (it is java.net.SocketException) return }
      lyricsOf(item)?.let { lrc ->
        zip.putNextEntry(ZipEntry(unique(name.substringBeforeLast('.') + ".lrc")))
        zip.write(lrc.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
      }
    }
    zip.finish()
    out.flush()
    done()
    TransferLog.add(ctx, TransferLog.Entry(System.currentTimeMillis(), true, "${list.size} files in one .zip", list.sumOf { it.fileSizeBytes }, "", "application/zip"))
  }

  // ------------------------------------------------------------------ receiving

  /** Where a received file goes, by its type: Music, Pictures, Movies or Download, in "StorIQ Received". */
  internal fun folderFor(mime: String): String = when {
    mime.startsWith("audio/") -> "Music"
    mime.startsWith("image/") -> "Pictures"
    mime.startsWith("video/") -> "Movies"
    else -> "Download"
  } + "/StorIQ Received"

  internal fun mimeOf(name: String): String {
    val ext = name.substringAfterLast('.', "").lowercase()
    return when (ext) {
      "mp3" -> "audio/mpeg"; "m4a", "aac" -> "audio/mp4"; "opus", "ogg" -> "audio/ogg"; "flac" -> "audio/flac"; "wav" -> "audio/wav"
      "jpg", "jpeg" -> "image/jpeg"; "png" -> "image/png"; "heic" -> "image/heic"; "webp" -> "image/webp"; "gif" -> "image/gif"
      "mp4" -> "video/mp4"; "mkv" -> "video/x-matroska"; "3gp" -> "video/3gpp"; "mov" -> "video/quicktime"
      "pdf" -> "application/pdf"; "lrc", "txt" -> "text/plain"
      else -> runCatching { android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) }.getOrNull() ?: "application/octet-stream"
    }
  }

  /** One uploaded file: the body is exactly Content-Length bytes. Lyrics (.lrc) are kept for the song of the same name. */
  private fun receive(client: Socket, req: Request) {
    val ctx = appContext ?: return
    client.soTimeout = 60_000
    val length = req.headers["content-length"]?.toLongOrNull() ?: return text(client, "411 Length Required", "text/plain", "")
    val name = safeName(req.query["name"].orEmpty().substringAfterLast('/').substringAfterLast('\\')).ifBlank { "file" }
    if (name.endsWith(PhoneMove.BACKUP_EXT)) {
      // Playlists, favourites and settings from the old phone: kept until the user restores them.
      if (length > 64L * 1024 * 1024) return text(client, "413 Payload Too Large", "text/plain", "")
      val f = java.io.File(ctx.filesDir, "received" + PhoneMove.BACKUP_EXT)
      f.outputStream().use { out ->
        val buf = ByteArray(64 * 1024); var left = length
        while (left > 0) { val n = req.body.read(buf, 0, minOf(buf.size.toLong(), left).toInt()); if (n < 0) throw java.io.EOFException(); out.write(buf, 0, n); left -= n }
      }
      _state.value?.let { _state.value = it.copy(backupWaiting = true, lastReceived = "Playlists, favourites and settings") }
      return text(client, "200 OK", "text/plain", "ok")
    }
    if (name.endsWith(".lrc", ignoreCase = true)) {
      if (length > 512 * 1024) return text(client, "413 Payload Too Large", "text/plain", "")
      val body = ByteArray(length.toInt()).also { readFully(req.body, it) }
      LyricsStore.saveByName(ctx, name, String(body, Charsets.UTF_8))
      gotOne(name)
      return text(client, "200 OK", "text/plain", "ok")
    }
    @Suppress("DEPRECATION")
    val free = runCatching { StatFs(Environment.getExternalStorageDirectory().path).availableBytes }.getOrDefault(Long.MAX_VALUE)
    if (length > free - 200L * 1024 * 1024) return text(client, "507 Insufficient Storage", "text/plain", "This phone is nearly full.")
    val mime = mimeOf(name)
    // Already here (same name and size): skip it, so there are no copies.
    alreadyHere(ctx, name, length)?.let {
      skipped(name)
      return text(client, "200 OK", "text/plain", "already")
    }
    val saved = runCatching { save(ctx, name, mime, req.body, length) }.onFailure { Log.w(TAG, "Receive failed: $name", it) }.getOrNull()
    if (saved == null) return text(client, "500 Internal Server Error", "text/plain", "Couldn't save $name")
    gotOne(name)
    TransferLog.add(ctx, TransferLog.Entry(System.currentTimeMillis(), false, name, length, saved.toString(), mime))
    text(client, "200 OK", "text/plain", "ok")
  }

  /** The music backup that came from another phone, if one is waiting to be restored. */
  fun receivedBackup(context: Context): java.io.File? = java.io.File(context.filesDir, "received" + PhoneMove.BACKUP_EXT).takeIf { it.exists() }

  /** A file on this phone with the same name and size, or null. */
  internal fun alreadyHere(ctx: Context, name: String, size: Long): Uri? = runCatching {
    val files = MediaStore.Files.getContentUri("external")
    ctx.contentResolver.query(
      files, arrayOf(MediaStore.MediaColumns._ID),
      "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.SIZE} = ?", arrayOf(name, size.toString()), null
    )?.use { c -> if (c.moveToFirst()) android.content.ContentUris.withAppendedId(files, c.getLong(0)) else null }
  }.getOrNull()

  private fun skipped(name: String) {
    _state.value?.let { _state.value = it.copy(skipped = it.skipped + 1, lastReceived = "$name (already here)") }
  }

  private fun gotOne(name: String) {
    _state.value?.let { _state.value = it.copy(received = it.received + 1, lastReceived = name) }
  }

  private fun readFully(input: InputStream, into: ByteArray) {
    var off = 0
    while (off < into.size) { val n = input.read(into, off, into.size - off); if (n < 0) throw java.io.EOFException(); off += n }
  }

  private fun save(ctx: Context, name: String, mime: String, body: InputStream, length: Long): Uri? {
    val folder = folderFor(mime)
    fun pump(out: OutputStream) {
      val buf = ByteArray(256 * 1024)
      var left = length
      while (left > 0) {
        val n = body.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
        if (n < 0) throw java.io.EOFException("Upload stopped")
        out.write(buf, 0, n)
        left -= n
        _state.value?.let { s -> _state.value = s.copy(receivedBytes = s.receivedBytes + n) }
      }
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val collection = when {
        mime.startsWith("audio/") -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        mime.startsWith("image/") -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        mime.startsWith("video/") -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        else -> MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
      }
      val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
        put(MediaStore.MediaColumns.IS_PENDING, 1)
      }
      val uri = ctx.contentResolver.insert(collection, values) ?: return null
      try {
        ctx.contentResolver.openOutputStream(uri)?.use { pump(it) } ?: throw java.io.IOException("No output")
        ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
      } catch (e: Exception) {
        runCatching { ctx.contentResolver.delete(uri, null, null) } // never leave half a file behind
        throw e
      }
      return uri
    }
    @Suppress("DEPRECATION")
    val dir = File(Environment.getExternalStorageDirectory(), folder).apply { mkdirs() }
    var dest = File(dir, name)
    var i = 1
    while (dest.exists()) { dest = File(dir, name.substringBeforeLast('.') + " ($i)." + name.substringAfterLast('.', "")); i++ }
    try { dest.outputStream().use { pump(it) } } catch (e: Exception) { dest.delete(); throw e }
    MediaScannerConnection.scanFile(ctx, arrayOf(dest.absolutePath), arrayOf(mime), null)
    return Uri.fromFile(dest)
  }

  // ------------------------------------------------------------------ helpers

  private fun countSent(n: Int) { _state.value?.let { s -> _state.value = s.copy(sentBytes = s.sentBytes + n) } }

  private fun copy(input: InputStream, out: OutputStream, onBytes: (Int) -> Unit) {
    val buf = ByteArray(256 * 1024)
    while (true) {
      val n = input.read(buf)
      if (n < 0) break
      out.write(buf, 0, n)
      onBytes(n)
    }
  }

  private fun done() { _state.value?.let { _state.value = it.copy(downloads = it.downloads + 1) } }

  internal fun header(status: String, type: String, length: Long?, fileName: String, attachment: Boolean = true, range: String? = null): ByteArray {
    val ascii = fileName.replace(Regex("[^\\x20-\\x7E]"), "_").replace("\"", "'")
    val utf = java.net.URLEncoder.encode(fileName, "UTF-8").replace("+", "%20")
    return ("HTTP/1.1 $status\r\nContent-Type: $type\r\nAccept-Ranges: bytes\r\n" +
      (if (length != null) "Content-Length: $length\r\n" else "") +
      (if (range != null) "Content-Range: $range\r\n" else "") +
      (if (attachment) "Content-Disposition: attachment; filename=\"$ascii\"; filename*=UTF-8''$utf\r\n" else "") +
      "Cache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray()
  }

  internal fun text(client: Socket, status: String, type: String, body: String) {
    val bytes = body.toByteArray(Charsets.UTF_8)
    val out = client.getOutputStream()
    out.write("HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".toByteArray())
    out.write(bytes)
    out.flush()
  }

  // The receiver's page. Text is set with textContent (never as HTML). Tick files to get just those in one .zip.
  private val PAGE = """<!DOCTYPE html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Sent to you</title><style>
body{font-family:system-ui,sans-serif;margin:0;background:#111;color:#eee}
header{padding:14px 16px;background:#1d1d1d;position:sticky;top:0}
h1{font-size:17px;margin:0 0 4px}p{font-size:12px;color:#aaa;margin:4px 0 10px}
a.all{display:block;text-align:center;padding:12px;border-radius:10px;background:#3a7bd5;color:#fff;text-decoration:none;font-size:15px}
.bar{display:flex;justify-content:space-between;align-items:center;margin-top:8px;font-size:12px;color:#aaa}
.bar button{background:none;border:0;color:#8ab4f8;font-size:13px;padding:6px 0}
ul{list-style:none;margin:0;padding:0 8px 40px}li{display:flex;align-items:center;padding:10px 8px;border-bottom:1px solid #222}
input[type=checkbox]{width:22px;height:22px;margin:0 12px 0 0;accent-color:#3a7bd5;flex:none}
.t{flex:1;min-width:0}.t div{white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.a{font-size:12px;color:#999}
li a{margin-left:8px;padding:7px 12px;border-radius:16px;background:#333;color:#fff;font-size:13px;text-decoration:none}
</style></head><body><header><h1 id="h">Sent to you</h1><p id="n"></p><a class="all" id="all">Download all (.zip)</a>
<div class="bar"><span id="c">Tick some to get just those</span><button id="sa">Select all</button></div></header>
<ul id="list"></ul><script>
const k=new URLSearchParams(location.search).get('k'),boxes=[],all=document.getElementById('all');
function upd(){const on=boxes.filter(b=>b.checked);
if(on.length){all.textContent='Download '+on.length+' selected (.zip)';all.href='/all.zip?k='+k+'&i='+on.map(b=>b.value).join(',');document.getElementById('c').textContent=on.length+' ticked'}
else{all.textContent='Download all (.zip)';all.href='/all.zip?k='+k;document.getElementById('c').textContent='Tick some to get just those'}
document.getElementById('sa').textContent=boxes.length&&on.length==boxes.length?'Select none':'Select all'}
document.getElementById('sa').onclick=()=>{const v=!boxes.every(b=>b.checked);boxes.forEach(b=>b.checked=v);upd()};
upd();
fetch('/list?k='+k).then(r=>r.json()).then(o=>{const j=o.files,w=o.songs?'songs':'files';
document.getElementById('h').textContent=o.songs?'Songs for you':'Files for you';
document.getElementById('n').textContent=j.length+' '+w+', sent over Wi-Fi. Save single ones, tick several, or get them all at once. If the Wi-Fi drops, single files carry on from where they stopped.';
const list=document.getElementById('list');
j.forEach(x=>{const li=document.createElement('li'),c=document.createElement('input'),d=document.createElement('div'),t=document.createElement('div'),a=document.createElement('div'),b=document.createElement('a');
c.type='checkbox';c.value=x.i;c.onchange=upd;boxes.push(c);
d.className='t';t.textContent=x.t;a.className='a';a.textContent=(x.a?x.a+' · ':'')+x.s;d.append(t,a);d.onclick=()=>{c.checked=!c.checked;upd()};
b.textContent='Save';b.href='/song?k='+k+'&i='+x.i;li.append(c,d,b);list.append(li)});upd()}).catch(()=>{document.getElementById('n').textContent='This link has ended.'});
</script></body></html>"""

  // The sender's page when this phone receives. Uploads one file at a time with progress.
  private val RECEIVE_PAGE = """<!DOCTYPE html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Send to StorIQ</title><style>
body{font-family:system-ui,sans-serif;margin:0;background:#111;color:#eee;padding:16px}
h1{font-size:17px;margin:0 0 4px}p{font-size:12px;color:#aaa;margin:4px 0 12px}
label{display:block;text-align:center;padding:14px;border-radius:10px;background:#3a7bd5;color:#fff;font-size:15px}
input{display:none}ul{list-style:none;padding:0;margin:14px 0}li{padding:8px 2px;border-bottom:1px solid #222;font-size:13px}
.n{white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.s{font-size:11px;color:#999}
progress{width:100%;height:6px}
</style></head><body><h1>Send to this phone</h1>
<p>Pick songs, photos, videos or any files. They go straight over Wi-Fi, many times faster than Bluetooth. Lyrics (.lrc) sent with songs are kept for them. Files that phone already has are skipped. Keep this page open until every file says Done.</p>
<label>Choose files<input id="f" type="file" multiple></label><ul id="list"></ul><script>
const k=new URLSearchParams(location.search).get('k'),list=document.getElementById('list');
function row(file){const li=document.createElement('li'),n=document.createElement('div'),s=document.createElement('div'),p=document.createElement('progress');
n.className='n';n.textContent=file.name;s.className='s';s.textContent='Waiting';p.max=1;p.value=0;li.append(n,p,s);list.append(li);return {s,p}}
function up(file,r){return new Promise(done=>{const x=new XMLHttpRequest();
x.open('PUT','/up?k='+k+'&name='+encodeURIComponent(file.name));
x.upload.onprogress=e=>{if(e.lengthComputable){r.p.value=e.loaded/e.total;r.s.textContent=Math.round(e.loaded/e.total*100)+'%'}};
x.onload=()=>{r.s.textContent=x.status==200?(x.responseText=='already'?'Already on that phone: skipped':'Done'):'Not saved: '+(x.responseText||x.status);r.p.value=1;done()};
x.onerror=()=>{r.s.textContent='Stopped: check the Wi-Fi and send it again';done()};x.send(file)})}
document.getElementById('f').onchange=async e=>{const fs=[...e.target.files];e.target.value='';
const rows=fs.map(row);for(let i=0;i<fs.length;i++){rows[i].s.textContent='Sending';await up(fs[i],rows[i])}};
</script></body></html>"""
}

package com.storiq.app.data.audio

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import com.storiq.app.data.FileItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.Inet4Address
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Sends songs to another phone over Wi-Fi, far faster than Bluetooth: StorIQ serves the chosen
 * songs on your Wi-Fi (or your hotspot) and the other phone scans a QR code and downloads them in
 * its browser: any phone, no app needed. One by one or all in one .zip, with their lyrics as .lrc
 * files. Only phones on the same network with the secret link can reach it; it stops when you close it.
 */
object SongShare {
  private const val TAG = "StorIQSend"

  data class State(val url: String, val songs: Int, val bytes: Long, val sentBytes: Long, val downloads: Int)

  private val _state = MutableStateFlow<State?>(null)
  val state: StateFlow<State?> = _state.asStateFlow()

  private var socket: ServerSocket? = null
  private var pool = Executors.newFixedThreadPool(4)
  @Volatile private var key = ""
  @Volatile private var songs: List<FileItem> = emptyList()
  private var appContext: Context? = null

  /** Starts serving [list]. Null when the phone has no Wi-Fi or hotspot address. Blocking. */
  fun start(context: Context, list: List<FileItem>): State? {
    stop()
    val app = context.applicationContext
    appContext = app
    val ip = localIp(app) ?: return null
    songs = list.filter { it.uri != null }
    key = java.util.UUID.randomUUID().toString().replace("-", "").take(12)
    if (pool.isShutdown) pool = Executors.newFixedThreadPool(4)
    val s = ServerSocket(0)
    socket = s
    Thread({
      while (!s.isClosed) {
        val client = runCatching { s.accept() }.getOrNull() ?: break
        pool.execute { runCatching { client.use { handle(it) } }.onFailure { Log.d(TAG, "Request ended: ${it.message}") } }
      }
    }, "StorIQ-send").apply { isDaemon = true; start() }
    return State("http://$ip:${s.localPort}/?k=$key", songs.size, songs.sumOf { it.fileSizeBytes }, 0, 0).also { _state.value = it }
  }

  fun stop() {
    runCatching { socket?.close() }
    socket = null
    pool.shutdownNow()
    key = ""
    songs = emptyList()
    _state.value = null
  }

  private fun localIp(context: Context): String? = runCatching {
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

  private fun handle(client: Socket) {
    client.soTimeout = 30_000
    val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.ISO_8859_1))
    val request = reader.readLine() ?: return
    while (true) { val line = reader.readLine() ?: break; if (line.isEmpty()) break }
    val parts = request.split(' ')
    if (parts.getOrNull(0) != "GET") return text(client, "405 Method Not Allowed", "text/plain", "")
    val target = parts.getOrNull(1).orEmpty()
    val path = target.substringBefore('?')
    val q = target.substringAfter('?', "").split('&').mapNotNull { kv ->
      val k = kv.substringBefore('=', ""); if (k.isEmpty()) null else k to runCatching { URLDecoder.decode(kv.substringAfter('='), "UTF-8") }.getOrDefault("")
    }.toMap()
    if (key.isEmpty() || q["k"] != key) return text(client, "403 Forbidden", "text/plain", "This link has ended. Ask for a new QR code.")
    when (path) {
      "/" -> text(client, "200 OK", "text/html; charset=utf-8", PAGE)
      "/list" -> {
        val a = org.json.JSONArray()
        songs.forEachIndexed { i, s ->
          a.put(org.json.JSONObject().put("i", i).put("t", s.songTitle).put("a", s.songArtist).put("s", com.storiq.app.data.Formatters.size(s.fileSizeBytes)))
        }
        text(client, "200 OK", "application/json; charset=utf-8", a.toString())
      }
      "/song" -> {
        val song = q["i"]?.toIntOrNull()?.let { songs.getOrNull(it) } ?: return text(client, "404 Not Found", "text/plain", "")
        sendSong(client, song)
      }
      "/lrc" -> {
        val song = q["i"]?.toIntOrNull()?.let { songs.getOrNull(it) } ?: return text(client, "404 Not Found", "text/plain", "")
        val lrc = lyricsOf(song) ?: return text(client, "404 Not Found", "text/plain", "")
        val name = safeName(song.title.substringBeforeLast('.')) + ".lrc"
        val bytes = lrc.toByteArray(Charsets.UTF_8)
        val out = client.getOutputStream()
        out.write(header("200 OK", "text/plain; charset=utf-8", bytes.size.toLong(), name))
        out.write(bytes); out.flush()
      }
      "/all.zip" -> sendZip(client)
      else -> text(client, "404 Not Found", "text/plain", "")
    }
  }

  private fun lyricsOf(song: FileItem): String? = appContext?.let { c ->
    LyricsStore.loadForSong(c, song) ?: song.uri?.let { LyricsReader.sidecar(c, it) }
  }

  private fun sendSong(client: Socket, song: FileItem) {
    val ctx = appContext ?: return
    val input = ctx.contentResolver.openInputStream(song.uri ?: return) ?: return
    input.use {
      val out = client.getOutputStream()
      out.write(header("200 OK", song.mimeType.ifBlank { "audio/mpeg" }, song.fileSizeBytes.takeIf { it > 0 }, safeName(song.title)))
      copy(it, out)
      out.flush()
    }
    done()
  }

  /**
   * Every song (and its lyrics) in one .zip, written as it goes. Songs are already compressed, so
   * they're stored as they are: fast, and the phone doesn't work hard.
   */
  private fun sendZip(client: Socket) {
    val ctx = appContext ?: return
    val out = client.getOutputStream()
    out.write(header("200 OK", "application/zip", null, "StorIQ songs.zip"))
    val zip = ZipOutputStream(out)
    zip.setLevel(0)
    val used = HashSet<String>()
    fun unique(name: String): String {
      var n = name; var i = 1
      while (!used.add(n.lowercase())) { n = name.substringBeforeLast('.') + " ($i)." + name.substringAfterLast('.', ""); i++ }
      return n
    }
    for (song in songs) {
      val uri = song.uri ?: continue
      val name = unique(safeName(song.title))
      // Level 0: songs are already compressed, so this is as fast as copying.
      runCatching {
        ctx.contentResolver.openInputStream(uri)?.use { input ->
          zip.putNextEntry(ZipEntry(name))
          copy(input, zip)
          zip.closeEntry()
        }
      }.onFailure { Log.w(TAG, "Zip skipped ${song.title}", it); if (it is java.net.SocketException) return }
      lyricsOf(song)?.let { lrc ->
        zip.putNextEntry(ZipEntry(unique(name.substringBeforeLast('.') + ".lrc")))
        zip.write(lrc.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
      }
    }
    zip.finish()
    out.flush()
    done()
  }

  private fun copy(input: java.io.InputStream, out: OutputStream) {
    val buf = ByteArray(256 * 1024)
    while (true) {
      val n = input.read(buf)
      if (n < 0) break
      out.write(buf, 0, n)
      _state.value?.let { s -> _state.value = s.copy(sentBytes = s.sentBytes + n) }
    }
  }

  private fun done() { _state.value?.let { _state.value = it.copy(downloads = it.downloads + 1) } }

  private fun header(status: String, type: String, length: Long?, fileName: String): ByteArray {
    val ascii = fileName.replace(Regex("[^\\x20-\\x7E]"), "_").replace("\"", "'")
    val utf = java.net.URLEncoder.encode(fileName, "UTF-8").replace("+", "%20")
    return ("HTTP/1.1 $status\r\nContent-Type: $type\r\n" +
      (if (length != null) "Content-Length: $length\r\n" else "") +
      "Content-Disposition: attachment; filename=\"$ascii\"; filename*=UTF-8''$utf\r\n" +
      "Cache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray()
  }

  private fun text(client: Socket, status: String, type: String, body: String) {
    val bytes = body.toByteArray(Charsets.UTF_8)
    val out = client.getOutputStream()
    out.write("HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".toByteArray())
    out.write(bytes)
    out.flush()
  }

  // The receiver's page. Text is set with textContent (never as HTML).
  private val PAGE = """<!DOCTYPE html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Songs for you</title><style>
body{font-family:system-ui,sans-serif;margin:0;background:#111;color:#eee}
header{padding:14px 16px;background:#1d1d1d;position:sticky;top:0}
h1{font-size:17px;margin:0 0 4px}p{font-size:12px;color:#aaa;margin:4px 0 10px}
a.all{display:block;text-align:center;padding:12px;border-radius:10px;background:#3a7bd5;color:#fff;text-decoration:none;font-size:15px}
ul{list-style:none;margin:0;padding:0 8px 40px}li{display:flex;align-items:center;padding:10px 8px;border-bottom:1px solid #222}
.t{flex:1;min-width:0}.t div{white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.a{font-size:12px;color:#999}
li a{margin-left:8px;padding:7px 12px;border-radius:16px;background:#333;color:#fff;font-size:13px;text-decoration:none}
</style></head><body><header><h1>Songs for you</h1><p id="n"></p><a class="all" id="all">Download all (.zip)</a></header>
<ul id="list"></ul><script>
const k=new URLSearchParams(location.search).get('k');
document.getElementById('all').href='/all.zip?k='+k;
fetch('/list?k='+k).then(r=>r.json()).then(j=>{
document.getElementById('n').textContent=j.length+' songs, sent over Wi-Fi. Tap one to save it, or get them all at once.';
const list=document.getElementById('list');
j.forEach(x=>{const li=document.createElement('li'),d=document.createElement('div'),t=document.createElement('div'),a=document.createElement('div'),b=document.createElement('a');
d.className='t';t.textContent=x.t;a.className='a';a.textContent=(x.a?x.a+' · ':'')+x.s;d.append(t,a);b.textContent='Save';b.href='/song?k='+k+'&i='+x.i;
li.append(d,b);list.append(li)})}).catch(()=>{document.getElementById('n').textContent='This link has ended.'});
</script></body></html>"""
}

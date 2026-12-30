package com.storiq.app.data.audio

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.storiq.app.data.FileItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Party queue: friends on the same Wi-Fi (or your hotspot) scan a QR code, open a small page in
 * their browser, search your songs and add them to the end of your queue. Only song names leave the
 * phone; the music plays on your phone. The link carries a random key and stops working when the
 * party ends.
 */
object PartyQueue {
  private const val TAG = "StorIQParty"
  /** One add per guest every few seconds, and at most this many adds per party. */
  private const val GAP_MS = 3_000L
  private const val MAX_ADDS = 200

  data class State(val url: String, val adds: Int, val last: String?)

  private val _state = MutableStateFlow<State?>(null)
  /** Null when no party is on. */
  val state: StateFlow<State?> = _state.asStateFlow()

  private var socket: ServerSocket? = null
  private var pool = Executors.newFixedThreadPool(4)
  @Volatile private var key = ""
  @Volatile private var songs: List<FileItem> = emptyList()
  private val lastAdd = ConcurrentHashMap<String, Long>()
  private val main = Handler(Looper.getMainLooper())
  private var appContext: Context? = null

  /** Starts the party server; blocking (reads the library), call off the main thread. Null when there's no Wi-Fi address. */
  fun start(context: Context): State? {
    _state.value?.let { return it }
    val app = context.applicationContext
    appContext = app
    val ip = localIp(app) ?: return null
    songs = runCatching { BrowseTree(app).songs() }.getOrDefault(emptyList())
      .filter { it.groupTag == com.storiq.app.data.StorageScanner.AUDIO_MUSIC || it.groupTag.isBlank() }
      .sortedBy { it.songTitle.lowercase() }
    key = java.util.UUID.randomUUID().toString().replace("-", "").take(10)
    lastAdd.clear()
    if (pool.isShutdown) pool = Executors.newFixedThreadPool(4)
    val s = ServerSocket(0)
    socket = s
    Thread({
      while (!s.isClosed) {
        val client = runCatching { s.accept() }.getOrNull() ?: break
        pool.execute { runCatching { client.use { handle(it) } }.onFailure { Log.d(TAG, "Request ended: ${it.message}") } }
      }
    }, "StorIQ-party").apply { isDaemon = true; start() }
    return State("http://$ip:${s.localPort}/?k=$key", 0, null).also { _state.value = it }
  }

  fun stop() {
    runCatching { socket?.close() }
    socket = null
    pool.shutdownNow()
    key = ""
    _state.value = null
  }

  /** A QR code of [text], [size] px square, black on white. */
  fun qr(text: String, size: Int = 600): Bitmap {
    // A 4-module white border (the QR standard's quiet zone): with less, many phone cameras don't
    // spot the code at all, above all when it sits on a dark screen.
    val m = com.google.zxing.qrcode.QRCodeWriter().encode(
      text, com.google.zxing.BarcodeFormat.QR_CODE, size, size,
      mapOf(com.google.zxing.EncodeHintType.MARGIN to 4, com.google.zxing.EncodeHintType.ERROR_CORRECTION to com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M)
    )
    val px = IntArray(size * size) { i -> if (m.get(i % size, i / size)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
    return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
  }

  private fun localIp(context: Context): String? = runCatching {
    val cm = context.getSystemService(ConnectivityManager::class.java)
    val lp = cm.getLinkProperties(cm.activeNetwork)
    lp?.linkAddresses?.map { it.address }?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
      // Hotspot on: the phone's own Wi-Fi has no active network, so look at the interfaces.
      ?: java.net.NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback && (it.name.startsWith("wlan") || it.name.startsWith("ap") || it.name.startsWith("swlan")) }
        .flatMap { it.inetAddresses.toList() }.firstOrNull { it is Inet4Address }?.hostAddress
  }.getOrNull()

  private fun handle(client: Socket) {
    client.soTimeout = 10_000
    val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.ISO_8859_1))
    val request = reader.readLine() ?: return
    while (true) { val line = reader.readLine() ?: break; if (line.isEmpty()) break }
    val parts = request.split(' ')
    if (parts.getOrNull(0) != "GET") return send(client, "405 Method Not Allowed", "text/plain", "")
    val target = parts.getOrNull(1).orEmpty()
    val path = target.substringBefore('?')
    val q = target.substringAfter('?', "").split('&').mapNotNull { kv ->
      val k = kv.substringBefore('=', ""); if (k.isEmpty()) null else k to runCatching { URLDecoder.decode(kv.substringAfter('='), "UTF-8") }.getOrDefault("")
    }.toMap()
    if (key.isEmpty() || q["k"] != key) return send(client, "403 Forbidden", "text/plain", "This party link has ended.")
    val guest = client.inetAddress.hostAddress.orEmpty()
    when (path) {
      "/" -> send(client, "200 OK", "text/html; charset=utf-8", PAGE)
      "/songs" -> {
        val a = JSONArray()
        songs.forEachIndexed { i, s -> a.put(JSONObject().put("i", i).put("t", s.songTitle).put("a", s.songArtist)) }
        send(client, "200 OK", "application/json; charset=utf-8", a.toString())
      }
      "/now" -> {
        val now = onMain { AudioHub.widgetNowPlaying()?.let { "${it.title}${if (it.artist.isNotBlank()) " · ${it.artist}" else ""}" } }
        send(client, "200 OK", "application/json; charset=utf-8", JSONObject().put("now", now ?: "").toString())
      }
      "/add" -> {
        val song = q["i"]?.toIntOrNull()?.let { songs.getOrNull(it) }
        val st = _state.value
        val wait = (lastAdd[guest] ?: 0L) + GAP_MS - System.currentTimeMillis()
        val msg = when {
          song == null || st == null -> "Song not found"
          st.adds >= MAX_ADDS -> "The queue is full for this party"
          wait > 0 -> "Wait a moment before adding another"
          else -> {
            lastAdd[guest] = System.currentTimeMillis()
            val ctx = appContext
            onMain { if (ctx != null) AudioHub.addToQueue(ctx, song) }
            _state.value = st.copy(adds = st.adds + 1, last = song.songTitle)
            "Added: ${song.songTitle}"
          }
        }
        send(client, "200 OK", "application/json; charset=utf-8", JSONObject().put("msg", msg).toString())
      }
      else -> send(client, "404 Not Found", "text/plain", "")
    }
  }

  private fun <T> onMain(block: () -> T): T? {
    var out: T? = null
    val done = CountDownLatch(1)
    main.post { try { out = block() } finally { done.countDown() } }
    done.await(3, TimeUnit.SECONDS)
    return out
  }

  private fun send(client: Socket, status: String, type: String, body: String) {
    val bytes = body.toByteArray(Charsets.UTF_8)
    val out = client.getOutputStream()
    out.write("HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".toByteArray())
    out.write(bytes)
    out.flush()
  }

  // The guests' page: search, tap Add. Text is set with textContent (never as HTML).
  private val PAGE = """<!DOCTYPE html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Party queue</title><style>
body{font-family:system-ui,sans-serif;margin:0;background:#111;color:#eee}
header{padding:14px 16px;background:#1d1d1d;position:sticky;top:0}
h1{font-size:17px;margin:0 0 4px}#now{font-size:12px;color:#aaa}
input{width:100%;box-sizing:border-box;margin-top:10px;padding:10px 12px;border-radius:10px;border:1px solid #333;background:#222;color:#eee;font-size:15px}
ul{list-style:none;margin:0;padding:0 8px 80px}li{display:flex;align-items:center;padding:10px 8px;border-bottom:1px solid #222}
.t{flex:1;min-width:0}.t div{white-space:nowrap;overflow:hidden;text-overflow:ellipsis}.a{font-size:12px;color:#999}
button{margin-left:8px;padding:7px 14px;border-radius:16px;border:0;background:#3a7bd5;color:#fff;font-size:13px}
#msg{position:fixed;left:12px;right:12px;bottom:14px;padding:12px;border-radius:10px;background:#333;text-align:center;display:none}
</style></head><body><header><h1>Add a song</h1><div id="now"></div><input id="q" placeholder="Search songs or singers" autocomplete="off"></header>
<ul id="list"></ul><div id="msg"></div><script>
const k=new URLSearchParams(location.search).get('k');let songs=[];
const list=document.getElementById('list'),q=document.getElementById('q'),msg=document.getElementById('msg');
function show(t){msg.textContent=t;msg.style.display='block';clearTimeout(window.mt);window.mt=setTimeout(()=>msg.style.display='none',2500)}
function render(){const s=q.value.trim().toLowerCase();list.innerHTML='';
songs.filter(x=>!s||x.t.toLowerCase().includes(s)||x.a.toLowerCase().includes(s)).slice(0,80).forEach(x=>{
const li=document.createElement('li'),d=document.createElement('div'),t=document.createElement('div'),a=document.createElement('div'),b=document.createElement('button');
d.className='t';t.textContent=x.t;a.className='a';a.textContent=x.a;d.append(t,a);b.textContent='Add';
b.onclick=()=>fetch('/add?k='+k+'&i='+x.i).then(r=>r.json()).then(j=>show(j.msg)).catch(()=>show('Could not reach the phone'));
li.append(d,b);list.append(li)})}
function now(){fetch('/now?k='+k).then(r=>r.json()).then(j=>document.getElementById('now').textContent=j.now?('Now playing: '+j.now):'').catch(()=>{})}
fetch('/songs?k='+k).then(r=>r.json()).then(j=>{songs=j;render()}).catch(()=>show('This party has ended'));
q.oninput=render;now();setInterval(now,10000);
</script></body></html>"""
}

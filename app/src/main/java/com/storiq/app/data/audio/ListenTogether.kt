package com.storiq.app.data.audio

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.storiq.app.data.FileItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Listen together: other phones on the same Wi-Fi play what this phone plays, at the same moment,
 * so a room sounds fuller. They scan a QR code and listen in their browser: no app needed.
 *
 * Each listener asks for this phone's position about every 2 s, works out how far apart the two
 * clocks are from the quickest answers (like internet time does), and nudges its own speed by 3%
 * to stay within a few hundredths of a second, jumping only when it's far off. Every phone's
 * speaker has its own delay, so the page has Ahead / Later buttons to match by ear.
 */
object ListenTogether {
  private const val TAG = "StorIQTogether"
  private const val MAX_MS = 4L * 60 * 60 * 1000

  data class State(val url: String, val listeners: Int, val startedAt: Long)

  private val _state = MutableStateFlow<State?>(null)
  val state: StateFlow<State?> = _state.asStateFlow()

  /** What's playing, read on the main thread, as of [at] (elapsedRealtime). */
  private class Snap(val item: FileItem?, val pos: Long, val at: Long, val playing: Boolean, val speed: Float)

  @Volatile private var snap = Snap(null, 0, 0, false, 1f)
  @Volatile private var key = ""
  private var socket: ServerSocket? = null
  private var pool = Executors.newFixedThreadPool(6)
  private val main by lazy { Handler(Looper.getMainLooper()) }
  private val seen = ConcurrentHashMap<String, Long>()
  private var appContext: Context? = null

  private val poll = object : Runnable {
    override fun run() {
      val c = AudioHub.controller.value
      val id = c?.currentMediaItem?.mediaId
      snap = Snap(
        id?.let { i -> AudioHub.queue.value.firstOrNull { it.id == i } },
        c?.currentPosition ?: 0L, SystemClock.elapsedRealtime(), c?.isPlaying == true, c?.playbackParameters?.speed ?: 1f
      )
      val now = SystemClock.elapsedRealtime()
      seen.entries.removeIf { now - it.value > 6_000 }
      _state.value?.let { s ->
        if (now - s.startedAt > MAX_MS) { stop(); return }
        if (s.listeners != seen.size) _state.value = s.copy(listeners = seen.size)
      }
      main.postDelayed(this, 250)
    }
  }

  /** Starts. Null without Wi-Fi or a hotspot. Blocking (opens a socket). */
  fun start(context: Context): State? {
    stop()
    val app = context.applicationContext
    appContext = app
    val ip = SongShare.localIp(app) ?: return null
    key = java.util.UUID.randomUUID().toString().replace("-", "").take(12)
    if (pool.isShutdown) pool = Executors.newFixedThreadPool(6)
    val s = ServerSocket(0)
    socket = s
    Thread({
      while (!s.isClosed) {
        val client = runCatching { s.accept() }.getOrNull() ?: break
        pool.execute { runCatching { client.use { handle(it) } }.onFailure { Log.d(TAG, "Request ended: ${it.message}") } }
      }
    }, "StorIQ-together").apply { isDaemon = true; start() }
    main.post(poll)
    return State("http://$ip:${s.localPort}/?k=$key", 0, SystemClock.elapsedRealtime()).also { _state.value = it }
  }

  fun stop() {
    main.removeCallbacks(poll)
    runCatching { socket?.close() }
    socket = null
    pool.shutdownNow()
    key = ""
    seen.clear()
    _state.value = null
  }

  /** Where this phone is now, worked forward from the last reading while it plays. */
  internal fun positionAt(pos: Long, at: Long, now: Long, playing: Boolean, speed: Float): Long =
    if (playing) pos + ((now - at) * speed).toLong() else pos

  private fun handle(client: Socket) {
    client.soTimeout = 30_000
    val req = SongShare.readRequest(client.getInputStream()) ?: return
    if (key.isEmpty() || req.query["k"] != key) return SongShare.text(client, "403 Forbidden", "text/plain", "This link has ended. Ask for a new QR code.")
    when (req.path) {
      "/" -> SongShare.text(client, "200 OK", "text/html; charset=utf-8", PAGE)
      "/now" -> {
        client.inetAddress?.hostAddress?.let { seen[it] = SystemClock.elapsedRealtime() }
        val s = snap
        val now = SystemClock.elapsedRealtime()
        val o = JSONObject().put("t", now).put("playing", s.playing)
        s.item?.let { o.put("id", it.id).put("title", it.songTitle).put("artist", it.songArtist).put("pos", positionAt(s.pos, s.at, now, s.playing, s.speed)) }
        SongShare.text(client, "200 OK", "application/json; charset=utf-8", o.toString())
      }
      "/song" -> {
        // Only the song playing now, or one in the playing list.
        val id = req.query["id"]
        val item = AudioHub.queue.value.firstOrNull { it.id == id } ?: return SongShare.text(client, "404 Not Found", "text/plain", "")
        SongShare.sendFile(client, item, SongShare.rangeStart(req.headers["range"]), attachment = false, context = appContext, onBytes = {})
      }
      else -> SongShare.text(client, "404 Not Found", "text/plain", "")
    }
  }

  // The listener's page. Text is set with textContent (never as HTML).
  private val PAGE = """<!DOCTYPE html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Listen together</title><style>
body{font-family:system-ui,sans-serif;margin:0;background:#111;color:#eee;padding:20px;text-align:center}
h1{font-size:18px;margin:6px 0}p{font-size:12px;color:#aaa;margin:6px 0}
#t{font-size:20px;font-weight:700;margin-top:24px}#a{font-size:13px;color:#aaa}
button{font-size:15px;border:0;border-radius:12px;padding:14px 22px;margin:6px;background:#333;color:#fff}
#join{background:#3a7bd5;width:100%;max-width:340px;font-size:17px;padding:18px}
#adj{display:none;margin-top:28px}#d{font-size:12px;color:#aaa}
</style></head><body><h1>Listen together</h1>
<p>Plays what the other phone plays, at the same moment. Turn your volume up.</p>
<div id="t"></div><div id="a"></div><p id="st"></p>
<button id="join">Join</button>
<div id="adj"><p>Not quite together? Match it by ear:</p>
<button id="later">◀ Later</button><button id="ahead">Ahead ▶</button><div id="d"></div></div>
<script>
const k=new URLSearchParams(location.search).get('k'),a=new Audio(),$=i=>document.getElementById(i);
let off=null,best=1e9,id=null,j=null,got=0,on=false,delay=+(localStorage.getItem('storiqDelay')||0);
a.preload='auto';
function showDelay(){$('d').textContent=delay==0?'In step with the phone':(Math.abs(delay)+' ms '+(delay>0?'ahead':'later'))}
showDelay();
function target(){if(!j)return 0;const now=performance.now()+off;return (j.pos+(j.playing?(now-j.t):0)+delay)/1000}
async function ask(){try{const t0=performance.now();const r=await fetch('/now?k='+k,{cache:'no-store'});const x=await r.json();const t1=performance.now();
const rtt=t1-t0,o=x.t-(t0+t1)/2;best*=1.05;if(off===null||rtt<=best){best=rtt;off=o}
j=x;got=t1;
if(!x.id){$('t').textContent='Nothing playing';$('a').textContent='';return}
$('t').textContent=x.title;$('a').textContent=x.artist||'';
if(x.id!==id){id=x.id;a.src='/song?k='+k+'&id='+encodeURIComponent(x.id);a.playbackRate=1}
$('st').textContent=x.playing?'':'Paused on the other phone';
}catch(e){$('st').textContent='Can\'t reach the other phone. Same Wi-Fi?'}}
function fix(){if(!on||!j||!j.id||off===null||a.readyState<1)return;
if(!j.playing){if(!a.paused)a.pause();if(Math.abs(a.currentTime-target())>0.3)a.currentTime=target();return}
const want=target();if(a.paused){a.currentTime=want;a.play().catch(()=>{$('join').style.display='';on=false});return}
const d=a.currentTime-want;
if(Math.abs(d)>0.25){a.playbackRate=1;a.currentTime=want+0.08}
else if(Math.abs(d)>0.03){a.playbackRate=d>0?0.97:1.03}
else a.playbackRate=1}
$('join').onclick=()=>{a.play().catch(()=>{});on=true;$('join').style.display='none';$('adj').style.display='block';fix()};
$('later').onclick=()=>{delay-=40;localStorage.setItem('storiqDelay',delay);showDelay()};
$('ahead').onclick=()=>{delay+=40;localStorage.setItem('storiqDelay',delay);showDelay()};
a.onloadedmetadata=fix;
ask();setInterval(ask,2000);setInterval(fix,250);
</script></body></html>"""
}

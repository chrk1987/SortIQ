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

  data class State(val url: String, val listeners: Int, val startedAt: Long, val requests: List<Request> = emptyList(), val autoAdd: Boolean = false)

  /** A song a listener asked for, waiting for the host's yes. */
  data class Request(val song: FileItem, val from: String, val at: Long)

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
  @Volatile private var library: List<FileItem> = emptyList()
  private val lastAsk = ConcurrentHashMap<String, Long>()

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
  fun start(context: Context, songs: List<FileItem> = emptyList()): State? {
    stop()
    library = songs.filter { it.uri != null }.sortedBy { it.songTitle.lowercase() }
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
    lastAsk.clear()
    _state.value = null
  }

  /** Add requests straight to the playing list, without asking. */
  fun setAutoAdd(on: Boolean) { _state.value?.let { _state.value = it.copy(autoAdd = on) } }

  /** Yes to a request: it plays after the current song. */
  fun approve(context: Context, r: Request) {
    AudioHub.playNext(context, r.song)
    decline(r)
  }

  fun decline(r: Request) { _state.value?.let { s -> _state.value = s.copy(requests = s.requests.filter { it !== r }) } }

  /** Songs whose title, singer or film has every word of [q] (case and accents ignored). */
  internal fun search(songs: List<FileItem>, q: String, max: Int = 25): List<FileItem> {
    val words = q.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
    if (words.isEmpty()) return emptyList()
    return songs.filter { f ->
      val hay = "${f.songTitle} ${f.songArtist} ${f.songAlbum}".lowercase()
      words.all { it in hay }
    }.take(max)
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
      "/lyrics" -> {
        // The song's lyrics, with the times the phone shows them at (its timing fix included).
        val o = JSONObject()
        val id = snap.item?.id
        val l = AudioHub.lyrics.value
        if (id != null && l != null) {
          val shift = AudioHub.lyricsOffset.value
          val a = org.json.JSONArray()
          // The meaning under each line too, when StorIQ has it (shown on the player, or translated before).
          val ctx = appContext
          val meanings = AudioHub.meaningsFor(l) ?: if (ctx != null && LyricsMeaning.on.value) runCatching {
            val texts = l.lines.map { it.text }
            val to = LyricsMeaning.target.value
            val from = LyricsMeaning.fromFor(ctx, id)
            if (from.startsWith("latin:") || LyricsMeaning.sourceOf(texts, to, from) == null) null else LyricsMeaning.cached(ctx, texts, to)
          }.getOrNull() else null
          l.lines.forEachIndexed { i, it ->
            val o2 = JSONObject().put("t", it.timeMs - shift).put("x", it.text)
            meanings?.getOrNull(i)?.takeIf { m -> m.isNotBlank() && m != it.text }?.let { m -> o2.put("m", m) }
            a.put(o2)
          }
          o.put("id", id).put("synced", l.synced).put("lines", a)
        }
        SongShare.text(client, "200 OK", "application/json; charset=utf-8", o.toString())
      }
      "/search" -> {
        val a = org.json.JSONArray()
        search(library, req.query["q"].orEmpty()).forEach { a.put(JSONObject().put("id", it.id).put("t", it.songTitle).put("a", it.songArtist)) }
        SongShare.text(client, "200 OK", "application/json; charset=utf-8", a.toString())
      }
      "/request" -> {
        val guest = client.inetAddress?.hostAddress.orEmpty()
        val song = library.firstOrNull { it.id == req.query["id"] }
        val st = _state.value
        val wait = (lastAsk[guest] ?: 0L) + 10_000 - SystemClock.elapsedRealtime()
        val msg = when {
          song == null || st == null -> "Song not found"
          wait > 0 -> "Wait a few seconds before asking for another"
          st.requests.size >= 30 -> "Lots of requests already: try again soon"
          st.requests.any { it.song.id == song.id } -> "Already asked for"
          else -> {
            lastAsk[guest] = SystemClock.elapsedRealtime()
            val name = req.query["name"].orEmpty().take(24).ifBlank { "A listener" }
            if (st.autoAdd) {
              val ctx = appContext
              main.post { if (ctx != null) AudioHub.playNext(ctx, song) }
              "Added: ${song.songTitle} plays next"
            } else {
              _state.value = st.copy(requests = st.requests + Request(song, name, System.currentTimeMillis()))
              "Asked: ${song.songTitle}. It plays once it's accepted."
            }
          }
        }
        SongShare.text(client, "200 OK", "application/json; charset=utf-8", JSONObject().put("msg", msg).toString())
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
#t{font-size:20px;font-weight:700;margin-top:18px}#a{font-size:13px;color:#aaa}
button{font-size:15px;border:0;border-radius:12px;padding:14px 22px;margin:6px;background:#333;color:#fff}
#join{background:#3a7bd5;width:100%;max-width:340px;font-size:17px;padding:18px}
#adj{display:none;margin-top:18px}#d{font-size:12px;color:#aaa}
#ly{min-height:120px;margin:18px 0 6px}.l0,.l2{font-size:15px;color:#777;margin:6px 0}.l1{font-size:22px;font-weight:700;color:#fff;margin:8px 0}.lm{font-size:14px;color:#8ab4f8;margin:-2px 0 8px;font-style:italic}
#req{margin-top:26px;text-align:left;max-width:420px;margin-left:auto;margin-right:auto}
#req input{width:100%;box-sizing:border-box;padding:12px;border-radius:10px;border:0;background:#222;color:#fff;font-size:15px}
#res div{display:flex;align-items:center;padding:8px 2px;border-bottom:1px solid #222}#res span{flex:1;min-width:0;font-size:13px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
#res button{padding:6px 12px;font-size:12px;margin:0 0 0 8px;border-radius:14px}#msg{font-size:12px;color:#8ab4f8;min-height:16px}
</style></head><body><h1>Listen together</h1>
<p>Plays what the other phone plays, at the same moment. Turn your volume up.</p>
<div id="t"></div><div id="a"></div><p id="st"></p>
<div id="ly"><div class="l0" id="l0"></div><div class="l1" id="l1"></div><div class="lm" id="lm"></div><div class="l2" id="l2"></div></div>
<button id="join">Join</button>
<div id="adj"><p>Not quite together? Match it by ear:</p>
<button id="later">◀ Later</button><button id="ahead">Ahead ▶</button><div id="d"></div></div>
<div id="req"><p>Ask for a song</p><input id="q" placeholder="Song, singer or film" autocomplete="off"><div id="msg"></div><div id="res"></div></div>
<script>
const k=new URLSearchParams(location.search).get('k'),a=new Audio(),$=i=>document.getElementById(i);
let off=null,best=1e9,id=null,j=null,on=false,ly=null,lyId=null,delay=+(localStorage.getItem('storiqDelay')||0);
a.preload='auto';
function showDelay(){$('d').textContent=delay==0?'In step with the phone':(Math.abs(delay)+' ms '+(delay>0?'ahead':'later'))}
showDelay();
function target(){if(!j)return 0;const now=performance.now()+off;return (j.pos+(j.playing?(now-j.t):0)+delay)/1000}
async function lyrics(){try{const r=await fetch('/lyrics?k='+k,{cache:'no-store'});const x=await r.json();ly=(x.lines&&x.lines.length)?x:null;lyId=x.id||id}catch(e){ly=null}}
function showLyrics(){if(!ly||!j||lyId!==j.id){$('lm').textContent='';$('l0').textContent='';$('l1').textContent=ly||!j||!j.id?'':'';$('l2').textContent='';return}
const L=ly.lines;if(!ly.synced){$('l0').textContent='';$('l1').textContent='';$('l2').textContent='';return}
const ms=(on?a.currentTime*1000:target()*1000)-delay;let i=-1;for(let n=0;n<L.length;n++){if(L[n].t<=ms)i=n;else break}
$('l0').textContent=i>0?L[i-1].x:'';$('l1').textContent=i>=0?L[i].x:'♪';$('lm').textContent=i>=0&&L[i].m?L[i].m:'';$('l2').textContent=i+1<L.length?L[i+1].x:''}
async function ask(){try{const t0=performance.now();const r=await fetch('/now?k='+k,{cache:'no-store'});const x=await r.json();const t1=performance.now();
const rtt=t1-t0,o=x.t-(t0+t1)/2;best*=1.05;if(off===null||rtt<=best){best=rtt;off=o}
j=x;
if(!x.id){$('t').textContent='Nothing playing';$('a').textContent='';return}
$('t').textContent=x.title;$('a').textContent=x.artist||'';
if(x.id!==id){id=x.id;a.src='/song?k='+k+'&id='+encodeURIComponent(x.id);a.playbackRate=1;ly=null;lyrics()}
$('st').textContent=x.playing?'':'Paused on the other phone';
}catch(e){$('st').textContent='Can\'t reach the other phone. Same Wi-Fi?'}}
function fix(){showLyrics();if(!on||!j||!j.id||off===null||a.readyState<1)return;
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
let qt=null;$('q').oninput=()=>{clearTimeout(qt);qt=setTimeout(async()=>{const q=$('q').value.trim();const res=$('res');res.textContent='';if(q.length<2)return;
try{const r=await fetch('/search?k='+k+'&q='+encodeURIComponent(q));const list=await r.json();
if(!list.length){const d=document.createElement('div');d.textContent='No songs found';res.append(d);return}
list.forEach(s=>{const d=document.createElement('div'),n=document.createElement('span'),b=document.createElement('button');n.textContent=s.t+(s.a?' · '+s.a:'');b.textContent='Ask';
b.onclick=async()=>{const r=await fetch('/request?k='+k+'&id='+encodeURIComponent(s.id));$('msg').textContent=(await r.json()).msg};d.append(n,b);res.append(d)})}catch(e){}},300)};
ask();setInterval(ask,2000);setInterval(fix,250);setInterval(()=>{if(j&&j.id&&!ly)lyrics()},10000);
</script></body></html>"""
}

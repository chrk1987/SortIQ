package com.storiq.app.data

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.util.Log
import com.storiq.app.data.audio.SongShare
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Your phone's files in a laptop's browser, over Wi-Fi: open folders, download files or a whole
 * folder as a .zip, and upload into any folder. The laptop scans the QR code or types the address.
 * Only the phone's shared storage (not apps' private data); only with the secret link; stops when
 * closed. Needs All files access.
 */
object PhoneBrowser {
  private const val TAG = "StorIQBrowse"

  data class State(val url: String, val downloads: Int = 0, val uploads: Int = 0, val last: String = "", val pin: String = "") {
    /** What the QR code shows: the link with the PIN. */
    val qrUrl: String get() = LinkPin.qrUrl(url, pin)
  }

  private val _state = MutableStateFlow<State?>(null)
  val state: StateFlow<State?> = _state.asStateFlow()
  private var socket: ServerSocket? = null
  private var pool = Executors.newFixedThreadPool(6)
  @Volatile private var key = ""
  @Volatile private var pin = ""
  private var appContext: Context? = null
  @Suppress("DEPRECATION")
  private val root: File by lazy { Environment.getExternalStorageDirectory().canonicalFile }

  fun start(context: Context): State? {
    stop()
    val app = context.applicationContext
    appContext = app
    val ip = SongShare.localIp(app) ?: return null
    key = java.util.UUID.randomUUID().toString().replace("-", "").take(12)
    pin = LinkPin.newPin(app)
    if (pool.isShutdown) pool = Executors.newFixedThreadPool(6)
    val s = ServerSocket(0)
    socket = s
    Thread({
      while (!s.isClosed) {
        val client = runCatching { s.accept() }.getOrNull() ?: break
        pool.execute { runCatching { client.use { handle(it) } }.onFailure { Log.d(TAG, "Request ended: ${it.message}") } }
      }
    }, "StorIQ-browse").apply { isDaemon = true; start() }
    return State("http://$ip:${s.localPort}/?k=$key", pin = pin).also { _state.value = it }
  }

  fun stop() {
    runCatching { socket?.close() }
    socket = null
    pool.shutdownNow()
    key = ""
    _state.value = null
  }

  /** [rel] inside shared storage, or null if it points outside it or into apps' private folders. */
  internal fun resolve(base: File, rel: String): File? {
    val clean = rel.replace('\\', '/').trim('/')
    val f = (if (clean.isEmpty()) base else File(base, clean)).canonicalFile
    val inside = f == base || f.path.startsWith(base.path + File.separator)
    val lower = f.path.removePrefix(base.path).replace('\\', '/').lowercase()
    if (!inside || lower.startsWith("/android/data") || lower.startsWith("/android/obb")) return null
    return f
  }

  private fun relOf(f: File) = f.path.removePrefix(root.path).trimStart('/')

  private fun handle(client: Socket) {
    client.soTimeout = 60_000
    val req = SongShare.readRequest(client.getInputStream()) ?: return
    if (key.isEmpty() || req.query["k"] != key) return SongShare.text(client, "403 Forbidden", "text/plain", "This link has ended. Ask for a new QR code.")
    LinkPin.gate(req.path, req.query, req.headers, key, pin)?.let { (status, type, body) -> return SongShare.text(client, status, type, body) }
    val f = resolve(root, req.query["p"].orEmpty()) ?: return SongShare.text(client, "404 Not Found", "text/plain", "")
    when {
      req.method == "GET" && req.path == "/" -> SongShare.text(client, "200 OK", "text/html; charset=utf-8", PAGE)
      req.method == "GET" && req.path == "/ls" -> {
        if (!f.isDirectory) return SongShare.text(client, "404 Not Found", "text/plain", "")
        val kids = f.listFiles().orEmpty().filter { !it.name.startsWith('.') }
        val dirs = JSONArray(); val files = JSONArray()
        kids.filter { it.isDirectory && resolve(root, relOf(it)) != null }.sortedBy { it.name.lowercase() }
          .forEach { dirs.put(JSONObject().put("n", it.name).put("c", it.list()?.count { n -> !n.startsWith('.') } ?: 0)) }
        kids.filter { it.isFile }.sortedByDescending { it.lastModified() }
          .forEach { files.put(JSONObject().put("n", it.name).put("s", it.length()).put("m", it.lastModified())) }
        SongShare.text(client, "200 OK", "application/json; charset=utf-8",
          JSONObject().put("p", relOf(f)).put("dirs", dirs).put("files", files).toString())
      }
      req.method == "GET" && req.path == "/media" -> {
        val since = req.query["since"]?.toLongOrNull() ?: 0L
        val out = JSONArray()
        mediaFiles(root, since).forEach { out.put(JSONObject().put("p", relOf(it)).put("s", it.length()).put("m", it.lastModified())) }
        SongShare.text(client, "200 OK", "application/json; charset=utf-8", JSONObject().put("files", out).toString())
      }
      req.method == "GET" && req.path == "/dl" -> {
        if (!f.isFile) return SongShare.text(client, "404 Not Found", "text/plain", "")
        val item = FileItem(id = f.path, title = f.name, category = FileCategory.ALL_FILES, fileSize = "", fileSizeBytes = f.length(), date = "",
          uri = Uri.fromFile(f), mimeType = SongShare.mimeOf(f.name))
        SongShare.sendFile(client, item, SongShare.rangeStart(req.headers["range"]), attachment = req.query["v"] != "1", context = appContext, onBytes = {})
        bump(downloads = 1, last = f.name)
      }
      req.method == "GET" && req.path == "/zip" -> {
        if (!f.isDirectory) return SongShare.text(client, "404 Not Found", "text/plain", "")
        val out = client.getOutputStream()
        out.write(SongShare.header("200 OK", "application/zip", null, "${f.name.ifBlank { "Phone" }}.zip"))
        val zip = ZipOutputStream(out).apply { setLevel(0) }
        f.walkTopDown().onEnter { !it.name.startsWith('.') || it == f }.filter { it.isFile }.forEach { file ->
          runCatching {
            zip.putNextEntry(ZipEntry(file.relativeTo(f).path.replace('\\', '/')))
            file.inputStream().use { it.copyTo(zip, 256 * 1024) }
            zip.closeEntry()
          }.onFailure { if (it is java.net.SocketException) return }
        }
        zip.finish(); out.flush()
        bump(downloads = 1, last = "${f.name}.zip")
      }
      req.method == "PUT" && req.path == "/up" -> {
        if (!f.isDirectory) return SongShare.text(client, "404 Not Found", "text/plain", "")
        val length = req.headers["content-length"]?.toLongOrNull() ?: return SongShare.text(client, "411 Length Required", "text/plain", "")
        val name = SongShare.safeName(req.query["name"].orEmpty().substringAfterLast('/').substringAfterLast('\\')).ifBlank { "file" }
        if (length > f.usableSpace - 200L * 1024 * 1024) return SongShare.text(client, "507 Insufficient Storage", "text/plain", "The phone is nearly full.")
        var dest = File(f, name); var i = 1
        while (dest.exists()) { dest = File(f, name.substringBeforeLast('.') + " ($i)" + (if (name.contains('.')) "." + name.substringAfterLast('.') else "")); i++ }
        try {
          dest.outputStream().use { out ->
            val buf = ByteArray(256 * 1024); var left = length
            while (left > 0) { val n = req.body.read(buf, 0, minOf(buf.size.toLong(), left).toInt()); if (n < 0) throw java.io.EOFException(); out.write(buf, 0, n); left -= n }
          }
        } catch (e: Exception) { dest.delete(); throw e }
        appContext?.let { MediaScannerConnection.scanFile(it, arrayOf(dest.absolutePath), null, null) }
        bump(uploads = 1, last = dest.name)
        SongShare.text(client, "200 OK", "text/plain", "ok")
      }
      else -> SongShare.text(client, "404 Not Found", "text/plain", "")
    }
  }

  private val MEDIA_EXT = setOf("jpg", "jpeg", "png", "heic", "heif", "webp", "gif", "dng", "mp4", "mov", "3gp", "mkv", "webm")

  /** Photos and videos in DCIM and Pictures (and Movies), newest first, changed after [since]. */
  internal fun mediaFiles(base: File, since: Long = 0L): List<File> =
    listOf("DCIM", "Pictures", "Movies").map { File(base, it) }.filter { it.isDirectory }.flatMap { top ->
      top.walkTopDown().onEnter { it == top || !it.name.startsWith('.') }
        .filter { it.isFile && !it.name.startsWith('.') && it.extension.lowercase() in MEDIA_EXT && it.lastModified() > since }
        .toList()
    }.sortedByDescending { it.lastModified() }

  private fun bump(downloads: Int = 0, uploads: Int = 0, last: String) {
    _state.value?.let { _state.value = it.copy(downloads = it.downloads + downloads, uploads = it.uploads + uploads, last = last) }
  }

  // The laptop's page. Text is set with textContent (never as HTML).
  private val PAGE = """<!DOCTYPE html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Phone files</title><style>
body{font-family:system-ui,sans-serif;margin:0;background:#111;color:#eee}
header{position:sticky;top:0;background:#1d1d1d;padding:12px 18px;display:flex;flex-wrap:wrap;gap:8px;align-items:center}
h1{font-size:17px;margin:0 12px 0 0}#crumbs a{color:#8ab4f8;text-decoration:none;cursor:pointer}#crumbs span{color:#777;margin:0 4px}
.btn{background:#3a7bd5;color:#fff;border:0;border-radius:8px;padding:8px 14px;font-size:13px;cursor:pointer;text-decoration:none}
.btn2{background:#333}main{padding:8px 18px 60px;max-width:1000px}
.row{display:flex;align-items:center;padding:9px 6px;border-bottom:1px solid #222;gap:10px}.row:hover{background:#1a1a1a}
.ic{width:22px;text-align:center}.nm{flex:1;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;cursor:pointer}
.sz{color:#999;font-size:12px;width:90px;text-align:right}.dt{color:#777;font-size:12px;width:110px;text-align:right}
.row a{color:#8ab4f8;font-size:12px;text-decoration:none}#up{display:none}#prog{font-size:12px;color:#aaa}
#drop{border:2px dashed #333;border-radius:10px;padding:14px;text-align:center;color:#777;margin:10px 0;font-size:13px}#drop.on{border-color:#3a7bd5;color:#ddd}
</style></head><body><header><h1>Phone files</h1><div id="crumbs"></div><div style="flex:1"></div>
<a class="btn btn2" id="bk" title="Copies new photos and videos into a folder on this computer">Back up photos</a><a class="btn btn2" id="zip">Download folder (.zip)</a><label class="btn">Upload here<input id="up" type="file" multiple></label></header>
<main><div id="drop">Drop files here to put them in this folder</div><div id="prog"></div><div id="list"></div></main><script>
const k=new URLSearchParams(location.search).get('k'),$=i=>document.getElementById(i);let cur='';
function size(b){if(b<1024)return b+' B';if(b<1048576)return (b/1024).toFixed(0)+' KB';if(b<1073741824)return (b/1048576).toFixed(1)+' MB';return (b/1073741824).toFixed(2)+' GB'}
function q(p){return encodeURIComponent(p)}
async function open(p){const r=await fetch('/ls?k='+k+'&p='+q(p));if(!r.ok){$('list').textContent='Not available';return}const j=await r.json();cur=j.p;
const c=$('crumbs');c.textContent='';const parts=cur?cur.split('/'):[];const home=document.createElement('a');home.textContent='Phone';home.onclick=()=>open('');c.append(home);
parts.forEach((x,i)=>{const s=document.createElement('span');s.textContent='/';const a=document.createElement('a');a.textContent=x;const to=parts.slice(0,i+1).join('/');a.onclick=()=>open(to);c.append(s,a)});
$('zip').href='/zip?k='+k+'&p='+q(cur);const l=$('list');l.textContent='';
j.dirs.forEach(d=>{const r=document.createElement('div');r.className='row';const i=document.createElement('div');i.className='ic';i.textContent='📁';const n=document.createElement('div');n.className='nm';n.textContent=d.n;
const s=document.createElement('div');s.className='sz';s.textContent=d.c+' items';n.onclick=()=>open(cur?cur+'/'+d.n:d.n);r.append(i,n,s);l.append(r)});
j.files.forEach(f=>{const r=document.createElement('div');r.className='row';const i=document.createElement('div');i.className='ic';i.textContent='📄';const n=document.createElement('div');n.className='nm';n.textContent=f.n;
const p=cur?cur+'/'+f.n:f.n;n.onclick=()=>window.open('/dl?k='+k+'&v=1&p='+q(p));const s=document.createElement('div');s.className='sz';s.textContent=size(f.s);
const d=document.createElement('div');d.className='dt';d.textContent=new Date(f.m).toLocaleDateString();const a=document.createElement('a');a.textContent='Download';a.href='/dl?k='+k+'&p='+q(p);r.append(i,n,s,d,a);l.append(r)});
if(!j.dirs.length&&!j.files.length){l.textContent='Empty folder'}}
function upOne(file){return new Promise(done=>{const x=new XMLHttpRequest();x.open('PUT','/up?k='+k+'&p='+q(cur)+'&name='+q(file.name));
x.upload.onprogress=e=>{if(e.lengthComputable)$('prog').textContent='Uploading '+file.name+': '+Math.round(e.loaded/e.total*100)+'%'};
x.onload=()=>{$('prog').textContent=x.status==200?'Uploaded '+file.name:'Not saved: '+x.responseText;done()};x.onerror=()=>{$('prog').textContent='Stopped: check the Wi-Fi';done()};x.send(file)})}
async function upAll(fs){for(const f of fs)await upOne(f);open(cur)}
$('up').onchange=e=>{const fs=[...e.target.files];e.target.value='';upAll(fs)};
const dr=$('drop');document.addEventListener('dragover',e=>{e.preventDefault();dr.classList.add('on')});document.addEventListener('dragleave',()=>dr.classList.remove('on'));
document.addEventListener('drop',e=>{e.preventDefault();dr.classList.remove('on');upAll([...e.dataTransfer.files])});
$('bk').onclick=async()=>{
if(!window.showDirectoryPicker){$('prog').textContent='Back up needs Chrome or Edge on a computer. Use Download folder (.zip) instead.';return}
let dir;try{dir=await showDirectoryPicker({id:'storiq-backup',mode:'readwrite'})}catch(e){return}
$('prog').textContent='Checking photos…';const r=await fetch('/media?k='+k);if(!r.ok){$('prog').textContent='Not available';return}
const fs=(await r.json()).files;let done=0,skip=0,fail=0,i=0;
for(const f of fs){i++;try{const parts=f.p.split('/');let d=dir;for(const x of parts.slice(0,-1))d=await d.getDirectoryHandle(x,{create:true});
const name=parts[parts.length-1];let have=null;try{have=await (await d.getFileHandle(name)).getFile()}catch(e){}
if(have&&have.size==f.s){skip++;continue}
$('prog').textContent='Backing up '+i+' of '+fs.length+': '+name;const res=await fetch('/dl?k='+k+'&p='+q(f.p));if(!res.ok)throw 0;
const w=await (await d.getFileHandle(name,{create:true})).createWritable();await res.body.pipeTo(w);done++}catch(e){fail++}}
try{const m=await (await dir.getFileHandle('.storiq-backup.json',{create:true})).createWritable();await m.write(JSON.stringify({last:Date.now(),files:fs.length}));await m.close()}catch(e){}
$('prog').textContent='Back up done: '+done+' copied, '+skip+' already there'+(fail?', '+fail+' not copied (run again)':'')+'.'};
open('');
</script></body></html>"""
}

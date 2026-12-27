package com.storiq.app.data.audio

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.cast.CastPlayer
import androidx.media3.cast.SessionAvailabilityListener
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionProvider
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
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** Tells Google Cast which receiver to use on the TV / speaker: the standard media receiver. */
class CastOptionsProvider : OptionsProvider {
  override fun getCastOptions(context: Context): CastOptions =
    CastOptions.Builder().setReceiverApplicationId(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID).build()

  override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}

/**
 * Cast to a TV or speaker (Chromecast, Google TV, Nest speakers) on the same Wi-Fi. The songs
 * stay on the phone: a small web server in the app hands the playing queue to the TV, only those
 * songs and only while casting, at addresses that can't be guessed. The phone's own player pauses;
 * when casting stops it moves to where the TV was (paused, so nothing plays out loud by surprise).
 */
@OptIn(UnstableApi::class)
object CastHub {
  private const val TAG = "StorIQCast"

  class Device(val id: String, val name: String, val description: String)

  data class State(
    val connected: Boolean = false,
    val device: String = "",
    val playing: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val hasNext: Boolean = false,
    val hasPrevious: Boolean = false
  )

  private val _available = MutableStateFlow(false)
  /** False when Google Play services' Cast isn't on this phone. */
  val available: StateFlow<Boolean> = _available.asStateFlow()
  private val _devices = MutableStateFlow<List<Device>>(emptyList())
  val devices: StateFlow<List<Device>> = _devices.asStateFlow()
  private val _state = MutableStateFlow(State())
  val state: StateFlow<State> = _state.asStateFlow()

  private var castContext: CastContext? = null
  private var player: CastPlayer? = null
  private var router: MediaRouter? = null
  private var selector: MediaRouteSelector? = null
  private var appContext: Context? = null
  private var server: Server? = null
  private val main = Handler(Looper.getMainLooper())
  private var queueItems: List<FileItem> = emptyList()

  /** Sets Cast up (main thread). Safe to call again. */
  fun init(context: Context) {
    if (castContext != null) return
    appContext = context.applicationContext
    val cc = runCatching { CastContext.getSharedInstance(context.applicationContext) }
      .onFailure { Log.w(TAG, "Cast isn't available", it) }.getOrNull() ?: return
    castContext = cc
    _available.value = true
    selector = MediaRouteSelector.Builder()
      .addControlCategory(CastMediaControlIntent.categoryForCast(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID))
      .build()
    router = MediaRouter.getInstance(context.applicationContext)
    val p = CastPlayer(cc)
    player = p
    p.addListener(object : Player.Listener {
      override fun onEvents(player: Player, events: Player.Events) = refresh()
    })
    p.setSessionAvailabilityListener(object : SessionAvailabilityListener {
      override fun onCastSessionAvailable() = startCasting()
      override fun onCastSessionUnavailable() = stopCasting()
    })
    if (p.isCastSessionAvailable) startCasting()
  }

  private val routerCallback = object : MediaRouter.Callback() {
    override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = listDevices()
    override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = listDevices()
    override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = listDevices()
  }

  /** Looks for TVs and speakers while the picker is open. */
  fun startScan() {
    val r = router ?: return
    val s = selector ?: return
    r.addCallback(s, routerCallback, MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN)
    listDevices()
  }

  fun stopScan() { router?.removeCallback(routerCallback) }

  private fun listDevices() {
    val r = router ?: return
    val s = selector ?: return
    _devices.value = r.routes
      .filter { !it.isDefault && !it.isBluetooth && it.isEnabled && it.matchesSelector(s) }
      .map { Device(it.id, it.name, it.description.orEmpty()) }
  }

  fun connect(id: String) {
    router?.routes?.firstOrNull { it.id == id }?.select()
  }

  fun disconnect() {
    castContext?.sessionManager?.endCurrentSession(true)
  }

  fun playPause() { player?.let { if (it.isPlaying) it.pause() else it.play() } }
  fun next() { player?.seekToNextMediaItem() }
  fun previous() { player?.seekToPreviousMediaItem() }
  fun seekTo(ms: Long) { player?.seekTo(ms) }

  /** A session started: send the phone's queue to the TV, from where the phone is. */
  private fun startCasting() {
    val p = player ?: return
    val ctx = appContext ?: return
    val ip = localIp(ctx)
    val queue = AudioHub.queue.value
    if (ip == null || queue.isEmpty()) {
      Log.w(TAG, "Nothing to cast (ip=$ip, ${queue.size} songs)")
      refresh(); tick(); return
    }
    val srv = server ?: Server(ctx).also { it.start(); server = it }
    val currentId = AudioHub.currentId()
    val index = queue.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
    val position = if (currentId != null) AudioHub.positionNowMs() else 0L
    AudioHub.controller.value?.pause()
    queueItems = queue
    val items = queue.mapNotNull { song ->
      val uri = song.uri ?: return@mapNotNull null
      val token = srv.share(uri)
      val mime = song.mimeType.takeIf { it.startsWith("audio/") } ?: "audio/mpeg"
      MediaItem.Builder()
        .setMediaId(song.id)
        .setUri("http://$ip:${srv.port}/s/$token")
        .setMimeType(mime)
        .setMediaMetadata(
          MediaMetadata.Builder()
            .setTitle(song.songTitle)
            .setArtist(song.songArtist)
            .setAlbumTitle(LyricsQuery.cleanAlbum(song.songAlbum))
            .setArtworkUri(Uri.parse("http://$ip:${srv.port}/a/$token"))
            .build()
        )
        .build()
    }
    p.setMediaItems(items, index.coerceAtMost(items.size - 1), position)
    p.prepare()
    p.play()
    refresh()
    tick()
  }

  /** The session ended: the phone takes over where the TV was, paused. */
  private fun stopCasting() {
    val p = player
    val id = p?.currentMediaItem?.mediaId
    val pos = p?.currentPosition ?: 0L
    server?.stop(); server = null
    _state.value = State()
    val c = AudioHub.controller.value ?: return
    val local = queueItems.indexOfFirst { it.id == id }
    if (id != null && local >= 0 && local < c.mediaItemCount && c.getMediaItemAt(local).mediaId == id) {
      c.seekTo(local, pos)
    }
    queueItems = emptyList()
  }

  private fun refresh() {
    val p = player ?: return
    if (!p.isCastSessionAvailable) { _state.value = State(); return }
    val md = p.mediaMetadata
    _state.value = State(
      connected = true,
      device = castContext?.sessionManager?.currentCastSession?.castDevice?.friendlyName.orEmpty(),
      playing = p.isPlaying || (p.playWhenReady && p.playbackState == Player.STATE_BUFFERING),
      title = md.title?.toString().orEmpty(),
      artist = md.artist?.toString().orEmpty(),
      positionMs = p.currentPosition.coerceAtLeast(0),
      durationMs = p.duration.takeIf { it > 0 } ?: 0,
      hasNext = p.hasNextMediaItem(),
      hasPrevious = p.hasPreviousMediaItem()
    )
  }

  private fun tick() {
    main.removeCallbacksAndMessages(TICK)
    if (player?.isCastSessionAvailable != true) return
    refresh()
    main.postAtTime({ tick() }, TICK, android.os.SystemClock.uptimeMillis() + 500)
  }
  private val TICK = Any()

  private fun localIp(context: Context): String? = runCatching {
    val cm = context.getSystemService(ConnectivityManager::class.java)
    val lp = cm.getLinkProperties(cm.activeNetwork) ?: return null
    lp.linkAddresses.map { it.address }.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
  }.getOrNull()

  /**
   * A tiny web server for the TV: GET/HEAD of the shared songs (with byte ranges, so the TV can
   * seek) and their cover pictures. Anything else gets 404.
   */
  private class Server(private val context: Context) {
    private val shared = ConcurrentHashMap<String, Uri>()
    private val pool = Executors.newFixedThreadPool(4)
    private var socket: ServerSocket? = null
    @Volatile var port = 0
      private set

    fun share(uri: Uri): String {
      shared.entries.firstOrNull { it.value == uri }?.let { return it.key }
      return UUID.randomUUID().toString().replace("-", "").also { shared[it] = uri }
    }

    fun start() {
      val s = ServerSocket(0)
      socket = s
      port = s.localPort
      Thread({
        while (!s.isClosed) {
          val client = runCatching { s.accept() }.getOrNull() ?: break
          pool.execute { runCatching { client.use { handle(it) } }.onFailure { Log.d(TAG, "Request ended: ${it.message}") } }
        }
      }, "StorIQ-cast").apply { isDaemon = true; start() }
    }

    fun stop() {
      runCatching { socket?.close() }
      pool.shutdownNow()
      shared.clear()
    }

    private fun handle(client: Socket) {
      client.soTimeout = 15_000
      val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.ISO_8859_1))
      val request = reader.readLine() ?: return
      var range: String? = null
      while (true) {
        val line = reader.readLine() ?: break
        if (line.isEmpty()) break
        if (line.startsWith("Range:", ignoreCase = true)) range = line.substringAfter(':').trim()
      }
      val parts = request.split(' ')
      val method = parts.getOrNull(0).orEmpty()
      val path = parts.getOrNull(1).orEmpty()
      val out = client.getOutputStream()
      if (method != "GET" && method != "HEAD") return status(out, "405 Method Not Allowed")
      val token = path.substringAfterLast('/')
      val uri = shared[token] ?: return status(out, "404 Not Found")
      when {
        path.startsWith("/a/") -> picture(out, uri, method == "HEAD")
        path.startsWith("/s/") -> song(out, uri, range, method == "HEAD")
        else -> status(out, "404 Not Found")
      }
    }

    private fun status(out: OutputStream, status: String) {
      out.write("HTTP/1.1 $status\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
      out.flush()
    }

    private fun picture(out: OutputStream, uri: Uri, head: Boolean) {
      val bytes = runCatching {
        val r = MediaMetadataRetriever()
        try { r.setDataSource(context, uri); r.embeddedPicture } finally { r.release() }
      }.getOrNull() ?: return status(out, "404 Not Found")
      val type = if (bytes.size > 3 && bytes[1] == 'P'.code.toByte()) "image/png" else "image/jpeg"
      out.write("HTTP/1.1 200 OK\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nAccess-Control-Allow-Origin: *\r\nConnection: close\r\n\r\n".toByteArray())
      if (!head) out.write(bytes)
      out.flush()
    }

    private fun song(out: OutputStream, uri: Uri, range: String?, head: Boolean) {
      val resolver = context.contentResolver
      val type = resolver.getType(uri)?.takeIf { it.startsWith("audio/") } ?: "audio/mpeg"
      val afd = resolver.openAssetFileDescriptor(uri, "r") ?: return status(out, "404 Not Found")
      afd.use {
        val total = afd.length.takeIf { it >= 0 } ?: afd.parcelFileDescriptor.statSize
        var start = 0L
        var end = total - 1
        val partial = range != null && range.startsWith("bytes=")
        if (partial) {
          val spec = range!!.removePrefix("bytes=").substringBefore(',')
          val a = spec.substringBefore('-').trim()
          val b = spec.substringAfter('-').trim()
          if (a.isEmpty()) { start = (total - (b.toLongOrNull() ?: 0)).coerceAtLeast(0) }
          else { start = a.toLongOrNull() ?: 0; if (b.isNotEmpty()) end = (b.toLongOrNull() ?: end).coerceAtMost(total - 1) }
          if (start >= total) {
            out.write("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$total\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            return
          }
        }
        val length = end - start + 1
        val header = StringBuilder()
          .append(if (partial) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
          .append("Content-Type: $type\r\n")
          .append("Accept-Ranges: bytes\r\n")
          .append("Content-Length: $length\r\n")
          .apply { if (partial) append("Content-Range: bytes $start-$end/$total\r\n") }
          .append("Access-Control-Allow-Origin: *\r\n")
          .append("Connection: close\r\n\r\n")
        out.write(header.toString().toByteArray())
        if (head) { out.flush(); return }
        afd.createInputStream().use { input ->
          var skip = start
          while (skip > 0) { val k = input.skip(skip); if (k <= 0) break; skip -= k }
          val buf = ByteArray(64 * 1024)
          var left = length
          while (left > 0) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n <= 0) break
            out.write(buf, 0, n)
            left -= n
          }
        }
        out.flush()
      }
    }
  }
}

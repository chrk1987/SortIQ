package com.storiq.app.ui.screens

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.*
import com.storiq.app.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.storiq.app.data.audio.AudioHub
import com.storiq.app.data.audio.LyricsMeaning
import com.storiq.app.data.audio.LyricsReader
import com.storiq.app.data.audio.LyricsStore
import com.storiq.app.data.audio.YouTubeLyrics
import com.storiq.app.data.audio.songTitle
import com.storiq.app.data.audio.songArtist
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Messages from the YouTube player page (called on a WebView thread; handed to the main thread). */
private class PlayerBridge(
  val onReady: (Long, String, String) -> Unit,
  val onTime: (Long, Int, Long, String, String, String) -> Unit,
  val onError: (Int) -> Unit
) {
  private val main = Handler(Looper.getMainLooper())
  @JavascriptInterface fun ready(durationSec: Double, title: String?, author: String?) {
    main.post { onReady((durationSec * 1000).toLong(), title.orEmpty(), author.orEmpty()) }
  }
  @JavascriptInterface fun time(ms: Double, state: Double, durationSec: Double, id: String?, title: String?, author: String?) {
    main.post { onTime(ms.toLong(), state.toInt(), (durationSec * 1000).toLong(), id.orEmpty(), title.orEmpty(), author.orEmpty()) }
  }
  @JavascriptInterface fun error(code: Double) { main.post { onError(code.toInt()) } }
}

private enum class Look { LOOKING, OFFLINE, NONE, FOUND }

/** Opens a YouTube video (or any link) in the YouTube app or the browser. */
private fun openOutside(context: android.content.Context, url: String) {
  runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/**
 * A YouTube video in YouTube's own player with its lyrics underneath, in time with the video.
 * Tap a line to jump there; nudge the timing; pick other lyrics, search or paste your own.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YouTubeLyricsScreen(startId: String, onClose: () -> Unit, muted: Boolean = false, listId: String? = null) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  // The video playing now: changes as a playlist moves on, and the lyrics follow.
  var videoId by remember(startId, listId) { mutableStateOf(startId) }
  var position by remember(videoId) { mutableLongStateOf(0L) }
  var durationMs by remember(videoId) { mutableLongStateOf(0L) }
  var videoTitle by remember(videoId) { mutableStateOf("") }
  var channel by remember(videoId) { mutableStateOf("") }
  var playerError by remember(videoId) { mutableStateOf<Int?>(null) }
  var found by remember(videoId) { mutableStateOf<List<LyricsStore.Found>>(emptyList()) }
  var lyricsText by remember(videoId) { mutableStateOf<String?>(null) }
  var look by remember(videoId) { mutableStateOf(Look.LOOKING) }
  var offset by remember(videoId) { mutableLongStateOf(YouTubeLyrics.offset(context, videoId)) }
  var choosing by remember { mutableStateOf(false) }
  var pasting by remember { mutableStateOf(false) }
  var saving by remember { mutableStateOf(false) }
  var webView by remember { mutableStateOf<WebView?>(null) }
  val lyrics = remember(lyricsText) { LyricsReader.parse(lyricsText, "YouTube") }
  val watchUrl = "https://www.youtube.com/watch?v=$videoId"

  /** [chosen]: you picked these yourself (kept even in another language than the video's). */
  fun use(text: String, chosen: Boolean = false) {
    lyricsText = text
    look = Look.FOUND
    val id = videoId
    val name = if (videoTitle.isBlank()) "" else YouTubeLyrics.songAndFilm(videoTitle, channel).first
    val sec = (durationMs / 1000).toInt()
    scope.launch(Dispatchers.IO) {
      YouTubeLyrics.save(context, id, text, chosen)
      // The same song on the phone, with no lyrics yet, gets these too.
      val saved = YouTubeLyrics.saveToLibrary(context, name, text, sec)
      if (saved.isNotEmpty()) withContext(Dispatchers.Main) {
        Toast.makeText(context, "Also saved for ${saved.first().songTitle} on your phone", Toast.LENGTH_SHORT).show()
      }
    }
  }
  fun seek(ms: Long) { webView?.evaluateJavascript("storiqSeek(${ms.coerceAtLeast(0)})", null) }
  fun nudge(delta: Long) {
    offset = (offset + delta).coerceIn(-30_000, 30_000)
    YouTubeLyrics.setOffset(context, videoId, offset)
  }

  // StorIQ's own music stops while the video plays.
  LaunchedEffect(Unit) {
    AudioHub.connect(context)
    withTimeoutOrNull(3_000) { AudioHub.controller.first { it != null } }?.let { if (it.isPlaying) it.pause() }
  }
  // Pause the video when StorIQ leaves the screen (YouTube videos don't play in the background).
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  DisposableEffect(lifecycle, webView) {
    val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_PAUSE) webView?.evaluateJavascript("storiqPause()", null) }
    lifecycle.addObserver(obs)
    onDispose { lifecycle.removeObserver(obs) }
  }
  // Lyrics: kept ones first, else look them up by the video's title.
  LaunchedEffect(videoId) {
    if (videoId.isBlank()) return@LaunchedEffect // a playlist: waits for its first video
    look = Look.LOOKING
    val kept = withContext(Dispatchers.IO) { YouTubeLyrics.saved(context, videoId) }
    kept?.let { lyricsText = it; look = Look.FOUND }
    withContext(Dispatchers.IO) { YouTubeLyrics.titleOf(videoId) }?.let { (t, a) ->
      if (videoTitle.isBlank()) videoTitle = t
      if (channel.isBlank()) channel = a
    }
    // Found by StorIQ earlier in another language than the video's (a dubbed version): look again.
    val videoLang = YouTubeLyrics.videoLanguage(videoTitle, channel) ?: YouTubeLyrics.usualLanguage(context)
    if (kept != null && videoLang != null && !YouTubeLyrics.wasChosen(context, videoId)) {
      val keptLang = YouTubeLyrics.scriptOf(kept)
      if (keptLang != null && keptLang != "latin" && keptLang != videoLang) { lyricsText = null; look = Look.LOOKING }
    }
    // The player's length helps pick lyrics timed for the same version.
    withTimeoutOrNull(6_000) { snapshotFlow { durationMs to videoTitle }.first { it.first > 0 && it.second.isNotBlank() } }
    if (videoTitle.isNotBlank()) YouTubeLyrics.remember(context, videoId, videoTitle)
    val sec = (durationMs / 1000).toInt()
    if (look == Look.FOUND) {
      // Other choices (and languages), without changing the kept ones.
      if (videoTitle.isNotBlank()) found = withContext(Dispatchers.IO) { YouTubeLyrics.search(videoTitle, channel, sec, videoLang) }.orEmpty()
      return@LaunchedEffect
    }
    if (videoTitle.isBlank()) { look = Look.OFFLINE; return@LaunchedEffect }
    val results = withContext(Dispatchers.IO) { YouTubeLyrics.search(videoTitle, channel, sec, videoLang) }
    if (results == null) { look = Look.OFFLINE; return@LaunchedEffect }
    found = results
    val best = YouTubeLyrics.best(results, sec, videoLang)
    val text = best?.synced ?: best?.plain
    if (text == null) look = Look.NONE else use(text)
  }

  // Meaning under each line, as in the music player (same switch and language).
  LaunchedEffect(Unit) { LyricsMeaning.init(context) }
  val meaningOn by LyricsMeaning.on.collectAsStateWithLifecycle()
  val meaningTo by LyricsMeaning.target.collectAsStateWithLifecycle()
  var meaningPack by remember { mutableStateOf(false) }
  var meaningDownload by remember { mutableStateOf(false) }
  val meaning by produceState<List<String?>?>(null, lyrics, meaningOn, meaningTo, meaningDownload) {
    value = null
    meaningPack = false
    val l = lyrics ?: return@produceState
    if (!meaningOn) return@produceState
    val lines = l.lines.map { it.text }
    val code = LyricsMeaning.sourceOf(lines, meaningTo) ?: return@produceState
    withContext(Dispatchers.IO) { LyricsMeaning.cached(context, lines, meaningTo) }?.let { value = it; return@produceState }
    val have = LyricsMeaning.isDownloaded(code) && LyricsMeaning.isDownloaded(meaningTo)
    if (!have && !meaningDownload) { meaningPack = true; return@produceState }
    value = LyricsMeaning.translate(context, lines, code, download = !have, to = meaningTo, onPartial = { value = it })
  }

  Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
      val wide = maxWidth > maxHeight && maxWidth > 560.dp
      val player: @Composable (Modifier) -> Unit = { m ->
        Box(m.background(Color.Black)) {
          key(startId, listId) {
            AndroidView(
              modifier = Modifier.fillMaxSize(),
              factory = { ctx ->
                WebView(ctx).apply {
                  settings.javaScriptEnabled = true
                  settings.domStorageEnabled = true
                  settings.mediaPlaybackRequiresUserGesture = false
                  setBackgroundColor(android.graphics.Color.BLACK)
                  webChromeClient = WebChromeClient()
                  webViewClient = object : WebViewClient() {
                    // A tap on the YouTube logo or title: open it in YouTube instead of inside the player.
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                      if (!request.isForMainFrame) return false
                      openOutside(ctx, request.url.toString())
                      return true
                    }
                  }
                  addJavascriptInterface(PlayerBridge(
                    onReady = { d, t, a ->
                      if (d > 0) durationMs = d
                      if (videoTitle.isBlank() && t.isNotBlank()) videoTitle = t
                      if (channel.isBlank() && a.isNotBlank()) channel = a
                    },
                    onTime = { ms, _, d, id, t, a ->
                      // A playlist moved to its next video: the lyrics follow.
                      if (id.isNotBlank() && id != videoId) {
                        videoId = id
                        if (t.isNotBlank()) videoTitle = t
                        if (a.isNotBlank()) channel = a
                      }
                      position = ms; if (d > 0) durationMs = d
                    },
                    onError = { playerError = it }
                  ), "StorIQ")
                  // The page says where it's from (the app), as YouTube's embedded player requires.
                  val origin = "https://${ctx.packageName}"
                  loadDataWithBaseURL(origin, YouTubeLyrics.playerPage(startId, origin, muted, listId), "text/html", "utf-8", null)
                  webView = this
                }
              },
              onRelease = { it.loadUrl("about:blank"); it.destroy(); if (webView === it) webView = null }
            )
          }
          playerError?.let { code ->
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
              Text(
                when (code) {
                  101, 150 -> "The video's owner doesn't allow it to play outside YouTube."
                  100 -> "This video was removed or is private."
                  2 -> "That link isn't a YouTube video."
                  else -> "YouTube's player couldn't play this video here."
                },
                fontSize = 13.sp, color = Color.White
              )
              Spacer(Modifier.height(8.dp))
              SmallChip("Open in YouTube", Icons.AutoMirrored.Filled.OpenInNew) { openOutside(context, watchUrl) }
            }
          }
        }
      }
      val lyricsPane: @Composable ColumnScope.() -> Unit = {
        ToolsRow(
          offset = offset, hasOthers = found.size > 1 || look != Look.LOOKING, meaningOn = meaningOn,
          onSooner = { nudge(500) }, onLater = { nudge(-500) }, onReset = { offset = 0; YouTubeLyrics.setOffset(context, videoId, 0) },
          onOthers = { choosing = true }, onPaste = { pasting = true }, canSave = lyricsText != null, onSave = { saving = true },
          onMeaning = { LyricsMeaning.setOn(context, !meaningOn) }, onYouTube = { openOutside(context, watchUrl) }
        )
        // Dubbed songs: the same song's lyrics in each language found.
        val langs = remember(found) { YouTubeLyrics.languagesIn(found).filter { it != "en" || found.size > 1 } }
        if (langs.size > 1) {
          val current = remember(lyricsText) { lyricsText?.let { YouTubeLyrics.scriptOf(it) }?.let { if (it == "latin") "en" else it } }
          Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            langs.forEach { code ->
              SmallChip(YouTubeLyrics.languageName(code), Icons.Default.Language, selected = current == code) {
                YouTubeLyrics.best(found.filter { YouTubeLyrics.languageOf(it) == code }, (durationMs / 1000).toInt(), code)?.let { f ->
                  (f.synced ?: f.plain)?.let { use(it, chosen = true) }
                  YouTubeLyrics.setUsualLanguage(context, code)
                }
              }
            }
          }
        }
        if (meaningOn && meaningPack) Row(Modifier.padding(horizontal = 18.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
          Text("The meaning needs a language pack once (about 30 MB).", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
          TextButton(onClick = { meaningDownload = true }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp), modifier = Modifier.height(32.dp)) { Text("Download", fontSize = 11.sp, maxLines = 1, softWrap = false) }
        }
        LyricsLines(
          lyrics = lyrics, meaning = meaning, positionMs = position + offset, look = look,
          onSeek = { seek(it - offset) }, onSearch = { choosing = true }, onPaste = { pasting = true },
          modifier = Modifier.weight(1f).fillMaxWidth()
        )
      }
      Column(Modifier.fillMaxSize()) {
        // Title bar
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
          IconButton(onClick = onClose) { Icon(Icons.Default.Close, contentDescription = "Close") }
          // The song's own name, with the film and channel under it (not YouTube's long title).
          val (song, film) = remember(videoTitle, channel) { if (videoTitle.isBlank()) "" to "" else YouTubeLyrics.songAndFilm(videoTitle, channel) }
          Column(Modifier.weight(1f)) {
            Text(song.ifBlank { videoTitle.ifBlank { "YouTube with lyrics" } }, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val sub = listOf(film, channel).filter { it.isNotBlank() }.joinToString(" · ")
            if (sub.isNotBlank()) Text(sub, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
        }
        if (wide) Row(Modifier.fillMaxSize()) {
          Box(Modifier.weight(1.1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
            player(Modifier.fillMaxWidth().aspectRatio(16f / 9f))
          }
          Column(Modifier.weight(1f).fillMaxHeight(), content = lyricsPane)
        } else {
          player(Modifier.fillMaxWidth().aspectRatio(16f / 9f))
          lyricsPane()
        }
      }
    }
  }

  if (choosing) LyricsChoiceDialog(
    videoTitle = videoTitle, channel = channel, videoSec = (durationMs / 1000).toInt(), initial = found,
    onPick = { f -> (f.synced ?: f.plain)?.let { use(it, chosen = true) }; YouTubeLyrics.languageOf(f)?.takeIf { it != "en" }?.let { YouTubeLyrics.setUsualLanguage(context, it) }; offset = 0; YouTubeLyrics.setOffset(context, videoId, 0); choosing = false },
    onResults = { found = it },
    onDismiss = { choosing = false }
  )
  if (saving) lyricsText?.let { text ->
    val (song, _) = remember(videoTitle, channel) { YouTubeLyrics.songAndFilm(videoTitle, channel) }
    SaveLyricsDialog(name = song, text = YouTubeLyrics.withOffset(text, offset), videoSec = (durationMs / 1000).toInt(), onDismiss = { saving = false })
  }
  if (pasting) PasteForVideoDialog(
    start = lyricsText.orEmpty(),
    onSave = { use(it, chosen = true); pasting = false },
    onDismiss = { pasting = false }
  )
}

@Composable
private fun ToolsRow(
  offset: Long, hasOthers: Boolean, meaningOn: Boolean,
  onSooner: () -> Unit, onLater: () -> Unit, onReset: () -> Unit,
  onOthers: () -> Unit, onPaste: () -> Unit, onMeaning: () -> Unit, onYouTube: () -> Unit,
  canSave: Boolean = false, onSave: () -> Unit = {}
) {
  Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 6.dp),
    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically
  ) {
    SmallChip("Lines sooner", Icons.Default.FastRewind, onClick = onSooner)
    SmallChip("Lines later", Icons.Default.FastForward, onClick = onLater)
    if (offset != 0L) SmallChip(String.format(java.util.Locale.US, "%+.1f s · Reset", offset / 1000f), Icons.Default.Replay, selected = true, onClick = onReset)
    if (canSave) SmallChip("Save lyrics", Icons.Default.Download, onClick = onSave)
    SmallChip("Meaning", Icons.Default.Translate, selected = meaningOn, onClick = onMeaning)
    if (hasOthers) SmallChip("Other lyrics", Icons.Default.Search, onClick = onOthers)
    SmallChip("Paste", Icons.Default.ContentPaste, onClick = onPaste)
    SmallChip("YouTube", Icons.AutoMirrored.Filled.OpenInNew, onClick = onYouTube)
  }
}

@Composable
private fun LyricsLines(
  lyrics: com.storiq.app.data.audio.Lyrics?, meaning: List<String?>?, positionMs: Long, look: Look,
  onSeek: (Long) -> Unit, onSearch: () -> Unit, onPaste: () -> Unit, modifier: Modifier
) {
  if (lyrics == null) {
    Column(modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
      when (look) {
        Look.LOOKING -> {
          LinearProgressIndicator(Modifier.fillMaxWidth())
          Text("Finding the lyrics…", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        }
        Look.OFFLINE -> Text("No internet, so the lyrics can't be looked up. The video plays if YouTube can reach it.", fontSize = 13.sp)
        else -> {
          Text("No lyrics found for this video.", fontSize = 13.sp)
          Text("Search by the song's name (titles on YouTube often differ), or paste lyrics you copied.", fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
          Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SmallChip("Search", Icons.Default.Search, onClick = onSearch)
            SmallChip("Paste", Icons.Default.ContentPaste, onClick = onPaste)
          }
        }
      }
    }
    return
  }
  val lines = lyrics.lines
  val idx = if (lyrics.synced) lyrics.indexAt(positionMs) else -1
  val listState = rememberLazyListState()
  LaunchedEffect(idx) {
    if (idx >= 0 && !listState.isScrollInProgress) listState.animateScrollToItem((idx - 2).coerceAtLeast(0))
  }
  LazyColumn(state = listState, modifier = modifier, contentPadding = PaddingValues(top = 6.dp, bottom = 48.dp)) {
    if (!lyrics.synced) item {
      Text("These lyrics aren't timed, so they don't follow the video. \"Other lyrics\" may have timed ones.", fontSize = 10.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp))
    }
    itemsIndexed(lines) { i, line ->
      val now = i == idx
      Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
          .clickable(enabled = lyrics.synced) { onSeek(line.timeMs) }
          .padding(horizontal = 18.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally
      ) {
        Text(
          line.text.ifBlank { "♪" },
          fontSize = if (now) 18.sp else 15.sp, lineHeight = if (now) 24.sp else 20.sp,
          fontWeight = if (now) FontWeight.Bold else FontWeight.Normal,
          color = when {
            now -> MaterialTheme.colorScheme.primary
            idx >= 0 && i < idx -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
            else -> MaterialTheme.colorScheme.onSurface
          },
          textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        meaning?.getOrNull(i)?.takeIf { it.isNotBlank() && it != line.text }?.let { m ->
          Text(m, fontSize = 12.sp, fontStyle = FontStyle.Italic, lineHeight = 16.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            color = if (now) MaterialTheme.colorScheme.primary.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
    }
  }
}

/** Search by name and pick from the results ("Other lyrics"). */
@Composable
private fun LyricsChoiceDialog(
  videoTitle: String, channel: String, videoSec: Int, initial: List<LyricsStore.Found>,
  onPick: (LyricsStore.Found) -> Unit, onResults: (List<LyricsStore.Found>) -> Unit, onDismiss: () -> Unit
) {
  val scope = rememberCoroutineScope()
  val first = remember(videoTitle, channel) { YouTubeLyrics.queries(videoTitle, channel).firstOrNull() }
  var title by remember { mutableStateOf(first?.title.orEmpty()) }
  var artist by remember { mutableStateOf(first?.artist.orEmpty()) }
  var results by remember { mutableStateOf(initial) }
  var busy by remember { mutableStateOf(false) }
  var offline by remember { mutableStateOf(false) }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Lyrics for this video", fontSize = 15.sp, fontWeight = FontWeight.Bold) },
    text = {
      Column {
        SearchField(title, { title = it }, "Song name")
        Spacer(Modifier.height(6.dp))
        SearchField(artist, { artist = it }, "Singer or film (optional)")
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
          Text(
            when { busy -> "Searching…"; offline -> "No internet"; else -> "${results.size} found" },
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f)
          )
          SmallChip("Search", Icons.Default.Search) {
            if (busy || title.isBlank()) return@SmallChip
            busy = true
            scope.launch {
              val r = withContext(Dispatchers.IO) { LyricsStore.searchByName(title, artist, videoSec * 1000L, "") }
              offline = r == null
              if (r != null) { results = r; onResults(r) }
              busy = false
            }
          }
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
          itemsIndexed(results) { _, f ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onPick(f) }.padding(horizontal = 6.dp, vertical = 6.dp)) {
              Text(f.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
              Text(listOf(f.artist, f.album).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
              val len = if (f.durationSec > 0) com.storiq.app.data.Formatters.duration(f.durationSec * 1000L) + " · " else ""
              val same = videoSec > 0 && f.durationSec > 0 && kotlin.math.abs(f.durationSec - videoSec) <= 6
              Text(len + (if (f.synced != null) "follows the video" else "words only") + (if (same) " · same length" else ""), fontSize = 10.sp,
                color = if (f.synced != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
          }
        }
      }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("Close", fontSize = 13.sp, maxLines = 1, softWrap = false) } }
  )
}

@Composable
private fun PasteForVideoDialog(start: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
  val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
  var text by remember { mutableStateOf(start.ifBlank { clipboard.getText()?.text.orEmpty() }) }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Lyrics for this video", fontSize = 15.sp, fontWeight = FontWeight.Bold) },
    text = {
      Column {
        Text("Paste the lyrics. Lines with [mm:ss] times follow the video; they're kept for this video.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 320.dp), textStyle = MaterialTheme.typography.bodySmall)
      }
    },
    confirmButton = { TextButton(enabled = LyricsReader.parse(text, "paste") != null, onClick = { onSave(text) }) { Text("Save", fontSize = 13.sp, maxLines = 1, softWrap = false) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", fontSize = 13.sp, maxLines = 1, softWrap = false) } }
  )
}

/** From the music menu: paste a YouTube link (filled in from the clipboard), or reopen a recent video. */
@Composable
fun YouTubeLinkDialog(onDismiss: () -> Unit) {
  val context = LocalContext.current
  val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
  fun ok(t: String?) = YouTubeLyrics.videoId(t) != null || YouTubeLyrics.listId(t) != null
  var link by remember { mutableStateOf(clipboard.getText()?.text?.takeIf { ok(it) }.orEmpty()) }
  val recent = remember { YouTubeLyrics.recent(context) }
  fun open(text: String) {
    context.startActivity(Intent(context, com.storiq.app.YouTubeLyricsActivity::class.java).putExtra(Intent.EXTRA_TEXT, text))
    onDismiss()
  }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("YouTube with lyrics", fontSize = 15.sp, fontWeight = FontWeight.Bold) },
    text = {
      Column {
        Text("Plays in YouTube's own player, with the lyrics underneath in time with the video. Easiest: in YouTube tap Share → StorIQ lyrics.",
          fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        SearchField(link, { link = it }, "Paste a YouTube video or playlist link")
        if (link.isNotBlank() && !ok(link)) Text("That isn't a YouTube video or playlist link.", fontSize = 10.sp, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          SmallChip("Paste", Icons.Default.ContentPaste) { link = clipboard.getText()?.text.orEmpty() }
          SmallChip("Find in YouTube", Icons.AutoMirrored.Filled.OpenInNew) { openOutside(context, "https://www.youtube.com") }
        }
        if (recent.isNotEmpty()) {
          Text("Recent", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
          LazyColumn(Modifier.fillMaxWidth().heightIn(max = 220.dp)) {
            itemsIndexed(recent) { _, r ->
              Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { open(r.id) }.padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.PlayCircle, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(r.title.ifBlank { r.id }, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
              }
            }
          }
        }
      }
    },
    confirmButton = {
      TextButton(enabled = ok(link), onClick = { open(link) }) { Text("Play", fontSize = 13.sp, maxLines = 1, softWrap = false) }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", fontSize = 13.sp, maxLines = 1, softWrap = false) } }
  )
}

/** Shared text that isn't a YouTube link. */
@Composable
fun NotYouTubeNotice(onClose: () -> Unit) {
  val context = LocalContext.current
  LaunchedEffect(Unit) {
    Toast.makeText(context, "That isn't a YouTube video link", Toast.LENGTH_SHORT).show()
    onClose()
  }
}

/**
 * Takes these lyrics into StorIQ: onto the same song in your library (they then scroll with it in
 * the music player), onto any song with this name, or as an .lrc file. Only the words are saved;
 * YouTube's audio is never downloaded.
 */
@Composable
private fun SaveLyricsDialog(name: String, text: String, videoSec: Int, onDismiss: () -> Unit) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val matches by produceState<List<com.storiq.app.data.FileItem>?>(null, name) {
    value = withContext(Dispatchers.IO) {
      runCatching { YouTubeLyrics.matchingSongs(com.storiq.app.data.audio.BrowseTree(context).songs(), name, videoSec) }.getOrDefault(emptyList())
    }
  }
  fun done(msg: String) { Toast.makeText(context, msg, Toast.LENGTH_LONG).show(); onDismiss() }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Save these lyrics", fontSize = 15.sp, fontWeight = FontWeight.Bold) },
    text = {
      Column {
        Text("Have this song on your phone? Pick it and the lyrics scroll with it in StorIQ's player. Only the words are saved; YouTube's music can't be downloaded.",
          fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Your songs", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
        val list = matches
        when {
          list == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
          list.isEmpty() -> Text("No song named \"$name\" on this phone.", fontSize = 12.sp, modifier = Modifier.padding(vertical = 4.dp))
          else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 220.dp)) {
            itemsIndexed(list) { _, song ->
              Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable {
                  scope.launch {
                    withContext(Dispatchers.IO) { LyricsStore.saveForSong(context, song, text) }
                    done("Saved for ${song.songTitle}: they'll scroll when it plays in StorIQ")
                  }
                }.padding(horizontal = 4.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
              ) {
                Icon(Icons.Default.MusicNote, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                  Text(song.songTitle, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                  Text(listOf(song.songArtist, com.storiq.app.data.Formatters.duration(song.durationMs)).filter { it.isNotBlank() }.joinToString(" · "),
                    fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
              }
            }
          }
        }
        var auto by remember { mutableStateOf(YouTubeLyrics.autoSave(context)) }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
          Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text("Save to my songs by themselves", fontSize = 13.sp)
            Text("Timed lyrics go onto the same song on your phone when it has none (never replaces yours)", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
          com.storiq.app.ui.components.AppSwitch(checked = auto, onCheckedChange = { auto = it; YouTubeLyrics.setAutoSave(context, it) })
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          SmallChip("For songs named this", Icons.Default.Label) {
            scope.launch {
              withContext(Dispatchers.IO) { LyricsStore.saveByName(context, name, text) }
              done("Kept: any song named \"$name\" will show them")
            }
          }
          SmallChip("Save .lrc file", Icons.Default.Download) {
            scope.launch {
              val uri = withContext(Dispatchers.IO) { YouTubeLyrics.saveLrcFile(context, name, text) }
              done(if (uri != null) "Saved to Download/StorIQ Lyrics/$name.lrc" else "Couldn't save the file on this phone")
            }
          }
        }
      }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("Close", fontSize = 13.sp, maxLines = 1, softWrap = false) } }
  )
}

/**
 * Floating lyrics over other music apps: two permissions (notification access to see what's
 * playing, and "display over other apps" for the bubble), then one switch. Rechecked on return.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FloatingLyricsSheet(onClose: () -> Unit) {
  val context = LocalContext.current
  var access by remember { mutableStateOf(com.storiq.app.data.audio.FloatingLyrics.hasNotificationAccess(context)) }
  var overlay by remember { mutableStateOf(com.storiq.app.data.audio.FloatingLyrics.canDrawOver(context)) }
  var on by remember { mutableStateOf(com.storiq.app.data.audio.FloatingLyrics.isOn(context)) }
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  DisposableEffect(lifecycle) {
    val obs = LifecycleEventObserver { _, e ->
      if (e == Lifecycle.Event.ON_RESUME) {
        access = com.storiq.app.data.audio.FloatingLyrics.hasNotificationAccess(context)
        overlay = com.storiq.app.data.audio.FloatingLyrics.canDrawOver(context)
      }
    }
    lifecycle.addObserver(obs)
    onDispose { lifecycle.removeObserver(obs) }
  }
  ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 18.dp)) {
      Text("Floating lyrics", fontSize = 15.sp, fontWeight = FontWeight.Bold)
      Text("A small lyrics bubble over YouTube, YouTube Music, Spotify and other music apps, in time with the song. Drag it anywhere; ✕ hides it for that song.",
        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
      if (!com.storiq.app.data.audio.FloatingLyrics.isAvailable(context)) {
        Text("Not in this copy of StorIQ. Copies installed from a file leave it out, because Google Play Protect blocks apps that ask for notification access when installed that way. It's in the Play Store version.",
          fontSize = 13.sp)
        return@Column
      }
      @Composable
      fun Step(title: String, note: String, done: Boolean, onAllow: () -> Unit) {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
          Icon(if (done) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked, null, Modifier.size(18.dp),
            tint = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
          Spacer(Modifier.width(10.dp))
          Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, fontSize = 13.sp)
            Text(note, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
          if (!done) SmallChip("Allow", Icons.AutoMirrored.Filled.OpenInNew, onClick = onAllow)
        }
      }
      Step("See what's playing", "Notification access: StorIQ reads only the song name and position other music apps show", access) {
        runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
      }
      Step("Show over other apps", "Lets the lyrics bubble sit on top of the music app", overlay) {
        runCatching {
          context.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
      }
      HorizontalDivider(Modifier.padding(vertical = 8.dp))
      Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
          Text("Floating lyrics on", fontSize = 13.sp)
          Text(if (access && overlay) "Play a song in another app to see it" else "Allow both above first", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        com.storiq.app.ui.components.AppSwitch(
          checked = on && access && overlay,
          onCheckedChange = { v -> if (access && overlay) { on = v; com.storiq.app.data.audio.FloatingLyrics.setOn(context, v) } }
        )
      }
      Text("StorIQ's own player isn't covered: it shows its lyrics itself. Lyrics are looked up online once per song and kept on the phone.",
        fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
    }
  }
}

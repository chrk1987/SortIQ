package com.storiq.app.data.audio

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.abs

/**
 * Lyrics for YouTube videos. The video always plays in YouTube's own embedded player (StorIQ never
 * downloads or extracts YouTube audio); StorIQ only finds the words and keeps them in time with
 * the player. Lyrics, the timing nudge and recent videos are kept per video on the phone.
 */
object YouTubeLyrics {
  private val ID = Regex("^[A-Za-z0-9_-]{11}$")
  private val IN_LINK = listOf(
    Regex("""youtu\.be/([A-Za-z0-9_-]{11})"""),
    Regex("""[?&]v=([A-Za-z0-9_-]{11})"""),
    Regex("""youtube(?:-nocookie)?\.com/(?:shorts|live|embed|v)/([A-Za-z0-9_-]{11})""")
  )

  /** The video id in a YouTube link or shared text ("Watch … https://youtu.be/ID?si=…"), or null. */
  fun videoId(text: String?): String? {
    val t = text?.trim() ?: return null
    if (ID.matches(t)) return t
    if (!t.contains("youtu", ignoreCase = true)) return null
    return IN_LINK.firstNotNullOfOrNull { it.find(t)?.groupValues?.get(1) }
  }

  private val LIST = Regex("""[?&]list=([A-Za-z0-9_-]{10,64})""")

  /** The playlist id in a YouTube link ("…&list=PL…"), or null. */
  fun listId(text: String?): String? {
    val t = text?.trim() ?: return null
    if (!t.contains("youtu", ignoreCase = true)) return null
    return LIST.find(t)?.groupValues?.get(1)
  }

  internal fun md5Hex(text: String): String =
    java.security.MessageDigest.getInstance("MD5").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

  /** A way to search for a video's lyrics: title, singer and film / album ("" when unknown). */
  data class Query(val title: String, val artist: String, val film: String = "")

  // "Full Video Song", "Official Lyric Video", "Lyrical", "Audio Song", "4K"… A plain "Song" stays
  // (it's part of many real titles); "Full Song" / "Video Song" go.
  private val junk = Regex(
    """\b(?:official\s+)?(?:full\s+)?(?:(?:4k|hd|hq|uhd)\s+)?(?:(?:lyrical|lyric)\s+)?(?:music\s+)?(?:video\s+song|full\s+song|video|audio\s+song|audio|lyrical|lyrics?|visuali[sz]er)\b(?:\s+(?:4k|hd|hq))?|\b(?:4k|8k|hd|hq|uhd)\b""",
    RegexOption.IGNORE_CASE
  )
  private val bracketJunk = Regex(
    """\s*[\[(【][^\])】]*(?:official|video|audio|lyric|lyrical|full|song|4k|hd|hq|from|feat|ft\.|remaster|teaser|promo|version|telugu|tamil|hindi|kannada|malayalam|english)[^\])】]*[\])】]""",
    RegexOption.IGNORE_CASE
  )
  private val extraWords = Regex("""\b(?:with\s+lyrics|latest|trending|superhit|super\s+hit|blockbuster|songs)\b""", RegexOption.IGNORE_CASE)
  private val spaces = Regex("""\s{2,}""")
  private fun tidy(s: String) = s.replace(spaces, " ").trim().trim('-', '–', '—', '|', ':', '/', ',', '.', ' ', '#')

  /** The title part without "Full Video Song", "(Official Lyric Video)", "4K" and the like. */
  internal fun strip(part: String): String {
    var s = part.replace(bracketJunk, " ").replace(junk, " ")
    s = tidy(s)
    // "Song name Songs" / "Latest Telugu" left at the end.
    val fewer = tidy(s.replace(extraWords, " "))
    return if (fewer.length >= 2) fewer else s
  }

  /**
   * Searches to try for a YouTube title, best first. Handles "Artist - Song (Official Video)",
   * "Song | Film | Singer | Composer", "Song - Full Video | Film" and "X - Topic" channels.
   */
  fun queries(videoTitle: String, channel: String): List<Query> {
    val ch = channel.trim()
    val topic = ch.endsWith(" - Topic", ignoreCase = true)
    val channelArtist = when {
      topic -> ch.dropLast(" - Topic".length).trim()
      ch.endsWith("VEVO", ignoreCase = true) -> ch.dropLast(4).trim()
      else -> ""
    }
    val parts = videoTitle.split('|', '｜', '•').map { it.trim() }.filter { it.isNotBlank() }
    val head = parts.firstOrNull() ?: videoTitle
    val film = parts.getOrNull(1)?.let { strip(it) }?.takeIf { it.isNotBlank() && it.split(' ').size <= 5 }.orEmpty()
    val singerGuess = parts.drop(2).map { strip(it) }.firstOrNull { it.isNotBlank() && it.split(' ').size <= 4 }.orEmpty()
    val out = LinkedHashSet<Query>()
    val dash = head.split(" - ", " – ", " — ").map { it.trim() }.filter { it.isNotBlank() }
    if (dash.size >= 2) {
      val a = strip(dash[0]); val b = strip(dash.drop(1).joinToString(" - "))
      val bIsJunk = b.isBlank() || strip(dash[1]).isBlank()
      when {
        // "Kesariya - Full Video": the right side was only junk.
        bIsJunk -> out += Query(a, channelArtist.ifBlank { singerGuess }, film)
        channelArtist.isNotBlank() && a.equals(channelArtist, ignoreCase = true) -> out += Query(b, a, film)
        channelArtist.isNotBlank() && b.equals(channelArtist, ignoreCase = true) -> out += Query(a, b, film)
        else -> {
          out += Query(b, a, film)        // "Artist - Song", the usual way round
          out += Query(a, b, film)        // "Song - Artist"
        }
      }
    }
    val core = strip(head)
    if (core.isNotBlank()) {
      out += Query(core, channelArtist.ifBlank { singerGuess }, film)
      if (channelArtist.isBlank() && singerGuess.isNotBlank()) out += Query(core, "", film)
    }
    return out.filter { it.title.length >= 2 }.take(5)
  }

  // ---- language: film songs come out in Telugu, Hindi, Tamil… with the same tune and length

  /** Languages StorIQ tells apart, as (code, name). */
  val LANGUAGES = listOf(
    "te" to "Telugu", "hi" to "Hindi", "ta" to "Tamil", "kn" to "Kannada", "ml" to "Malayalam",
    "bn" to "Bengali", "mr" to "Marathi", "pa" to "Punjabi", "gu" to "Gujarati", "or" to "Odia", "en" to "English"
  )
  fun languageName(code: String): String = LANGUAGES.firstOrNull { it.first == code }?.second ?: code

  private val SCRIPTS = listOf(
    0x0C00..0x0C7F to "te", 0x0900..0x097F to "hi", 0x0B80..0x0BFF to "ta", 0x0C80..0x0CFF to "kn",
    0x0D00..0x0D7F to "ml", 0x0980..0x09FF to "bn", 0x0A00..0x0A7F to "pa", 0x0A80..0x0AFF to "gu", 0x0B00..0x0B7F to "or"
  )
  private val timeTag = Regex("""\[[^\]]*]""")

  /** The script most of [text]'s letters are in: "te", "hi"… or "latin"; null without letters. */
  internal fun scriptOf(text: String): String? {
    val counts = HashMap<String, Int>()
    var latin = 0
    text.replace(timeTag, " ").forEach { c ->
      if (!c.isLetter()) return@forEach
      val code = c.code
      val hit = SCRIPTS.firstOrNull { code in it.first }?.second
      if (hit != null) counts[hit] = (counts[hit] ?: 0) + 1 else if (c in 'a'..'z' || c in 'A'..'Z') latin++
    }
    val top = counts.maxByOrNull { it.value }
    return when {
      top != null && top.value >= latin / 3 && top.value >= 3 -> top.key
      latin >= 3 -> "latin"
      else -> null
    }
  }

  /** A language named in a title, album or channel ("… - Telugu", "[HINDI]", "T-Series Telugu"). */
  internal fun namedLanguage(text: String): String? {
    val t = text.lowercase()
    LANGUAGES.forEach { (code, name) -> if (code != "en" && Regex("""\b${name.lowercase()}\b""").containsMatchIn(t)) return code }
    return null
  }

  // Music labels that put out songs in one language only.
  private val LABELS = mapOf(
    "aditya music" to "te", "mango music" to "te", "madhura audio" to "te", "lahari music telugu" to "te",
    "think music" to "ta", "u1 records" to "ta", "anand audio" to "kn", "a2 music" to "kn", "muzik247" to "ml", "millennium audios" to "ml"
  )

  /** The video's language from its title (a language name or its script) or its channel; null when unclear. */
  fun videoLanguage(title: String, channel: String): String? {
    namedLanguage(title)?.let { return it }
    scriptOf(title)?.takeIf { it != "latin" }?.let { return it }
    namedLanguage(channel)?.let { return it }
    return LABELS[channel.trim().lowercase()]
  }

  /**
   * The language of a song on the phone: a language named in its title, album, artist or folder
   * ("Telugu Songs"), or its title's script; else the language you usually pick. Null when unknown.
   */
  fun songLanguage(context: Context, song: com.storiq.app.data.FileItem): String? {
    val folder = song.filePath?.substringBeforeLast('/')?.substringAfterLast('/').orEmpty()
    namedLanguage("${song.title} ${song.songAlbum} ${song.songArtist} $folder")?.let { return it }
    scriptOf(song.songTitle)?.takeIf { it != "latin" }?.let { return it }
    return usualLanguage(context)
  }

  /** The language of a result: its lyrics' script, or for lyrics in English letters the language in its name. */
  fun languageOf(f: LyricsStore.Found): String? {
    val script = scriptOf((f.synced ?: f.plain).orEmpty().take(1500))
    if (script != null && script != "latin") return script
    return namedLanguage("${f.title} ${f.album}") ?: if (script == "latin") "en" else null
  }

  /**
   * The result that fits best: in the video's language [lang] (the lyrics' own script decides, as
   * names are often wrong), then synced, then about as long as the video.
   */
  internal fun best(found: List<LyricsStore.Found>, videoSec: Int, lang: String? = null): LyricsStore.Found? {
    if (found.isEmpty()) return null
    return found.sortedWith(
      compareBy<LyricsStore.Found> { f ->
        if (lang == null) 0 else {
          val l = languageOf(f)
          when {
            l == lang -> 0
            // English letters named as this language ("Chikiri Chikiri - Telugu" typed in English).
            l == "en" && namedLanguage("${f.title} ${f.album}") == lang -> 1
            l == null || l == "en" -> 2
            else -> 3
          }
        }
      }
        .thenBy { if (it.synced != null) 0 else 1 }
        .thenBy { if (videoSec > 0 && it.durationSec > 0) minOf(abs(it.durationSec - videoSec), 120) / 10 else 6 }
    ).first()
  }

  /** The languages the results come in, most common first (for the language chips). */
  fun languagesIn(found: List<LyricsStore.Found>): List<String> =
    found.mapNotNull { languageOf(it) }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }

  /** Title and channel from YouTube's public oEmbed (no account or key). Blocking; null offline. */
  fun titleOf(videoId: String): Pair<String, String>? = runCatching {
    val url = "https://www.youtube.com/oembed?format=json&url=" + URLEncoder.encode("https://www.youtube.com/watch?v=$videoId", "UTF-8")
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 8_000; c.readTimeout = 8_000
    c.setRequestProperty("User-Agent", "StorIQ")
    try {
      if (c.responseCode != 200) return null
      val o = JSONObject(c.inputStream.bufferedReader().readText())
      o.optString("title") to o.optString("author_name")
    } finally { c.disconnect() }
  }.getOrNull()

  /**
   * Every search result for the video's title, tried one way after another. When the video's
   * language [lang] is known and nothing came back in it, the title is searched again with the
   * language's name ("Chikiri Chikiri Telugu"). Blocking.
   */
  fun search(videoTitle: String, channel: String, videoSec: Int, lang: String? = null): List<LyricsStore.Found>? {
    var offline = true
    val queries = queries(videoTitle, channel)
    var out: List<LyricsStore.Found> = emptyList()
    for (q in queries) {
      val r = LyricsStore.searchByName(q.title, q.artist, videoSec * 1000L, q.film) ?: continue
      offline = false
      if (r.isNotEmpty()) { out = r; break }
    }
    // Nothing timed in the video's language yet: search by the title with the language's name, and by the title alone.
    if (lang != null && lang != "en" && out.none { languageOf(it) == lang && it.synced != null }) {
      val title = queries.firstOrNull()?.title
      if (title != null) for (extra in listOf("$title ${languageName(lang)}", title)) {
        LyricsStore.searchByName(extra, "", videoSec * 1000L, "")?.let { more ->
          offline = false
          val seen = out.map { (it.synced ?: it.plain).orEmpty().take(200) }.toHashSet()
          out = out + more.filter { seen.add((it.synced ?: it.plain).orEmpty().take(200)) }
        }
        if (out.any { languageOf(it) == lang && it.synced != null }) break
      }
    }
    return if (offline) null else out
  }

  // ---- kept per video

  private fun dir(context: Context) = File(context.filesDir, "yt_lyrics").apply { mkdirs() }
  private fun prefs(context: Context) = context.getSharedPreferences("storiq_youtube", Context.MODE_PRIVATE)

  fun saved(context: Context, videoId: String): String? =
    File(dir(context), "$videoId.lrc").takeIf { it.exists() }?.readText()?.takeIf { it.isNotBlank() }

  fun save(context: Context, videoId: String, text: String, chosen: Boolean = false) {
    File(dir(context), "$videoId.lrc").writeText(text)
    prefs(context).edit().putBoolean("pick_$videoId", chosen).apply()
  }

  /** True when you picked, searched or pasted this video's lyrics yourself (not found automatically). */
  fun wasChosen(context: Context, videoId: String): Boolean = prefs(context).getBoolean("pick_$videoId", false)

  /** The language you last picked for YouTube lyrics: used when a video doesn't say its own. */
  fun usualLanguage(context: Context): String? = prefs(context).getString("lang", null)
  fun setUsualLanguage(context: Context, code: String) { prefs(context).edit().putString("lang", code).apply() }

  fun offset(context: Context, videoId: String): Long = prefs(context).getLong("off_$videoId", 0L)
  fun setOffset(context: Context, videoId: String, ms: Long) { prefs(context).edit().putLong("off_$videoId", ms).apply() }

  data class Recent(val id: String, val title: String)

  fun recent(context: Context): List<Recent> = runCatching {
    val a = JSONArray(prefs(context).getString("recent", "[]"))
    (0 until a.length()).map { a.getJSONObject(it) }.map { Recent(it.getString("i"), it.optString("t")) }
  }.getOrDefault(emptyList())

  fun remember(context: Context, id: String, title: String) {
    val list = listOf(Recent(id, title)) + recent(context).filter { it.id != id }
    val a = JSONArray()
    list.take(20).forEach { a.put(JSONObject().put("i", it.id).put("t", it.title)) }
    prefs(context).edit().putString("recent", a.toString()).apply()
  }

  // ---- saving to songs on the phone by themselves

  fun autoSave(context: Context): Boolean = prefs(context).getBoolean("auto_save", true)
  fun setAutoSave(context: Context, on: Boolean) { prefs(context).edit().putBoolean("auto_save", on).apply() }

  /**
   * Puts the video's lyrics on the same song in your library when it has none yet: same name and
   * about as long (±6 s). Never replaces lyrics a song already has. Blocking; returns the songs.
   */
  fun saveToLibrary(context: Context, name: String, text: String, videoSec: Int): List<com.storiq.app.data.FileItem> {
    if (!autoSave(context) || name.isBlank() || LyricsReader.parse(text, "auto")?.synced != true) return emptyList()
    val songs = runCatching { BrowseTree(context).songs() }.getOrDefault(emptyList())
    val same = matchingSongs(songs, name, videoSec).filter { s ->
      LyricsQuery.soundsAlike(s.songTitle, name) && videoSec > 0 && s.durationMs > 0 && abs(s.durationMs / 1000 - videoSec) <= 6
    }
    return same.filter { s ->
      LyricsStore.loadForSong(context, s) == null && s.uri?.let { LyricsReader.sidecar(context, it) } == null
    }.onEach { LyricsStore.saveForSong(context, it, text) }
  }

  // ---- taking the lyrics into StorIQ (the words only: YouTube audio is never downloaded)

  /** The song's own name and film for a YouTube title ("Chikiri Chikiri", "Peddi"). */
  fun songAndFilm(videoTitle: String, channel: String): Pair<String, String> {
    val q = queries(videoTitle, channel).firstOrNull() ?: return videoTitle to ""
    return q.title to q.film
  }

  /** The lyrics as LRC with the timing nudge [offsetMs] built into the times (above 0: sooner). */
  fun withOffset(text: String, offsetMs: Long): String {
    if (offsetMs == 0L) return text
    val l = LyricsReader.parse(text, "shift") ?: return text
    if (!l.synced) return text
    return l.lines.joinToString("\n") { line ->
      val t = (line.timeMs - offsetMs).coerceAtLeast(0)
      String.format(java.util.Locale.US, "[%02d:%05.2f]%s", t / 60_000, (t % 60_000) / 1000f, line.text)
    }
  }

  /** Saves the lyrics as "<name>.lrc" in Download/StorIQ Lyrics (Android 10+); null when it couldn't. */
  fun saveLrcFile(context: Context, name: String, text: String): android.net.Uri? {
    if (android.os.Build.VERSION.SDK_INT < 29) return null
    val safe = name.replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1F]"), "_").trim().ifBlank { "lyrics" }
    val values = android.content.ContentValues().apply {
      put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, "$safe.lrc")
      put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
      put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, "Download/StorIQ Lyrics")
      put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val resolver = context.contentResolver
    val uri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
    return runCatching {
      resolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
      resolver.update(uri, android.content.ContentValues().apply { put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
      uri
    }.getOrElse { resolver.delete(uri, null, null); null }
  }

  /** Songs in your library that are likely this one (by name), best first. */
  fun matchingSongs(songs: List<com.storiq.app.data.FileItem>, name: String, videoSec: Int): List<com.storiq.app.data.FileItem> {
    if (name.isBlank()) return emptyList()
    val core = LyricsQuery.coreTitle(name).lowercase()
    return songs.filter { s ->
      val t = s.songTitle
      LyricsQuery.soundsAlike(t, name) || (core.length >= 4 && (t.lowercase().contains(core) || s.title.lowercase().contains(core)))
    }.sortedBy { s -> if (videoSec > 0 && s.durationMs > 0) abs(s.durationMs / 1000 - videoSec) else 999 }.take(10)
  }

  /** The page hosting YouTube's official IFrame player; it reports the time back every 100 ms. */
  fun playerPage(videoId: String, origin: String, muted: Boolean = false, listId: String? = null): String = """
<!DOCTYPE html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<style>html,body{margin:0;padding:0;background:#000;height:100%;overflow:hidden}#p{position:absolute;inset:0;width:100%;height:100%}</style></head>
<body><div id="p"></div>
<script>
var player=null;
var tag=document.createElement('script');tag.src='https://www.youtube.com/iframe_api';document.head.appendChild(tag);
function onYouTubeIframeAPIReady(){
  player=new YT.Player('p',{width:'100%',height:'100%',${if (videoId.isNotBlank()) "videoId:'$videoId'," else ""}
    playerVars:{playsinline:1,rel:0,autoplay:1,fs:0,modestbranding:1,mute:${if (muted) 1 else 0},${if (listId != null) "listType:'playlist',list:'$listId'," else ""}origin:'$origin'},
    events:{
      onReady:function(e){var d={};try{d=player.getVideoData()||{}}catch(x){}
        StorIQ.ready(player.getDuration()||0,d.title||'',d.author||'');e.target.playVideo();
        setInterval(function(){try{var v=(player.getVideoData()||{});StorIQ.time(Math.round(player.getCurrentTime()*1000),player.getPlayerState(),player.getDuration()||0,v.video_id||'',v.title||'',v.author||'')}catch(x){}},100);},
      onError:function(e){StorIQ.error(e.data)}
    }});
}
function storiqSeek(ms){if(player){player.seekTo(ms/1000,true);player.playVideo();}}
function storiqPause(){if(player&&player.pauseVideo)player.pauseVideo();}
</script></body></html>
""".trimIndent()
}

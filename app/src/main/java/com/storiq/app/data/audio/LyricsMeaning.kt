package com.storiq.app.data.audio

import android.content.Context
import android.os.Build
import android.util.Log
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.resume

/**
 * The meaning of each lyric line in English, translated on the phone by Google's ML Kit (the
 * language pack, about 30 MB, downloads once; after that it works offline and nothing is sent).
 * Works for lyrics written in their own script (Telugu, Hindi, Tamil…); lyrics already in
 * English letters can't be translated this way. Each song's meaning is kept for next time.
 */
object LyricsMeaning {
  private const val TAG = "StorIQMeaning"

  private val _on = MutableStateFlow(false)
  val on: StateFlow<Boolean> = _on.asStateFlow()

  /** Languages the meaning can be shown in (ML Kit codes). */
  val TARGETS = listOf(
    TranslateLanguage.ENGLISH, TranslateLanguage.TELUGU, TranslateLanguage.HINDI, TranslateLanguage.TAMIL,
    TranslateLanguage.KANNADA, MALAYALAM, TranslateLanguage.MARATHI, TranslateLanguage.BENGALI, TranslateLanguage.GUJARATI, TranslateLanguage.URDU
  )

  /** Not in Google's on-phone translator: translated online (MyMemory, free), line by line. */
  const val MALAYALAM = "ml"
  private val ONLINE = setOf(MALAYALAM)
  fun isOnline(code: String) = code in ONLINE

  private val _target = MutableStateFlow(TranslateLanguage.ENGLISH)
  /** The language the meaning is shown in (English unless you pick another). */
  val target: StateFlow<String> = _target.asStateFlow()

  /**
   * What a song's lyrics are written in, when you set it: "" = work it out, "en", a language code,
   * or "latin:te" for Telugu (or another language) typed in English letters, as most lyrics sites do.
   */
  val FROM_CHOICES = listOf("", TranslateLanguage.ENGLISH) +
    listOf(TranslateLanguage.TELUGU, TranslateLanguage.HINDI, TranslateLanguage.TAMIL, TranslateLanguage.KANNADA).flatMap { listOf(it, "latin:$it") } +
    MALAYALAM

  fun fromName(choice: String): String = when {
    choice.isEmpty() -> "Find out"
    choice.startsWith("latin:") -> languageName(choice.removePrefix("latin:")) + " in English letters"
    else -> languageName(choice)
  }

  private fun fromKey(songId: String) = "meaning_from_" + songId.hashCode()

  /** Your choice for this song ("" when not set). */
  fun fromFor(context: Context, songId: String): String =
    context.getSharedPreferences("storiq_audio_options", Context.MODE_PRIVATE).getString(fromKey(songId), "").orEmpty()

  fun setFrom(context: Context, songId: String, choice: String) {
    context.getSharedPreferences("storiq_audio_options", Context.MODE_PRIVATE).edit().apply {
      if (choice.isEmpty()) remove(fromKey(songId)) else putString(fromKey(songId), choice)
    }.apply()
  }

  /**
   * Lyrics typed in English letters back in their own script ("nuvvu" → "నువ్వు"), so they can be
   * translated. Rough: lyric sites spell freely. Android 10+; null when it can't.
   */
  fun toScript(text: String, code: String): String? = when (code) {
    TranslateLanguage.TELUGU -> "Telugu"; TranslateLanguage.HINDI, TranslateLanguage.MARATHI -> "Devanagari"
    TranslateLanguage.TAMIL -> "Tamil"; TranslateLanguage.KANNADA -> "Kannada"; else -> null
  }?.let { Transliteration.toScript(text, it) }

  fun init(context: Context) {
    val p = context.getSharedPreferences("storiq_audio_options", Context.MODE_PRIVATE)
    _on.value = p.getBoolean("lyrics_meaning", false)
    _target.value = p.getString("lyrics_meaning_to", TranslateLanguage.ENGLISH)?.takeIf { it in TARGETS } ?: TranslateLanguage.ENGLISH
  }

  fun setTarget(context: Context, code: String) {
    if (code !in TARGETS) return
    _target.value = code
    context.getSharedPreferences("storiq_audio_options", Context.MODE_PRIVATE).edit().putString("lyrics_meaning_to", code).apply()
  }

  /**
   * The language to translate these lyrics from into [to]: their Indian script, or English for
   * lyrics in English letters (when [to] isn't English). Null when there's nothing to translate.
   */
  fun sourceOf(lines: List<String>, to: String, choice: String = ""): String? {
    if (choice.isNotEmpty()) return choice.removePrefix("latin:").takeIf { it != to }
    val indic = languageOf(lines)
    val src = indic ?: if (to != TranslateLanguage.ENGLISH && mostlyEnglish(lines)) TranslateLanguage.ENGLISH else null
    return src?.takeIf { it != to }
  }

  private fun mostlyEnglish(lines: List<String>): Boolean {
    var latin = 0; var letters = 0
    for (l in lines) for (ch in l) if (ch.isLetter()) { letters++; if (ch.code < 0x250) latin++ }
    return letters >= 20 && latin >= letters * 0.9
  }

  /** Whether a line needs translating from [from] (skips blank lines and lines in another script). */
  private fun needs(line: String, from: String): Boolean =
    if (from == TranslateLanguage.ENGLISH) line.any { it.isLetter() && it.code < 0x250 } else languageOf(listOf(line)) != null

  fun setOn(context: Context, v: Boolean) {
    _on.value = v
    context.getSharedPreferences("storiq_audio_options", Context.MODE_PRIVATE).edit().putBoolean("lyrics_meaning", v).apply()
  }

  /** Language of lines written in an Indian script; null for English letters or unknown. */
  fun languageOf(lines: List<String>): String? {
    val counts = HashMap<String, Int>()
    for (l in lines) for (ch in l) {
      val lang = when (ch.code) {
        in 0x0C00..0x0C7F -> TranslateLanguage.TELUGU
        in 0x0900..0x097F -> TranslateLanguage.HINDI
        in 0x0B80..0x0BFF -> TranslateLanguage.TAMIL
        in 0x0C80..0x0CFF -> TranslateLanguage.KANNADA
        in 0x0980..0x09FF -> TranslateLanguage.BENGALI
        in 0x0A80..0x0AFF -> TranslateLanguage.GUJARATI
        in 0x0600..0x06FF -> TranslateLanguage.URDU
        in 0x0D00..0x0D7F -> MALAYALAM
        else -> null
      } ?: continue
      counts[lang] = (counts[lang] ?: 0) + 1
    }
    return counts.maxByOrNull { it.value }?.key
  }

  fun languageName(code: String): String =
    java.util.Locale(code).getDisplayLanguage(java.util.Locale.ENGLISH) + if (code in ONLINE) " (online)" else ""

  suspend fun isDownloaded(code: String): Boolean = if (code in ONLINE) true else suspendCancellableCoroutine { k ->
    RemoteModelManager.getInstance().getDownloadedModels(TranslateRemoteModel::class.java)
      .addOnSuccessListener { set -> k.resume(set.any { it.language == code }) }
      .addOnFailureListener { k.resume(false) }
  }

  private fun cacheFile(context: Context, lines: List<String>, to: String): File {
    // English keeps the old file names, so meanings translated before stay.
    val key = lines.joinToString("\n") + if (to == TranslateLanguage.ENGLISH) "" else "\u0000$to"
    val hash = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
    return File(File(context.filesDir, "lyrics_meaning").apply { mkdirs() }, "$hash.txt")
  }

  /**
   * Malayalam (not in the on-phone translator): each line through MyMemory's free service. Only
   * the lyric lines are sent. The free allowance is about 5,000 letters a day; when it runs out,
   * what's done so far is kept and shown.
   */
  private suspend fun translateOnline(
    context: Context, lines: List<String>, key: List<String>, code: String, to: String,
    startAt: Int, onPartial: ((List<String?>) -> Unit)?, romanized: Boolean
  ): List<String?>? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    val memo = HashMap<String, String?>()
    val out = arrayOfNulls<String>(lines.size)
    val from = startAt.coerceIn(0, (lines.size - 1).coerceAtLeast(0))
    var stopped = false
    for (i in (from until lines.size) + (0 until from)) {
      if (stopped) break
      val raw = lines[i].trim()
      val t = if (romanized && raw.isNotEmpty() && !Transliteration.hasNonLatin(raw)) toScript(raw, code) ?: raw else raw
      if (t.isEmpty() || !needs(t, code)) continue
      out[i] = memo.getOrPut(t) {
        val r = myMemory(t, code, to)
        if (r == QUOTA) { stopped = true; null } else r
      }
      onPartial?.invoke(out.toList())
    }
    if (out.none { it != null }) return@withContext null
    val result = out.toList()
    // Kept only when complete, so a run cut short by the daily allowance tries again next time.
    if (!stopped) runCatching { cacheFile(context, key, to).writeText(result.joinToString("\n") { it.orEmpty().replace('\n', ' ') }) }
    result
  }

  private const val QUOTA = "\u0000quota"

  /** One line through api.mymemory.translated.net; null on failure, [QUOTA] when today's allowance is used up. */
  private fun myMemory(text: String, from: String, to: String): String? = runCatching {
    val q = java.net.URLEncoder.encode(text.take(450), "UTF-8")
    val url = java.net.URL("https://api.mymemory.translated.net/get?q=$q&langpair=$from%7C$to")
    val conn = (url.openConnection() as java.net.HttpURLConnection).apply { connectTimeout = 8000; readTimeout = 10000 }
    try {
      if (conn.responseCode == 429) return QUOTA
      val o = org.json.JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
      val status = o.optInt("responseStatus", 200)
      val t = o.optJSONObject("responseData")?.optString("translatedText").orEmpty()
      when {
        status == 429 || o.optBoolean("quotaFinished") || t.startsWith("MYMEMORY WARNING", true) -> QUOTA
        status != 200 || t.isBlank() -> null
        else -> android.text.Html.fromHtml(t, android.text.Html.FROM_HTML_MODE_LEGACY).toString()
      }
    } finally { conn.disconnect() }
  }.onFailure { Log.w(TAG, "Online translation failed", it) }.getOrNull()

  /** Saved meaning for these lines, if translated before. */
  /** Earlier translation of these lyrics, if kept (reads a file: call off the main thread). */
  fun cached(context: Context, lines: List<String>, to: String = _target.value): List<String?>? =
    cacheFile(context, lines, to).takeIf { it.exists() }?.readLines()?.map { it.ifBlank { null } }
      // Blank last lines aren't kept in the file: filled back in.
      ?.let { l -> if (l.size <= lines.size) l + List(lines.size - l.size) { null } else null }

  /**
   * English for each line (null for blank lines or lines already in English). Downloads the
   * language pack first when [download] is true. Null when it couldn't translate.
   */
  suspend fun translate(
    context: Context,
    lines: List<String>,
    code: String,
    download: Boolean,
    /** Line being sung now: translated first, then the lines after it, then the ones before. */
    startAt: Int = 0,
    /** Called with what's translated so far, so meanings show up while the rest is worked out. */
    onPartial: ((List<String?>) -> Unit)? = null,
    to: String = _target.value,
    /** The lyrics are this language typed in English letters: turned back into its script first. */
    romanized: Boolean = false
  ): List<String?>? {
    val key = if (romanized) lines + "\u0001latin:$code" else lines
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { cached(context, key, to) }?.let { return it.take(lines.size) }
    if (code in ONLINE || to in ONLINE) return translateOnline(context, lines, key, code, to, startAt, onPartial, romanized)
    val translator = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(code).setTargetLanguage(to).build())
    try {
      val ready = suspendCancellableCoroutine { k ->
        if (!download) { k.resume(true); return@suspendCancellableCoroutine }
        translator.downloadModelIfNeeded(DownloadConditions.Builder().build())
          .addOnSuccessListener { k.resume(true) }
          .addOnFailureListener { Log.w(TAG, "Language pack download failed", it); k.resume(false) }
      }
      if (!ready) return null
      val memo = HashMap<String, String?>()
      val out = arrayOfNulls<String>(lines.size)
      val from = startAt.coerceIn(0, (lines.size - 1).coerceAtLeast(0))
      val order = (from until lines.size) + (0 until from)
      var sincePartial = 0
      for (i in order) {
        val raw = lines[i].trim()
        val t = if (romanized && raw.isNotEmpty() && !Transliteration.hasNonLatin(raw)) toScript(raw, code) ?: raw else raw
        if (t.isEmpty() || !needs(t, code)) continue
        out[i] = memo.getOrPut(t) {
          suspendCancellableCoroutine { k ->
            translator.translate(t).addOnSuccessListener { k.resume(it) }.addOnFailureListener { k.resume(null) }
          }
        }
        // The first few lines at once (they're being sung), then in small batches.
        if (onPartial != null && (i - from in 0..2 || ++sincePartial >= 4)) { sincePartial = 0; onPartial(out.toList()) }
      }
      if (out.none { it != null }) return null
      val result = out.toList()
      kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching { cacheFile(context, key, to).writeText(result.joinToString("\n") { it.orEmpty().replace('\n', ' ') }) }
      }
      return result
    } finally {
      translator.close()
    }
  }
}

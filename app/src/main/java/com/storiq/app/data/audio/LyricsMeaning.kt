package com.storiq.app.data.audio

import android.content.Context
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
    TranslateLanguage.KANNADA, TranslateLanguage.MARATHI, TranslateLanguage.BENGALI, TranslateLanguage.GUJARATI, TranslateLanguage.URDU
  )

  private val _target = MutableStateFlow(TranslateLanguage.ENGLISH)
  /** The language the meaning is shown in (English unless you pick another). */
  val target: StateFlow<String> = _target.asStateFlow()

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
  fun sourceOf(lines: List<String>, to: String): String? {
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
        in 0x0D00..0x0D7F -> null // Malayalam: not offered by ML Kit
        else -> null
      } ?: continue
      counts[lang] = (counts[lang] ?: 0) + 1
    }
    return counts.maxByOrNull { it.value }?.key
  }

  fun languageName(code: String): String = java.util.Locale(code).getDisplayLanguage(java.util.Locale.ENGLISH)

  suspend fun isDownloaded(code: String): Boolean = suspendCancellableCoroutine { k ->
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

  /** Saved meaning for these lines, if translated before. */
  /** Earlier translation of these lyrics, if kept (reads a file: call off the main thread). */
  fun cached(context: Context, lines: List<String>, to: String = _target.value): List<String?>? =
    cacheFile(context, lines, to).takeIf { it.exists() }?.readLines()?.map { it.ifBlank { null } }?.takeIf { it.size == lines.size }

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
    to: String = _target.value
  ): List<String?>? {
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { cached(context, lines, to) }?.let { return it }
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
        val t = lines[i].trim()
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
        runCatching { cacheFile(context, lines, to).writeText(result.joinToString("\n") { it.orEmpty().replace('\n', ' ') }) }
      }
      return result
    } finally {
      translator.close()
    }
  }
}

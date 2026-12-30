package com.storiq.app.data

import android.content.Context
import java.util.concurrent.ConcurrentHashMap

/**
 * Which app a screenshot was taken in, from its file name: most phones add it
 * (Screenshot_2026-12-30-10-15-02-123_com.whatsapp.jpg, Screenshot_20261230-101502_WhatsApp.jpg).
 * App ids become their names (com.phonepe.app → PhonePe). OPPO, realme and OnePlus (ColorOS) write
 * a code made from the app id (its MD5) instead; it's matched against the apps on the phone.
 * Null when the name doesn't say.
 */
object ScreenshotApps {
  private val labels = ConcurrentHashMap<String, String>()
  private val PACKAGE = Regex("""^[a-z][a-z0-9_]*(\.[a-z0-9_]+)+$""")
  private val HASH = Regex("""^[0-9a-f]{32}$""")
  @Volatile private var byHash: Map<String, String>? = null

  internal fun md5(text: String): String =
    java.security.MessageDigest.getInstance("MD5").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

  /** App id code → app name, for every app StorIQ can see (all with a home-screen icon). */
  private fun hashes(context: Context): Map<String, String> = byHash ?: runCatching {
    val pm = context.packageManager
    val launch = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
    @Suppress("DEPRECATION")
    val pkgs = (pm.queryIntentActivities(launch, 0).map { it.activityInfo.packageName } + pm.getInstalledApplications(0).map { it.packageName }).toSet()
    pkgs.associate { p -> md5(p) to (runCatching { pm.getApplicationLabel(pm.getApplicationInfo(p, 0)).toString() }.getOrNull() ?: guessName(p)) }
  }.getOrDefault(emptyMap()).also { byHash = it }

  /** The app part of the name, as written (an app id or a name). */
  internal fun rawApp(fileName: String): String? {
    val base = fileName.substringBeforeLast('.')
    if (!base.contains("screenshot", ignoreCase = true)) return null
    val tail = base.substringAfterLast('_', "").trim()
    if (tail.isEmpty() || tail.none { it.isLetter() } && !HASH.matches(tail)) return null
    if (tail.equals("screenshot", true)) return null
    return tail
  }

  /** A readable name for an app id, without the phone: the last meaningful part, capitalised. */
  internal fun guessName(pkg: String): String {
    val skip = setOf("android", "app", "apps", "mobile", "activity", "main", "client", "lite", "launcher")
    val part = pkg.split('.').drop(1).lastOrNull { it !in skip } ?: pkg.substringAfterLast('.')
    return part.replaceFirstChar { it.uppercase() }
  }

  fun appOf(context: Context, fileName: String): String? {
    val raw = rawApp(fileName) ?: return null
    if (HASH.matches(raw)) return hashes(context)[raw]
    if (!PACKAGE.matches(raw)) return raw
    return labels.getOrPut(raw) {
      runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(raw, 0)).toString()
      }.getOrNull() ?: guessName(raw)
    }
  }
}

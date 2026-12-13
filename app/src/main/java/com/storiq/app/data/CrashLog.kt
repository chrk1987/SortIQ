package com.storiq.app.data

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Keeps a short history of crashes on the phone, so problems can be seen and shared from
 * Settings without a computer. Two sources:
 *  - our own record, written the moment StorIQ crashes (full details of what went wrong);
 *  - Android's record of why StorIQ last stopped (Android 11+), which also catches freezes
 *    ("isn't responding") and crashes inside the phone's own code.
 * Nothing leaves the phone unless the person shares it.
 */
object CrashLog {
  private const val DIR = "crashes"
  private const val KEEP = 20
  private const val PREFS = "storiq_crash_log"

  enum class Kind(val label: String) { CRASH("Crash"), FREEZE("Not responding"), NATIVE("System crash") }

  data class Entry(val timeMillis: Long, val kind: Kind, val title: String, val details: String)

  /** Records any crash, then lets Android handle it as usual. Call once, first thing at app start. */
  fun install(context: Context) {
    val app = context.applicationContext
    val previous = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, error ->
      runCatching { write(app, thread, error) }
      previous?.uncaughtException(thread, error)
    }
  }

  private fun write(context: Context, thread: Thread, error: Throwable) {
    val dir = File(context.filesDir, DIR).apply { mkdirs() }
    val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
    val now = System.currentTimeMillis()
    File(dir, "crash_$now.txt").writeText(
      buildString {
        appendLine(firstLine(error))
        appendLine(header(context))
        appendLine("Thread: ${thread.name}")
        appendLine()
        append(trace)
      }
    )
    dir.listFiles()?.sortedByDescending { it.name }?.drop(KEEP)?.forEach { it.delete() }
  }

  /** "ExceptionName: message", shortened. */
  private fun firstLine(e: Throwable): String {
    val root = generateSequence(e) { it.cause }.last()
    val name = root.javaClass.simpleName.ifBlank { root.javaClass.name }
    return listOfNotNull(name, root.message?.lineSequence()?.firstOrNull()?.take(160)).joinToString(": ")
  }

  private fun header(context: Context): String {
    val version = runCatching {
      context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull() ?: "?"
    return "StorIQ $version · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}"
  }

  /** Newest first. Reads files and Android's records, so call it off the main thread. */
  fun entries(context: Context): List<Entry> {
    val clearedAt = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("cleared_at", 0L)
    val own = File(context.filesDir, DIR).listFiles().orEmpty().mapNotNull { f ->
      val time = f.name.removePrefix("crash_").removeSuffix(".txt").toLongOrNull() ?: return@mapNotNull null
      val text = runCatching { f.readText() }.getOrNull() ?: return@mapNotNull null
      Entry(time, Kind.CRASH, text.lineSequence().firstOrNull().orEmpty(), text)
    }
    val system = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) systemEntries(context) else emptyList()
    // A crash we recorded ourselves also shows up in Android's list; keep only our fuller copy.
    val merged = own + system.filterNot { s ->
      s.kind == Kind.CRASH && own.any { kotlin.math.abs(it.timeMillis - s.timeMillis) < 15_000 }
    }
    return merged.filter { it.timeMillis > clearedAt }.sortedByDescending { it.timeMillis }
  }

  @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
  private fun systemEntries(context: Context): List<Entry> {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val infos = runCatching { am.getHistoricalProcessExitReasons(context.packageName, 0, KEEP) }.getOrDefault(emptyList())
    val head = header(context)
    return infos.mapNotNull { info ->
      val kind = when (info.reason) {
        ApplicationExitInfo.REASON_CRASH -> Kind.CRASH
        ApplicationExitInfo.REASON_ANR -> Kind.FREEZE
        ApplicationExitInfo.REASON_CRASH_NATIVE -> Kind.NATIVE
        else -> return@mapNotNull null
      }
      val trace = if (kind == Kind.FREEZE) runCatching {
        info.traceInputStream?.bufferedReader()?.useLines { lines -> lines.take(120).joinToString("\n") }
      }.getOrNull() else null
      // Android often writes just "crash" or nothing; say it plainly instead.
      val described = info.description?.lineSequence()?.firstOrNull()?.trim()?.take(160)
      val title = when {
        described.isNullOrBlank() || described.equals("crash", ignoreCase = true) -> when (kind) {
          Kind.CRASH -> "StorIQ closed unexpectedly"
          Kind.FREEZE -> "StorIQ stopped responding"
          Kind.NATIVE -> "StorIQ closed (system error)"
        }
        else -> described
      }
      Entry(
        info.timestamp, kind, title,
        buildString {
          appendLine(title)
          appendLine(head)
          appendLine("Recorded by Android · ${kind.label}")
          if (!trace.isNullOrBlank()) { appendLine(); append(trace) }
        }
      )
    }
  }

  /** Deletes our records and hides Android's older ones. */
  fun clear(context: Context) {
    File(context.filesDir, DIR).listFiles()?.forEach { it.delete() }
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong("cleared_at", System.currentTimeMillis()).apply()
  }
}

package com.storiq.app.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.storiq.app.MainActivity
import com.storiq.app.R
import java.util.concurrent.TimeUnit

/**
 * "A 1.4 GB file just arrived": a notification when a big file lands on the phone (a movie
 * download, a long video someone sent). Android wakes StorIQ when the media library changes, so
 * nothing runs in between. On by default; Settings turns it off.
 */
object BigFileWatch {
  private const val TAG = "StorIQBigFile"
  private const val WORK = "big_file_watch"
  private const val PREFS = "storiq_bigfile"
  private const val CHANNEL = "big_files"
  private const val NOTIFICATION_ID = 2101
  const val MIN_BYTES = 500L * 1024 * 1024

  fun isOn(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("on", true)

  fun setOn(context: Context, on: Boolean) {
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("on", on).apply()
    if (on) init(context) else WorkManager.getInstance(context).cancelUniqueWork(WORK)
  }

  /** Call on app start: starts watching (the first check only notes the time, so old files never alert). */
  fun init(context: Context) {
    val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    if (!isOn(context)) return
    if (p.getLong("since", 0L) == 0L) p.edit().putLong("since", System.currentTimeMillis() / 1000).apply()
    enqueue(context, ExistingWorkPolicy.KEEP)
  }

  private fun enqueue(context: Context, policy: ExistingWorkPolicy) {
    val request = OneTimeWorkRequestBuilder<Worker>()
      .setConstraints(
        Constraints.Builder()
          .addContentUriTrigger(MediaStore.Files.getContentUri("external"), true)
          .setTriggerContentUpdateDelay(20, TimeUnit.SECONDS)
          .setTriggerContentMaxDelay(2, TimeUnit.MINUTES)
          .build()
      ).build()
    WorkManager.getInstance(context).enqueueUniqueWork(WORK, policy, request)
  }

  /** Big files changed after [sinceSec] that haven't been announced (name, size, MediaStore id). Blocking. */
  private fun newBigFiles(context: Context, sinceSec: Long, told: Set<String>): List<Triple<String, Long, String>> {
    val out = ArrayList<Triple<String, Long, String>>()
    context.contentResolver.query(
      MediaStore.Files.getContentUri("external"),
      arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE),
      "${MediaStore.MediaColumns.SIZE} >= ? AND ${MediaStore.MediaColumns.DATE_MODIFIED} > ?",
      arrayOf(MIN_BYTES.toString(), sinceSec.toString()), "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
    )?.use { c ->
      while (c.moveToNext()) {
        val id = c.getLong(0).toString()
        if (id !in told) out += Triple(c.getString(1) ?: "A file", c.getLong(2), id)
      }
    }
    return out
  }

  /** "Movie.mkv · 1.4 GB" or "3 big files · 4.2 GB". */
  internal fun message(files: List<Pair<String, Long>>): String =
    if (files.size == 1) "${files[0].first} · ${Formatters.size(files[0].second)}"
    else "${files.size} big files · ${Formatters.size(files.sumOf { it.second })}: " + files.take(3).joinToString(", ") { it.first }

  private fun notify(context: Context, files: List<Pair<String, Long>>) {
    if (!CleanupReminder.canNotify(context)) return
    val nm = context.getSystemService(NotificationManager::class.java)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      nm.createNotificationChannel(NotificationChannel(CHANNEL, "Big new files", NotificationManager.IMPORTANCE_DEFAULT).apply {
        description = "When a file over 500 MB arrives on the phone"
      })
    }
    val open = PendingIntent.getActivity(
      context, 7,
      Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_ALL_FILES, true)
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
    val text = message(files)
    val n = NotificationCompat.Builder(context, CHANNEL)
      .setSmallIcon(R.drawable.ic_stat_storiq)
      .setContentTitle(if (files.size == 1) "A big file just arrived" else "Big files just arrived")
      .setContentText(text)
      .setStyle(NotificationCompat.BigTextStyle().bigText("$text\nTap to see it in All files, if you don't need it."))
      .setAutoCancel(true)
      .setContentIntent(open)
      .build()
    runCatching { NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, n) }
  }

  class Worker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
      val ctx = applicationContext
      if (!isOn(ctx)) return Result.success()
      val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
      runCatching {
        val since = p.getLong("since", System.currentTimeMillis() / 1000)
        val told = p.getStringSet("told", emptySet()).orEmpty()
        val found = newBigFiles(ctx, since - 60, told)
        if (found.isNotEmpty()) {
          notify(ctx, found.map { it.first to it.second })
          p.edit().putStringSet("told", (told + found.map { it.third }).toList().takeLast(100).toSet()).apply()
        }
        p.edit().putLong("since", System.currentTimeMillis() / 1000).apply()
      }.onFailure { Log.w(TAG, "Check failed", it) }
      // Watch for the next change.
      enqueue(ctx, ExistingWorkPolicy.APPEND_OR_REPLACE)
      return Result.success()
    }
  }
}

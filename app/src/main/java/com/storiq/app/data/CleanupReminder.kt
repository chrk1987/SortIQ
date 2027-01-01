package com.storiq.app.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.storiq.app.MainActivity
import com.storiq.app.R
import com.storiq.app.StorIQApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.TimeUnit

/**
 * Weekly smart-clean reminder: once a week, while the phone is charging, StorIQ re-checks storage
 * in the background and, if at least [MIN_BYTES] can be freed safely, posts a notification that
 * opens the cleanup review with those files already selected.
 */
object CleanupReminder {
  private const val TAG = "StorIQReminder"
  private const val WORK = "weekly_cleanup_reminder"
  private const val CHANNEL = "cleanup_reminder"
  private const val NOTIFICATION_ID = 2001
  /** Don't bother the user for less than this. */
  const val MIN_BYTES = 200L * 1024 * 1024

  private val _enabled = MutableStateFlow(true)
  val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

  private fun prefs(context: Context) = context.getSharedPreferences("storiq_reminder", Context.MODE_PRIVATE)

  /**
   * Weekly auto-clean (off by default): with the same weekly check, files nobody needs are removed
   * without asking: installers of apps already installed (or older than the version installed) and
   * downloads that never finished (left for 2 days or more). Photos, videos and songs are never
   * removed this way; they still wait for your review.
   */
  private val _autoClean = MutableStateFlow(false)
  val autoClean: StateFlow<Boolean> = _autoClean.asStateFlow()

  fun setAutoClean(context: Context, on: Boolean) {
    _autoClean.value = on
    prefs(context).edit().putBoolean("auto_clean", on).apply()
    schedule(context)
  }

  private const val AUTO_MIN_AGE_MS = 2L * 24 * 60 * 60 * 1000

  /** Files the weekly auto-clean may remove on its own. */
  fun autoCleanable(item: FileItem, now: Long = System.currentTimeMillis()): Boolean =
    item.source == FileSource.FILE_SYSTEM && item.category == FileCategory.DOWNLOADS_CACHE && when (item.groupTag) {
      StorageScanner.INSTALLER_INSTALLED, StorageScanner.INSTALLER_OLDER -> true
      "Incomplete download" -> item.dateMillis > 0 && now - item.dateMillis > AUTO_MIN_AGE_MS
      else -> false
    }

  /** Call on app start: restores the setting and (re)schedules the weekly check. */
  fun init(context: Context) {
    _enabled.value = prefs(context).getBoolean("enabled", true)
    _autoClean.value = prefs(context).getBoolean("auto_clean", false)
    schedule(context)
  }

  fun setEnabled(context: Context, on: Boolean) {
    _enabled.value = on
    prefs(context).edit().putBoolean("enabled", on).apply()
    schedule(context)
  }

  fun canNotify(context: Context): Boolean =
    Build.VERSION.SDK_INT < 33 ||
      ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

  /** True once: the app should ask for notification permission (Android 13+) for the reminder. */
  fun shouldAskPermission(context: Context): Boolean {
    if (!_enabled.value || canNotify(context)) return false
    val p = prefs(context)
    if (p.getBoolean("asked", false)) return false
    p.edit().putBoolean("asked", true).apply()
    return true
  }

  /** Re-checks whether the weekly job is needed (after a learned clean-up is turned on or off). */
  fun reschedule(context: Context) = schedule(context)

  private fun schedule(context: Context) {
    val wm = WorkManager.getInstance(context)
    if (!_enabled.value && !_autoClean.value && CleanLearning.rules(context).isEmpty() && !TidyDownloads.isWeekly(context)) {
      wm.cancelUniqueWork(WORK)
      return
    }
    val request = PeriodicWorkRequestBuilder<Worker>(7, TimeUnit.DAYS, 1, TimeUnit.DAYS)
      .setConstraints(Constraints.Builder().setRequiresCharging(true).setRequiresBatteryNotLow(true).build())
      .build()
    wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, request)
  }

  /**
   * What arrived this week that you'll likely clear: "This week: 120 forwards, 35 screenshots,
   * 4 duplicates · 2.1 GB". Null when the week brought nothing worth a mention.
   */
  /** The week's new files you'll likely clear: forwards, screenshots and extra copies, newest first. */
  internal fun weekItems(files: List<FileItem>, now: Long = System.currentTimeMillis()): List<FileItem> =
    files.filter { now - it.dateMillis in 0..7L * 24 * 3600_000 }.filter {
      (it.category == FileCategory.WHATSAPP_MEDIA && it.bucket != null && it.bucket != WhatsAppBucket.SENT_COPY) ||
        it.category in setOf(FileCategory.PRODUCT_PHOTO, FileCategory.MEME_TEXT, FileCategory.SCREENSHOT, FileCategory.ONE_TIME_SHOT) ||
        ((it.category == FileCategory.DUPLICATE || it.category == FileCategory.SIMILAR) && !it.isOriginal)
    }.distinctBy { it.id }.sortedByDescending { it.dateMillis }

  internal fun weekSummary(files: List<FileItem>, now: Long = System.currentTimeMillis()): String? {
    val week = weekItems(files, now)
    val forwards = week.count { it.category == FileCategory.WHATSAPP_MEDIA || it.category == FileCategory.PRODUCT_PHOTO || it.category == FileCategory.MEME_TEXT }
    val shots = week.count { it.category == FileCategory.SCREENSHOT || it.category == FileCategory.ONE_TIME_SHOT }
    val dups = week.count { it.category == FileCategory.DUPLICATE || it.category == FileCategory.SIMILAR }
    val parts = listOfNotNull(
      forwards.takeIf { it > 0 }?.let { "$it ${if (it == 1) "forward" else "forwards"}" },
      shots.takeIf { it > 0 }?.let { "$it ${if (it == 1) "screenshot" else "screenshots"}" },
      dups.takeIf { it > 0 }?.let { "$it extra ${if (it == 1) "copy" else "copies"}" }
    )
    if (parts.isEmpty()) return null
    return "This week: " + parts.joinToString(", ") + " · " + Formatters.size(week.sumOf { it.fileSizeBytes })
  }

  internal fun notify(context: Context, bytes: Long, count: Int, week: String? = null) {
    if (!canNotify(context)) return
    val nm = context.getSystemService(NotificationManager::class.java)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      nm.createNotificationChannel(
        NotificationChannel(CHANNEL, "Weekly cleanup reminder", NotificationManager.IMPORTANCE_DEFAULT).apply {
          description = "Tells you when there's space you can free safely"
        }
      )
    }
    val open = PendingIntent.getActivity(
      context, 2,
      Intent(context, MainActivity::class.java)
        .putExtra(MainActivity.EXTRA_OPEN_CLEANUP, true)
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
    val n = NotificationCompat.Builder(context, CHANNEL)
      .setSmallIcon(R.drawable.ic_stat_storiq)
      .setContentTitle("${Formatters.size(bytes)} can be freed safely")
      .setContentText(week ?: "$count duplicate copies, old screenshots, installers and more. Tap to review.")
      .setStyle(NotificationCompat.BigTextStyle().bigText(
        (week?.let { "$it.\n" } ?: "") + "$count duplicate copies, old screenshots, installers and more can go safely. Tap to review."
      ))
      .setAutoCancel(true)
      .setContentIntent(open)
      .apply {
        // A minute's clean-up: swipe through what the week brought.
        if (week != null) addAction(0, "Swipe through this week", PendingIntent.getActivity(
          context, 5,
          Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_SWIPE_WEEK, true)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
          PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        ))
      }
      .build()
    runCatching { NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, n) }
      .onFailure { Log.w(TAG, "Notify failed", it) }
  }

  private const val FORECAST_WARN_DAYS = 28

  private fun notifyForecast(context: Context, days: Int) {
    if (!canNotify(context)) return
    val nm = context.getSystemService(NotificationManager::class.java)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      nm.createNotificationChannel(
        NotificationChannel(CHANNEL, "Weekly cleanup reminder", NotificationManager.IMPORTANCE_DEFAULT).apply {
          description = "Tells you when there's space you can free safely"
        }
      )
    }
    val open = PendingIntent.getActivity(
      context, 4,
      Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_CLEANUP, true)
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
    val n = NotificationCompat.Builder(context, CHANNEL)
      .setSmallIcon(R.drawable.ic_stat_storiq)
      .setContentTitle("Phone full in about ${StorageTrend.describeDays(days)}")
      .setContentText("At this pace your storage runs out soon. Tap to see what you can free.")
      .setAutoCancel(true)
      .setContentIntent(open)
      .build()
    runCatching { NotificationManagerCompat.from(context).notify(NOTIFICATION_ID + 2, n) }
  }

  private fun notifyMonthly(context: Context, r: MonthlyReport.Report) {
    if (!canNotify(context)) return
    val nm = context.getSystemService(NotificationManager::class.java)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      nm.createNotificationChannel(
        NotificationChannel(CHANNEL, "Weekly cleanup reminder", NotificationManager.IMPORTANCE_DEFAULT).apply {
          description = "Tells you when there's space you can free safely"
        }
      )
    }
    val open = PendingIntent.getActivity(
      context, 5,
      Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
    val n = NotificationCompat.Builder(context, CHANNEL)
      .setSmallIcon(R.drawable.ic_stat_storiq)
      .setContentTitle("Your ${r.monthName} storage report")
      .setContentText(MonthlyReport.describe(r))
      .setStyle(NotificationCompat.BigTextStyle().bigText(MonthlyReport.describe(r)))
      .setAutoCancel(true)
      .setContentIntent(open)
      .build()
    runCatching { NotificationManagerCompat.from(context).notify(NOTIFICATION_ID + 4, n) }
  }

  private fun notifyAutoClean(context: Context, bytes: Long, count: Int) {
    if (!canNotify(context)) return
    val nm = context.getSystemService(NotificationManager::class.java)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      nm.createNotificationChannel(
        NotificationChannel(CHANNEL, "Weekly cleanup reminder", NotificationManager.IMPORTANCE_DEFAULT).apply {
          description = "Tells you when there's space you can free safely"
        }
      )
    }
    val open = PendingIntent.getActivity(
      context, 3, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
    val n = NotificationCompat.Builder(context, CHANNEL)
      .setSmallIcon(R.drawable.ic_stat_storiq)
      .setContentTitle("Auto-clean freed ${Formatters.size(bytes)}")
      .setContentText("Removed $count used installers and unfinished downloads. Nothing else was touched.")
      .setAutoCancel(true)
      .setContentIntent(open)
      .build()
    runCatching { NotificationManagerCompat.from(context).notify(NOTIFICATION_ID + 1, n) }
  }

  class Worker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
      val p = prefs(applicationContext)
      val remind = p.getBoolean("enabled", true)
      val auto = p.getBoolean("auto_clean", false)
      val learned = CleanLearning.rules(applicationContext)
      val tidy = TidyDownloads.isWeekly(applicationContext)
      if (!remind && !auto && learned.isEmpty() && !tidy) return Result.success()
      return runCatching {
        val app = applicationContext as StorIQApp
        RecycleBin.purgeOld()
        // Tidy Downloads each week, if asked (needs All files access).
        if (tidy && (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || android.os.Environment.isExternalStorageManager())) {
          runCatching { TidyDownloads.apply(applicationContext, TidyDownloads.plan()) }
        }
        val generation = ScanSnapshot.generation(applicationContext)
        val result = app.scanner.scan { }
        // Opening the app next shows these lists at once.
        ScanSnapshot.save(applicationContext, result, generation)
        app.scanner.deviceStorage().let { (total, free) -> StorageTrend.record(applicationContext, total, free) }
        SpaceWidget.refresh(applicationContext)
        // A gentle heads-up when the phone will be full within four weeks (at most every two weeks).
        StorageTrend.daysUntilFull(applicationContext)?.takeIf { it <= FORECAST_WARN_DAYS }?.let { days ->
          val last = p.getLong("forecast_warned", 0L)
          if (remind && System.currentTimeMillis() - last > 14L * 24 * 3600_000) {
            notifyForecast(applicationContext, days)
            p.edit().putLong("forecast_warned", System.currentTimeMillis()).apply()
          }
        }
        // Once a month: last month's report.
        if (remind && MonthlyReport.dueForLastMonth(applicationContext)) {
          val now = System.currentTimeMillis()
          val r = MonthlyReport.build(applicationContext, MonthlyReport.monthStart(now, 1), MonthlyReport.monthStart(now))
          notifyMonthly(applicationContext, r)
        }
        var files = result.files
        if (auto) {
          val junk = files.filter { autoCleanable(it) }
          if (junk.isNotEmpty()) {
            val removed = MediaDeleter(applicationContext).deleteDirect(junk, mediaAlreadyHandled = false, toBin = false)
            if (removed.isNotEmpty()) {
              val bytes = removed.sumOf { it.fileSizeBytes }
              app.database.historyDao().insert(
                com.storiq.app.data.db.CleanupHistoryEntity(
                  timestampMillis = System.currentTimeMillis(), itemsCount = removed.size, bytesFreed = bytes,
                  description = "Weekly auto-clean: used installers, unfinished downloads"
                )
              )
              Log.i(TAG, "Auto-clean removed ${removed.size} files, $bytes bytes")
              notifyAutoClean(applicationContext, bytes, removed.size)
              val gone = removed.map { it.id }.toSet()
              files = files.filter { it.id !in gone }
            }
          }
        }
        // Kinds you always clear and asked StorIQ to handle: month-old ones go to the Bin.
        // Needs All files access: without it Android asks before each photo is removed.
        if (learned.isNotEmpty() && (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || android.os.Environment.isExternalStorageManager())) {
          val pick = files.filter { CleanLearning.cleanable(it, learned) }
          if (pick.isNotEmpty()) {
            val removed = MediaDeleter(applicationContext).deleteDirect(pick, mediaAlreadyHandled = false, toBin = true)
            if (removed.isNotEmpty()) {
              val bytes = removed.sumOf { it.fileSizeBytes }
              app.database.historyDao().insert(
                com.storiq.app.data.db.CleanupHistoryEntity(
                  timestampMillis = System.currentTimeMillis(), itemsCount = removed.size, bytesFreed = bytes,
                  description = "Weekly auto-clean: " + learned.mapNotNull { CleanLearning.LABELS[it] }.joinToString(", ").lowercase() + " (in the Bin for 30 days)"
                )
              )
              notifyAutoClean(applicationContext, bytes, removed.size)
              val gone = removed.map { it.id }.toSet()
              files = files.filter { it.id !in gone }
            }
          }
        }
        if (!remind) return@runCatching Result.success()
        val safe = files.filter { StorageScanner.isSafeSuggestion(it) }
        val bytes = safe.sumOf { it.fileSizeBytes }
        Log.i(TAG, "Weekly check: ${safe.size} files, $bytes bytes can be freed")
        val week = weekSummary(files)
        if (bytes >= MIN_BYTES || week != null) notify(applicationContext, bytes, safe.size, week)
        Result.success()
      }.getOrElse {
        Log.w(TAG, "Weekly check failed", it)
        Result.retry()
      }
    }
  }
}

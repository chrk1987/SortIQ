package com.storiq.app.data

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.storage.StorageManager
import android.provider.Settings
import android.util.Log

/**
 * Per-app cache sizes. Android doesn't let one app clear another app's cache (and some phones block
 * the system "clear all" dialog), so StorIQ finds the biggest caches and sends the user straight to
 * each app's own page, where "Clear cache" is one tap. Reading sizes needs Usage access.
 */
object AppCaches {

  data class AppCache(val packageName: String, val label: String, val cacheBytes: Long)

  data class Report(val apps: List<AppCache>, val totalBytes: Long)

  fun hasUsageAccess(context: Context): Boolean {
    val ops = context.getSystemService(AppOpsManager::class.java) ?: return false
    val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
    } else {
      @Suppress("DEPRECATION")
      ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
    }
    return if (mode == AppOpsManager.MODE_DEFAULT) {
      context.checkCallingOrSelfPermission(android.Manifest.permission.PACKAGE_USAGE_STATS) == PackageManager.PERMISSION_GRANTED
    } else mode == AppOpsManager.MODE_ALLOWED
  }

  /** Opens the Usage access page (StorIQ's own entry where the phone supports it). */
  fun requestUsageAccess(context: Context) {
    val direct = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:${context.packageName}"))
    runCatching { context.startActivity(direct) }
      .onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) } }
  }

  /** The app's own info page, which has the "Clear cache" button (under Storage on most phones). */
  fun openAppInfo(context: Context, packageName: String) {
    runCatching {
      context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }
  }

  /** StorIQ may always clear its own cache directly. */
  fun clearOwnCache(context: Context): Long {
    val before = context.cacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
    context.externalCacheDir?.listFiles()?.forEach { it.deleteRecursively() }
    return before
  }

  /** Cache size of every app with a launcher icon, biggest first. Blocking: call off the main thread. */
  fun measure(context: Context): Report {
    val pm = context.packageManager
    val ssm = context.getSystemService(StorageStatsManager::class.java)
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val packages = pm.queryIntentActivities(launcher, 0).map { it.activityInfo.packageName }.distinct()
    val apps = packages.mapNotNull { pkg ->
      runCatching {
        val stats = ssm.queryStatsForPackage(StorageManager.UUID_DEFAULT, pkg, Process.myUserHandle())
        val info: ApplicationInfo = pm.getApplicationInfo(pkg, 0)
        AppCache(pkg, pm.getApplicationLabel(info).toString(), stats.cacheBytes)
      }.onFailure { Log.w(TAG, "No stats for $pkg: ${it.message}") }.getOrNull()
    }.sortedByDescending { it.cacheBytes }
    Log.i(TAG, "Measured ${apps.size} apps, cache total ${apps.sumOf { it.cacheBytes }} bytes")
    return Report(apps, apps.sumOf { it.cacheBytes })
  }

  private const val TAG = "StorIQCache"
}

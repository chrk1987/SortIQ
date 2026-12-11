package com.storiq.app.data

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.storage.StorageManager
import android.provider.Settings

/**
 * Honest device-health helpers. Android doesn't let apps free other apps' RAM (since Android 14
 * killBackgroundProcesses only affects the caller), so RAM is shown for information only.
 * Cache clearing uses the official system dialog, which frees real storage.
 */
object PhoneHealth {

  data class Ram(val totalBytes: Long, val availableBytes: Long, val isLow: Boolean) {
    val usedBytes: Long get() = (totalBytes - availableBytes).coerceAtLeast(0L)
    val usedFraction: Float get() = if (totalBytes > 0) usedBytes.toFloat() / totalBytes else 0f
  }

  fun ram(context: Context): Ram {
    val am = context.getSystemService(ActivityManager::class.java)
    val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
    return Ram(info.totalMem, info.availMem, info.lowMemory)
  }

  /** The one-tap system "clear all app caches" dialog exists on Android 11+. */
  val systemCacheClearSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

  /** Requires All files access (MANAGE_EXTERNAL_STORAGE); the system asks the user to confirm. */
  fun clearCacheIntent(): Intent = Intent(StorageManager.ACTION_CLEAR_APP_CACHE)

  /** Fallback: the system storage page, where the user can clear caches per app. */
  fun storageSettingsIntent(): Intent = Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
}

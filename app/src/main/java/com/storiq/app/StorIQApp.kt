package com.storiq.app

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.VideoFrameDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.storiq.app.data.MediaDeleter
import com.storiq.app.data.MediaOptimizer
import com.storiq.app.data.SettingsRepository
import com.storiq.app.data.StorageScanner
import com.storiq.app.data.db.AppDatabase

/** Application-scoped dependencies (simple manual DI). */
class StorIQApp : Application(), ImageLoaderFactory {
  val database: AppDatabase by lazy { AppDatabase.build(this) }
  val settings: SettingsRepository by lazy { SettingsRepository(this) }
  val scanner: StorageScanner by lazy { StorageScanner(this, database.analysisCacheDao(), database.photoVectorDao()) }
  val deleter: MediaDeleter by lazy { MediaDeleter(this) }
  val optimizer: MediaOptimizer by lazy { MediaOptimizer(this) }

  override fun onCreate() {
    super.onCreate()
    com.storiq.app.data.CrashLog.install(this)
  }

  override fun newImageLoader(): ImageLoader =
    ImageLoader.Builder(this)
      .components { add(VideoFrameDecoder.Factory()) }
      .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.20).build() }
      .diskCache { DiskCache.Builder().directory(cacheDir.resolve("thumbs")).maxSizeBytes(64L * 1024 * 1024).build() }
      .crossfade(true)
      .build()
}

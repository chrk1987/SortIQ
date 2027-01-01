package com.storiq.app.data

import android.content.Context
import androidx.core.content.FileProvider
import java.io.File

/**
 * StorIQ itself as a file to send to a friend's phone (Quick Share or the Wi-Fi link). Works when
 * StorIQ is one APK (installed from a shared APK); a Play Store install is split into parts, so
 * then the Play link is shared instead.
 */
object AppShare {
  /** True when this install is a single APK that can be sent as it is. */
  fun canSendApk(context: Context): Boolean = context.applicationInfo.splitSourceDirs.isNullOrEmpty()

  fun playLink(context: Context) = "https://play.google.com/store/apps/details?id=" + context.packageName.removeSuffix(".debug")

  /** A copy of the installed APK ready to send, or null. Blocking (copies about 70-180 MB). */
  fun apk(context: Context): FileItem? = runCatching {
    if (!canSendApk(context)) return null
    val src = File(context.applicationInfo.sourceDir)
    val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
    val dir = File(context.cacheDir, "shared/app").apply { mkdirs() }
    val out = File(dir, "StorIQ${if (version.isNotBlank()) " $version" else ""}.apk")
    if (!out.exists() || out.length() != src.length() || out.lastModified() < src.lastModified()) {
      dir.listFiles()?.forEach { it.delete() }
      src.inputStream().use { input -> out.outputStream().use { input.copyTo(it, 256 * 1024) } }
    }
    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", out)
    FileItem(id = uri.toString(), title = out.name, category = FileCategory.ALL_FILES, fileSize = Formatters.size(out.length()),
      fileSizeBytes = out.length(), date = "", uri = uri, mimeType = "application/vnd.android.package-archive")
  }.getOrNull()
}

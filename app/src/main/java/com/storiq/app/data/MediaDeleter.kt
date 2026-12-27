package com.storiq.app.data

import android.content.Context
import android.content.IntentSender
import android.media.MediaScannerConnection
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import java.io.File

/**
 * Deletes files the user has confirmed.
 *  - Android 11+: media goes through the system delete/trash confirmation (MediaStore.createDeleteRequest).
 *  - Android 8–10: direct ContentResolver delete (legacy storage permissions).
 *  - Downloads found via "All files access": java.io.File deletion.
 */
class MediaDeleter(private val context: Context) {

  /** Returns the system confirmation request on Android 11+, or null when no system prompt is needed. */
  fun systemRequest(items: List<FileItem>, moveToTrash: Boolean): IntentSender? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
    val uris = items.filter { it.source == FileSource.MEDIA_STORE }.mapNotNull { it.uri }
    if (uris.isEmpty()) return null
    val pi = if (moveToTrash) MediaStore.createTrashRequest(context.contentResolver, uris, true)
    else MediaStore.createDeleteRequest(context.contentResolver, uris)
    return pi.intentSender
  }

  /**
   * Deletes everything that does not need (or already passed) a system prompt.
   * @param mediaAlreadyHandled true when the system request has already removed the MediaStore items.
   * @return the items that are confirmed gone.
   */
  fun deleteDirect(items: List<FileItem>, mediaAlreadyHandled: Boolean): List<FileItem> {
    val removed = mutableListOf<FileItem>()
    val scannedPaths = mutableListOf<String>()
    for (item in items) {
      when (item.source) {
        FileSource.MEDIA_STORE -> {
          if (mediaAlreadyHandled) {
            removed += item
          } else {
            val ok = runCatching { item.uri?.let { context.contentResolver.delete(it, null, null) } ?: 0 }
              .onFailure { Log.w(TAG, "Delete failed for ${item.title}", it) }
              .getOrDefault(0) > 0
            if (ok) removed += item
          }
        }
        FileSource.GOOGLE_DRIVE -> Unit // removed through the Drive API, never here
        FileSource.FILE_SYSTEM -> {
          val f = item.filePath?.let(::File)
          // Folders are only removed while they still hold no files.
          val gone = when {
            f == null -> false
            !f.exists() -> true
            // A thumbnail cache is emptied; the folder stays for the gallery to refill.
            f.isDirectory && item.category == FileCategory.THUMB_CACHE ->
              (f.listFiles() ?: emptyArray()).all { it.deleteRecursively() }
            f.isDirectory -> f.walkTopDown().none { it.isFile } && f.deleteRecursively()
            else -> f.delete()
          }
          if (f != null && gone) {
            removed += item
            scannedPaths += f.absolutePath
          } else {
            Log.w(TAG, "Could not delete ${item.filePath}")
          }
        }
      }
    }
    if (scannedPaths.isNotEmpty()) {
      MediaScannerConnection.scanFile(context, scannedPaths.toTypedArray(), null, null)
    }
    return removed
  }

  private companion object {
    const val TAG = "MediaDeleter"
  }
}

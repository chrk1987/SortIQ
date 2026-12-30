package com.storiq.app.data

/**
 * "I need 2 GB": picks the safest files to reach it. First what's always safe (gallery thumbnail
 * caches, old chat backups, installers already used, extra copies), biggest first; only if that's
 * not enough, photos that are very likely unwanted (accidental dark or floor shots, finger over the
 * lens, expired tickets, smaller copies). Memories (camera photos and videos as they are) never.
 */
object SpaceGoal {
  data class Pick(val items: List<FileItem>, val bytes: Long, val reached: Boolean, val extra: Int)

  private val FIRST = listOf(
    FileCategory.THUMB_CACHE, FileCategory.OLD_CHAT_BACKUP, FileCategory.DOWNLOADS_CACHE,
    FileCategory.DUPLICATE, FileCategory.SIMILAR, FileCategory.SCREENSHOT, FileCategory.BLURRY
  )

  /** Likely unwanted, but worth a look: only used when the safe ones aren't enough. */
  private val LIKELY = listOf(
    FileCategory.RESIZED_COPY, FileCategory.VIDEO_COPY, FileCategory.EXPIRED_TICKET, FileCategory.ONE_TIME_SHOT,
    FileCategory.FLOOR_SHOT, FileCategory.FINGER_PHOTO, FileCategory.DARK_PHOTO, FileCategory.OVEREXPOSED, FileCategory.DARK_VIDEO
  )

  private fun rank(c: FileCategory, list: List<FileCategory>) = list.indexOf(c).let { if (it < 0) list.size else it }

  fun pick(files: List<FileItem>, goal: Long): Pick {
    val safe = files.filter { StorageScanner.isSafeSuggestion(it) && it.fileSizeBytes > 0 }
      .sortedWith(compareBy<FileItem> { rank(it.category, FIRST) }.thenByDescending { it.fileSizeBytes })
    val out = ArrayList<FileItem>()
    var total = 0L
    for (f in safe) { if (total >= goal) break; out += f; total += f.fileSizeBytes }
    var extra = 0
    if (total < goal) {
      val ids = out.map { it.id }.toHashSet()
      val likely = files.filter { it.category in LIKELY && it.id !in ids && it.fileSizeBytes > 0 && !it.isOriginal }
        .sortedWith(compareBy<FileItem> { rank(it.category, LIKELY) }.thenByDescending { it.fileSizeBytes })
      for (f in likely) { if (total >= goal) break; out += f; total += f.fileSizeBytes; extra++ }
    }
    return Pick(out, total, total >= goal, extra)
  }

  /** The most that can be freed this way (for the goal buttons). */
  fun most(files: List<FileItem>): Long = pick(files, Long.MAX_VALUE).bytes
}

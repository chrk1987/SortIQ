package com.storiq.app.data

/**
 * Free space in things people understand: "Room for about 2,300 photos or 45 min of 4K video".
 * Photos use this phone's own average (kept between 2.5 and 8 MB, since forwards pull it down);
 * 4K video is about 375 MB a minute (4K at 30 fps, ~50 Mbps).
 */
object RoomLeft {
  private const val MB = 1024L * 1024
  private const val VIDEO_4K_PER_MIN = 375L * MB
  /** Android needs some space to keep working; it isn't yours to fill. */
  private const val RESERVE = 500L * MB

  internal fun photoSize(photosBytes: Long, photosCount: Int): Long =
    (if (photosCount > 0) photosBytes / photosCount else 4 * MB).coerceIn(5 * MB / 2, 8 * MB)

  /** Null when the phone is nearly full (less than the reserve left). */
  fun describe(freeBytes: Long, photosBytes: Long, photosCount: Int): String? {
    val usable = freeBytes - RESERVE
    if (usable <= 0) return null
    val photos = usable / photoSize(photosBytes, photosCount)
    val minutes = usable / VIDEO_4K_PER_MIN
    return "Room for about ${round(photos)} photos or ${time(minutes)} of 4K video"
  }

  internal fun round(n: Long): String = when {
    n >= 10_000 -> "%,d".format(n / 1000 * 1000)
    n >= 1_000 -> "%,d".format(n / 100 * 100)
    n >= 100 -> "${n / 10 * 10}"
    else -> "$n"
  }

  internal fun time(minutes: Long): String = when {
    minutes >= 120 -> "${minutes / 60} hours"
    minutes >= 60 -> "1 hour ${minutes - 60} min".replace(" 0 min", "")
    else -> "$minutes min"
  }
}

package com.storiq.app.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.storiq.app.MainActivity
import com.storiq.app.R

/**
 * A heads-up when a very big file (500 MB or more: a film, a game file, a backup) lands on the
 * phone, so space doesn't vanish unnoticed. Checked when the media index changes while StorIQ runs.
 */
object BigFileAlert {
  private const val CHANNEL = "storiq_big_files"
  const val MIN_BYTES = 500L * 1024 * 1024
  private const val PREFS = "storiq_big_files"

  /** Files added since the last check; the first call only remembers where we are. Blocking. */
  fun check(context: Context) {
    val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val nowSec = System.currentTimeMillis() / 1000
    val since = p.getLong("since", 0L)
    p.edit().putLong("since", nowSec).apply()
    if (since == 0L || !p.getBoolean("on", true)) return
    val found = runCatching {
      context.contentResolver.query(
        MediaStore.Files.getContentUri("external"),
        arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE),
        "${MediaStore.MediaColumns.DATE_ADDED} > ? AND ${MediaStore.MediaColumns.SIZE} >= ?",
        arrayOf(since.toString(), MIN_BYTES.toString()), null
      )?.use { c -> buildList { while (c.moveToNext()) add(c.getString(0).orEmpty() to c.getLong(1)) } }
    }.getOrNull().orEmpty()
    found.take(3).forEachIndexed { i, (name, size) -> notify(context, name, size, i) }
  }

  private fun notify(context: Context, name: String, size: Long, n: Int) {
    if (!CleanupReminder.canNotify(context)) return
    val nm = context.getSystemService(NotificationManager::class.java)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      nm.createNotificationChannel(NotificationChannel(CHANNEL, "Big new files", NotificationManager.IMPORTANCE_DEFAULT).apply {
        description = "When a file of 500 MB or more is saved on the phone"
      })
    }
    val open = PendingIntent.getActivity(
      context, 40 + n,
      Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
    val note = NotificationCompat.Builder(context, CHANNEL)
      .setSmallIcon(R.drawable.ic_stat_storiq)
      .setContentTitle("Big file saved: ${Formatters.size(size)}")
      .setContentText(name)
      .setAutoCancel(true)
      .setContentIntent(open)
      .build()
    runCatching { NotificationManagerCompat.from(context).notify(4100 + n, note) }
  }
}

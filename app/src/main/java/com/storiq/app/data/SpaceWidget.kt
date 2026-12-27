package com.storiq.app.data

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Environment
import android.os.StatFs
import android.widget.RemoteViews
import com.storiq.app.MainActivity
import com.storiq.app.R

/** Home-screen widget: free space with a bar, and a Clean button that opens the cleanup list. */
class SpaceWidget : AppWidgetProvider() {

  override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refresh(context)

  companion object {
    /** Redraws every free-space widget (after a scan or a cleanup, and every half hour). */
    fun refresh(context: Context) {
      val app = context.applicationContext
      val manager = AppWidgetManager.getInstance(app)
      val ids = runCatching { manager.getAppWidgetIds(ComponentName(app, SpaceWidget::class.java)) }.getOrNull()
      if (ids == null || ids.isEmpty()) return
      val (total, free) = runCatching { StatFs(Environment.getDataDirectory().path).let { it.totalBytes to it.availableBytes } }.getOrDefault(0L to 0L)
      val used = if (total > 0) ((total - free) * 100 / total).toInt() else 0
      val forecast = StorageTrend.daysUntilFull(app)
      val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
      val views = RemoteViews(app.packageName, R.layout.widget_space).apply {
        setTextViewText(R.id.space_title, "${Formatters.size(free)} free")
        setProgressBar(R.id.space_bar, 100, used, false)
        setTextViewText(
          R.id.space_subtitle,
          "$used% of ${Formatters.size(total)} used" + (forecast?.let { " · full in ~${StorageTrend.describeDays(it)}" } ?: "")
        )
        setOnClickPendingIntent(R.id.space_root, PendingIntent.getActivity(app, 40, Intent(app, MainActivity::class.java), flags))
        val clean = Intent(app, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_CLEANUP, true)
          .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        setOnClickPendingIntent(R.id.space_clean, PendingIntent.getActivity(app, 41, clean, flags))
      }
      manager.updateAppWidget(ids, views)
    }
  }
}

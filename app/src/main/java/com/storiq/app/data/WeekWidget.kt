package com.storiq.app.data

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.storiq.app.MainActivity
import com.storiq.app.R

/** Home-screen widget: what arrived this week that you'll likely clear, with a Review button. */
class WeekWidget : AppWidgetProvider() {

  override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refresh(context)

  companion object {
    private const val PREFS = "storiq_week_widget"

    /** Keeps the short summary the widget shows (after every scan). */
    fun remember(context: Context, files: List<FileItem>) {
      val week = CleanupReminder.weekSummary(files)
      val safe = files.filter { StorageScanner.isSafeSuggestion(it) }.sumOf { it.fileSizeBytes }
      context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        .putString("week", week.orEmpty()).putLong("safe", safe).putLong("at", System.currentTimeMillis()).apply()
      refresh(context)
    }

    fun refresh(context: Context) {
      val app = context.applicationContext
      val manager = AppWidgetManager.getInstance(app)
      val ids = runCatching { manager.getAppWidgetIds(ComponentName(app, WeekWidget::class.java)) }.getOrNull()
      if (ids == null || ids.isEmpty()) return
      val p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
      val week = p.getString("week", "").orEmpty()
      val safe = p.getLong("safe", 0L)
      val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
      val views = RemoteViews(app.packageName, R.layout.widget_week).apply {
        setTextViewText(R.id.week_title, if (p.contains("at")) "${Formatters.size(safe)} can go safely" else "Open StorIQ once to start")
        setTextViewText(R.id.week_subtitle, week.ifBlank { "Nothing new to clear this week" })
        setOnClickPendingIntent(R.id.week_root, PendingIntent.getActivity(app, 42, Intent(app, MainActivity::class.java), flags))
        val review = Intent(app, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_CLEANUP, true)
          .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        setOnClickPendingIntent(R.id.week_review, PendingIntent.getActivity(app, 43, review, flags))
      }
      manager.updateAppWidget(ids, views)
    }
  }
}

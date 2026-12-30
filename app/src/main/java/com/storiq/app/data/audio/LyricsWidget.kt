package com.storiq.app.data.audio

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.storiq.app.MainActivity
import com.storiq.app.R

/**
 * Home-screen widget with the line being sung, the next line and its meaning (when meanings are
 * on). Redrawn only when the line changes, and only if the widget is on the home screen.
 */
class LyricsWidget : AppWidgetProvider() {

  override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
    hasWidgets = null
    draw(context, last)
  }

  override fun onDeleted(context: Context, appWidgetIds: IntArray) { hasWidgets = null }
  override fun onEnabled(context: Context) { hasWidgets = null }
  override fun onDisabled(context: Context) { hasWidgets = false }

  /** What the widget shows. */
  data class Shown(val song: String, val line: String, val next: String, val meaning: String)

  companion object {
    @Volatile private var hasWidgets: Boolean? = null
    @Volatile private var last = Shown("", "", "", "")

    private fun ids(context: Context): IntArray? {
      val app = context.applicationContext
      return runCatching { AppWidgetManager.getInstance(app).getAppWidgetIds(ComponentName(app, LyricsWidget::class.java)) }.getOrNull()
    }

    /** True when at least one lyrics widget is placed (remembered until widgets change). */
    fun placed(context: Context): Boolean {
      hasWidgets?.let { return it }
      return (ids(context)?.isNotEmpty() == true).also { hasWidgets = it }
    }

    fun show(context: Context, shown: Shown) {
      if (shown == last) return
      last = shown
      if (placed(context)) draw(context, shown)
    }

    private fun draw(context: Context, s: Shown) {
      val app = context.applicationContext
      val ids = ids(app) ?: return
      if (ids.isEmpty()) return
      val views = RemoteViews(app.packageName, R.layout.widget_lyrics).apply {
        setTextViewText(R.id.lyrics_song, s.song.ifBlank { "StorIQ lyrics" })
        setTextViewText(R.id.lyrics_line, s.line.ifBlank { if (s.song.isBlank()) "Play a song with synced lyrics" else "\u266A" })
        setTextViewText(R.id.lyrics_next, s.next)
        setViewVisibility(R.id.lyrics_next, if (s.next.isBlank()) View.GONE else View.VISIBLE)
        setTextViewText(R.id.lyrics_meaning, s.meaning)
        setViewVisibility(R.id.lyrics_meaning, if (s.meaning.isBlank()) View.GONE else View.VISIBLE)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        setOnClickPendingIntent(R.id.lyrics_root, PendingIntent.getActivity(app, 40, Intent(app, MainActivity::class.java), flags))
      }
      runCatching { AppWidgetManager.getInstance(app).updateAppWidget(ids, views) }
    }
  }
}

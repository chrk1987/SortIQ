package com.storiq.app.data.audio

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
import com.storiq.app.data.Formatters

/**
 * Home-screen widget: the song playing now with previous / play-pause / next, or the phone's
 * free space when nothing is queued. Tapping the widget opens StorIQ.
 */
class PlayerWidget : AppWidgetProvider() {

  override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refresh(context)

  override fun onReceive(context: Context, intent: Intent) {
    when (intent.action) {
      ACTION_PLAY, ACTION_NEXT, ACTION_PREV -> {
        val handled = when (intent.action) {
          ACTION_PLAY -> AudioHub.widgetTogglePlay()
          ACTION_NEXT -> AudioHub.widgetNext()
          else -> AudioHub.widgetPrevious()
        }
        // Player not running (app was closed): open StorIQ so the user can pick music.
        if (!handled) context.startActivity(openApp(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        refresh(context)
      }
      else -> super.onReceive(context, intent)
    }
  }

  companion object {
    private const val ACTION_PLAY = "com.storiq.app.widget.PLAY"
    private const val ACTION_NEXT = "com.storiq.app.widget.NEXT"
    private const val ACTION_PREV = "com.storiq.app.widget.PREV"

    private fun openApp(context: Context) = Intent(context, MainActivity::class.java)

    /** Redraws every StorIQ widget; called when the song or play state changes. */
    fun refresh(context: Context) {
      val app = context.applicationContext
      val manager = AppWidgetManager.getInstance(app)
      val ids = runCatching { manager.getAppWidgetIds(ComponentName(app, PlayerWidget::class.java)) }.getOrNull()
      if (ids == null || ids.isEmpty()) return
      val now = AudioHub.widgetNowPlaying()
      val views = RemoteViews(app.packageName, R.layout.widget_player).apply {
        if (now != null) {
          setTextViewText(R.id.widget_title, now.title)
          setTextViewText(R.id.widget_subtitle, now.artist.ifBlank { freeSpace() })
          setImageViewResource(R.id.widget_play, if (now.playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
        } else {
          setTextViewText(R.id.widget_title, "StorIQ")
          setTextViewText(R.id.widget_subtitle, freeSpace())
          setImageViewResource(R.id.widget_play, android.R.drawable.ic_media_play)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(app, 0, openApp(app), flags))
        listOf(R.id.widget_play to ACTION_PLAY, R.id.widget_next to ACTION_NEXT, R.id.widget_prev to ACTION_PREV)
          .forEachIndexed { i, (id, action) ->
            val intent = Intent(app, PlayerWidget::class.java).setAction(action)
            setOnClickPendingIntent(id, PendingIntent.getBroadcast(app, 10 + i, intent, flags))
          }
      }
      manager.updateAppWidget(ids, views)
    }

    private fun freeSpace(): String = runCatching {
      val s = StatFs(Environment.getDataDirectory().path)
      "${Formatters.size(s.availableBytes)} free of ${Formatters.size(s.totalBytes)}"
    }.getOrDefault("")
  }
}

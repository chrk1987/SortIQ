package com.storiq.app.data

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.storiq.app.MainActivity
import com.storiq.app.R

/** Quick Settings tile: free space at a glance; tap opens the cleanup list. */
class SpaceTile : TileService() {
  override fun onStartListening() {
    super.onStartListening()
    val tile = qsTile ?: return
    val (total, free) = runCatching { StatFs(Environment.getDataDirectory().path).let { it.totalBytes to it.availableBytes } }.getOrDefault(0L to 0L)
    val usedPct = if (total > 0) ((total - free) * 100 / total).toInt() else 0
    tile.icon = Icon.createWithResource(this, R.drawable.ic_stat_storiq)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      tile.label = "StorIQ"
      tile.subtitle = "${Formatters.size(free)} free"
    } else tile.label = "${Formatters.size(free)} free"
    tile.contentDescription = "${Formatters.size(free)} free, $usedPct% used. Tap to clean."
    // Lit when space is running low.
    tile.state = if (usedPct >= 85) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
    tile.updateTile()
  }

  override fun onClick() {
    super.onClick()
    val open = Intent(this, MainActivity::class.java)
      .putExtra(MainActivity.EXTRA_OPEN_CLEANUP, true)
      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    if (Build.VERSION.SDK_INT >= 34) {
      startActivityAndCollapse(PendingIntent.getActivity(this, 7, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
    } else {
      @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
      startActivityAndCollapse(open)
    }
  }
}

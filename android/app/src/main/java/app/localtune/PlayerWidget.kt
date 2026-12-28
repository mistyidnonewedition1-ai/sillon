package app.localtune

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.widget.RemoteViews

class PlayerWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, manager: AppWidgetManager, ids: IntArray) = update(c)

    companion object {
        fun update(c: Context) {
            val views = RemoteViews(c.packageName, R.layout.widget_player)
            val track = SpotifyPlayer.state?.track
            views.setTextViewText(R.id.widget_title, track?.name ?: "Sillon")
            views.setTextViewText(R.id.widget_artist, track?.artist?.name ?: "Aucune lecture")
            SpotifyPlayer.art?.let {
                views.setImageViewBitmap(R.id.widget_art, Bitmap.createScaledBitmap(it, 200, 200, true))
            }
            views.setImageViewResource(R.id.widget_play, if (PlaybackService.playing)
                android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
            listOf(R.id.widget_prev to PlaybackService.PREVIOUS,
                R.id.widget_play to PlaybackService.TOGGLE,
                R.id.widget_next to PlaybackService.NEXT).forEach { (id, action) ->
                views.setOnClickPendingIntent(id, PendingIntent.getForegroundService(c, id,
                    Intent(c, NowPlayingService::class.java).setAction(action),
                    PendingIntent.FLAG_IMMUTABLE))
            }
            views.setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(c, 0,
                Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            AppWidgetManager.getInstance(c)
                .updateAppWidget(ComponentName(c, PlayerWidget::class.java), views)
        }
    }
}

package app.localtune

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder

/** Présente Sillon comme lecteur dans les notifications et sur l'écran verrouillé.
 *  Le son reste produit par Spotify. */
class NowPlayingService : Service() {
    companion object {
        private var instance: NowPlayingService? = null

        fun update(c: Context) {
            val running = instance
            if (running != null) running.publish()
            else if (PlaybackService.playing) runCatching {
                c.startForegroundService(Intent(c, NowPlayingService::class.java))
            }
        }
    }

    private lateinit var session: MediaSession

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("now", "Lecture en cours", NotificationManager.IMPORTANCE_LOW))
        session = MediaSession(this, "Sillon")
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() = SpotifyPlayer.withRemote(applicationContext) { it.playerApi.resume() }
            override fun onPause() = SpotifyPlayer.withRemote(applicationContext) { it.playerApi.pause() }
            override fun onSkipToNext() = send(PlaybackService.NEXT)
            override fun onSkipToPrevious() = send(PlaybackService.PREVIOUS)
            override fun onSeekTo(pos: Long) =
                SpotifyPlayer.withRemote(applicationContext) { it.playerApi.seekTo(pos) }
        })
        session.isActive = true
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        publish()
        intent?.action?.let { send(it) }
        return START_NOT_STICKY
    }

    private fun send(action: String) = SpotifyPlayer.control(applicationContext, action)

    private fun publish() {
        val track = SpotifyPlayer.state?.track
        val playing = PlaybackService.playing
        val title = track?.name ?: "Sillon"
        val artist = track?.artist?.name ?: ""
        session.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, track?.duration ?: 0L)
            .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, SpotifyPlayer.art)
            .build())
        session.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or
                PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO)
            .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                SpotifyPlayer.position(), if (playing) 1f else 0f)
            .build())

        fun action(icon: Int, label: String, name: String) = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, icon), label,
            PendingIntent.getService(this, name.hashCode(),
                Intent(this, NowPlayingService::class.java).setAction(name),
                PendingIntent.FLAG_IMMUTABLE)).build()

        val notification = Notification.Builder(this, "now")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title).setContentText(artist)
            .setLargeIcon(SpotifyPlayer.art)
            .setContentIntent(PendingIntent.getActivity(this, 0,
                Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .addAction(action(android.R.drawable.ic_media_previous, "Précédent", PlaybackService.PREVIOUS))
            .addAction(action(if (playing) android.R.drawable.ic_media_pause
                else android.R.drawable.ic_media_play, "Lecture/Pause", PlaybackService.TOGGLE))
            .addAction(action(android.R.drawable.ic_media_next, "Suivant", PlaybackService.NEXT))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken)
                .setShowActionsInCompactView(0, 1, 2))
            .build()
        if (Build.VERSION.SDK_INT >= 29)
            startForeground(2, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        else startForeground(2, notification)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!PlaybackService.playing) stopSelf()
    }

    override fun onDestroy() {
        instance = null
        session.release()
        super.onDestroy()
    }
}

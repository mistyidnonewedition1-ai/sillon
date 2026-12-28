package app.localtune

import android.app.*
import android.content.*
import android.media.*
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.IBinder
import android.os.PowerManager
import android.widget.Toast

/** Lit les titres Audius : ici, Sillon produit lui-même le son. */
class AudiusService : Service() {
    companion object {
        var queue: List<AudiusTrack> = emptyList()
        var index = 0
        var playing = false
            private set
        var onChange: (() -> Unit)? = null
        val current get() = queue.getOrNull(index)

        fun send(c: Context, action: String) {
            c.startForegroundService(Intent(c, AudiusService::class.java).setAction(action))
        }
    }

    private var player: MediaPlayer? = null
    private var ready = false
    private var wanted = false
    private lateinit var session: MediaSession
    private lateinit var audio: AudioManager
    private lateinit var focus: AudioFocusRequest
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = pause()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("audius", "Audius", NotificationManager.IMPORTANCE_LOW))
        audio = getSystemService(AudioManager::class.java)
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setOnAudioFocusChangeListener { if (it < 0) pause() }.build()
        session = MediaSession(this, "SillonAudius")
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() = resume()
            override fun onPause() = pause()
            override fun onSkipToNext() = move(1)
            override fun onSkipToPrevious() = move(-1)
        })
        session.isActive = true
        registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        publish()
        when (intent?.action) {
            "load" -> load()
            "toggle" -> if (wanted) pause() else resume()
            "next" -> move(1)
            "previous" -> move(-1)
            "stop" -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun load() {
        val track = current ?: return stopSelf()
        player?.release()
        ready = false
        wanted = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        player = MediaPlayer().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
            setOnPreparedListener {
                ready = true
                Eq.use(applicationContext, it.audioSessionId)
                if (wanted) it.start()
                publish()
            }
            setOnCompletionListener { if (index < queue.lastIndex) move(1) else pause() }
            setOnErrorListener { _, _, _ ->
                wanted = false
                ready = false
                Toast.makeText(applicationContext, "Lecture Audius impossible", Toast.LENGTH_LONG).show()
                publish()
                true
            }
            setDataSource(Audius.stream(track.id))
            prepareAsync()
        }
        publish()
    }

    private fun move(step: Int) {
        if (queue.isEmpty()) return
        index = (index + step + queue.size) % queue.size
        load()
    }

    private fun resume() {
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        wanted = true
        if (ready) player?.start() else load()
        publish()
    }

    private fun pause() {
        wanted = false
        if (ready) player?.pause()
        publish()
    }

    private fun publish() {
        playing = wanted
        val track = current
        session.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, track?.title ?: "Sillon")
            .putString(MediaMetadata.METADATA_KEY_ARTIST, track?.artist ?: "")
            .putLong(MediaMetadata.METADATA_KEY_DURATION, (track?.seconds ?: 0) * 1000L).build())
        session.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or
                PlaybackState.ACTION_SKIP_TO_PREVIOUS)
            .setState(if (wanted) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                if (ready) player?.currentPosition?.toLong() ?: 0L else 0L, 1f).build())
        fun action(icon: Int, label: String, name: String) = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, icon), label,
            PendingIntent.getService(this, name.hashCode(),
                Intent(this, AudiusService::class.java).setAction(name),
                PendingIntent.FLAG_IMMUTABLE)).build()
        startForeground(3, Notification.Builder(this, "audius")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(track?.title ?: "Sillon").setContentText(track?.artist ?: "")
            .setContentIntent(PendingIntent.getActivity(this, 0,
                Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .addAction(action(android.R.drawable.ic_media_previous, "Précédent", "previous"))
            .addAction(action(if (wanted) android.R.drawable.ic_media_pause
                else android.R.drawable.ic_media_play, "Lecture/Pause", "toggle"))
            .addAction(action(android.R.drawable.ic_media_next, "Suivant", "next"))
            .addAction(action(android.R.drawable.ic_menu_close_clear_cancel, "Arrêter", "stop"))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken)
                .setShowActionsInCompactView(0, 1, 2))
            .build())
        onChange?.invoke()
    }

    override fun onDestroy() {
        playing = false
        player?.release()
        audio.abandonAudioFocusRequest(focus)
        unregisterReceiver(noisy)
        session.release()
        onChange?.invoke()
        super.onDestroy()
    }
}

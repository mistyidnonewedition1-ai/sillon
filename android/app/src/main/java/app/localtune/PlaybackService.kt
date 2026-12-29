package app.localtune

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.media.*
import android.media.session.MediaSession
import android.media.session.PlaybackState as SessionState
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import uniffi.musiccore.PlaybackState
import uniffi.musiccore.Player

class PlaybackService : Service() {
    companion object {
        const val PLAY_QUEUE = "play_queue"
        const val TOGGLE = "toggle"
        const val NEXT = "next"
        const val STOP = "stop"; @Volatile var local = false; const val PREVIOUS = "previous"; @Volatile var playing = false; var now = ""; var onChange: (() -> Unit)? = null
    }

    private lateinit var player: Player
    private lateinit var session: MediaSession
    private lateinit var audio: AudioManager
    private lateinit var wakeLock: PowerManager.WakeLock
    private val handler = Handler(Looper.getMainLooper())
    private var queue = longArrayOf()
    private var paths = arrayOf<String>() // fichiers téléchargés (Navidrome)
    private var titles = arrayOf<String>()
    private var artists = arrayOf<String>()
    private var index = 0
    private var title = "LocalTune"
    private var artist = ""
    private var resumeOnFocus = false

    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        .setOnAudioFocusChangeListener { change ->
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> pause()
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    val wasPlaying = player.state() == PlaybackState.PLAYING
                    pause()
                    resumeOnFocus = wasPlaying
                }
                AudioManager.AUDIOFOCUS_GAIN -> if (resumeOnFocus) resume()
            }
        }.build()

    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = pause()
    }

    private val ticker = object : Runnable {
        override fun run() {
            when (player.state()) {
                PlaybackState.FINISHED -> next()
                PlaybackState.ERROR -> pause()
                else -> {}
            }
            handler.postDelayed(this, 500)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        NativeInit.init(applicationContext)
        player = Player()
        audio = getSystemService(AudioManager::class.java)
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "localtune:playback")
        wakeLock.setReferenceCounted(false)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("playback", "Lecture", NotificationManager.IMPORTANCE_LOW))
        session = MediaSession(this, "LocalTune")
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() = resume()
            override fun onPause() = pause()
            override fun onSkipToNext() = next(); override fun onSkipToPrevious() = previous()
            override fun onStop() = shutdown()
        })
        session.isActive = true
        registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        handler.post(ticker)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            PLAY_QUEUE -> {
                local = true
                paths = intent.getStringArrayExtra("paths") ?: arrayOf()
                titles = intent.getStringArrayExtra("titles") ?: arrayOf()
                artists = intent.getStringArrayExtra("artists") ?: arrayOf()
                queue = if (paths.isEmpty()) intent.getLongArrayExtra("ids") ?: longArrayOf()
                    else LongArray(paths.size)
                Eq.push(this)
                index = 0
                publish(true) // startForeground AVANT de demander le focus
                playCurrent()
            }
            TOGGLE -> if (player.state() == PlaybackState.PLAYING) pause() else resume()
            NEXT -> next(); PREVIOUS -> previous()
            else -> shutdown()
        }
        return START_NOT_STICKY // la file n'est pas persistée dans ce MVP
    }

    private fun playCurrent() {
        if (index !in queue.indices) return shutdown()
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return publish(false)
        if (paths.isNotEmpty()) {
            runCatching {
                title = titles.getOrElse(index) { "" }
                artist = artists.getOrElse(index) { "" }
                val file = ParcelFileDescriptor.open(java.io.File(paths[index]), ParcelFileDescriptor.MODE_READ_ONLY)
                player.loadFd(file.detachFd(), "")
                wakeLock.acquire(3 * 60 * 60 * 1000L)
                publish(true)
                History.record(applicationContext, title, artist)
            }.onFailure { next() }
            return
        }
        runCatching {
            val uri: Uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, queue[index])
            var extension = ""
            contentResolver.query(uri, arrayOf("_display_name", "title", "artist"), null, null, null)?.use {
                if (it.moveToFirst()) {
                    extension = it.getString(0).orEmpty().substringAfterLast('.', "").lowercase()
                    title = it.getString(1).orEmpty()
                    artist = it.getString(2).orEmpty()
                }
            }
            player.loadFd(contentResolver.openFileDescriptor(uri, "r")!!.detachFd(), extension)
            wakeLock.acquire(3 * 60 * 60 * 1000L)
            publish(true)
            History.record(applicationContext, title, artist)
        }.onFailure { next() }
    }

    private fun next() { index++; playCurrent() }; private fun previous() { if (index > 0) index--; playCurrent() }

    private fun pause() {
        resumeOnFocus = false
        player.pause()
        if (wakeLock.isHeld) wakeLock.release()
        publish(false)
    }

    private fun resume() {
        val state = player.state()
        // Après une erreur de sortie (casque débranché), on recharge le titre.
        if (state == PlaybackState.ERROR || state == PlaybackState.IDLE) return playCurrent()
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        resumeOnFocus = false
        player.play()
        wakeLock.acquire(3 * 60 * 60 * 1000L)
        publish(true)
    }

    private fun publish(playing: Boolean) { Companion.playing = playing; now = "$title - $artist"; onChange?.invoke()
        session.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, artist).build())
        session.setPlaybackState(SessionState.Builder()
            .setActions(SessionState.ACTION_PLAY or SessionState.ACTION_PAUSE or
                SessionState.ACTION_PLAY_PAUSE or SessionState.ACTION_SKIP_TO_NEXT or SessionState.ACTION_SKIP_TO_PREVIOUS or SessionState.ACTION_STOP)
            .setState(if (playing) SessionState.STATE_PLAYING else SessionState.STATE_PAUSED,
                player.positionMs().toLong(), if (playing) 1f else 0f).build())

        fun action(icon: Int, label: String, name: String) = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, icon), label,
            PendingIntent.getService(this, name.hashCode(),
                Intent(this, PlaybackService::class.java).setAction(name),
                PendingIntent.FLAG_IMMUTABLE)).build()

        val notification = Notification.Builder(this, "playback")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title).setContentText(artist)
            .addAction(action(if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play, "Lecture/Pause", TOGGLE))
            .addAction(action(android.R.drawable.ic_media_next, "Suivant", NEXT))
            .addAction(action(android.R.drawable.ic_menu_close_clear_cancel, "Arrêter", STOP))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1))
            .build()
        if (Build.VERSION.SDK_INT >= 29)
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        else startForeground(1, notification)
    }

    private fun shutdown() { local = false; playing = false; now = ""; onChange?.invoke()
        player.stop()
        audio.abandonAudioFocusRequest(focus)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (player.state() != PlaybackState.PLAYING) shutdown()
    }

    override fun onDestroy() {
        local = false
        handler.removeCallbacks(ticker)
        unregisterReceiver(noisy)
        player.stop()
        player.close()
        audio.abandonAudioFocusRequest(focus)
        if (wakeLock.isHeld) wakeLock.release()
        session.release()
        super.onDestroy()
    }
}

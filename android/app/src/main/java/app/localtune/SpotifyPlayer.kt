package app.localtune

import android.content.Context
import android.widget.Toast
import com.spotify.android.appremote.api.ConnectionParams
import com.spotify.android.appremote.api.Connector
import com.spotify.android.appremote.api.SpotifyAppRemote
import com.spotify.protocol.types.PlayerState
import android.os.SystemClock
import org.json.JSONObject
import uniffi.musiccore.Playlist
import java.io.File

object SpotifyPlayer {
    private var remote: SpotifyAppRemote? = null

    var state: PlayerState? = null
        private set
    private var receivedAt = 0L
    var onState: (() -> Unit)? = null

    /** Pochette du titre en cours. */
    var art: android.graphics.Bitmap? = null
        private set
    private var artUri = ""

    /** Position estimée entre deux notifications de Spotify. */
    fun position(): Long {
        val s = state ?: return 0
        val elapsed = if (s.isPaused) 0L else SystemClock.elapsedRealtime() - receivedAt
        return (s.playbackPosition + elapsed).coerceAtMost(s.track?.duration ?: 0L)
    }

    fun withRemote(c: Context, action: (SpotifyAppRemote) -> Unit) = connected(c, action)

    private fun toast(c: Context, s: String) = Toast.makeText(c, s, Toast.LENGTH_LONG).show()

    private fun connected(c: Context, action: (SpotifyAppRemote) -> Unit) {
        remote?.takeIf { it.isConnected }?.let { action(it); return }
        val params = ConnectionParams.Builder(SpotifySync.clientId(c))
            .setRedirectUri("localtune://callback").showAuthView(true).build()
        SpotifyAppRemote.connect(c, params, object : Connector.ConnectionListener {
            override fun onConnected(r: SpotifyAppRemote) {
                remote = r
                r.playerApi.subscribeToPlayerState().setEventCallback { state ->
                    // Spotify en pause ne doit pas écraser la lecture locale.
                    if (PlaybackService.local) {
                        if (state.isPaused) return@setEventCallback
                        PlaybackService.local = false
                    }
                    this@SpotifyPlayer.state = state
                    receivedAt = SystemClock.elapsedRealtime()
                    onState?.invoke()
                    PlaybackService.playing = !state.isPaused
                    PlaybackService.now = state.track?.let { "${it.name} - ${it.artist.name}" } ?: ""
                    PlaybackService.onChange?.invoke()
                    val app = c.applicationContext
                    NowPlayingService.update(app)
                    DiscordPresence.update(app)
                    PlayerWidget.update(app)
                    val track = state.track
                    if (track != null && track.uri != artUri) {
                        artUri = track.uri
                        History.record(app, track.name, track.artist.name)
                        val id = track.imageUri.raw.orEmpty().substringAfter("spotify:image:", "")
                        History.card(app, track.name, track.artist.name, track.uri,
                            if (id.isEmpty()) "" else "https://i.scdn.co/image/$id")
                        art = null
                        r.imagesApi.getImage(track.imageUri).setResultCallback { image ->
                            if (artUri == track.uri) {
                                art = image
                                Aurora.tintFrom(image)
                                NowPlayingService.update(app)
                                PlayerWidget.update(app)
                            }
                        }
                    }
                }
                action(r)
            }
            override fun onFailure(error: Throwable) = toast(c, "Spotify : ${error.message}")
        })
    }

    private fun key(title: String, artist: String) = title + "|" + artist.substringBefore(",")

    /** Retrouve dans la copie locale la playlist et le titre choisis. */
    private fun find(c: Context, playlist: Playlist, index: Int): Pair<JSONObject, JSONObject>? {
        val wanted = playlist.tracks[index].let { key(it.title, it.artist) }
        val file = File(c.filesDir, SpotifySync.FILE)
        if (!file.exists()) return null
        val all = JSONObject(file.readText()).getJSONArray("playlists")
        for (p in 0 until all.length()) {
            val list = all.getJSONObject(p)
            if (list.optString("name") != playlist.name) continue
            val items = list.getJSONArray("items")
            for (i in 0 until items.length()) {
                val item = items.getJSONObject(i)
                val t = item.getJSONObject("track")
                if (key(t.optString("trackName"), t.optString("artistName")) == wanted) return list to item
            }
        }
        return null
    }

    fun play(c: Context, playlist: Playlist, index: Int) {
        val (list, item) = find(c, playlist, index)
            ?: return toast(c, "Titre introuvable, synchronisez Spotify")
        val context = list.optString("uri")
        val uri = item.optString("uri")
        if (context.isEmpty() || uri.isEmpty()) return toast(c, "Resynchronisez Spotify une fois")
        connected(c) {
            if (context == SpotifySync.LIKED) it.playerApi.play(uri)
            else it.playerApi.skipToIndex(context, item.optInt("pos"))
        }
    }

    fun queue(c: Context, playlist: Playlist, index: Int) {
        val uri = find(c, playlist, index)?.second?.optString("uri").orEmpty()
        if (uri.isEmpty()) return toast(c, "Resynchronisez Spotify une fois")
        connected(c) { remote ->
            remote.playerApi.queue(uri)
                .setResultCallback { toast(c, "Ajouté à la file d'attente") }
                .setErrorCallback { error -> toast(c, "Spotify : ${error.message}") }
        }
    }

    fun playUri(c: Context, uri: String) = connected(c) { it.playerApi.play(uri) }

    fun queueUri(c: Context, uri: String) = connected(c) { remote ->
        remote.playerApi.queue(uri)
            .setResultCallback { toast(c, "Ajouté à la file d'attente") }
            .setErrorCallback { error -> toast(c, "Spotify : ${error.message}") }
    }

    fun control(c: Context, action: String) {
        // Lecture locale en cours : les boutons pilotent Sillon, pas Spotify.
        if (PlaybackService.local) {
            c.startService(android.content.Intent(c, PlaybackService::class.java).setAction(action))
            return
        }
        connected(c) {
        when (action) {
            PlaybackService.NEXT -> it.playerApi.skipNext()
            PlaybackService.PREVIOUS -> it.playerApi.skipPrevious()
            else -> if (PlaybackService.playing) it.playerApi.pause() else it.playerApi.resume()
        }
        }
    }
}
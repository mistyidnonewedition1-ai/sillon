package app.localtune

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.discord.socialsdk.DiscordSocialSdkInit

/** Affiche le titre en cours dans le statut Discord (application Discord installée et connectée). */
object DiscordPresence {
    private const val APP_ID = 1586835765877284947L
    private var ready = false
    private var last = ""
    var status = "Non démarré"
        private set
    private val handler = Handler(Looper.getMainLooper())

    private val poll = object : Runnable {
        override fun run() {
            status = String(nativePoll())
            handler.postDelayed(this, 250)
        }
    }

    private external fun nativeInit(id: Long)
    private external fun nativeUpdate(title: ByteArray, artist: ByteArray, image: ByteArray,
                                      start: Long, end: Long)
    private external fun nativeClear()
    private external fun nativePoll(): ByteArray

    fun enabled(c: Context) = c.getSharedPreferences("ui", Context.MODE_PRIVATE)
        .getBoolean("discord", true)

    fun init(activity: Activity) {
        runCatching {
            DiscordSocialSdkInit.setEngineActivity(activity)
            if (ready) return
            System.loadLibrary("discord_bridge")
            nativeInit(APP_ID)
            ready = true
            handler.post(poll)
        }.onFailure {
            Log.e("Sillon", "Discord", it)
            status = "Indisponible : ${it.javaClass.simpleName} ${it.message}"
        }
    }

    private fun field(value: String) = value.take(120).padEnd(2).toByteArray()

    fun update(c: Context) {
        if (!ready) return
        val state = SpotifyPlayer.state
        val track = state?.track
        if (!enabled(c) || track == null || state.isPaused) {
            if (last.isNotEmpty()) nativeClear()
            last = ""
            return
        }
        val start = System.currentTimeMillis() - SpotifyPlayer.position()
        // N'envoie que les vrais changements : Discord limite la fréquence.
        val key = "${track.uri}|${start / 5000}"
        if (key == last) return
        last = key
        val id = track.imageUri.raw.orEmpty().substringAfter("spotify:image:", "")
        val image = if (id.isEmpty()) "" else "https://i.scdn.co/image/$id"
        nativeUpdate(field(track.name), field(track.artist.name), image.toByteArray(),
            start, start + track.duration)
    }
}

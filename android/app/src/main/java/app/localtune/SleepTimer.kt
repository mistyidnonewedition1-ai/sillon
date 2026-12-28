package app.localtune

import android.app.AlertDialog
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast

/** Met Spotify en pause après un délai. */
object SleepTimer {
    private val handler = Handler(Looper.getMainLooper())
    private var end = 0L

    fun label(): String {
        val left = end - SystemClock.elapsedRealtime()
        return if (left > 0) "Minuterie : ${(left + 59_999) / 60_000} min" else "Minuterie de sommeil"
    }

    fun choose(context: Context, changed: () -> Unit = {}) {
        val minutes = intArrayOf(0, 5, 15, 30, 45, 60)
        val names = minutes.map { if (it == 0) "Désactivée" else "$it minutes" }.toTypedArray()
        AlertDialog.Builder(context).setTitle("Arrêter la musique dans…")
            .setItems(names) { _, i ->
                start(context.applicationContext, minutes[i])
                changed()
            }.show()
    }

    private fun start(app: Context, minutes: Int) {
        handler.removeCallbacksAndMessages(null)
        end = 0L
        if (minutes == 0) return
        val delay = minutes * 60_000L
        end = SystemClock.elapsedRealtime() + delay
        handler.postDelayed({
            end = 0L
            SpotifyPlayer.withRemote(app) { it.playerApi.pause() }
            Toast.makeText(app, "Minuterie terminée", Toast.LENGTH_SHORT).show()
        }, delay)
    }
}

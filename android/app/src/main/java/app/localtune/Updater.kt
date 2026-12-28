package app.localtune

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** Compare la version installée à la dernière Release publique. */
object Updater {
    private const val REPO = "mistyidnonewedition1-ai/sillon-releases"

    /** manual : lancé par le bouton, on affiche alors aussi les échecs. */
    fun check(activity: Activity, manual: Boolean = false) {
        fun tell(message: String) {
            if (manual) activity.runOnUiThread {
                Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
            }
        }
        thread {
            runCatching {
                val http = URL("https://api.github.com/repos/$REPO/releases/latest")
                    .openConnection() as HttpURLConnection
                http.connectTimeout = 10_000
                http.readTimeout = 10_000
                val release = JSONObject(http.inputStream.bufferedReader().use { it.readText() })
                val latest = release.getString("tag_name").removePrefix("v")
                val installed = activity.packageManager
                    .getPackageInfo(activity.packageName, 0).versionName ?: return@thread
                if (!newer(latest, installed)) {
                    tell("Sillon $installed est à jour")
                    return@thread
                }
                val page = release.getString("html_url")
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    AlertDialog.Builder(activity)
                        .setTitle("Sillon $latest est disponible")
                        .setMessage("Téléchargez l'APK puis ouvrez-le pour mettre à jour.")
                        .setPositiveButton("Télécharger") { _, _ ->
                            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page)))
                        }
                        .setNegativeButton("Plus tard", null)
                        .show()
                }
            }.onFailure { tell("Vérification impossible : ${it.message}") }
        }
    }

    private fun newer(a: String, b: String): Boolean {
        val x = a.split(".").map { it.toIntOrNull() ?: 0 }
        val y = b.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val diff = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (diff != 0) return diff > 0
        }
        return false
    }
}

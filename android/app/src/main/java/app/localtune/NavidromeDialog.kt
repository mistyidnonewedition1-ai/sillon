package app.localtune

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import uniffi.musiccore.MusicLibrary
import uniffi.musiccore.NavidromeClient
import uniffi.musiccore.Playlist
import uniffi.musiccore.TrackRef
import uniffi.musiccore.importPlaylists
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** Réglages Navidrome, import par lien et lecture des playlists importées. */
class NavidromeDialog(context: Context) :
    Dialog(context, android.R.style.Theme_DeviceDefault_NoActionBar) {

    private val prefs = context.getSharedPreferences("navidrome", Context.MODE_PRIVATE)
    private val library by lazy { MusicLibrary.open(File(context.filesDir, "library.db").path) }
    private lateinit var page: LinearLayout
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 40, 40, 80)
        }
        setContentView(ScrollView(context).apply {
            fitsSystemWindows = true
            setBackgroundColor(Color.parseColor("#1D0F47"))
            addView(page)
        })
        window?.setLayout(-1, -1)
        home()
    }

    private fun home() {
        page.removeAllViews()
        line("‹  Navidrome", 22f) { dismiss() }
        val url = field("URL Navidrome (http://192.168.1.10:4533)", prefs.getString("url", "")!!)
        val key = field("Clé API", TokenStore.load(context, "nd_key").orEmpty(), true)
        val user = field("Ou utilisateur", prefs.getString("user", "")!!)
        val password = field("Mot de passe", TokenStore.load(context, "nd_password").orEmpty(), true)
        val service = field("URL du service d'import (https://…)", prefs.getString("import", "")!!)
        fun save() {
            prefs.edit().putString("url", url.text.toString().trim())
                .putString("user", user.text.toString().trim())
                .putString("import", service.text.toString().trim().trimEnd('/')).apply()
            TokenStore.save(context, key.text.toString().trim(), "nd_key")
            TokenStore.save(context, password.text.toString(), "nd_password")
        }
        line("Enregistrer et tester la connexion", 17f) {
            save()
            work("Connexion…", { client().ping() }) { toast("Navidrome répond") }
        }
        val link = field("Lien d'une playlist Spotify", "")
        line("Importer la playlist", 17f) {
            save()
            val address = link.text.toString().trim()
            work("Import…", { importLink(address) }) { home() }
        }
        line("Égaliseur", 17f) { showEqualizer(context) }
        work(null, { library.playlists() }) { found ->
            found.forEach { p -> line("${p.name} (${p.tracks.size})", 18f) { tracks(p) } }
        }
    }

    private fun tracks(playlist: Playlist) {
        page.removeAllViews()
        line("‹  ${playlist.name}", 20f) { home() }
        playlist.tracks.forEach { track ->
            line("${track.title}\n${track.artist}", 15f) { play(track) }
        }
    }

    private fun client() = NavidromeClient(
        prefs.getString("url", "")!!, TokenStore.load(context, "nd_key").orEmpty(),
        prefs.getString("user", "")!!, TokenStore.load(context, "nd_password").orEmpty())

    private fun importLink(link: String) {
        val service = prefs.getString("import", "")!!
        check(service.startsWith("https://")) { "Le service d'import doit être en https" }
        val token = SpotifySync.accessToken(context)
        val http = URL("$service/api/import-playlist").openConnection() as HttpURLConnection
        try {
            http.connectTimeout = 15_000
            http.readTimeout = 70_000
            http.doOutput = true
            http.setRequestProperty("Content-Type", "application/json")
            http.setRequestProperty("Authorization", "Bearer $token")
            http.outputStream.use { it.write(JSONObject().put("url", link).toString().toByteArray()) }
            val ok = http.responseCode == 200
            val text = (if (ok) http.inputStream else http.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (!ok) error(runCatching { JSONObject(text).getString("message") }
                .getOrDefault("Import : HTTP ${http.responseCode}"))
            val wrapped = JSONObject().put("playlists", JSONArray().put(JSONObject(text)))
            library.savePlaylist(importPlaylists(wrapped.toString()).first())
        } finally {
            http.disconnect()
        }
    }

    private fun play(track: TrackRef) {
        work("Recherche et téléchargement…", {
            val navi = client()
            val id = navi.resolve(library, track) ?: error("Titre absent de Navidrome")
            val file = File(context.cacheDir, "nav-" + id.hashCode())
            if (!file.exists()) navi.download(id, file.path)
            file.path
        }) { path ->
            context.stopService(Intent(context, NowPlayingService::class.java))
            PlaybackService.local = true
            context.startForegroundService(Intent(context, PlaybackService::class.java)
                .setAction(PlaybackService.PLAY_QUEUE)
                .putExtra("paths", arrayOf(path))
                .putExtra("titles", arrayOf(track.title))
                .putExtra("artists", arrayOf(track.artist)))
        }
    }

    /** Une seule tâche à la fois, hors du thread principal. */
    private fun <T> work(message: String?, task: () -> T, done: (T) -> Unit) {
        if (message != null) {
            if (busy) return toast("Patientez…")
            busy = true
            toast(message)
        }
        thread {
            val result = runCatching(task)
            page.post {
                if (message != null) busy = false
                result.onSuccess(done).onFailure { toast(it.message ?: "Erreur") }
            }
        }
    }

    private fun toast(s: String) = Toast.makeText(context, s, Toast.LENGTH_LONG).show()

    private fun line(value: String, size: Float, action: () -> Unit) {
        page.addView(TextView(context).apply {
            text = value
            textSize = size
            setTextColor(Color.WHITE)
            setPadding(0, 28, 0, 28)
            setOnClickListener { action() }
        })
    }

    private fun field(name: String, value: String, secret: Boolean = false) = EditText(context).apply {
        hint = name
        setText(value)
        setTextColor(Color.WHITE)
        setHintTextColor(Color.LTGRAY)
        inputType = InputType.TYPE_CLASS_TEXT or
            if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_VARIATION_URI
        page.addView(this)
    }
}

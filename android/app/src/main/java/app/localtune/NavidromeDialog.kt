package app.localtune

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.net.Uri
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

/** Profils de serveur (Navidrome ou externe), import par lien et lecture des playlists importées. */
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

    private val external get() = prefs.getString("active_backend", "navidrome") == "external_server"

    private fun home() {
        page.removeAllViews()
        line("‹  Serveur musical", 22f) { dismiss() }
        // Enregistre les champs affichés seulement : l'autre profil reste intact.
        var save: () -> Unit = {}
        fun choice(name: String, id: String) {
            val selected = (id == "external_server") == external
            line((if (selected) "●  " else "○  ") + name, 17f) {
                if (!selected) {
                    save()
                    prefs.edit().putString("active_backend", id).apply()
                    home()
                }
            }
        }
        choice("Navidrome", "navidrome")
        choice("Serveur externe", "external_server")
        save = if (external) externalProfile() else navidromeProfile()
    }

    private fun externalProfile(): () -> Unit {
        val url = labeled("URL du serveur externe (https://…)", prefs.getString("ext_url", "")!!)
        val user = labeled("Utilisateur", prefs.getString("ext_user", "")!!)
        val password = labeled("Mot de passe", TokenStore.load(context, "ext_password").orEmpty(), true)
        val save = {
            prefs.edit().putString("ext_url", url.text.toString().trim().trimEnd('/'))
                .putString("ext_user", user.text.toString().trim()).apply()
            TokenStore.save(context, password.text.toString(), "ext_password")
        }
        line("Enregistrer", 17f) {
            save()
            toast("Profil enregistré")
        }
        // Simple ouverture dans le navigateur : aucun appel /rest/*.
        line("Ouvrir l'interface web", 17f) {
            save()
            val address = Uri.parse(prefs.getString("ext_url", "")!!)
            if (address.scheme != "https" || address.host.isNullOrEmpty()) {
                toast("Saisissez une adresse https (cookies sécurisés)")
            } else {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, address)) }
                    .onFailure { toast("Aucun navigateur disponible") }
            }
        }
        return save
    }

    private fun navidromeProfile(): () -> Unit {
        val url = labeled("URL Navidrome", prefs.getString("url", "")!!)
        val key = labeled("Clé API (prioritaire)", TokenStore.load(context, "nd_key").orEmpty(), true)
        val user = labeled("Utilisateur (sans clé API)", prefs.getString("user", "")!!)
        val password = labeled("Mot de passe (sans clé API)", TokenStore.load(context, "nd_password").orEmpty(), true)
        val service = labeled("URL du service d'import", prefs.getString("import", "")!!)
        val save = {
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
        val link = labeled("Lien d'une playlist Spotify", "")
        line("Importer la playlist", 17f) {
            save()
            val address = link.text.toString().trim()
            work("Import…", { importLink(address) }) { home() }
        }
        line("Égaliseur", 17f) { showEqualizer(context) }
        work(null, { library.playlists() }) { found ->
            if (!external) found.forEach { p -> line("${p.name} (${p.tracks.size})", 18f) { tracks(p) } }
        }
        return save
    }

    private fun labeled(name: String, value: String, secret: Boolean = false): EditText {
        page.addView(TextView(context).apply {
            text = name
            textSize = 13f
            setTextColor(Color.parseColor("#D2BFE6"))
            setPadding(0, 24, 0, 0)
        })
        return field(value, secret)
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

    private fun field(value: String, secret: Boolean) = EditText(context).apply {
        setText(value)
        setTextColor(Color.WHITE)
        inputType = InputType.TYPE_CLASS_TEXT or
            if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_VARIATION_URI
        page.addView(this)
    }
}

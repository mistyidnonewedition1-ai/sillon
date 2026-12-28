package app.localtune

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom

/** OAuth PKCE (sans secret) puis copie locale des playlists. */
object SpotifySync {
    private const val REDIRECT = "localtune://callback"
    const val FILE = "spotify.json"
    const val LIKED = "liked"

    private fun prefs(c: Context) = c.getSharedPreferences("spotify", Context.MODE_PRIVATE)
    fun clientId(c: Context) = prefs(c).getString("client_id", null)?.takeIf { it.isNotBlank() }
        ?: "0e60b0a482734584aa8f163310063f27"
    fun saveClientId(c: Context, id: String) = prefs(c).edit().putString("client_id", id).apply()

    private fun b64(bytes: ByteArray) =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)

    private fun random() = b64(ByteArray(48).also { SecureRandom().nextBytes(it) })

    fun login(c: Context) {
        val verifier = random()
        val state = random()
        prefs(c).edit().putString("verifier", verifier).putString("state", state).apply()
        val url = Uri.parse("https://accounts.spotify.com/authorize").buildUpon()
            .appendQueryParameter("client_id", clientId(c))
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", REDIRECT)
            .appendQueryParameter("scope", "playlist-read-private playlist-read-collaborative user-library-read app-remote-control")
            .appendQueryParameter("state", state)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("code_challenge",
                b64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray())))
            .build()
        c.startActivity(Intent(Intent.ACTION_VIEW, url))
    }

    /** Lie le compte, sans rien synchroniser. À appeler hors du thread principal. */
    fun finish(c: Context, redirect: Uri): String {
        val p = prefs(c)
        val verifier = p.getString("verifier", null)
        check(verifier != null && redirect.getQueryParameter("state") == p.getString("state", null)) {
            "Connexion expirée, recommencez"
        }
        p.edit().remove("verifier").remove("state").apply()
        val code = redirect.getQueryParameter("code")
            ?: error("Spotify : ${redirect.getQueryParameter("error")}")
        val form = Uri.Builder()
            .appendQueryParameter("grant_type", "authorization_code")
            .appendQueryParameter("client_id", clientId(c))
            .appendQueryParameter("code", code)
            .appendQueryParameter("redirect_uri", REDIRECT)
            .appendQueryParameter("code_verifier", verifier)
            .build().encodedQuery!!
        val token = keep(c, request("https://accounts.spotify.com/api/token", null, form))
        p.edit().remove("account").apply()
        return "Compte lié : " + fetchAccount(c, token)
    }

    private fun fetchAccount(c: Context, token: String): String {
        val name = try {
            request("https://api.spotify.com/v1/me", token).optString("display_name")
        } catch (e: HttpError) {
            if (e.code == 403) error("Compte non autorisé : ajoutez-le dans User Management")
            ""
        }
        if (name.isNotEmpty()) prefs(c).edit().putString("account", name).apply()
        return name.ifEmpty { "Spotify" }
    }

    fun linked(c: Context) = TokenStore.load(c) != null

    fun account(c: Context) = prefs(c).getString("account", null) ?: "Spotify"

    fun unlink(c: Context) {
        access = ""
        expiresAt = 0L
        c.getSharedPreferences("token", Context.MODE_PRIVATE).edit().clear().apply()
        prefs(c).edit().remove("account").apply()
        pageDir(c).deleteRecursively()
    }

    /** Copie les playlists du compte lié. À appeler hors du thread principal. */
    fun sync(c: Context): String {
        val token = accessToken(c)
        if (!prefs(c).contains("account")) fetchAccount(c, token)

        val playlists = JSONArray()
        var skipped = 0
        val liked = JSONArray()
        pages(c, "https://api.spotify.com/v1/me/tracks?limit=50", token) { row ->
            val t = row.optJSONObject("track") ?: row.optJSONObject("item")
            if (t != null && t.optString("type", "track") == "track") liked.put(
                convert(t).put("uri", t.optString("uri"))
                    .put("image", image(t.optJSONObject("album")?.optJSONArray("images"), 1)))
        }
        if (liked.length() > 0) playlists.put(
            JSONObject().put("uri", LIKED).put("name", "Titres likés").put("items", liked))
        pages(c, "https://api.spotify.com/v1/me/playlists?limit=50", token) { playlist ->
            var position = 0; val tracks = JSONArray()
            try {
                pages(c, "https://api.spotify.com/v1/playlists/${playlist.getString("id")}/items?limit=50", token) { row ->
                    val pos = position++; val t = row.optJSONObject("item") ?: row.optJSONObject("track")
                    if (t != null && t.optString("type", "track") == "track") tracks.put(convert(t).put("uri", t.optString("uri")).put("pos", pos).put("image", image(t.optJSONObject("album")?.optJSONArray("images"), 1)))
                }
            } catch (e: HttpError) {
                if (e.code != 403 && e.code != 404) throw e
                skipped++
                return@pages
            }
            if (tracks.length() > 0)
                playlists.put(JSONObject().put("uri", playlist.optString("uri")).put("name", playlist.optString("name")).put("image", image(playlist.optJSONArray("images"), 0)).put("items", tracks))
        }
        check(playlists.length() > 0) { "Aucune playlist lisible ($skipped refusées)" }

        // Écriture atomique : l'ancienne copie survit à un échec.
        val tmp = File(c.filesDir, "$FILE.tmp")
        tmp.writeText(JSONObject().put("playlists", playlists).toString())
        check(tmp.renameTo(File(c.filesDir, FILE))) { "Enregistrement impossible" }
        pageDir(c).deleteRecursively()
        return "${playlists.length()} playlists enregistrées, $skipped ignorées"
    }

    private var access = ""
    private var expiresAt = 0L

    private fun keep(c: Context, reply: JSONObject): String {
        access = reply.getString("access_token")
        expiresAt = System.currentTimeMillis() + (reply.optLong("expires_in", 3600) - 60) * 1000
        reply.optString("refresh_token").takeIf { it.isNotEmpty() }?.let { TokenStore.save(c, it) }
        return access
    }

    @Synchronized
    private fun accessToken(c: Context): String {
        if (access.isNotEmpty() && System.currentTimeMillis() < expiresAt) return access
        val refresh = TokenStore.load(c) ?: error("Synchronisez Spotify une fois")
        val form = Uri.Builder()
            .appendQueryParameter("grant_type", "refresh_token")
            .appendQueryParameter("refresh_token", refresh)
            .appendQueryParameter("client_id", clientId(c))
            .build().encodedQuery!!
        return try {
            keep(c, request("https://accounts.spotify.com/api/token", null, form))
        } catch (e: HttpError) {
            if (e.code == 400) error("Connexion expirée, resynchronisez Spotify")
            throw e
        }
    }

    class Result(val uri: String, val name: String, val sub: String, val image: String, val track: Boolean)

    /** Titres, albums et artistes. À appeler hors du thread principal. */
    fun search(c: Context, query: String): List<Result> {
        val url = Uri.parse("https://api.spotify.com/v1/search").buildUpon()
            .appendQueryParameter("q", query)
            .appendQueryParameter("type", "track,album,artist")
            .appendQueryParameter("limit", "10")
            .build().toString()
        val reply = request(url, accessToken(c))
        val out = mutableListOf<Result>()
        for ((group, kind) in listOf("tracks" to "Titre", "albums" to "Album", "artists" to "Artiste")) {
            val items = reply.optJSONObject(group)?.optJSONArray("items") ?: continue
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                val artists = item.optJSONArray("artists") ?: JSONArray()
                val names = (0 until artists.length()).joinToString(", ") {
                    artists.getJSONObject(it).optString("name")
                }
                val covers = item.optJSONObject("album")?.optJSONArray("images")
                    ?: item.optJSONArray("images")
                out += Result(item.optString("uri"), item.optString("name"),
                    if (names.isEmpty()) kind else "$kind · $names",
                    image(covers, 1), kind == "Titre")
            }
        }
        return out
    }

    private fun image(images: JSONArray?, preferred: Int): String {
        if (images == null || images.length() == 0) return ""
        return images.optJSONObject(minOf(preferred, images.length() - 1))?.optString("url").orEmpty()
    }

    private fun convert(t: JSONObject): JSONObject {
        val artists = t.optJSONArray("artists") ?: JSONArray()
        val names = (0 until artists.length()).joinToString(", ") {
            artists.getJSONObject(it).optString("name")
        }
        val out = JSONObject()
            .put("trackName", t.optString("name"))
            .put("artistName", names)
            .put("albumName", t.optJSONObject("album")?.optString("name").orEmpty())
            .put("isrc", t.optJSONObject("external_ids")?.optString("isrc").orEmpty())
        val duration = t.optLong("duration_ms")
        if (duration > 0) out.put("duration_ms", duration)
        return JSONObject().put("track", out)
    }

    private fun pageDir(c: Context) = File(c.filesDir, "sync-pages")

    private fun pages(c: Context, first: String, token: String, each: (JSONObject) -> Unit) {
        val dir = pageDir(c).apply { mkdirs() }
        var url: String? = first
        while (url != null) {
            val name = b64(MessageDigest.getInstance("SHA-256").digest(url.toByteArray()))
            val saved = File(dir, name)
            val page = if (saved.exists() &&
                System.currentTimeMillis() - saved.lastModified() < 24 * 3600 * 1000L) {
                JSONObject(saved.readText())
            } else {
                Thread.sleep(600) // Espace les demandes pour ménager la limite.
                request(url, token).also {
                    val part = File(dir, "$name.tmp")
                    part.writeText(it.toString())
                    part.renameTo(saved)
                }
            }
            val items = page.getJSONArray("items")
            for (i in 0 until items.length()) items.optJSONObject(i)?.let(each)
            url = if (page.isNull("next")) null else page.getString("next")
        }
    }

    private class HttpError(val code: Int, wait: Long? = null) : Exception(
        "Spotify a répondu HTTP $code" + when {
            wait == null -> ""
            wait < 120 -> "\nRéessayez dans $wait secondes."
            else -> "\nRéessayez dans ${(wait + 59) / 60} minutes."
        })

    private fun request(url: String, token: String?, form: String? = null, retries: Int = 3): JSONObject {
        val http = URL(url).openConnection() as HttpURLConnection
        try {
            http.connectTimeout = 15_000
            http.readTimeout = 15_000
            token?.let { http.setRequestProperty("Authorization", "Bearer $it") }
            if (form != null) {
                http.doOutput = true
                http.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                http.outputStream.use { it.write(form.toByteArray()) }
            }
            val code = http.responseCode
            if (code == 429 && retries > 0) {
                val wait = http.getHeaderField("Retry-After")?.toLongOrNull() ?: 5
                if (wait <= 60) {
                    Thread.sleep(wait * 1000)
                    return request(url, token, form, retries - 1)
                }
            }
            if (code !in 200..299) throw HttpError(code,
                if (code == 429) http.getHeaderField("Retry-After")?.toLongOrNull() else null)
            return JSONObject(http.inputStream.bufferedReader().use { it.readText() })
        } finally {
            http.disconnect()
        }
    }
}

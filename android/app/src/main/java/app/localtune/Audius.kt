package app.localtune

import android.net.Uri
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class AudiusTrack(val id: String, val title: String, val artist: String, val seconds: Int, val art: String)

/** API publique d'Audius. La clé d'API identifie l'application ; aucun secret n'est embarqué. */
object Audius {
    private const val BASE = "https://api.audius.co/v1"
    private const val KEY = "0x19fe1e867aa8b870c128c49d09cb07b973842044"

    fun stream(id: String) = "$BASE/tracks/${Uri.encode(id)}/stream?api_key=$KEY&app_name=Sillon"

    /** Recherche, ou tendances si le texte est vide. À appeler hors du fil principal. */
    fun tracks(query: String): List<AudiusTrack> {
        val path = if (query.isBlank()) "/tracks/trending?" else "/tracks/search?query=${Uri.encode(query)}&"
        val http = URL("$BASE${path}api_key=$KEY&app_name=Sillon").openConnection() as HttpURLConnection
        http.connectTimeout = 15_000
        http.readTimeout = 15_000
        try {
            check(http.responseCode == 200) { "Audius a répondu HTTP ${http.responseCode}" }
            val data = JSONObject(http.inputStream.bufferedReader().use { it.readText() }).getJSONArray("data")
            return (0 until data.length()).mapNotNull { i ->
                val t = data.getJSONObject(i)
                if (!t.optBoolean("is_streamable", true)) null else AudiusTrack(
                    t.getString("id"), t.optString("title"),
                    t.optJSONObject("user")?.optString("name").orEmpty(), t.optInt("duration"),
                    t.optJSONObject("artwork")?.optString("480x480").orEmpty())
            }
        } finally {
            http.disconnect()
        }
    }
}

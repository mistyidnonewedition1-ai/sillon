package app.localtune

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Écoutes faites avec Sillon ouvert, gardées sur le téléphone. */
object History {
    private fun prefs(c: Context) = c.getSharedPreferences("history", Context.MODE_PRIVATE)

    fun record(c: Context, title: String, artist: String) {
        val p = prefs(c)
        val name = "$title · $artist"
        val counts = JSONObject(p.getString("counts", "{}")!!)
        counts.put(name, counts.optInt(name) + 1)
        val old = JSONArray(p.getString("recent", "[]")!!)
        val recent = JSONArray().put(name)
        for (i in 0 until minOf(old.length(), 29)) recent.put(old.getString(i))
        p.edit().putString("counts", counts.toString()).putString("recent", recent.toString()).apply()
    }

    /** Derniers titres avec leur pochette, pour l'accueil. */
    fun card(c: Context, title: String, artist: String, uri: String, image: String) {
        val old = cards(c).filter { it.getString("uri") != uri }.take(11)
        val all = JSONArray().put(JSONObject().put("title", title).put("artist", artist)
            .put("uri", uri).put("image", image))
        old.forEach { all.put(it) }
        prefs(c).edit().putString("cards", all.toString()).apply()
    }

    fun cards(c: Context): List<JSONObject> {
        val a = JSONArray(prefs(c).getString("cards", "[]")!!)
        return List(a.length()) { a.getJSONObject(it) }
    }

    private fun counts(c: Context): List<Pair<String, Int>> {
        val o = JSONObject(prefs(c).getString("counts", "{}")!!)
        return o.keys().asSequence().map { it to o.getInt(it) }.toList()
    }

    fun total(c: Context) = counts(c).sumOf { it.second }

    fun top(c: Context) = counts(c).sortedByDescending { it.second }.take(15)
        .map { "${it.second} × ${it.first}" }

    fun recent(c: Context): List<String> {
        val a = JSONArray(prefs(c).getString("recent", "[]")!!)
        return List(a.length()) { a.getString(it) }
    }

    fun clear(c: Context) = prefs(c).edit().clear().apply()
}

package app.localtune

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import uniffi.musiccore.Playlist
import uniffi.musiccore.importPlaylists
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread

private val PINK = Color.parseColor("#F5A3F7")
private val PEACH = Color.parseColor("#9BF0F7")
private val MUTED = Color.parseColor("#CFC3F2")

private const val HOME = 0
private const val SEARCH = 1
private const val LIBRARY = 2
private const val SETTINGS = 3

class MainActivity : Activity() {
    private var playlists = listOf<Playlist>()
    private var current: Playlist? = null
    private var images = mapOf<String, String>()
    private var tab = HOME
    private var online = false
    private var backCallback: Any? = null

    private lateinit var header: TextView
    private lateinit var content: LinearLayout
    private lateinit var tabs: LinearLayout

    private val prefs by lazy { getSharedPreferences("ui", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState); Updater.check(this)
        actionBar?.hide()
        Eq.listen(applicationContext)
        applyStyle()
        DiscordPresence.init(this)
        tab = savedInstanceState?.getInt("tab") ?: HOME

        header = label("Sillon", 26f, Color.WHITE, true).apply {
            setPadding(dp(4), dp(8), dp(4), dp(12))
            setOnClickListener { if (current != null) close() }
        }
        content = column()
        tabs = row().apply { background = glass(26) }

        val page = column().apply {
            setPadding(dp(14), dp(6), dp(14), dp(8))
            addView(header)
            addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(miniPlayer(), LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(8)
                bottomMargin = dp(8)
            })
            addView(tabs)
        }
        setContentView(FrameLayout(this).apply {
            addView(Aurora(context, prefs.getInt("theme", 0), prefs.getBoolean("animated", true)),
                FrameLayout.LayoutParams(-1, -1))
            page.fitsSystemWindows = false
            setOnApplyWindowInsetsListener { _, insets ->
                @Suppress("DEPRECATION")
                page.setPadding(dp(14), insets.systemWindowInsetTop + dp(6),
                    dp(14), insets.systemWindowInsetBottom + dp(8))
                insets
            }
            addView(page, FrameLayout.LayoutParams(-1, -1))
        })
        show()
        refresh()
        handleRedirect(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", tab)
    }

    override fun onDestroy() {
        PlaybackService.onChange = null
        super.onDestroy()
    }

    // ---------- Écrans ----------

    private var lastScreen = ""

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        if (savedInstanceState == null) playIntro(this)
    }

    private fun show() {
        content.removeAllViews()
        drawTabs()
        val playlist = current
        header.text = when {
            playlist != null -> "‹  ${playlist.name}"
            tab == SEARCH -> "Recherche"
            tab == LIBRARY -> "Bibliothèque"
            tab == SETTINGS -> "Paramètres"
            else -> ""
        }
        header.visibility = if (header.text.isEmpty()) View.GONE else View.VISIBLE
        when {
            playlist != null -> playlistScreen(playlist)
            tab == SEARCH -> searchScreen()
            tab == LIBRARY -> playlistGrid(playlists)
            tab == SETTINGS -> {
                val list = column()
                val screen = content
                content = list
                settingsScreen()
                content = screen
                screen.addView(ScrollView(this).apply { addView(list) },
                    LinearLayout.LayoutParams(-1, 0, 1f))
            }
            else -> homeScreen()
        }
        // Glissement seulement quand on change d'écran.
        val screenKey = "$tab/${current?.name}"
        if (screenKey != lastScreen) {
            lastScreen = screenKey
            content.alpha = 0f
            content.translationY = dp(28).toFloat()
            content.animate().alpha(1f).translationY(0f).setDuration(280).start()
        }
    }

    private fun playlistScreen(playlist: Playlist) {
        val sort = prefs.getInt("sort", 0)
        val names = arrayOf("Ordre d'origine", "Titre", "Artiste")
        var order = playlist.tracks.indices.toList()
        if (sort == 1) order = order.sortedBy { playlist.tracks[it].title.lowercase() }
        if (sort == 2) order = order.sortedBy { playlist.tracks[it].artist.lowercase() }
        content.addView(row().apply {
            setPadding(0, 0, 0, dp(8))
            fun add(text: String, action: () -> Unit) = addView(label(text, 14f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER
                background = glass(20)
                setPadding(dp(8), dp(14), dp(8), dp(14))
                setOnClickListener { action() }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            add("Lecture aléatoire") {
                if (order.isNotEmpty()) {
                    SpotifyPlayer.withRemote(this@MainActivity) { it.playerApi.setShuffle(true) }
                    SpotifyPlayer.play(this@MainActivity, playlist, order.random())
                }
            }
            add("Tri : ${names[sort]}") {
                prefs.edit().putInt("sort", (sort + 1) % names.size).apply()
                show()
            }
        })
        tracks(order.map { playlist to it })
    }

    private fun openLocalFiles() {
        val permission = if (android.os.Build.VERSION.SDK_INT >= 33)
            android.Manifest.permission.READ_MEDIA_AUDIO
            else android.Manifest.permission.READ_EXTERNAL_STORAGE
        if (checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            LocalFilesDialog(this).show()
        } else {
            requestPermissions(arrayOf(permission), 7)
            toast("Autorisez l'accès à la musique, puis retouchez Mes fichiers")
        }
    }

    private fun homeScreen() {
        content.addView(button("Mes fichiers") { openLocalFiles() })
        content.addView(button("Audius — écouter sans Spotify") { showAudius(this) })
        if (playlists.isEmpty()) {
            val linked = SpotifySync.linked(this)
            content.addView(button(if (linked) "Synchroniser Spotify" else "Lier Spotify") {
                if (linked) syncNow() else askClientId()
            })
            return
        }
        val body = column()
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val hello = if (hour in 5..17) "Bonjour" else "Bonsoir"
        body.addView(label("$hello ${prefs.getString("name", "")}".trim(), 24f, Color.WHITE, true))

        // Raccourcis : playlists ouvertes récemment, puis les autres.
        val opened = prefs.getString("recent", "").orEmpty().split("\n")
            .mapNotNull { name -> playlists.firstOrNull { it.name == name } }
        (opened + playlists).distinctBy { it.name }.take(6).chunked(2).forEach { pair ->
            body.addView(row().apply {
                pair.forEach { item ->
                    addView(row().apply {
                        gravity = Gravity.CENTER_VERTICAL
                        background = glass(14)
                        setPadding(dp(6), dp(6), dp(6), dp(6))
                        addView(cover(item.name, 20f, images[item.name]),
                            LinearLayout.LayoutParams(dp(48), dp(48)))
                        addView(label(item.name, 13f, Color.WHITE, true).apply {
                            maxLines = 2
                            setPadding(dp(8), 0, 0, 0)
                        }, LinearLayout.LayoutParams(0, -2, 1f))
                        setOnClickListener { open(item) }
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                }
                if (pair.size == 1) addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }

        val library = playlists.flatMap { p -> p.tracks.indices.map { p to it } }
        body.addView(label("▶  Mix aléatoire\n${library.size} titres de ta bibliothèque", 18f,
            Color.WHITE, true).apply {
            background = glass(28)
            setPadding(dp(22), dp(28), dp(22), dp(28))
            setOnClickListener {
                library.randomOrNull()?.let { (p, i) ->
                    SpotifyPlayer.withRemote(this@MainActivity) { it.playerApi.setShuffle(true) }
                    SpotifyPlayer.play(this@MainActivity, p, i)
                }
            }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })

        shelf(body, "Écoutés récemment", History.cards(this).map { card ->
            Tile(card.getString("title"), card.getString("artist"), card.getString("image")) {
                val uri = card.getString("uri")
                SpotifyPlayer.withRemote(this) { it.playerApi.play(uri) }
            }
        })

        // Sélection stable pendant une journée.
        val day = System.currentTimeMillis() / 86_400_000L
        shelf(body, "Ta sélection du jour",
            library.shuffled(kotlin.random.Random(day)).take(12).map { (p, i) -> trackTile(p, i) })

        shelf(body, "Tes artistes", library.groupBy { (p, i) -> p.tracks[i].artist }
            .entries.sortedByDescending { it.value.size }.take(12).map { (artist, tracks) ->
                Tile(artist, "${tracks.size} titres", null) {
                    val (p, i) = tracks.random()
                    SpotifyPlayer.play(this, p, i)
                }
            })

        carousel(body, "Tes playlists", playlists)
        content.addView(ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(body)
        }, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    private class Tile(val title: String, val sub: String, val image: String?, val play: () -> Unit)

    private fun trackTile(p: Playlist, i: Int): Tile {
        val track = p.tracks[i]
        return Tile(track.title, track.artist, images["${track.title}|${track.artist}"]) {
            SpotifyPlayer.play(this, p, i)
        }
    }

    private fun shelf(parent: LinearLayout, heading: String, tiles: List<Tile>) {
        if (tiles.isEmpty()) return
        parent.addView(label(heading, 19f, Color.WHITE, true).apply { setPadding(0, dp(18), 0, dp(8)) })
        val strip = row()
        tiles.forEach { tile ->
            strip.addView(column().apply {
                addView(cover(tile.title, 36f, tile.image), LinearLayout.LayoutParams(dp(124), dp(124)))
                addView(label(tile.title, 13f, Color.WHITE, true).apply { maxLines = 1 },
                    LinearLayout.LayoutParams(dp(124), -2))
                addView(label(tile.sub, 12f, MUTED).apply { maxLines = 1 },
                    LinearLayout.LayoutParams(dp(124), -2))
                setOnClickListener { tile.play() }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(12) })
        }
        parent.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(strip)
        })
    }

    private fun carousel(parent: LinearLayout, heading: String, items: List<Playlist>) {
        parent.addView(label(heading, 19f, Color.WHITE, true).apply { setPadding(0, dp(10), 0, dp(10)) })
        val strip = row()
        items.forEach { item ->
            strip.addView(column().apply {
                background = glass(24)
                setPadding(dp(10), dp(10), dp(10), dp(10))
                addView(cover(item.name, 44f, images[item.name]), LinearLayout.LayoutParams(dp(150), dp(150)))
                addView(label(item.name, 14f, Color.WHITE, true).apply { setLines(1) },
                    LinearLayout.LayoutParams(dp(150), -2))
                addView(label("${item.tracks.size} titres", 12f, MUTED))
                setOnClickListener { open(item) }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(10) })
        }
        parent.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(strip)
        })
    }

    private fun searchScreen() {
        val input = EditText(this).apply {
            hint = if (online) "Chercher sur Spotify, puis valider" else "Titre ou artiste"
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setTextColor(Color.WHITE)
            setHintTextColor(MUTED)
            background = glass(24)
            setPadding(dp(18), dp(12), dp(18), dp(12))
        }
        content.addView(row().apply {
            setPadding(0, 0, 0, dp(10))
            listOf("Mes playlists", "Tout Spotify").forEachIndexed { i, name ->
                val selected = online == (i == 1)
                addView(label(name, 14f, if (selected) PINK else MUTED, selected).apply {
                    gravity = Gravity.CENTER
                    background = glass(20)
                    setPadding(0, dp(10), 0, dp(10))
                    setOnClickListener {
                        online = i == 1
                        show()
                    }
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
            }
        })
        content.addView(input)
        val results = column()
        content.addView(results, LinearLayout.LayoutParams(-1, 0, 1f))
        input.setOnEditorActionListener { _, _, _ ->
            val query = input.text.toString().trim()
            if (online && query.isNotEmpty()) {
                getSystemService(InputMethodManager::class.java)
                    .hideSoftInputFromWindow(input.windowToken, 0)
                background {
                    val found = SpotifySync.search(applicationContext, query)
                    runOnUiThread {
                        results.removeAllViews()
                        if (found.isEmpty()) toast("Aucun résultat") else spotifyResults(found, results)
                    }
                }
            }
            true
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                if (online) return
                results.removeAllViews()
                val q = s.toString().trim()
                if (q.length < 2) return
                val found = playlists.flatMap { p ->
                    p.tracks.indices.filter {
                        "${p.tracks[it].title} ${p.tracks[it].artist}".contains(q, ignoreCase = true)
                    }.map { p to it }
                }.distinctBy { (p, i) -> p.tracks[i].title to p.tracks[i].artist }
                tracks(found, results)
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
    }

    private fun spotifyResults(found: List<SpotifySync.Result>, parent: LinearLayout) {
        grid(parent, 1, found.size, { i ->
            val result = found[i]
            row().apply {
                gravity = Gravity.CENTER_VERTICAL
                background = glass(16)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                addView(cover(result.name, 18f, result.image), LinearLayout.LayoutParams(dp(48), dp(48)))
                addView(column().apply {
                    setPadding(dp(8), 0, 0, 0)
                    addView(label(result.name, 14f, Color.WHITE, true).apply { setLines(1) })
                    addView(label(result.sub, 12f, MUTED).apply { setLines(1) })
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
        }, { i ->
            if (found[i].track) SpotifyPlayer.queueUri(this, found[i].uri)
        }) { SpotifyPlayer.playUri(this, found[it].uri) }
    }

    private fun settingsScreen() {
        profileCard()
        section("Compte Spotify") {
        if (SpotifySync.linked(this)) {
            content.addView(label("Compte : ${SpotifySync.account(this)}", 16f, Color.WHITE, true))
            content.addView(button("Synchroniser Spotify") { syncNow() })
            content.addView(button("Délier Spotify") {
                AlertDialog.Builder(this).setTitle("Délier le compte ?")
                    .setMessage("Les playlists déjà enregistrées restent sur le téléphone.")
                    .setPositiveButton("Délier") { _, _ -> SpotifySync.unlink(this); show() }
                    .setNegativeButton("Annuler", null).show()
            })
        } else {
            content.addView(button("Lier Spotify") { askClientId() })
        }
        content.addView(button("Importer un fichier (consultation seulement)") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 2)
        })
        content.addView(button("Supprimer les playlists enregistrées") {
            AlertDialog.Builder(this).setTitle("Supprimer les playlists ?")
                .setMessage("Efface du téléphone les playlists, titres likés, fichiers importés, " +
                    "pochettes et la progression d'une synchronisation. Rien n'est supprimé sur Spotify.")
                .setPositiveButton("Supprimer") { _, _ -> deleteLibrary() }
                .setNegativeButton("Annuler", null).show()
        })
        }
        section("Apparence") {
        val theme = prefs.getInt("theme", 0)
        content.addView(button("Thème : ${THEMES[theme]}") {
            AlertDialog.Builder(this).setTitle("Choisir un thème")
                .setSingleChoiceItems(THEMES.toTypedArray(), theme) { dialog, choice ->
                    prefs.edit().putInt("theme", choice).apply()
                    dialog.dismiss()
                    recreate()
                }.show()
        })
        choice("Couleur des contours", "accent", listOf("Thème", "Rose", "Turquoise", "Vert", "Or", "Blanc"))
        choice("Forme des cartes", "round", listOf("Arrondie", "Très arrondie", "Carrée"))
        choice("Halo lumineux", "glow", listOf("Normal", "Fort", "Aucun"))
        toggle("Fond animé", "animated", true)
        toggle("Verre lumineux", "bright", true)
        val columns = prefs.getInt("columns", 2)
        content.addView(button("Grille : $columns colonnes") {
            prefs.edit().putInt("columns", if (columns == 2) 3 else 2).apply()
            show()
        })
        toggle("Écran allumé sur le lecteur", "awake", false)
        }
        section("Son") {
        content.addView(button("Égaliseur") { showEqualizer(this) })
        content.addView(button("Navidrome") { NavidromeDialog(this).show() })
        content.addView(button(SleepTimer.label()) { SleepTimer.choose(this) { show() } })
        }
        section("Historique et statistiques") {
            content.addView(button("Les plus écoutés") { list("Les plus écoutés", History.top(this)) })
            content.addView(button("Écoutés récemment") { list("Écoutés récemment", History.recent(this)) })
            content.addView(button("Effacer l'historique") {
                AlertDialog.Builder(this).setTitle("Effacer l'historique ?")
                    .setPositiveButton("Effacer") { _, _ -> History.clear(this); show() }
                    .setNegativeButton("Annuler", null).show()
            })
        }
        section("Discord") {
        val discord = DiscordPresence.enabled(this)
        content.addView(button("Statut Discord : ${if (discord) "oui" else "non"}") {
            prefs.edit().putBoolean("discord", !discord).apply()
            DiscordPresence.update(this)
            show()
        })
        content.addView(button("État de Discord") {
            AlertDialog.Builder(this).setTitle("Discord")
                .setMessage(DiscordPresence.status).setPositiveButton("OK", null).show()
        })
        }
        section("Application") {
        content.addView(button("Ouvrir Spotify") {
            packageManager.getLaunchIntentForPackage("com.spotify.music")?.let { startActivity(it) }
                ?: toast("Spotify n'est pas installé")
        })
        content.addView(button("Vérifier les mises à jour") { Updater.check(this, true) })
        content.addView(button("À propos") { showAbout(this) })
        content.addView(button("Questions fréquentes") { showFaq(this) })
        content.addView(button("Revoir la présentation") { showOnboarding(this) })
        }
    }

    private fun section(title: String, block: () -> Unit) {
        val open = prefs.getBoolean("open_$title", false)
        content.addView(button("$title   ${if (open) "▾" else "▸"}") {
            prefs.edit().putBoolean("open_$title", !open).apply()
            show()
        })
        if (open) block()
    }

    private fun choice(title: String, key: String, names: List<String>) {
        val current = prefs.getInt(key, 0)
        content.addView(button("$title : ${names[current]}") {
            AlertDialog.Builder(this).setTitle(title)
                .setSingleChoiceItems(names.toTypedArray(), current) { dialog, i ->
                    prefs.edit().putInt(key, i).apply()
                    dialog.dismiss()
                    recreate()
                }.show()
        })
    }

    private fun applyStyle() {
        Neon.accent = longArrayOf(0, 0xFFF472B6, 0xFF2DD4BF, 0xFF4ADE80, 0xFFFBBF24, 0xFFE5E7EB)[
            prefs.getInt("accent", 0)].toInt()
        Neon.round = floatArrayOf(1f, 1.8f, 0.3f)[prefs.getInt("round", 0)]
        Neon.glow = floatArrayOf(1f, 2.2f, 0f)[prefs.getInt("glow", 0)]
    }

    private fun list(title: String, lines: List<String>) {
        val items = if (lines.isEmpty()) listOf("Aucune écoute pour l'instant") else lines
        AlertDialog.Builder(this).setTitle(title).setItems(items.toTypedArray(), null)
            .setPositiveButton("Fermer", null).show()
    }

    private fun profileCard() {
        val name = prefs.getString("name", "")!!.ifEmpty { "Mon profil" }
        content.addView(row().apply {
            gravity = Gravity.CENTER_VERTICAL
            background = glass(24)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            addView(android.widget.ImageView(context).apply {
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                background = glass(36)
                clipToOutline = true
                val file = File(filesDir, "avatar.png")
                if (file.exists()) setImageBitmap(android.graphics.BitmapFactory.decodeFile(file.path))
                contentDescription = "Changer la photo"
                setOnClickListener {
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), 3)
                }
            }, LinearLayout.LayoutParams(dp(72), dp(72)))
            addView(label("$name\n${History.total(context)} écoutes avec Sillon", 17f, Color.WHITE, true).apply {
                setPadding(dp(14), 0, 0, 0)
                setOnClickListener { askName() }
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
    }

    private fun askName() {
        val input = android.widget.EditText(this).apply { setText(prefs.getString("name", "")) }
        AlertDialog.Builder(this).setTitle("Ton pseudo").setView(input)
            .setPositiveButton("Enregistrer") { _, _ ->
                prefs.edit().putString("name", input.text.toString().trim().take(30)).apply()
                show()
            }.setNegativeButton("Annuler", null).show()
    }

    private fun saveAvatar(uri: android.net.Uri) = background {
        val options = android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 }
        val image = contentResolver.openInputStream(uri)!!.use {
            android.graphics.BitmapFactory.decodeStream(it, null, options)!!
        }
        File(filesDir, "avatar.png").outputStream().use {
            image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        runOnUiThread { show() }
    }

    private fun toggle(name: String, key: String, default: Boolean) {
        val on = prefs.getBoolean(key, default)
        content.addView(button("$name : ${if (on) "oui" else "non"}") {
            prefs.edit().putBoolean(key, !on).apply()
            recreate()
        })
    }

    private fun playlistGrid(items: List<Playlist>) {
        grid(content, prefs.getInt("columns", 2), items.size, { i ->
            val item = items[i]
            column().apply {
                background = glass(20)
                setPadding(dp(10), dp(10), dp(10), dp(10))
                addView(cover(item.name, 44f, images[item.name]), LinearLayout.LayoutParams(-1, dp(110)))
                addView(label(item.name, 14f, Color.WHITE, true).apply { setLines(1) })
                addView(label("${item.tracks.size} titres", 12f, MUTED))
            }
        }) { open(items[it]) }
    }

    private fun tracks(items: List<Pair<Playlist, Int>>, parent: LinearLayout = content) {
        grid(parent, 1, items.size, { i ->
            val (p, index) = items[i]
            val track = p.tracks[index]
            row().apply {
                gravity = Gravity.CENTER_VERTICAL
                background = glass(16)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                addView(cover(track.title, 18f, images[track.title + "|" + track.artist]), LinearLayout.LayoutParams(dp(48), dp(48)))
                addView(column().apply {
                    setPadding(dp(8), 0, 0, 0)
                    addView(label(track.title, 14f, Color.WHITE, true).apply { setLines(1) })
                    addView(label(track.artist, 12f, MUTED).apply { setLines(1) })
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
        }, { position ->
            val (p, index) = items[position]
            SpotifyPlayer.queue(this, p, index)
        }) {
            val (p, index) = items[it]
            SpotifyPlayer.play(this, p, index)
        }
    }

    // ---------- Barres du bas ----------

    private fun drawTabs() {
        tabs.removeAllViews()
        listOf("home" to "Accueil", "search" to "Recherche", "library" to "Biblio.", "settings" to "Paramètres").forEachIndexed { i, (symbol, name) ->
            tabs.addView(label(name, 12f, if (i == tab) PINK else MUTED, i == tab).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, dp(8))
                val icon = Icon(symbol, if (i == tab) PINK else MUTED)
                icon.setBounds(0, 0, dp(22), dp(22))
                setCompoundDrawables(null, icon, null, null)
                setOnClickListener {
                    tab = i
                    if (current != null) close() else show()
                }
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }

    private fun miniPlayer() = row().apply {
        gravity = Gravity.CENTER_VERTICAL
        background = glass(26)
        setPadding(dp(14), dp(4), dp(6), dp(4))
        val now = label("", 13f, Color.WHITE, true)
        val openPlayer = View.OnClickListener {
            if (PlaybackService.local) LocalFilesDialog(this@MainActivity).show()
            else PlayerDialog(this@MainActivity).show()
        }
        setOnClickListener(openPlayer)
        now.setOnClickListener(openPlayer)
        val toggle = media("play", PlaybackService.TOGGLE)
        val art = ImageView(context).apply {
            background = glass(12)
            clipToOutline = true
            setOnClickListener(openPlayer)
        }
        var artUri = ""
        addView(art, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(8) })
        addView(now, LinearLayout.LayoutParams(0, -2, 1f))
        addView(media("previous", PlaybackService.PREVIOUS))
        addView(toggle)
        addView(media("next", PlaybackService.NEXT))
        PlaybackService.onChange = {
            val track = SpotifyPlayer.state?.track
            if (track != null && track.uri != artUri) {
                artUri = track.uri
                SpotifyPlayer.withRemote(applicationContext) { remote ->
                    remote.imagesApi.getImage(track.imageUri)
                        .setResultCallback { art.setImageBitmap(it) }
                }
            }
            now.text = PlaybackService.now.ifEmpty { "Aucune lecture" }
            toggle.setImageDrawable(
                Icon(if (PlaybackService.playing) "pause" else "play", PEACH))
        }
        PlaybackService.onChange?.invoke()
    }

    private fun media(icon: String, action: String) = ImageView(this).apply {
        setImageDrawable(Icon(icon, PEACH))
        minimumWidth = dp(48)
        minimumHeight = dp(48)
        setPadding(dp(12), dp(12), dp(12), dp(12))
        setOnClickListener { SpotifyPlayer.control(this@MainActivity, action) }
    }

    // ---------- Composants ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun glass(radius: Int) = Neon(dp(radius).toFloat(), resources.displayMetrics.density,
        prefs.getBoolean("bright", true))

    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun label(s: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            text = s
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(4), dp(2), dp(4), dp(2))
        }

    /** Pochette provisoire : initiale sur un dégradé rose-violet. */
    private fun cover(name: String, size: Float, url: String?) = FrameLayout(this).apply {
        addView(initial(name, size), FrameLayout.LayoutParams(-1, -1))
        addView(ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply { cornerRadius = dp(14).toFloat() }
            clipToOutline = true
            Covers.load(this, url)
        }, FrameLayout.LayoutParams(-1, -1))
    }

    private fun initial(name: String, size: Float) =
        label(if (name.isBlank()) "♪" else String(Character.toChars(name.codePointAt(0))),
            size, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            val hue = 260f + (name.hashCode() and 0xffff) % 90
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.HSVToColor(floatArrayOf(hue % 360, 0.45f, 0.95f)), PEACH)
            ).apply { cornerRadius = dp(14).toFloat() }
        }

    private fun button(text: String, action: () -> Unit) =
        label(text, 15f, Color.WHITE, true).apply {
            background = glass(20)
            setPadding(dp(18), dp(16), dp(18), dp(16))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
            setOnClickListener { action() }
            pressable(this)
        }

    private fun grid(parent: LinearLayout, columns: Int, total: Int,
                     view: (Int) -> View, longClick: ((Int) -> Unit)? = null,
                     click: (Int) -> Unit) {
        val grid = GridView(this).apply {
            numColumns = columns
            horizontalSpacing = dp(10)
            verticalSpacing = dp(10)
            adapter = object : BaseAdapter() {
                override fun getCount() = total
                override fun getItem(position: Int) = position
                override fun getItemId(position: Int) = position.toLong()
                override fun getView(position: Int, old: View?, parent: ViewGroup) = view(position)
            }
            setOnItemClickListener { _, _, position, _ -> click(position) }
            if (longClick != null) setOnItemLongClickListener { _, _, position, _ ->
                longClick(position)
                true
            }
        }
        parent.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    // ---------- Navigation ----------

    private fun open(playlist: Playlist) {
        val recent = prefs.getString("recent", "").orEmpty().split("\n")
        prefs.edit().putString("recent",
            (listOf(playlist.name) + (recent - playlist.name)).take(6).joinToString("\n")).apply()
        current = playlist
        if (Build.VERSION.SDK_INT >= 33 && backCallback == null) {
            val callback = OnBackInvokedCallback { close() }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
            backCallback = callback
        }
        show()
    }

    private fun close() {
        if (Build.VERSION.SDK_INT >= 33) {
            (backCallback as? OnBackInvokedCallback)?.let {
                onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it)
            }
            backCallback = null
        }
        current = null
        show()
    }

    @Deprecated("Android 12 et moins")
    override fun onBackPressed() {
        if (current != null) close() else finish()
    }

    // ---------- Données ----------

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleRedirect(intent)
    }

    private var syncing = false

    /** Une seule synchronisation à la fois, pour ménager la limite de Spotify. */
    private fun syncNow() {
        if (syncing) return toast("Synchronisation déjà en cours")
        syncing = true
        toast("Synchronisation en cours…")
        thread {
            val result = runCatching { SpotifySync.sync(applicationContext) }
            runOnUiThread {
                syncing = false
                if (isDestroyed) return@runOnUiThread
                AlertDialog.Builder(this).setTitle("Synchronisation Spotify")
                    .setMessage(result.getOrElse { "Échec : ${it.message}" })
                    .setPositiveButton("OK", null).show()
                if (result.isSuccess) refresh()
            }
        }
    }

    private fun askClientId() {
        val input = EditText(this).apply {
            hint = "Client ID"
            setText(SpotifySync.clientId(this@MainActivity))
        }
        AlertDialog.Builder(this).setTitle("Application Spotify").setView(input)
            .setPositiveButton("Lier") { _, _ ->
                val id = input.text.toString().trim()
                if (id.isNotEmpty()) {
                    SpotifySync.saveClientId(this, id)
                    background { SpotifySync.login(this) }
                }
            }.show()
    }

    private fun handleRedirect(intent: Intent) {
        val uri = intent.data?.takeIf { it.scheme == "localtune" } ?: return
        intent.data = null
        toast("Liaison du compte…")
        thread {
            val result = runCatching { SpotifySync.finish(applicationContext, uri) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                val message = result.getOrElse { e ->
                    android.util.Log.e("Sillon", "Synchronisation", e)
                    "Échec : ${e.javaClass.simpleName}\n${e.message}"
                }
                val dialog = AlertDialog.Builder(this).setTitle("Compte Spotify")
                    .setMessage(message).setNegativeButton("Fermer", null)
                if (result.isSuccess) dialog.setPositiveButton("Synchroniser") { _, _ -> syncNow() }
                dialog.show()
                show()
            }
        }
    }

    private fun background(work: () -> Unit) {
        thread {
            runCatching(work).onFailure { e -> runOnUiThread { toast(e.message ?: "Erreur") } }
        }
    }

    private fun deleteLibrary() {
        listOf(SpotifySync.FILE, SpotifySync.FILE + ".tmp", "import.txt")
            .forEach { File(filesDir, it).delete() }
        File(filesDir, "sync-pages").deleteRecursively()
        cacheDir.listFiles()?.filter { it.name.startsWith("cover-") }?.forEach { it.delete() }
        prefs.edit().remove("recent").apply()
        refresh()
        toast("Playlists supprimées du téléphone")
    }

    private fun refresh() {
        background {
            val all = listOf(SpotifySync.FILE, "import.txt")
                .map { File(filesDir, it) }.filter { it.exists() }
                .flatMap { importPlaylists(it.readText()) }
            val found = readImages()
            runOnUiThread {
                images = found
                playlists = all
                current = null
                close()
            }
        }
    }

    private fun readImages(): Map<String, String> {
        val file = File(filesDir, SpotifySync.FILE)
        if (!file.exists()) return emptyMap()
        val out = mutableMapOf<String, String>()
        val all = JSONObject(file.readText()).getJSONArray("playlists")
        for (p in 0 until all.length()) {
            val list = all.getJSONObject(p)
            out[list.optString("name")] = list.optString("image")
            val items = list.getJSONArray("items")
            for (i in 0 until items.length()) {
                val item = items.getJSONObject(i)
                val t = item.getJSONObject("track")
                out[t.optString("trackName") + "|" + t.optString("artistName")] = item.optString("image")
            }
        }
        return out
    }

    @Deprecated("API plateforme, sans androidx")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri = data?.data ?: return
        if (requestCode == 3 && resultCode == RESULT_OK) saveAvatar(uri)
        if (requestCode != 2 || resultCode != RESULT_OK) return
        background {
            val text = contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
            importPlaylists(text)
            File(filesDir, "import.txt").writeText(text)
            refresh()
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}

package app.localtune

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import kotlin.concurrent.thread

/** Musiques du téléphone, lues par le moteur Rust de Sillon. */
class LocalFilesDialog(context: Context) :
    Dialog(context, android.R.style.Theme_DeviceDefault_NoActionBar) {

    private class Song(val id: Long, val label: String)

    private var all = listOf<Song>()
    private var shown = listOf<Song>()
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var adapter: ArrayAdapter<String>
    private lateinit var status: TextView
    private lateinit var now: TextView
    private lateinit var search: EditText

    private val tick = object : Runnable {
        override fun run() {
            now.text = if (!PlaybackService.local) "Choisissez un titre"
                else (if (PlaybackService.playing) "" else "En pause · ") + PlaybackService.now
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        adapter = ArrayAdapter(context, android.R.layout.simple_list_item_1, ArrayList<String>())
        status = text("Recherche des musiques…", 14f)
        now = text("", 15f).apply { maxLines = 1 }
        search = EditText(context).apply {
            hint = "Titre ou artiste"
            setSingleLine()
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) = filter()
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        val list = ListView(context).apply {
            adapter = this@LocalFilesDialog.adapter
            setOnItemClickListener { _, _, position, _ ->
                // La file commence au titre touché puis continue dans la liste.
                play(shown.drop(position) + shown.take(position))
            }
        }
        val page = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
            addView(text("‹  Mes fichiers", 22f).apply { setOnClickListener { dismiss() } })
            addView(search)
            addView(text("Lecture aléatoire", 16f).apply {
                setTextColor(Color.parseColor("#FF8FB8"))
                setOnClickListener { play(shown.shuffled()) }
            })
            addView(status)
            addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(now)
            addView(LinearLayout(context).apply {
                listOf("Précédent" to PlaybackService.PREVIOUS,
                    "Lecture / Pause" to PlaybackService.TOGGLE,
                    "Suivant" to PlaybackService.NEXT).forEach { (name, action) ->
                    addView(text(name, 15f).apply {
                        gravity = Gravity.CENTER
                        setOnClickListener {
                            if (PlaybackService.local) SpotifyPlayer.control(context, action)
                        }
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                }
            })
        }
        setContentView(FrameLayout(context).apply {
            fitsSystemWindows = true
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#4A1A82"), Color.parseColor("#120822")))
            addView(page, FrameLayout.LayoutParams(-1, -1))
        })
        window?.setLayout(-1, -1)
        load()
    }

    override fun onStart() {
        super.onStart()
        handler.post(tick)
    }

    override fun onStop() {
        handler.removeCallbacks(tick)
        super.onStop()
    }

    private fun load() {
        thread {
            val found = mutableListOf<Song>()
            runCatching {
                context.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE,
                        MediaStore.Audio.Media.ARTIST),
                    "${MediaStore.Audio.Media.IS_MUSIC} != 0", null,
                    MediaStore.Audio.Media.TITLE)?.use { c ->
                    while (c.moveToNext()) found += Song(c.getLong(0),
                        "${c.getString(1).orEmpty()}\n${c.getString(2).orEmpty()}")
                }
            }
            handler.post {
                all = found
                filter()
            }
        }
    }

    private fun filter() {
        val query = search.text.toString().trim()
        shown = all.filter { it.label.contains(query, ignoreCase = true) }
        adapter.clear()
        adapter.addAll(shown.map { it.label })
        status.text = if (all.isEmpty()) "Aucune musique trouvée : copiez des fichiers dans Music"
            else "${shown.size} titres"
    }

    private fun play(songs: List<Song>) {
        if (songs.isEmpty()) return
        context.stopService(Intent(context, NowPlayingService::class.java))
        PlaybackService.local = true
        context.startForegroundService(Intent(context, PlaybackService::class.java)
            .setAction(PlaybackService.PLAY_QUEUE)
            .putExtra("ids", songs.map { it.id }.toLongArray()))
    }

    private fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()

    private fun text(value: String, size: Float) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(Color.WHITE)
        setPadding(0, dp(10), 0, dp(10))
    }
}

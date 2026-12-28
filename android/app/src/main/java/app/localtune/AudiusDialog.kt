package app.localtune

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.*
import kotlin.concurrent.thread

fun showAudius(context: Context) {
    val d = context.resources.displayMetrics.density
    fun dp(v: Int) = (v * d).toInt()
    fun text(value: String, size: Float) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(Color.WHITE)
        setPadding(dp(14), dp(12), dp(14), dp(12))
    }
    var results = emptyList<AudiusTrack>()
    val status = text("Chargement…", 13f)
    val adapter = object : BaseAdapter() {
        override fun getCount() = results.size
        override fun getItem(position: Int) = results[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, old: View?, parent: ViewGroup): View {
            val t = results[position]
            val view = old as? TextView ?: text("", 15f)
            view.text = "${t.title}\n${t.artist} · ${t.seconds / 60}:${"%02d".format(t.seconds % 60)}"
            return view
        }
    }
    fun search(query: String) {
        status.text = "Chargement…"
        thread {
            val found = runCatching { Audius.tracks(query) }
            status.post {
                results = found.getOrDefault(emptyList())
                adapter.notifyDataSetChanged()
                status.text = found.fold(
                    { if (it.isEmpty()) "Aucun résultat" else if (query.isBlank()) "Tendances Audius" else "Résultats" },
                    { "Échec : ${it.message}" })
            }
        }
    }
    val input = EditText(context).apply {
        hint = "Chercher sur Audius"
        setTextColor(Color.WHITE)
        setHintTextColor(0xFFBBBBBB.toInt())
        isSingleLine = true
        imeOptions = EditorInfo.IME_ACTION_SEARCH
        setOnEditorActionListener { _, _, _ -> search(text.toString()); true }
    }
    val now = text("Aucune lecture Audius", 14f)
    val play = text("Lecture", 16f)
    fun refresh() {
        now.text = AudiusService.current?.let { "${it.title} · ${it.artist}" } ?: "Aucune lecture Audius"
        play.text = if (AudiusService.playing) "Pause" else "Lecture"
    }
    fun control(label: TextView, action: String) = label.apply {
        gravity = Gravity.CENTER
        background = Neon(dp(20).toFloat(), d)
        setOnClickListener { if (AudiusService.current != null) AudiusService.send(context, action) }
    }
    val list = ListView(context).apply {
        this.adapter = adapter
        setOnItemClickListener { _, _, position, _ ->
            AudiusService.queue = results
            AudiusService.index = position
            AudiusService.send(context, "load")
        }
    }
    val page = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(0xFF121212.toInt())
        setPadding(dp(12), dp(40), dp(12), dp(24))
        addView(text("Audius", 24f))
        addView(input)
        addView(status)
        addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        addView(now)
        addView(LinearLayout(context).apply {
            listOf(control(text("Précédent", 14f), "previous"), control(play, "toggle"),
                control(text("Suivant", 14f), "next")).forEach {
                addView(it, LinearLayout.LayoutParams(0, -2, 1f))
            }
        })
    }
    Dialog(context, android.R.style.Theme_DeviceDefault_NoActionBar).apply {
        setContentView(page)
        AudiusService.onChange = { refresh() }
        setOnDismissListener { AudiusService.onChange = null }
        show()
    }
    refresh()
    search("")
}

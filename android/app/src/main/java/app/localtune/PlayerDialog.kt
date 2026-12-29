package app.localtune

import android.app.AlertDialog
import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.view.MotionEvent
import android.view.WindowInsets
import android.media.AudioManager
import android.net.Uri
import android.view.WindowManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

/** Grand lecteur : tout passe par l'application Spotify via App Remote. */
class PlayerDialog(context: Context) :
    Dialog(context, android.R.style.Theme_DeviceDefault_NoActionBar) {

    private val accent = Color.parseColor("#F5A3F7")
    private val muted = Color.parseColor("#CFC3F2")
    private val handler = Handler(Looper.getMainLooper())
    private var shownUri: String? = null
    private var dragging = false
    private var favorite = false
    private val night = Color.parseColor("#1D0F47")
    private val halo = GradientDrawable().apply {
        gradientType = GradientDrawable.RADIAL_GRADIENT
    }

    private lateinit var art: ImageView
    private lateinit var songTitle: TextView
    private lateinit var artist: TextView
    private lateinit var bar: SeekBar
    private lateinit var elapsed: TextView
    private lateinit var total: TextView
    private lateinit var shuffle: ImageView
    private lateinit var play: ImageView
    private lateinit var repeat: ImageView
    private lateinit var heart: ImageView

    private val tick = object : Runnable {
        override fun run() {
            progress()
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Carré : le cadre suit la pochette au lieu de remplir toute la hauteur.
        art = object : ImageView(context) {
            override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                val side = minOf(View.MeasureSpec.getSize(widthSpec), View.MeasureSpec.getSize(heightSpec))
                setMeasuredDimension(side, side)
            }
        }.apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = glass(28)
        }
        // Glisser la pochette change de titre.
        var downX = 0f
        art.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_DOWN) downX = event.x
            if (event.action == MotionEvent.ACTION_UP) {
                val dx = event.x - downX
                if (kotlin.math.abs(dx) > dp(60)) SpotifyPlayer.control(context,
                    if (dx < 0) PlaybackService.NEXT else PlaybackService.PREVIOUS)
            }
            true
        }
        songTitle = text("Aucune lecture", 22f)
        artist = text("", 15f).apply { setTextColor(muted) }
        elapsed = text("0:00", 12f)
        total = text("0:00", 12f).apply { gravity = Gravity.END }
        bar = SeekBar(context).apply {
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, value: Int, fromUser: Boolean) {
                    if (fromUser) elapsed.text = time(value.toLong())
                }
                override fun onStartTrackingTouch(s: SeekBar) { dragging = true }
                override fun onStopTrackingTouch(s: SeekBar) {
                    dragging = false
                    val target = s.progress.toLong()
                    SpotifyPlayer.withRemote(context) { it.playerApi.seekTo(target) }
                }
            })
        }
        shuffle = key("shuffle") { SpotifyPlayer.withRemote(context) { it.playerApi.toggleShuffle() } }
        val previous = key("previous") { SpotifyPlayer.control(context, PlaybackService.PREVIOUS) }
        play = key("play") { SpotifyPlayer.control(context, PlaybackService.TOGGLE) }.apply {
            background = glass(40)
        }
        val next = key("next") { SpotifyPlayer.control(context, PlaybackService.NEXT) }
        repeat = key("repeat") { SpotifyPlayer.withRemote(context) { it.playerApi.toggleRepeat() } }
        heart = key("heart") { toggleFavorite() }.apply { visibility = View.GONE }

        // Bouton principal : disque blanc, icône sombre.
        play.background = oval(Color.WHITE)
        play.setImageDrawable(Icon("play", night))
        play.setPadding(dp(24), dp(24), dp(24), dp(24))
        listOf(previous, next).forEach { it.setPadding(dp(14), dp(18), dp(14), dp(18)) }
        bar.progressDrawable = track()
        bar.thumb = oval(Color.WHITE).apply { setSize(dp(14), dp(14)) }
        bar.splitTrack = false

        val page = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(10), dp(22), dp(20))
            addView(text("Fermer", 15f).apply { setOnClickListener { dismiss() } })
            addView(FrameLayout(context).apply {
                background = halo
                setPadding(dp(18), dp(18), dp(18), dp(18))
                // Le rayon du halo suit la taille réelle du cadre.
                addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
                    halo.gradientRadius = maxOf(1, maxOf(r - l, b - t)) * 0.6f
                }
                tintHalo(SpotifyPlayer.art)
                addView(art, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
            }, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(12), 0, dp(4))
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(songTitle)
                    addView(artist)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(heart, LinearLayout.LayoutParams(dp(56), dp(56)))
            })
            addView(bar)
            addView(LinearLayout(context).apply {
                addView(elapsed, LinearLayout.LayoutParams(0, -2, 1f))
                addView(total, LinearLayout.LayoutParams(0, -2, 1f))
            })
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER
                background = glass(48)
                setPadding(dp(8), dp(6), dp(8), dp(6))
                listOf(repeat, previous).forEach {
                    addView(it, LinearLayout.LayoutParams(0, dp(64), 1f))
                }
                addView(play, LinearLayout.LayoutParams(dp(84), dp(84)))
                listOf(next, shuffle).forEach {
                    addView(it, LinearLayout.LayoutParams(0, dp(64), 1f))
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(8) })
            addView(text("Options  •••", 15f).apply {
                gravity = Gravity.CENTER
                setOnClickListener { options() }
            })
        }
        setContentView(FrameLayout(context).apply {
            fitsSystemWindows = true
            val ui = context.getSharedPreferences("ui", Context.MODE_PRIVATE)
            SpotifyPlayer.art?.let { Aurora.tintFrom(it) }
            addView(Aurora(context, ui.getInt("theme", 0), ui.getBoolean("animated", true)),
                FrameLayout.LayoutParams(-1, -1))
            // Voile sombre pour que le texte reste lisible sur les pochettes claires.
            addView(View(context).apply { setBackgroundColor(0x55000000) },
                FrameLayout.LayoutParams(-1, -1))
            addView(page, FrameLayout.LayoutParams(-1, -1))
        })
        window?.setLayout(-1, -1)
        if (context.getSharedPreferences("ui", Context.MODE_PRIVATE).getBoolean("awake", false))
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onStart() {
        super.onStart()
        if (android.os.Build.VERSION.SDK_INT >= 30)
            window?.insetsController?.hide(WindowInsets.Type.systemBars())
        SpotifyPlayer.onState = { update() }
        SpotifyPlayer.withRemote(context) { update() }
        handler.post(tick)
    }

    override fun onStop() {
        SpotifyPlayer.onState = null
        handler.removeCallbacks(tick)
        super.onStop()
    }

    private fun update() {
        val state = SpotifyPlayer.state ?: return
        val track = state.track ?: return
        songTitle.text = track.name
        artist.text = track.artist.name
        play.setImageDrawable(Icon(if (state.isPaused) "play" else "pause", night))
        shuffle.alpha = if (state.playbackOptions.isShuffling) 1f else 0.4f
        repeat.alpha = if (state.playbackOptions.repeatMode == 0) 0.4f else 1f
        repeat.setImageDrawable(Icon(if (state.playbackOptions.repeatMode == 1) "repeat1" else "repeat", accent))
        val scale = if (state.isPaused) 0.84f else 1f
        art.animate().scaleX(scale).scaleY(scale).setDuration(350).start()
        progress()
        if (track.uri == shownUri) return
        shownUri = track.uri
        art.setImageDrawable(null)
        heart.visibility = View.GONE
        SpotifyPlayer.withRemote(context) { remote ->
            remote.imagesApi.getImage(track.imageUri).setResultCallback { image ->
                if (shownUri == track.uri) {
                    art.setImageBitmap(rounded(image))
                    tintHalo(image)
                    art.alpha = 0f
                    art.animate().alpha(1f).setDuration(450).start()
                }
            }
            // Le cœur ne s'affiche que si Spotify permet de l'utiliser.
            remote.userApi.getLibraryState(track.uri).setResultCallback { library ->
                if (shownUri == track.uri && (library.canAdd || library.isAdded)) {
                    showFavorite(library.isAdded)
                    heart.visibility = View.VISIBLE
                }
            }
        }
    }

    /** Halo de la couleur moyenne de la pochette, rose par défaut. */
    private fun tintHalo(cover: Bitmap?) {
        var color = accent
        if (cover != null) {
            val hsv = FloatArray(3)
            Color.colorToHSV(Bitmap.createScaledBitmap(cover, 1, 1, true).getPixel(0, 0), hsv)
            if (hsv[1] > 0.12f) hsv[1] = (hsv[1] * 1.5f).coerceAtMost(0.95f)
            hsv[2] = hsv[2].coerceIn(0.7f, 1f)
            color = Color.HSVToColor(hsv)
        }
        val rgb = color and 0x00FFFFFF
        halo.colors = intArrayOf(rgb or (0xB0 shl 24), rgb or (0x50 shl 24), rgb)
    }

    /** Barre de progression en dégradé rose vers turquoise. */
    private fun track(): LayerDrawable {
        fun pill(vararg colors: Int) = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT, colors).apply { cornerRadius = dp(3).toFloat() }
        val done = pill(accent, Color.parseColor("#9BF0F7"))
        return LayerDrawable(arrayOf(pill(0x33FFFFFF, 0x33FFFFFF),
            ClipDrawable(done, Gravity.START, ClipDrawable.HORIZONTAL))).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
            for (i in 0..1) {
                setLayerHeight(i, dp(6))
                setLayerGravity(i, Gravity.CENTER_VERTICAL or Gravity.FILL_HORIZONTAL)
            }
        }
    }

    private fun oval(color: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

    private fun rounded(image: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        val radius = image.width * 0.07f
        Canvas(out).drawRoundRect(0f, 0f, image.width.toFloat(), image.height.toFloat(),
            radius, radius, paint)
        return out
    }

    /** Menu en verre qui monte du bas de l'écran. */
    private fun options() {
        val track = SpotifyPlayer.state?.track ?: return
        val link = "https://open.spotify.com/track/" + track.uri.substringAfterLast(':')
        val sheet = Dialog(context, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar)
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(14), dp(22), dp(14))
            background = GradientDrawable().apply {
                setColor(0xF02A1650.toInt())
                setStroke(dp(1), 0x55FFFFFF)
                cornerRadius = dp(28).toFloat()
            }
        }
        fun item(name: String, action: () -> Unit) = panel.addView(text(name, 17f).apply {
            setPadding(0, dp(14), 0, dp(14))
            setOnClickListener { sheet.dismiss(); action() }
        })
        item("Détails du titre") {
            AlertDialog.Builder(context).setTitle(track.name)
                .setMessage("${track.artist.name}\nAlbum : ${track.album.name}\nDurée : ${time(track.duration)}")
                .setPositiveButton("OK", null).show()
        }
        item("Égaliseur") { showEqualizer(context) }
        item(SleepTimer.label()) { SleepTimer.choose(context) }
        item("Volume") {
            context.getSystemService(AudioManager::class.java).adjustStreamVolume(
                AudioManager.STREAM_MUSIC, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)
        }
        item("Partager") {
            context.startActivity(Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link), null))
        }
        item("Ouvrir dans Spotify") {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
        }
        sheet.setContentView(panel)
        sheet.window?.setBackgroundDrawableResource(android.R.color.transparent)
        sheet.window?.setGravity(Gravity.BOTTOM)
        sheet.show()
        sheet.window?.setLayout(-1, -2)
    }

    private fun progress() {
        val duration = SpotifyPlayer.state?.track?.duration ?: return
        total.text = time(duration)
        if (dragging) return
        bar.max = duration.toInt()
        bar.progress = SpotifyPlayer.position().toInt()
        elapsed.text = time(SpotifyPlayer.position())
    }

    private fun toggleFavorite() {
        val uri = shownUri ?: return
        val add = !favorite
        SpotifyPlayer.withRemote(context) { remote ->
            val call = if (add) remote.userApi.addToLibrary(uri)
                else remote.userApi.removeFromLibrary(uri)
            call.setResultCallback { if (shownUri == uri) showFavorite(add) }
        }
    }

    private fun showFavorite(value: Boolean) {
        favorite = value
        heart.setImageDrawable(Icon(if (value) "heartFull" else "heart", accent))
    }

    private fun time(ms: Long) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)
    private fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()

    private fun glass(radius: Int) =
        Neon(dp(radius).toFloat(), context.resources.displayMetrics.density)

    private fun text(value: String, size: Float) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(Color.WHITE)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setPadding(0, dp(6), 0, dp(6))
    }

    private fun key(name: String, action: () -> Unit) = ImageView(context).apply {
        setImageDrawable(Icon(name, accent))
        val space = if (name == "play") 16 else 18
        setPadding(dp(space), dp(space), dp(space), dp(space))
        setOnClickListener { action() }
    }
}

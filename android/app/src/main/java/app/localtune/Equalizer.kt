package app.localtune

import android.app.Dialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.*
import android.media.audiofx.AudioEffect
import android.media.audiofx.Equalizer
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import uniffi.musiccore.setEqBand

/** Égaliseur appliqué à la session audio que Spotify annonce au système. */
object Eq {
    private var effect: Equalizer? = null
    private var listening = false
    private var spotifyStatus = "En attente de Spotify"
    val status: String
        get() = if (PlaybackService.local) "Égaliseur Sillon : lecture directe" else spotifyStatus
    var onChange: (() -> Unit)? = null

    private fun prefs(c: Context) = c.getSharedPreferences("eq", Context.MODE_PRIVATE)
    fun enabled(c: Context) = prefs(c).getBoolean("on", true)

    fun use(c: Context, session: Int) = attach(c.applicationContext, session)

    fun listen(context: Context) {
        val app = context.applicationContext
        if (!listening) {
            listening = true
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    if (i.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME) != "com.spotify.music") return
                    val id = i.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, 0)
                    if (id <= 0) return
                    if (i.action == AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION) {
                        prefs(app).edit().putInt("session", id).apply()
                        attach(app, id)
                    }
                }
            }
            val filter = IntentFilter(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
            if (Build.VERSION.SDK_INT >= 33)
                app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            else app.registerReceiver(receiver, filter)
        }
        val last = prefs(app).getInt("session", 0)
        if (effect == null && last > 0) attach(app, last)
    }

    private fun attach(c: Context, session: Int) {
        effect?.release()
        effect = runCatching { Equalizer(0, session) }.getOrNull()
        spotifyStatus = if (effect != null) "Session Spotify détectée" else "Ce téléphone refuse l'égaliseur"
        apply(c)
        onChange?.invoke()
    }

    fun bands() = if (PlaybackService.local) 5 else effect?.numberOfBands?.toInt() ?: 5

    fun label(band: Int): String {
        if (PlaybackService.local) return arrayOf("60", "230", "910", "3k", "14k")[band]
        val hz = effect?.getCenterFreq(band.toShort())?.div(1000)
            ?: intArrayOf(60, 230, 910, 3600, 14000)[band]
        return if (hz >= 1000) "${hz / 1000}k" else "$hz"
    }

    /** Niveau entre -1 et 1. */
    fun level(c: Context, band: Int) = prefs(c).getFloat("band$band", 0f)

    fun setLevel(c: Context, band: Int, value: Float) {
        prefs(c).edit().putFloat("band$band", value).apply()
        apply(c)
    }

    fun setEnabled(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean("on", on).apply()
        apply(c)
    }

    /** Curseurs -1..1 vers ±12 dB pour le moteur Rust. */
    fun push(c: Context) {
        for (band in 0 until 5) {
            setEqBand(band.toUByte(), if (enabled(c)) level(c, band) * 12f else 0f)
        }
    }

    private fun apply(c: Context) {
        push(c)
        val eq = effect ?: return
        runCatching {
            val (low, high) = eq.bandLevelRange.map { it.toInt() }
            for (band in 0 until eq.numberOfBands) {
                val v = level(c, band)
                eq.setBandLevel(band.toShort(), (if (v >= 0) v * high else -v * low).toInt().toShort())
            }
            eq.setEnabled(enabled(c))
        }.onFailure { spotifyStatus = "Session perdue : relancez Spotify" }
    }
}

private class Sliders(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        strokeCap = Paint.Cap.ROUND
    }

    override fun onDraw(canvas: Canvas) {
        val step = width.toFloat() / Eq.bands()
        val top = 20 * d
        val bottom = height - 30 * d
        for (band in 0 until Eq.bands()) {
            val x = step * (band + 0.5f)
            val y = (top + bottom) / 2 - Eq.level(context, band) * (bottom - top) / 2
            paint.strokeWidth = 6 * d
            paint.color = 0x40FFFFFF
            canvas.drawLine(x, top, x, bottom, paint)
            paint.color = 0xFF9BF0F7.toInt()
            canvas.drawLine(x, y, x, bottom, paint)
            paint.color = 0x55F5A3F7
            canvas.drawCircle(x, y, 15 * d, paint)
            paint.color = 0xFFF5A3F7.toInt()
            canvas.drawCircle(x, y, 9 * d, paint)
            paint.color = Color.WHITE
            paint.textSize = 13 * d
            canvas.drawText(Eq.label(band), x, height - 6 * d, paint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        parent.requestDisallowInterceptTouchEvent(true)
        val band = (event.x / width * Eq.bands()).toInt().coerceIn(0, Eq.bands() - 1)
        val top = 20 * d
        val span = height - 50 * d
        Eq.setLevel(context, band, (1 - 2 * (event.y - top) / span).coerceIn(-1f, 1f))
        invalidate()
        return true
    }
}

fun showEqualizer(context: Context) {
    Eq.listen(context)
    val d = context.resources.displayMetrics.density
    fun dp(v: Int) = (v * d).toInt()
    fun text(size: Float) = TextView(context).apply {
        textSize = size
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        setPadding(0, dp(10), 0, dp(10))
    }
    val sliders = Sliders(context)
    val status = text(13f).apply { text = Eq.status }
    val power = text(16f)
    fun refresh() {
        power.text = if (Eq.enabled(context)) "Égaliseur : activé" else "Égaliseur : coupé"
        status.text = Eq.status
        sliders.invalidate()
    }
    power.setOnClickListener { Eq.setEnabled(context, !Eq.enabled(context)); refresh() }
    val reset = text(16f).apply {
        text = "Remettre à zéro"
        setOnClickListener {
            for (band in 0 until Eq.bands()) Eq.setLevel(context, band, 0f)
            refresh()
        }
    }
    val panel = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(18), dp(18), dp(18))
        background = android.graphics.drawable.LayerDrawable(arrayOf(
            android.graphics.drawable.GradientDrawable().apply {
                setColor(0xF01D0F47.toInt())
                cornerRadius = dp(28).toFloat()
            }, Neon(dp(28).toFloat(), d)))
        addView(text(20f).apply { text = "Égaliseur" })
        addView(sliders, LinearLayout.LayoutParams(-1, dp(240)))
        addView(status)
        addView(power)
        addView(reset)
    }
    refresh()
    Dialog(context, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar).apply {
        setContentView(panel)
        window?.setBackgroundDrawableResource(android.R.color.transparent)
        Eq.onChange = { refresh() }
        setOnDismissListener { Eq.onChange = null }
        show()
        window?.setLayout(-1, -2)
    }
}

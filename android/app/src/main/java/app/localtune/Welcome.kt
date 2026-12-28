package app.localtune

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.*

private fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()

private fun Context.text(value: String, size: Float, color: Int = Color.WHITE) = TextView(this).apply {
    text = value
    textSize = size
    setTextColor(color)
    gravity = Gravity.CENTER
    setPadding(dp(12), dp(10), dp(12), dp(10))
}

private fun Context.logo() = ImageView(this).apply {
    setImageResource(R.mipmap.ic_launcher)
    contentDescription = "Logo Sillon"
}

/** Petit rebond quand on appuie, sans gêner le clic. */
fun pressable(view: View) {
    view.setOnTouchListener { v, event ->
        val scale = if (event.action == MotionEvent.ACTION_DOWN) 0.95f
            else if (event.action == MotionEvent.ACTION_UP ||
                event.action == MotionEvent.ACTION_CANCEL) 1f else null
        if (scale != null) v.animate().scaleX(scale).scaleY(scale).setDuration(100).start()
        false
    }
}

/** Animation de lancement : le logo tourne comme un disque, puis s'efface. */
fun playIntro(activity: Activity) {
    val root = activity.window.decorView as ViewGroup
    val logo = activity.logo().apply { scaleX = 0.4f; scaleY = 0.4f; alpha = 0f }
    val name = activity.text("Sillon", 30f).apply { alpha = 0f; translationY = activity.dp(20).toFloat() }
    val overlay = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setBackgroundColor(0xFF120A2A.toInt())
        isClickable = true
        addView(logo, LinearLayout.LayoutParams(activity.dp(160), activity.dp(160)))
        addView(name)
    }
    root.addView(overlay, ViewGroup.LayoutParams(-1, -1))
    logo.animate().alpha(1f).scaleX(1f).scaleY(1f).rotation(360f).setDuration(900)
        .setInterpolator(OvershootInterpolator()).start()
    name.animate().alpha(1f).translationY(0f).setStartDelay(450).setDuration(450).start()
    overlay.animate().alpha(0f).setStartDelay(1400).setDuration(350).withEndAction {
        root.removeView(overlay)
        val prefs = activity.getSharedPreferences("ui", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("welcomed", false) && !activity.isFinishing) showOnboarding(activity)
    }.start()
}

fun showOnboarding(context: Context) {
    val pages = listOf(
        "Bienvenue dans Sillon" to "Ta musique, tes thèmes et ton style dans une seule application.",
        "Sans abonnement : Audius" to "Sur l'accueil, touche « Audius » pour chercher et écouter. Aucun compte à créer.",
        "Avec Spotify (Premium)" to "Installe Spotify, puis ouvre Paramètres → Compte Spotify, ajoute ton Client ID et synchronise.",
        "Personnalise tout" to "Paramètres → Apparence pour les thèmes. Profil, égaliseur et minuterie t'attendent aussi.")
    var index = 0
    val title = context.text("", 26f)
    val body = context.text("", 16f, 0xFFCFC3F2.toInt())
    val dots = context.text("", 18f)
    val next = context.text("Suivant", 17f).apply {
        background = Neon(context.dp(24).toFloat(), context.resources.displayMetrics.density)
        setPadding(context.dp(20), context.dp(18), context.dp(20), context.dp(18))
    }
    val card = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        addView(context.logo(), LinearLayout.LayoutParams(context.dp(120), context.dp(120)))
        addView(title)
        addView(body)
    }
    val dialog = Dialog(context, android.R.style.Theme_DeviceDefault_NoActionBar)
    fun render() {
        title.text = pages[index].first
        body.text = pages[index].second
        dots.text = pages.indices.joinToString("  ") { if (it == index) "●" else "○" }
        next.text = if (index == pages.lastIndex) "Commencer" else "Suivant"
        card.alpha = 0f
        card.translationX = context.dp(60).toFloat()
        card.animate().alpha(1f).translationX(0f).setDuration(300).start()
    }
    next.setOnClickListener {
        if (index < pages.lastIndex) { index++; render() } else dialog.dismiss()
    }
    pressable(next)
    dialog.setContentView(LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(0xFF1D0F47.toInt())
        setPadding(context.dp(24), context.dp(48), context.dp(24), context.dp(32))
        addView(card, LinearLayout.LayoutParams(-1, 0, 1f))
        addView(dots)
        addView(next, LinearLayout.LayoutParams(-1, -2))
    })
    dialog.setOnDismissListener {
        context.getSharedPreferences("ui", Context.MODE_PRIVATE).edit().putBoolean("welcomed", true).apply()
    }
    dialog.show()
    render()
}

private fun page(context: Context, heading: String, build: (LinearLayout) -> Unit) {
    val list = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(context.dp(16), context.dp(48), context.dp(16), context.dp(32))
        addView(context.text(heading, 24f))
    }
    build(list)
    Dialog(context, android.R.style.Theme_DeviceDefault_NoActionBar).apply {
        setContentView(ScrollView(context).apply {
            setBackgroundColor(0xFF1D0F47.toInt())
            addView(list)
        })
        show()
    }
}

fun showFaq(context: Context) = page(context, "Questions fréquentes") { list ->
    listOf(
        "Faut-il un abonnement ?" to "Non pour Audius. Oui, Spotify Premium, pour choisir un titre Spotify.",
        "Pourquoi un artiste manque-t-il sur Audius ?" to "Son catalogue est différent et bien plus petit que celui de Spotify.",
        "Les pochettes sont des initiales ?" to "Relance une synchronisation Spotify complète.",
        "Spotify répond HTTP 429 ?" to "Trop de demandes. Attends le délai indiqué avant de réessayer.",
        "L'égaliseur reste en attente ?" to "Arrête Spotify, ouvre Sillon, puis relance un titre.",
        "Discord affiche aussi Spotify ?" to "Coupe l'affichage Spotify dans les Connexions de Discord."
    ).forEach { (question, answer) ->
        val reply = context.text(answer, 15f, 0xFFCFC3F2.toInt()).apply { visibility = View.GONE }
        val head = context.text(question, 16f).apply {
            background = Neon(context.dp(20).toFloat(), context.resources.displayMetrics.density)
            setPadding(context.dp(18), context.dp(18), context.dp(18), context.dp(18))
            setOnClickListener {
                val open = reply.visibility == View.GONE
                reply.visibility = if (open) View.VISIBLE else View.GONE
                reply.alpha = 0f
                reply.animate().alpha(1f).setDuration(250).start()
            }
        }
        pressable(head)
        list.addView(head)
        list.addView(reply)
    }
}

fun showAbout(context: Context) = page(context, "À propos") { list ->
    list.addView(context.logo(), LinearLayout.LayoutParams(-1, context.dp(130)))
    list.addView(context.text("Sillon 0.1\nLecteur musical personnel.", 17f))
    list.addView(context.text("Audius : Sillon lit lui-même le son.\nSpotify : la lecture passe par l'application Spotify.\n" +
        "Ton profil et ton historique restent sur le téléphone.", 14f, 0xFFCFC3F2.toInt()))
}

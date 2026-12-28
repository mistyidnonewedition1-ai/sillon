package app.localtune

import android.animation.ArgbEvaluator
import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.view.View
import kotlin.math.cos
import kotlin.math.sin

val THEMES = listOf("Verre néon", "Pochette", "Nuit", "Océan", "Sakura", "Émeraude", "Coucher de soleil", "Noir", "Cyberpunk", "Lave", "Lavande", "Glacier", "Glass", "Spotify")

/** Fond vivant : halos qui dérivent et prennent les couleurs de la pochette. */
private object ColorUtils {
    fun mix(a: Int, b: Int, part: Float) = ArgbEvaluator().evaluate(part, a, b) as Int
}

class Aurora(context: Context, private val theme: Int, private val animated: Boolean) : View(context) {
    companion object {
        private var tint: IntArray? = null

        fun tintFrom(cover: Bitmap) {
            val small = Bitmap.createScaledBitmap(cover, 2, 2, true)
            val hsv = FloatArray(3)
            tint = IntArray(4) { i ->
                Color.colorToHSV(small.getPixel(i % 2, i / 2), hsv)
                if (hsv[1] > 0.12f) hsv[1] = (hsv[1] * 1.5f).coerceAtMost(0.95f)
                hsv[2] = if (i == 0) 0.22f else hsv[2].coerceIn(0.6f, 0.9f)
                Color.HSVToColor(hsv)
            }
        }
    }

    private var colors = when (theme) {
        1 -> intArrayOf(0xFF2B0F63.toInt(), 0xFF9B3DFF.toInt(), 0xFFFF3FC4.toInt(), 0xFF5B4BFF.toInt())
        2 -> intArrayOf(0xFF0B0914.toInt(), 0xFF4B2A7A.toInt(), 0xFF1D2B64.toInt(), 0xFF5A1E4E.toInt())
        3 -> intArrayOf(0xFF06213F.toInt(), 0xFF0E7490.toInt(), 0xFF2563EB.toInt(), 0xFF14B8A6.toInt())
        4 -> intArrayOf(0xFF3B1031.toInt(), 0xFFF472B6.toInt(), 0xFFFB7185.toInt(), 0xFFC084FC.toInt())
        5 -> intArrayOf(0xFF052E24.toInt(), 0xFF059669.toInt(), 0xFF0D9488.toInt(), 0xFF65A30D.toInt())
        6 -> intArrayOf(0xFF2E0B2F.toInt(), 0xFFF97316.toInt(), 0xFFDB2777.toInt(), 0xFF7C3AED.toInt())
        7 -> intArrayOf(0xFF000000.toInt(), 0xFF1F1F2E.toInt(), 0xFF16161F.toInt(), 0xFF22222E.toInt())
        8 -> intArrayOf(0xFF0A0324.toInt(), 0xFFFF00A8.toInt(), 0xFF00E5FF.toInt(), 0xFFF9F871.toInt())
        9 -> intArrayOf(0xFF1A0503.toInt(), 0xFFDC2626.toInt(), 0xFFEA580C.toInt(), 0xFF7F1D1D.toInt())
        10 -> intArrayOf(0xFF1E1B3A.toInt(), 0xFFA78BFA.toInt(), 0xFF818CF8.toInt(), 0xFFC4B5FD.toInt())
        11 -> intArrayOf(0xFF0B1B2B.toInt(), 0xFF7DD3FC.toInt(), 0xFF38BDF8.toInt(), 0xFFA5B4FC.toInt())
        else -> intArrayOf(0xFF1D0F47.toInt(), 0xFF8A2BE2.toInt(), 0xFFC026A8.toInt(), 0xFF1E5AA8.toInt())
    }
    init {
        Neon.style = when (theme) { 12 -> 1; 13 -> 2; else -> 0 }
        val edges = arrayOf(
            intArrayOf(0xFFE040FB.toInt(), 0xFF22D3EE.toInt()),
            intArrayOf(0xFFE040FB.toInt(), 0xFF22D3EE.toInt()),
            intArrayOf(0xFFE040FB.toInt(), 0xFF22D3EE.toInt()),
            intArrayOf(0xFF38BDF8.toInt(), 0xFF2DD4BF.toInt()),
            intArrayOf(0xFFF9A8D4.toInt(), 0xFFFBCFE8.toInt()),
            intArrayOf(0xFF34D399.toInt(), 0xFFA3E635.toInt()),
            intArrayOf(0xFFFB923C.toInt(), 0xFFF472B6.toInt()),
            intArrayOf(0xFF8B8BA7.toInt(), 0xFFC7C7DA.toInt()),
            intArrayOf(0xFFFF2BD6.toInt(), 0xFFF9F871.toInt()),
            intArrayOf(0xFFF87171.toInt(), 0xFFFBBF24.toInt()),
            intArrayOf(0xFFC4B5FD.toInt(), 0xFFE9D5FF.toInt()),
            intArrayOf(0xFFBAE6FD.toInt(), 0xFFE0F2FE.toInt()))
        val edge = edges.getOrElse(theme) { edges[0] }
        Neon.first = edge[0]
        Neon.second = edge[1]
    }
    private var from = colors
    private var target: IntArray? = null
    private var changedAt = 0L
    private var halos = shaders()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun shaders() = (1..3).map { i ->
        RadialGradient(0f, 0f, 1f, colors[i], colors[i] and 0x00FFFFFF, Shader.TileMode.CLAMP)
    }

    private fun blend() {
        if (theme != 1 && theme < 12) return // Seul « Pochette » suit la pochette.
        val next = tint ?: return
        if (next !== target) {
            target = next
            from = colors.copyOf()
            changedAt = SystemClock.uptimeMillis()
        }
        if (colors.contentEquals(next)) return
        val f = if (animated) ((SystemClock.uptimeMillis() - changedAt) / 900f).coerceAtMost(1f) else 1f
        colors = if (f >= 1f) next.copyOf()
            else IntArray(4) { ArgbEvaluator().evaluate(f, from[it], next[it]) as Int }
        halos = shaders()
    }

    override fun onDraw(canvas: Canvas) {
        blend()
        if (theme >= 12) {
            // Fond type Spotify : couleur de la pochette en haut, fondue dans le noir.
            val dark = 0xFF121212.toInt()
            val top = if (tint != null) colors[1] else 0xFF3B2A6B.toInt()
            canvas.drawColor(dark)
            paint.shader = LinearGradient(0f, 0f, 0f, height * 0.6f,
                ColorUtils.mix(top, dark, 0.25f), dark, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, width.toFloat(), height * 0.6f, paint)
            paint.shader = null
            postInvalidateDelayed(500)
            return
        }
        canvas.drawColor(colors[0])
        val t = if (animated) SystemClock.uptimeMillis() % 600_000 / 2500f else 1f
        halos.forEachIndexed { i, halo ->
            val x = width * (0.5f + 0.45f * sin(t * (0.6f + i * 0.2f) + i * 2))
            val y = height * (0.2f + i * 0.3f + 0.12f * cos(t * 0.7f + i))
            val size = width * (0.85f + 0.15f * sin(t * 1.3f + i))
            paint.shader = halo
            canvas.save()
            canvas.translate(x, y)
            canvas.scale(size, size)
            canvas.drawCircle(0f, 0f, 1f, paint)
            canvas.restore()
        }
        // Grands cercles translucides, comme des reflets.
        paint.shader = null
        listOf(0.08f to 0.18f, 0.92f to 0.45f, 0.25f to 0.88f).forEachIndexed { i, (px, py) ->
            val drift = width * 0.03f * sin(t * 0.8f + i)
            paint.color = 0x14B794F6
            canvas.drawCircle(width * px + drift, height * py, width * (0.22f + i * 0.06f), paint)
        }
        paint.color = Color.BLACK
        if (animated) postInvalidateDelayed(33)
    }
}

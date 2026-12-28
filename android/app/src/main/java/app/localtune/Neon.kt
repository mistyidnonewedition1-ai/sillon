package app.localtune

import android.graphics.*
import android.graphics.drawable.Drawable

/** Verre néon : halo violet-turquoise, dégradé translucide et contour clair. */
class Neon(private val radius: Float, private val density: Float, private val bright: Boolean = true) : Drawable() {
    companion object {
        var first = 0xFFE040FB.toInt()
        var second = 0xFF22D3EE.toInt()
        var style = 0 // 0 néon, 1 verre, 2 Spotify
        var accent = 0 // 0 : couleurs du thème
        var round = 1f
        var glow = 1f
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()

    private fun gradient(a: Int, b: Int) = LinearGradient(box.left, box.bottom, box.right, box.top,
        a, b, Shader.TileMode.CLAMP)

    override fun draw(canvas: Canvas) {
        val inset = 4 * density
        box.set(bounds)
        box.inset(inset, inset)
        if (style != 0) {
            val r = radius * round * if (style == 2) 0.45f else 1f
            paint.shader = null
            paint.style = Paint.Style.FILL
            paint.color = if (style == 2) 0xFF242424.toInt() else 0x1FFFFFFF
            canvas.drawRoundRect(box, r, r, paint)
            if (style == 1) {
                // Reflet en haut et bord fin, comme une plaque de verre.
                paint.shader = LinearGradient(box.left, box.top, box.right, box.bottom,
                    intArrayOf(0x33FFFFFF, 0x05FFFFFF, 0x14FFFFFF), null, Shader.TileMode.CLAMP)
                paint.color = Color.WHITE
                canvas.drawRoundRect(box, r, r, paint)
                paint.shader = null
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = density
                paint.color = if (accent != 0) accent else 0x55FFFFFF
                canvas.drawRoundRect(box, r, r, paint)
            }
            paint.color = Color.BLACK
            return
        }
        // Halo : contours de plus en plus larges et transparents.
        paint.style = Paint.Style.STROKE
        paint.shader = gradient(if (accent != 0) accent else first, if (accent != 0) accent else second)
        for ((width, alpha) in listOf(8f to 18, 5f to 32, 3f to 55)) {
            paint.strokeWidth = width * density
            paint.alpha = (alpha * glow).toInt().coerceAtMost(255)
            canvas.drawRoundRect(box, radius * round, radius * round, paint)
        }
        paint.alpha = 255
        paint.style = Paint.Style.FILL
        paint.shader = if (bright) gradient(0x73A24BE0, 0x6636B7C9) else gradient(0x99301452.toInt(), 0x99123A52.toInt())
        canvas.drawRoundRect(box, radius * round, radius * round, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.3f * density
        paint.shader = gradient(light(if (accent != 0) accent else first), light(if (accent != 0) accent else second))
        canvas.drawRoundRect(box, radius * round, radius * round, paint)
    }

    private fun light(color: Int) = Color.rgb((Color.red(color) + 255) / 2,
        (Color.green(color) + 255) / 2, (Color.blue(color) + 255) / 2)

    override fun getOutline(outline: Outline) = outline.setRoundRect(bounds, radius * round)
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: ColorFilter?) {}
    @Deprecated("Requis par Drawable")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

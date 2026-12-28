package app.localtune

import android.graphics.*
import android.graphics.drawable.Drawable

/** Icônes dessinées sur une grille 24×24 : aucun emoji. */
class Icon(private val name: String, private val color: Int) : Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = this@Icon.color }
    private val line = Paint(fill).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    override fun draw(c: Canvas) {
        val size = minOf(bounds.width(), bounds.height()).toFloat()
        c.save()
        c.translate(bounds.exactCenterX() - size / 2, bounds.exactCenterY() - size / 2)
        c.scale(size / 24, size / 24)
        fun path(paint: Paint, vararg p: Float) {
            val path = Path().apply {
                moveTo(p[0], p[1])
                for (i in 2 until p.size step 2) lineTo(p[i], p[i + 1])
                if (paint === fill) close()
            }
            c.drawPath(path, paint)
        }
        when (name) {
            "play" -> path(fill, 8f, 5f, 19f, 12f, 8f, 19f)
            "pause" -> {
                c.drawRect(7f, 5f, 10.5f, 19f, fill)
                c.drawRect(13.5f, 5f, 17f, 19f, fill)
            }
            "next" -> { path(fill, 6f, 6f, 15f, 12f, 6f, 18f); c.drawRect(16f, 6f, 18f, 18f, fill) }
            "previous" -> { path(fill, 18f, 6f, 9f, 12f, 18f, 18f); c.drawRect(6f, 6f, 8f, 18f, fill) }
            "shuffle" -> {
                path(line, 4f, 7f, 8f, 7f, 15f, 17f, 20f, 17f)
                path(line, 4f, 17f, 8f, 17f, 15f, 7f, 20f, 7f)
                path(line, 17.5f, 4.5f, 20f, 7f, 17.5f, 9.5f)
                path(line, 17.5f, 14.5f, 20f, 17f, 17.5f, 19.5f)
            }
            "repeat", "repeat1" -> {
                path(line, 5f, 11f, 5f, 7f, 19f, 7f)
                path(line, 16.5f, 4.5f, 19f, 7f, 16.5f, 9.5f)
                path(line, 19f, 13f, 19f, 17f, 5f, 17f)
                path(line, 7.5f, 14.5f, 5f, 17f, 7.5f, 19.5f)
                if (name == "repeat1") path(line, 11f, 10.5f, 12.5f, 9.5f, 12.5f, 14.5f)
            }
            "heart", "heartFull" -> {
                val heart = Path().apply {
                    moveTo(12f, 20f)
                    cubicTo(2f, 13f, 3f, 5f, 8f, 5f)
                    cubicTo(10f, 5f, 11f, 6f, 12f, 8f)
                    cubicTo(13f, 6f, 14f, 5f, 16f, 5f)
                    cubicTo(21f, 5f, 22f, 13f, 12f, 20f)
                }
                c.drawPath(heart, if (name == "heart") line else fill)
            }
            "home" -> path(line, 4f, 11f, 12f, 4f, 20f, 11f, 20f, 20f, 4f, 20f, 4f, 11f)
            "search" -> { c.drawCircle(10.5f, 10.5f, 6f, line); path(line, 15f, 15f, 20f, 20f) }
            "library" -> {
                path(line, 5f, 4f, 5f, 20f)
                path(line, 10f, 4f, 10f, 20f)
                path(line, 14f, 5f, 19f, 20f)
            }
            "settings" -> {
                for (y in listOf(7f, 12f, 17f)) path(line, 4f, y, 20f, y)
                c.drawCircle(9f, 7f, 2.2f, fill)
                c.drawCircle(16f, 12f, 2.2f, fill)
                c.drawCircle(8f, 17f, 2.2f, fill)
            }
        }
        c.restore()
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: ColorFilter?) {}
    @Deprecated("Requis par Drawable")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

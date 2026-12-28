package app.localtune

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.io.File
import java.net.URL
import java.util.concurrent.Executors

/** Pochettes : cache mémoire, puis disque, puis réseau. */
object Covers {
    private val memory = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val pool = Executors.newFixedThreadPool(4)
    private val main = Handler(Looper.getMainLooper())

    fun load(view: ImageView, url: String?) {
        view.tag = url
        if (url.isNullOrEmpty()) return
        memory.get(url)?.let { view.setImageBitmap(it); return }
        val dir = view.context.cacheDir
        pool.execute {
            runCatching {
                val file = File(dir, "cover-" + url.hashCode())
                if (!file.exists()) {
                    val bytes = URL(url).openStream().use { it.readBytes() }
                    file.writeBytes(bytes)
                }
                val bitmap = BitmapFactory.decodeFile(file.path)
                    ?: return@execute run { file.delete() }.let {}
                memory.put(url, bitmap)
                main.post { if (view.tag == url) view.setImageBitmap(bitmap) }
            }
        }
    }
}

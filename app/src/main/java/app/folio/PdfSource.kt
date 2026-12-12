package app.folio

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/** A PDF file copied into the app cache, rendered with the platform's PdfRenderer (pdfium). Rendered pages go in [cache]. */
class PdfSource(override val id: Int, override val file: File, val name: String, private val cache: BitmapCache) : PageSource {
    private val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer: PdfRenderer = try {
        PdfRenderer(pfd)
    } catch (e: Exception) {
        pfd.close()
        throw e
    }
    private val lock = Mutex()
    @Volatile private var closed = false

    /** From Android 15 PdfRenderer knows whether the file has a form; before that it might. */
    override val mayHaveForm: Boolean =
        android.os.Build.VERSION.SDK_INT < 35 || renderer.pdfFormType != PdfRenderer.PDF_FORM_TYPE_NONE

    override val sizes: List<Pair<Float, Float>> = (0 until renderer.pageCount).map { i ->
        renderer.openPage(i).use { it.width.toFloat() to it.height.toFloat() }
    }

    override suspend fun render(index: Int, widthPx: Int): Bitmap? {
        val key = "$id:$index:$widthPx"
        cache.get(key)?.let { return it }
        return lock.withLock {
            if (closed) return null
            withContext(Dispatchers.IO) {
                runCatching {
                    renderer.openPage(index).use { p ->
                        val h = max(1, (widthPx.toFloat() * p.height / p.width).roundToInt())
                        val bmp = Bitmap.createBitmap(widthPx, h, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bmp
                    }
                }.getOrNull()?.also { cache.put(key, it) }
            }
        }
    }

    override fun close() {
        closed = true
        CoroutineScope(Dispatchers.IO).launch {
            lock.withLock {
                runCatching { renderer.close() }
                runCatching { pfd.close() }
            }
        }
    }
}

/** Rendered pages shared by the open document's sources, keyed "source:page:width"; at most [maxBytes]. */
class BitmapCache(maxBytes: Int = (Runtime.getRuntime().maxMemory() / 5).toInt()) {
    private val cache = object : LruCache<String, Bitmap>(maxBytes) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun get(key: String): Bitmap? = cache.get(key)
    fun put(key: String, bmp: Bitmap) { cache.put(key, bmp) }
    fun clear() = cache.evictAll()
}

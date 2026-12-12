package app.folio

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One photographed page: the photo, where its corners are, and how it should look. */
data class ScanPage(val id: Long, val photo: File, val corners: FloatArray, val filter: ScanFilter, val shadows: Boolean) {
    /** Changes whenever the page would look different. */
    val look: String get() = "$id ${corners.joinToString(",")} $filter $shadows"
    override fun equals(other: Any?) = other is ScanPage && look == other.look && photo == other.photo
    override fun hashCode() = look.hashCode()
}

/**
 * A scan in progress: pages taken with the phone's camera app, each with its corners and filter, until
 * they're saved as one PDF. Lives in the view model, so it survives turning the phone; the photos are in
 * cache/scan and are deleted when the scan ends.
 */
class ScanSession(private val ctx: Context, private val scope: CoroutineScope) {
    val dir = File(ctx.cacheDir, "scan").apply { deleteRecursively(); mkdirs() }
    val pages = mutableStateListOf<ScanPage>()
    /** The page shown in Adjust corners, or null for the list of pages. */
    var editing by mutableStateOf<Int?>(null)
    var name by mutableStateOf("Scan " + SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date()))

    /** Where the camera app is writing, and which page it replaces (null: a new page). */
    var shot: File? = null; private set
    var replacing: Int? = null; private set
    /** True until the first photo comes back, so the camera opens once on start. */
    var starting by mutableStateOf(true)

    /** Previews of pages as they'll be saved (about 600 px), by [ScanPage.look]. */
    val previews = mutableStateMapOf<String, ImageBitmap>()
    /** The upright photo of each page at screen size, for dragging corners, by page id. */
    val photos = mutableStateMapOf<Long, ImageBitmap>()
    private val small = HashMap<Long, Bitmap>()
    private val lock = Mutex()
    private var ids = 0L

    fun cameraTarget(replace: Int?): Uri {
        val f = File(dir, "shot-${System.nanoTime()}.jpg")
        shot = f; replacing = replace
        return FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
    }

    /** The camera app came back; [ok] says whether it took a picture. */
    fun shotTaken(ok: Boolean, filter: ScanFilter, shadows: Boolean, onFirstCancel: () -> Unit) {
        val f = shot; shot = null
        val replace = replacing; replacing = null
        if (!ok || f == null || !f.exists() || f.length() == 0L) {
            f?.delete()
            if (pages.isEmpty()) onFirstCancel() else if (replace == null) editing = null
            starting = false
            return
        }
        starting = false
        scope.launch {
            val bmp = withContext(Dispatchers.Default) { ScanEngine.load(f, 1600) } ?: return@launch
            val corners = withContext(Dispatchers.Default) { ScanEngine.detect(bmp) }
            val old = replace?.let { pages.getOrNull(it) }
            val id = old?.id ?: ++ids
            lock.withLock { small[id] = bmp } // the old one may still be on screen; the GC frees it
            photos[id] = bmp.asImageBitmap()
            val page = ScanPage(id, f, corners, old?.filter ?: filter, old?.shadows ?: shadows)
            if (old != null) { old.photo.delete(); pages[replace] = page; editing = replace }
            else { pages.add(page); editing = pages.lastIndex }
        }
    }

    fun update(index: Int, change: (ScanPage) -> ScanPage) {
        pages.getOrNull(index)?.let { pages[index] = change(it) }
    }

    fun remove(index: Int) {
        val p = pages.removeAt(index)
        p.photo.delete()
        scope.launch { lock.withLock { small.remove(p.id) } }
        photos.remove(p.id)
    }

    fun move(from: Int, to: Int) {
        if (from == to || from !in pages.indices || to !in pages.indices) return
        pages.add(to, pages.removeAt(from))
    }

    private val jobs = HashMap<String, Job>()

    /** Makes sure a preview of [page] is coming. */
    fun preview(page: ScanPage) {
        if (previews.containsKey(page.look) || jobs[page.look]?.isActive == true) return
        jobs[page.look] = scope.launch(Dispatchers.Default) {
            val bmp = lock.withLock { small[page.id]?.let { ScanEngine.warp(it, page.corners, 700) } } ?: return@launch
            val out = ScanEngine.filter(bmp, page.filter, page.shadows); bmp.recycle()
            previews[page.look] = out.asImageBitmap()
        }
    }

    /** The five looks of a page, small, for the filter strip. */
    suspend fun filterThumbs(page: ScanPage): Map<ScanFilter, ImageBitmap> = withContext(Dispatchers.Default) {
        val bmp = lock.withLock { small[page.id]?.let { ScanEngine.warp(it, page.corners, 220) } } ?: return@withContext emptyMap()
        ScanFilter.entries.associateWith { ScanEngine.filter(bmp, it, page.shadows).asImageBitmap() }.also { bmp.recycle() }
    }

    /** About how big the PDF will be: a full page of JPEG at this size is 150 to 450 KB depending on the look. */
    val estimate: Long get() = pages.sumOf { p -> when (p.filter) { ScanFilter.BlackWhite -> 160_000L; ScanFilter.Grayscale -> 300_000L; else -> 450_000L } }

    /** Every page at full size, straightened and filtered, as JPEG files in order. */
    suspend fun render(progress: (Int) -> Unit): List<File> = withContext(Dispatchers.Default) {
        pages.toList().mapIndexed { i, p ->
            progress(i + 1)
            val photo = ScanEngine.load(p.photo, 3200) ?: throw java.io.IOException("Page ${i + 1}'s photo couldn't be read")
            val flat = ScanEngine.warp(photo, p.corners); photo.recycle()
            val out = ScanEngine.filter(flat, p.filter, p.shadows); flat.recycle()
            val f = File(dir, "page-${i + 1}.jpg")
            f.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, if (p.filter == ScanFilter.BlackWhite) 70 else 82, it) }
            out.recycle()
            f
        }
    }

    fun end() {
        small.clear()
        dir.deleteRecursively()
    }
}

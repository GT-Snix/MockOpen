package app.folio

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.tom_roush.pdfbox.pdmodel.PDDocument
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Files picked to be joined into one PDF, in order. PDFs and pictures for now; Word, Excel and the
 * other kinds join in as MockOpen learns to turn them into pages.
 */
class CombineSession(private val ctx: Context, private val scope: CoroutineScope) {
    data class Item(val id: Long, val uri: Uri, val name: String, val kind: FileKind, val pages: Int?, val problem: String? = null, val pdf: File? = null)

    companion object { const val MAX = 12 }

    val dir = File(ctx.cacheDir, "combine").apply { deleteRecursively(); mkdirs() }
    val items = mutableStateListOf<Item>()
    var name by mutableStateOf("Combined " + SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date()))
    private var ids = 0L

    val pageCount: Int get() = items.sumOf { it.pages ?: 0 }
    val ready: Boolean get() = items.size >= 2 && items.all { it.problem == null && it.pages != null }

    /** Adds [uris] up to [MAX]; returns how many didn't fit. */
    fun add(uris: List<Uri>): Int {
        val room = (MAX - items.size).coerceAtLeast(0)
        uris.take(room).forEach { uri ->
            val item = Item(++ids, uri, nameOf(uri), FileKind.of(nameOf(uri), ctx.contentResolver.getType(uri)), null)
            items.add(item)
            scope.launch {
                val counted = withContext(Dispatchers.IO) { count(item) }
                val i = items.indexOfFirst { it.id == item.id }
                if (i >= 0) items[i] = counted
            }
        }
        return (uris.size - room).coerceAtLeast(0)
    }

    fun remove(index: Int) { items.removeAt(index) }
    fun move(from: Int, to: Int) { if (from != to && from in items.indices && to in items.indices) items.add(to, items.removeAt(from)) }

    private fun nameOf(uri: Uri): String = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment ?: "File"

    private fun count(item: Item): Item = when (item.kind) {
        FileKind.Image -> item.copy(pages = 1)
        FileKind.Pdf -> try {
            ctx.contentResolver.openFileDescriptor(item.uri, "r")!!.use { fd -> PdfRenderer(fd).use { item.copy(pages = it.pageCount) } }
        } catch (e: SecurityException) {
            item.copy(problem = "Has a password. Open it and remove the password first.")
        } catch (e: Exception) {
            item.copy(problem = "Couldn't read this PDF")
        }
        FileKind.Word -> if (!item.name.substringAfterLast('.').lowercase().let { it == "docx" || it == "docm" || it == "dotx" }) item.copy(problem = "Only .docx Word files can be combined")
        else try {
            // A Word file becomes PDF pages now, so its page count shows and combining is quick.
            val src = File(dir, "word-${item.id}.docx")
            (ctx.contentResolver.openInputStream(item.uri) ?: throw IOException()).use { i -> src.outputStream().use { i.copyTo(it) } }
            val pdf = File(dir, "word-${item.id}.pdf")
            DocxPdf.write(DocxDoc(DocxReader.read(DocxPackage(src)), null, item.name), pdf)
            src.delete()
            android.os.ParcelFileDescriptor.open(pdf, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use { item.copy(pages = it.pageCount, pdf = pdf) } }
        } catch (e: Exception) {
            item.copy(problem = "Couldn't read this Word file")
        }
        FileKind.Slides -> if (!item.name.substringAfterLast('.').lowercase().let { it == "pptx" || it == "ppsx" || it == "pptm" }) item.copy(problem = "Only .pptx presentations can be combined")
        else try {
            val src = File(dir, "slides-${item.id}.pptx")
            (ctx.contentResolver.openInputStream(item.uri) ?: throw IOException()).use { i -> src.outputStream().use { i.copyTo(it) } }
            val pdf = File(dir, "slides-${item.id}.pdf")
            SlideRender(PptxReader.read(DocxPackage(src))).pdf(pdf)
            src.delete()
            android.os.ParcelFileDescriptor.open(pdf, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use { item.copy(pages = it.pageCount, pdf = pdf) } }
        } catch (e: Exception) {
            item.copy(problem = "Couldn't read this presentation")
        }
        FileKind.Sheet -> if (!item.name.substringAfterLast('.').lowercase().let { it == "xlsx" || it == "xlsm" }) item.copy(problem = "Only .xlsx spreadsheets can be combined")
        else try {
            // Each visible sheet becomes table pages.
            val src = File(dir, "sheet-${item.id}.xlsx")
            (ctx.contentResolver.openInputStream(item.uri) ?: throw IOException()).use { i -> src.outputStream().use { i.copyTo(it) } }
            val d = SheetDoc(XlsxReader.read(DocxPackage(src)), null, item.name)
            val rows = d.book.sheets.indices.filter { !d.book.sheets[it].hidden }.flatMap { i -> d.current = i; d.shownRows() + listOf(emptyList()) }
            val pdf = File(dir, "sheet-${item.id}.pdf")
            TextPdf.table(rows.dropLast(1), pdf)
            src.delete()
            android.os.ParcelFileDescriptor.open(pdf, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use { item.copy(pages = it.pageCount, pdf = pdf) } }
        } catch (e: Exception) {
            item.copy(problem = "Couldn't read this spreadsheet")
        }
        else -> item.copy(problem = "MockOpen can't combine ${item.kind.label} files yet")
    }

    /** Joins every item's pages into one PDF in [dir]. */
    suspend fun combine(progress: (String) -> Unit): File = withContext(Dispatchers.IO) {
        val opened = ArrayList<PDDocument>()
        try {
            PDDocument().use { out ->
                items.toList().forEachIndexed { i, item ->
                    progress("Adding ${i + 1} of ${items.size}")
                    val f = File(dir, "part-$i.pdf")
                    when {
                        item.pdf != null -> item.pdf.copyTo(f, overwrite = true)
                        item.kind == FileKind.Image -> if (PdfOps.imagesToPdf(ctx, listOf(item.uri), f) == 0) throw IOException("${item.name} couldn't be read")
                        else -> (ctx.contentResolver.openInputStream(item.uri) ?: throw IOException("${item.name} couldn't be read"))
                            .use { input -> f.outputStream().use { input.copyTo(it) } }
                    }
                    val d = PDDocument.load(f).also { opened += it }
                    d.pages.forEach { out.importPage(it) }
                }
                val result = File(dir, "combined.pdf")
                out.save(result)
                result
            }
        } finally {
            opened.forEach { runCatching { it.close() } }
        }
    }

    fun end() { dir.deleteRecursively() }
}

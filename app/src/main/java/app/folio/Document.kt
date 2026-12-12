package app.folio

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** One PDF file a Document reads pages from: the opened file, or one inserted into it. */
interface PageSource : Closeable {
    val id: Int
    val file: File
    /** Displayed page sizes in points. */
    val sizes: List<Pair<Float, Float>>
    fun refs(): List<PageRef> = sizes.mapIndexed { i, (w, h) -> PageRef(Ids.next(), id, i, w, h) }
    suspend fun render(index: Int, widthPx: Int): Bitmap?
}

/** Opens [PageSource]s. In the app, [PdfSource] through PdfRenderer; in tests, a fake. */
fun interface PageSources {
    fun open(id: Int, file: File, name: String): PageSource
}

/**
 * One open PDF: the files its pages come from, the page list with the user's marks, undo and redo,
 * whether it has unsaved changes, search and page text, and writing itself to a local file.
 * Knows nothing about where the file came from or how it gets back there (that is [Library]).
 *
 * A Document owns its [PageSource]s and the local files behind them, and [close] releases all of them.
 * [close] is safe to call more than once. Build one with [open].
 */
class Document private constructor(
    private val pageSources: PageSources,
    private val dir: File,
    name: String,
    uri: android.net.Uri?,
) : Closeable {
    companion object {
        /** Source ids are unique across Documents, so rendered pages in the shared cache never mix. */
        private val nextId = AtomicInteger(1)

        /**
         * Opens a document titled [title]: [fill] writes the PDF into the local file it is given, in [dir].
         * [uri] is where Save writes, null for a new document ([unsaved] then is true). Throws a readable
         * IOException (and whatever [fill] throws, such as Library.NoAccess); on any failure, everything
         * the half-made Document opened is closed and its file deleted.
         */
        suspend fun open(
            pageSources: PageSources,
            dir: File,
            title: String,
            uri: android.net.Uri?,
            unsaved: Boolean,
            fill: suspend (File) -> Unit,
        ): Document {
            val d = Document(pageSources, dir, title, uri)
            try {
                d.pages = d.addSource(title, fill).refs()
            } catch (e: Throwable) {
                d.close()
                throw e
            }
            d.dirty = unsaved
            return d
        }
    }

    private val sources = ConcurrentHashMap<Int, PageSource>()
    private val textCache = ConcurrentHashMap<Int, List<PageText>>()
    @Volatile private var closed = false

    var pages by mutableStateOf<List<PageRef>>(emptyList()); private set
    var name by mutableStateOf(name); private set
    /** Where Save writes, null for a document that was never saved. */
    var uri: android.net.Uri? = uri; private set
    var dirty by mutableStateOf(false); private set

    private val undoStack = ArrayDeque<List<PageRef>>()
    private val redoStack = ArrayDeque<List<PageRef>>()
    var canUndo by mutableStateOf(false); private set
    var canRedo by mutableStateOf(false); private set

    var hits by mutableStateOf<List<Hit>>(emptyList()); private set

    /** The source a page is drawn from, or null once the Document is closed. */
    fun source(id: Int): PageSource? = sources[id]

    // ---------- sources ----------

    /** Makes a new local file with [fill] and opens it as a source. The file is removed again if that fails. */
    private suspend fun addSource(name: String, fill: suspend (File) -> Unit): PageSource = withContext(Dispatchers.IO) {
        if (closed) throw IOException("The document was closed")
        val id = nextId.getAndIncrement()
        val f = File(dir.apply { mkdirs() }, "$id.pdf")
        try {
            fill(f)
            val s = try {
                pageSources.open(id, f, name)
            } catch (e: SecurityException) {
                throw IOException("This PDF is password protected. MockOpen can't open those yet.")
            } catch (e: Exception) {
                throw IOException("That file isn't a PDF MockOpen can read.")
            }
            if (s.sizes.isEmpty()) { s.close(); throw IOException("That PDF has no pages.") }
            sources[id] = s
            if (closed) { sources.remove(id)?.close(); f.delete(); throw IOException("The document was closed") }
            s
        } catch (e: Throwable) {
            if (sources[id] == null) f.delete()
            throw e
        }
    }

    /**
     * Releases every source and deletes the document's local files. Safe to call more than once and from
     * any path: opening another file, closing the editor, or a file that couldn't be opened.
     */
    override fun close() {
        if (closed) return
        closed = true
        for (id in sources.keys.toList()) {
            sources.remove(id)?.let { s -> runCatching { s.close() }; s.file.delete() }
        }
        textCache.clear()
    }

    // ---------- history ----------

    fun edit(new: List<PageRef>) {
        undoStack.addLast(pages)
        if (undoStack.size > 200) undoStack.removeFirst()
        redoStack.clear()
        pages = new
        dirty = true
        syncHistory()
    }

    fun undo() {
        val prev = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(pages); pages = prev; dirty = true; syncHistory()
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(pages); pages = next; dirty = true; syncHistory()
    }

    private fun syncHistory() {
        canUndo = undoStack.isNotEmpty(); canRedo = redoStack.isNotEmpty()
    }

    private fun updatePage(key: Long, f: (PageRef) -> PageRef) = edit(pages.map { if (it.key == key) f(it) else it })

    fun addAnnot(pageKey: Long, a: Annot) = updatePage(pageKey) { it.copy(annots = it.annots + a) }

    fun replaceAnnot(pageKey: Long, a: Annot) =
        updatePage(pageKey) { p -> p.copy(annots = p.annots.map { if (it.id == a.id) a else it }) }

    fun removeAnnots(pageKey: Long, ids: Set<Long>) =
        updatePage(pageKey) { p -> p.copy(annots = p.annots.filterNot { it.id in ids }) }

    // ---------- page operations ----------

    fun rotate(keys: Set<Long>, delta: Int) =
        edit(pages.map { if (it.key in keys) it.copy(rot = PageFrame.combine(it.rot, delta)) else it })

    /** Deletes the pages; returns false, changing nothing, if that would leave no page. */
    fun deletePages(keys: Set<Long>): Boolean {
        val left = pages.filterNot { it.key in keys }
        if (left.isEmpty()) return false
        edit(left)
        return true
    }

    fun duplicate(keys: Set<Long>) =
        edit(pages.flatMap { if (it.key in keys) listOf(it, it.copy(key = Ids.next())) else listOf(it) })

    fun move(keys: Set<Long>, dir: Int) {
        val m = pages.toMutableList()
        if (dir < 0) {
            for (i in 1 until m.size) if (m[i].key in keys && m[i - 1].key !in keys) m[i] = m[i - 1].also { m[i - 1] = m[i] }
        } else {
            for (i in m.size - 2 downTo 0) if (m[i].key in keys && m[i + 1].key !in keys) m[i] = m[i + 1].also { m[i + 1] = m[i] }
        }
        if (m != pages) edit(m)
    }

    // ---------- inserting ----------

    /** Inserts all pages of a new source at [at]: [fill] writes that PDF into the file it is given. Returns how many. */
    suspend fun insert(at: Int, name: String, fill: suspend (File) -> Unit): Int {
        val refs = addSource(name, fill).refs()
        val i = at.coerceIn(0, pages.size)
        edit(pages.subList(0, i) + refs + pages.subList(i, pages.size))
        return refs.size
    }

    // ---------- saving ----------

    /** Writes the document (or only the pages with [keys]) to [file], marks burnt in. Changes nothing in the Document. */
    suspend fun writeTo(file: File, keys: Set<Long>? = null) = withContext(Dispatchers.IO) {
        file.parentFile?.mkdirs()
        PdfOps.export(sources, if (keys == null) pages else pages.filter { it.key in keys }, file)
    }

    /** The document was written to where it belongs: [newUri] and [newName] after Save as. */
    fun saved(newUri: android.net.Uri? = uri, newName: String = name) {
        uri = newUri
        name = newName
        dirty = false
    }

    // ---------- search and text ----------

    private fun textOf(p: PageRef): PageText? {
        val all = textCache.getOrPut(p.sourceId) {
            sources[p.sourceId]?.let { PdfOps.extractText(it.file) } ?: emptyList()
        }
        return all.getOrNull(p.index)
    }

    /** Finds [q] on every page; returns how many matches. A blank [q] clears the matches. */
    suspend fun search(q: String): Int {
        if (q.isBlank()) { hits = emptyList(); return 0 }
        val snapshot = pages
        val found = withContext(Dispatchers.Default) {
            snapshot.flatMap { p -> textOf(p)?.find(q).orEmpty().map { Hit(p.key, it) } }
        }
        hits = found
        return found.size
    }

    fun clearSearch() { hits = emptyList() }

    /** The text on the page with [key], trimmed; empty if it has none (a scan). */
    suspend fun pageText(key: Long): String {
        val p = pages.firstOrNull { it.key == key } ?: return ""
        return withContext(Dispatchers.Default) { textOf(p)?.text?.trim().orEmpty() }
    }
}

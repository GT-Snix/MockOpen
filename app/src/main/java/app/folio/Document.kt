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
    /** False only when the file is known to have no form, so [Document.readForms] can skip it. */
    val mayHaveForm: Boolean get() = true
    suspend fun render(index: Int, widthPx: Int): Bitmap?
}

/** Opens [PageSource]s. In the app, [PdfSource] through PdfRenderer; in tests, a fake. Throws SecurityException for a file that needs a password. */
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
    password: String?,
) : Closeable {
    /** The file needs a password, and none (or, when [wrong], a wrong one) was given. */
    class Locked(val wrong: Boolean = false) : IOException("This PDF needs a password")

    companion object {
        /** Source ids are unique across Documents, so rendered pages in the shared cache never mix. */
        private val nextId = AtomicInteger(1)

        /**
         * Opens a document titled [title]: [fill] writes the PDF into the local file it is given, in [dir].
         * [uri] is where Save writes, null for a new document ([unsaved] then is true). Throws a readable
         * IOException (and whatever [fill] throws, such as Library.NoAccess); [Locked] if the file needs a
         * password that [fill] didn't remove. On any failure, everything the half-made Document opened is
         * closed and its file deleted. [password] is the one the file was opened with: saving keeps it.
         */
        suspend fun open(
            pageSources: PageSources,
            dir: File,
            title: String,
            uri: android.net.Uri?,
            unsaved: Boolean,
            password: String? = null,
            fill: suspend (File) -> Unit,
        ): Document {
            val d = Document(pageSources, dir, title, uri, password)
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

    /** What undo and redo step between: the pages with their marks, and the form values. */
    private data class Snap(val pages: List<PageRef>, val values: Map<FieldRef, String>)

    private val undoStack = ArrayDeque<Snap>()
    private val redoStack = ArrayDeque<Snap>()
    var canUndo by mutableStateOf(false); private set
    var canRedo by mutableStateOf(false); private set

    var hits by mutableStateOf<List<Hit>>(emptyList()); private set

    /** The password saving will set, null for none. Starts as the one the file was opened with. */
    var password by mutableStateOf(password); private set
    /** Save draws the form fields into the pages, so the copy is no longer fillable. */
    var flatten by mutableStateOf(false); private set

    /** Form fields per source, read by [readForms]; a source without fields has an empty list. */
    var fields by mutableStateOf<Map<Int, List<FormField>>>(emptyMap()); private set
    /** Field values the user set, kept until saving writes them. Part of undo and redo. */
    var values by mutableStateOf<Map<FieldRef, String>>(emptyMap()); private set
    val hasForm: Boolean get() = fields.values.any { it.isNotEmpty() }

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
                throw Locked()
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
        flowCache.clear()
    }

    // ---------- history ----------

    private fun now() = Snap(pages, values)
    private fun restore(s: Snap) { pages = s.pages; values = s.values }

    private fun change(apply: () -> Unit) {
        undoStack.addLast(now())
        if (undoStack.size > 200) undoStack.removeFirst()
        redoStack.clear()
        apply()
        dirty = true
        syncHistory()
    }

    fun edit(new: List<PageRef>) = change { pages = new }

    fun undo() {
        val prev = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(now()); restore(prev); dirty = true; syncHistory()
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(now()); restore(next); dirty = true; syncHistory()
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

    // ---------- forms and password ----------

    /** Reads the form fields of every source not read yet. [read] is PdfExtras.readForm in the app. */
    suspend fun readForms(read: (File) -> List<FormField>) {
        val skip = sources.filter { (id, src) -> id !in fields && !src.mayHaveForm }.keys
        if (skip.isNotEmpty()) fields = fields + skip.associateWith { emptyList() }
        val todo = sources.toMap().filterKeys { it !in fields }
        if (todo.isEmpty()) return
        val found = withContext(Dispatchers.IO) { todo.mapValues { runCatching { read(it.value.file) }.getOrDefault(emptyList()) } }
        if (!closed) fields = fields + found
    }

    /** The value [ref] shows: the user's, or the file's own. */
    fun valueOf(ref: FieldRef): String? =
        values[ref] ?: fields[ref.sourceId]?.firstOrNull { it.name == ref.name }?.value

    /** Sets a field; a value equal to what the field already shows changes nothing. */
    fun setField(ref: FieldRef, value: String) {
        if (valueOf(ref) == value) return
        change { values = values + (ref to value) }
    }

    /** The fields with a widget on page [p], in the order the file lists them. */
    fun fieldsOn(p: PageRef): List<FieldView> = fields[p.sourceId].orEmpty().flatMap { f ->
        val ref = FieldRef(p.sourceId, f.name)
        val v = values[ref]
        f.widgets.filter { it.index == p.index }.map { FieldView(ref, f, it, v ?: f.value, v != null) }
    }

    /** Sets the password the next save writes, or removes it with null. Not part of undo. */
    fun changePassword(p: String?) {
        if (p == password) return
        password = p
        dirty = true
    }

    fun changeFlatten(on: Boolean) {
        if (on == flatten) return
        flatten = on
        dirty = true
    }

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

    /**
     * Crops each page in [rects] (page key to the part to keep, in mark space). The cropped pages come from a
     * new file in which only their crop box changed, so undo brings the whole pages back. Marks move with the
     * page; marks left wholly outside are dropped. Returns how many pages were cropped.
     */
    suspend fun crop(rects: Map<Long, NRect>): Int {
        val targets = pages.filter { p -> rects[p.key]?.let { it.r - it.l < 0.999f || it.b - it.t < 0.999f } == true }
        if (targets.isEmpty()) return 0
        if (targets.any { fields[it.sourceId].orEmpty().isNotEmpty() }) throw IOException("Pages with form fields can't be cropped yet.")
        val src = addSource("cropped") { f -> PdfOps.cropPages(sources, targets.map { it to rects.getValue(it.key) }, f) }
        val at = targets.mapIndexed { i, p -> p.key to i }.toMap()
        edit(pages.map { p ->
            val i = at[p.key] ?: return@map p
            val r = rects.getValue(p.key)
            val (w, h) = src.sizes[i]
            val inside = p.annots.filter { a -> a.bounds(p.w, p.h).let { b -> b.r > r.l && b.l < r.r && b.b > r.t && b.t < r.b } }
            p.copy(
                sourceId = src.id, index = i, w = w, h = h,
                annots = inside.map { a -> a.mapPts { pt -> Pt((pt.x - r.l) / (r.r - r.l), (pt.y - r.t) / (r.b - r.t)) } },
            )
        })
        return targets.size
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

    /**
     * Writes the document (or only the pages with [keys]) to [file]: marks burnt in, form values filled,
     * protected with [withPassword] (the document's password unless told otherwise). Changes nothing in the Document.
     */
    suspend fun writeTo(file: File, keys: Set<Long>? = null, withPassword: String? = password) = withContext(Dispatchers.IO) {
        file.parentFile?.mkdirs()
        val opts = SaveOptions(
            values = values.entries.groupBy({ it.key.sourceId }, { it.key.name to it.value }).mapValues { it.value.toMap() },
            password = withPassword,
            flatten = flatten,
        )
        PdfOps.export(sources, if (keys == null) pages else pages.filter { it.key in keys }, file, opts)
    }

    /** The file the document was opened from (its first source), for File info. */
    val original: File? get() = sources.keys.minOrNull()?.let { sources[it]?.file }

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
    private val flowCache = ConcurrentHashMap<Int, List<PageText>>()

    /** The page's own text in the file's order (column by column), for Mark text; read in the background. */
    suspend fun textFor(p: PageRef): PageText? = withContext(Dispatchers.Default) {
        flowCache.getOrPut(p.sourceId) { sources[p.sourceId]?.let { PdfOps.extractText(it.file, sorted = false) } ?: emptyList() }.getOrNull(p.index)
    }

    suspend fun pageText(key: Long): String {
        val p = pages.firstOrNull { it.key == key } ?: return ""
        return withContext(Dispatchers.Default) { textOf(p)?.text?.trim().orEmpty() }
    }
}

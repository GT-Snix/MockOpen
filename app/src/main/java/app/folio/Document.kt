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
        synchronized(voiceFiles) { voiceFiles.forEach { it.delete() } }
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

    // ---------- annotations from the file ----------

    /**
     * Marks read from the sources' own annotations, by source id and page index, exactly as they were read.
     * Saving compares against these to know which annotations are unchanged and can stay in the file as they are.
     */
    @Volatile var imported: Map<Pair<Int, Int>, List<Annot>> = emptyMap(); private set
    private val annotsRead = HashSet<Int>()
    private val voiceFiles = java.util.Collections.synchronizedList(ArrayList<File>())

    /** A new file in the document's working folder for a voice clip; deleted when the document closes. */
    fun voiceFile(): File = File(dir.apply { mkdirs() }, "voice-${Ids.next()}.m4a").also { voiceFiles += it }

    /**
     * Reads the annotations of every source not read yet ([read] is PdfAnnots.read in the app) and puts them on
     * their pages as marks. Not an edit: it isn't undone and doesn't make the document need saving.
     */
    suspend fun readAnnots(read: (File, File) -> Map<Int, List<Annot>>) {
        val todo = synchronized(annotsRead) { sources.toMap().filterKeys { it !in annotsRead }.also { annotsRead += it.keys } }
        if (todo.isEmpty()) return
        val found = withContext(Dispatchers.IO) { todo.mapValues { runCatching { read(it.value.file, dir) }.getOrDefault(emptyMap()) } }
        if (closed) return
        val add = HashMap<Pair<Int, Int>, List<Annot>>()
        for ((id, byPage) in found) for ((i, marks) in byPage) add[id to i] = marks
        if (add.isEmpty()) return
        for (m in add.values.flatten()) when (m) {
            is Comment -> { m.audio?.let { voiceFiles += File(it) }; m.replies.forEach { r -> r.audio?.let { voiceFiles += File(it) } } }
            else -> {}
        }
        imported = imported + add
        fun patch(ps: List<PageRef>) = ps.map { p -> add[p.sourceId to p.index]?.let { p.copy(annots = it + p.annots) } ?: p }
        pages = patch(pages)
        val u = undoStack.map { Snap(patch(it.pages), it.values) }; undoStack.clear(); undoStack.addAll(u)
        val r = redoStack.map { Snap(patch(it.pages), it.values) }; redoStack.clear(); redoStack.addAll(r)
    }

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
        fun real(r: NRect?) = r != null && (r.r - r.l < 0.999f || r.b - r.t < 0.999f)
        val asked = pages.filter { real(rects[it.key]) }
        if (asked.isEmpty()) return 0
        val hasForm = { id: Int -> fields[id].orEmpty().isNotEmpty() }

        // A page with form fields is cropped in a copy of its whole file, so the fields keep working. Every
        // copy of that page in the document is the same page there, so they are all cropped alike.
        val formRects = HashMap<Pair<Int, Int>, NRect>()
        for (p in asked) if (hasForm(p.sourceId)) formRects.getOrPut(p.sourceId to p.index) { rects.getValue(p.key) }
        val newSource = HashMap<Int, PageSource>()
        for (id in formRects.keys.map { it.first }.distinct()) {
            val old = sources[id] ?: continue
            newSource[id] = addSource(name) { f ->
                PdfOps.cropFile(old.file, formRects.filterKeys { it.first == id }.mapKeys { it.key.second }, f)
            }
        }
        val plain = asked.filterNot { hasForm(it.sourceId) }
        val plainSrc = if (plain.isEmpty()) null
            else addSource("cropped") { f -> PdfOps.cropPages(sources, plain.map { it to rects.getValue(it.key) }, f) }
        val plainAt = plain.mapIndexed { i, p -> p.key to i }.toMap()
        fun cropMap(r: NRect): (Pt) -> Pt = { pt -> Pt((pt.x - r.l) / (r.r - r.l), (pt.y - r.t) / (r.b - r.t)) }

        // The new files carry the same annotations, already read: move their marks as the pages' marks move.
        synchronized(annotsRead) { annotsRead += newSource.values.map { it.id } + listOfNotNull(plainSrc?.id) }
        val carried = HashMap<Pair<Int, Int>, List<Annot>>()
        for ((oldId, ns) in newSource) for (i in ns.sizes.indices) imported[oldId to i]?.let { marks ->
            val r = formRects[oldId to i]
            carried[ns.id to i] = if (r == null) marks else marks.map { it.mapPts(cropMap(r)) }
        }
        if (plainSrc != null) plain.forEachIndexed { i, p ->
            imported[p.sourceId to p.index]?.let { marks -> carried[plainSrc.id to i] = marks.map { it.mapPts(cropMap(rects.getValue(p.key))) } }
        }
        if (carried.isNotEmpty()) imported = imported + carried

        fun moveMarks(p: PageRef, r: NRect): List<Annot> =
            p.annots.filter { a -> a.bounds(p.w, p.h).let { b -> b.r > r.l && b.l < r.r && b.b > r.t && b.t < r.b } }
                .map { a -> a.mapPts(cropMap(r)) }

        var n = 0
        val newPages = pages.map { p ->
            val ns = newSource[p.sourceId]
            when {
                ns != null -> {
                    val r = formRects[p.sourceId to p.index]
                    val (w, h) = ns.sizes[p.index]
                    if (r == null) p.copy(sourceId = ns.id) else { n++; p.copy(sourceId = ns.id, w = w, h = h, annots = moveMarks(p, r)) }
                }
                plainSrc != null && p.key in plainAt -> {
                    val i = plainAt.getValue(p.key)
                    val (w, h) = plainSrc.sizes[i]
                    n++
                    p.copy(sourceId = plainSrc.id, index = i, w = w, h = h, annots = moveMarks(p, rects.getValue(p.key)))
                }
                else -> p
            }
        }
        val newValues = values.mapKeys { (ref, _) -> newSource[ref.sourceId]?.let { ref.copy(sourceId = it.id) } ?: ref }
        change { pages = newPages; values = newValues }
        return n
    }

    /**
     * Adds form fields where Find fields found blanks ([found]: page key to blanks in mark space). Each file
     * with new fields is copied whole with them added, and its pages and field values move to the copy in one
     * undo step. Returns how many fields were added.
     */
    suspend fun addFields(found: Map<Long, List<FieldFinder.Found>>): Int {
        val bySource = HashMap<Int, HashMap<Int, List<FieldFinder.Found>>>()
        for (p in pages) found[p.key]?.takeIf { it.isNotEmpty() }?.let { bySource.getOrPut(p.sourceId) { HashMap() }.putIfAbsent(p.index, it) }
        if (bySource.isEmpty()) return 0
        var n = 0
        val moved = HashMap<Int, PageSource>()
        for ((id, byIndex) in bySource) {
            val old = sources[id] ?: continue
            moved[id] = addSource(name) { f -> n += PdfExtras.addFields(old.file, byIndex, f) }
        }
        moveToCopies(moved)
        return n
    }

    /**
     * Moves every page and field value of the sources in [moved] (old id to its edited whole-file copy) to the
     * copy, in one undo step; [then] may change the moved pages further in the same step. The copies keep every
     * annotation where it was, so the marks read from them carry over.
     */
    private fun moveToCopies(moved: Map<Int, PageSource>, then: (PageRef) -> PageRef = { it }) {
        synchronized(annotsRead) { annotsRead += moved.values.map { it.id } }
        val carried = HashMap<Pair<Int, Int>, List<Annot>>()
        for ((oldId, ns) in moved) for (i in ns.sizes.indices) imported[oldId to i]?.let { carried[ns.id to i] = it }
        if (carried.isNotEmpty()) imported = imported + carried
        val newPages = pages.map { p -> then(moved[p.sourceId]?.let { p.copy(sourceId = it.id) } ?: p) }
        val newValues = values.mapKeys { (ref, _) -> moved[ref.sourceId]?.let { ref.copy(sourceId = it.id) } ?: ref }
        change { pages = newPages; values = newValues }
    }

    /**
     * Replaces a line of the page's own text (E1): its glyphs are taken out of a copy of the file where they
     * can be (or covered with white where they can't), and [note] (the new words, if any) goes on the line.
     */
    suspend fun editLine(pageKey: Long, line: PdfTextEdit.Line, note: TextNote?, newId: () -> Long) {
        val page = pages.firstOrNull { it.key == pageKey } ?: return
        val add = listOfNotNull(note)
        if (line.removable) {
            val old = sources[page.sourceId] ?: return
            val copy = addSource(name) { f -> PdfTextEdit.remove(old.file, page.index, line.glyphs, f) }
            moveToCopies(mapOf(page.sourceId to copy)) { p -> if (p.key == pageKey) p.copy(annots = p.annots + add) else p }
        } else {
            // text inside a form object can't be taken out: white goes over it
            val pad = 0.6f
            val r = line.rect
            val cover = Box(newId(), NRect(r.l - pad / page.w, r.t - pad / page.h, r.r + pad / page.w, r.b + pad / page.h), 0xFFFFFFFF.toInt(), 0f, true)
            change { pages = pages.map { p -> if (p.key == pageKey) p.copy(annots = p.annots + cover + add) else p } }
        }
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
        PdfOps.export(sources, if (keys == null) pages else pages.filter { it.key in keys }, file, opts, imported)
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

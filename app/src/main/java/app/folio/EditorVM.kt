package app.folio

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class EditorVM(app: Application) : AndroidViewModel(app) {
    private val ctx: Context get() = getApplication()
    private val prefs = app.getSharedPreferences("folio", Context.MODE_PRIVATE)
    /** Recent, MockOpen's copies, and reading and writing files by URI. */
    val library = Library(app)

    /** Rendered pages, one cache for the whole app. */
    private val bitmaps = BitmapCache()
    private val pdfSources = PageSources { id, f, name -> PdfSource(id, f, name, bitmaps) }
    private val srcDir = File(app.cacheDir, "src").apply { deleteRecursively(); mkdirs() }
    private val slot = DocumentSlot()
    /** The open document, null on Home. */
    val doc: Document? get() = slot.doc

    var busy by mutableStateOf<String?>(null); private set
    var message by mutableStateOf<String?>(null)
    var organizing by mutableStateOf(false)
    var pendingOpen by mutableStateOf<OpenRequest?>(null)
    /** A Recent entry MockOpen can no longer read; the UI offers to pick the file again. */
    var lostRecent by mutableStateOf<Library.Recent?>(null)
    var signature by mutableStateOf(loadSignature()); private set

    // The open document as the screens read it (they move to [doc] directly in the next step).
    val pages: List<PageRef> get() = doc?.pages ?: emptyList()
    val name: String get() = doc?.name ?: "Untitled.pdf"
    val dirty: Boolean get() = doc?.dirty ?: false
    val canUndo: Boolean get() = doc?.canUndo ?: false
    val canRedo: Boolean get() = doc?.canRedo ?: false
    val hits: List<Hit> get() = doc?.hits ?: emptyList()
    fun source(id: Int): PageSource? = doc?.source(id)

    val isOpen get() = pages.isNotEmpty()

    fun say(m: String) { message = m }

    private fun work(label: String, block: suspend () -> Unit) = viewModelScope.launch {
        busy = label
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            say(e.message ?: "Something went wrong")
        } finally {
            busy = null
        }
    }

    // ---------- editing (the open Document does it) ----------

    fun edit(new: List<PageRef>) { doc?.edit(new) }
    fun undo() { doc?.undo() }
    fun redo() { doc?.redo() }
    fun addAnnot(pageKey: Long, a: Annot) { doc?.addAnnot(pageKey, a) }
    fun replaceAnnot(pageKey: Long, a: Annot) { doc?.replaceAnnot(pageKey, a) }
    fun removeAnnots(pageKey: Long, ids: Set<Long>) { doc?.removeAnnots(pageKey, ids) }
    fun rotate(keys: Set<Long>, delta: Int) { doc?.rotate(keys, delta) }
    fun duplicate(keys: Set<Long>) { doc?.duplicate(keys) }
    fun move(keys: Set<Long>, dir: Int) { doc?.move(keys, dir) }

    fun deletePages(keys: Set<Long>) {
        val d = doc ?: return
        if (!d.deletePages(keys)) say("A document needs at least one page")
    }

    // ---------- MockOpen's copies (kept by Library) ----------

    init {
        viewModelScope.launch { library.movePrivateCopies(); library.refreshCopies() }
    }

    /** Reloads Home's "MockOpen files" list (the user may have deleted or renamed files in the Files app). */
    fun refreshFiles() {
        viewModelScope.launch { library.refreshCopies() }
    }

    /** Opens one of Home's "MockOpen files". */
    fun openFile(e: CopyFolder.Entry) = openRecent(library.recentFor(e))

    /** Deletes one of MockOpen's files for good, and its Recent entry. Not the open document. */
    fun deleteFile(e: CopyFolder.Entry) {
        if (isOpen && doc?.uri == e.uri) return say("Close ${e.name} before deleting it")
        viewModelScope.launch {
            if (library.deleteCopy(e)) say("Deleted ${e.name}") else say("Couldn't delete ${e.name}")
            library.refreshCopies()
        }
    }

    // ---------- opening ----------

    private suspend fun openDocument(title: String, uri: Uri?, unsaved: Boolean, fill: suspend (File) -> Unit): Document =
        Document.open(pdfSources, srcDir, title, uri, unsaved, fill)

    /** Makes [d] the open document; the one it replaces is closed. */
    private fun show(d: Document) {
        slot.put(d)
        bitmaps.clear()
        organizing = false
    }

    data class OpenRequest(val uri: Uri, val from: OpenFrom, val recent: Library.Recent? = null)

    fun requestOpen(uri: Uri, from: OpenFrom) = requestOpen(OpenRequest(uri, from))

    fun openRecent(r: Library.Recent) = requestOpen(OpenRequest(Uri.parse(r.uri), OpenFrom.Recent, r))

    private fun requestOpen(req: OpenRequest) {
        if (isOpen && dirty) pendingOpen = req else open(req)
    }

    fun open(req: OpenRequest) = work("Opening") {
        pendingOpen = null
        val file = library.resolve(req.uri, req.from, req.recent) { busy = it }
        if (file.origin != null) busy = "Opening"
        val d = try {
            openDocument(file.title, file.target, unsaved = false) { library.fetch(file.target, it) }
        } catch (e: Library.NoAccess) {
            if (req.from == OpenFrom.Recent && req.recent != null) { lostRecent = req.recent; return@work }
            throw e
        }
        show(d)
        library.remember(file.target, file.title, file.origin)
        refreshFiles()
    }

    /** The user picked a file again for a Recent entry MockOpen lost access to: the new file replaces it. */
    fun replaceLost(old: Library.Recent, uri: Uri) {
        lostRecent = null
        library.forget(old)
        open(OpenRequest(uri, OpenFrom.Picker))
    }

    fun openImages(uris: List<Uri>) = work("Making PDF") {
        val title = "Scan " + SimpleDateFormat("yyyy-MM-dd HHmm", Locale.US).format(Date()) + ".pdf"
        show(openDocument(title, null, unsaved = true) { f ->
            if (PdfOps.imagesToPdf(ctx, uris, f) == 0) throw IOException("Couldn't read those images")
        })
    }

    fun newBlank() = work("Creating") {
        show(openDocument("Untitled.pdf", null, unsaved = true) { PdfOps.blankPdf(it) })
    }

    fun close() {
        slot.clear()
        bitmaps.clear()
        organizing = false; pendingOpen = null
        library.reloadRecents()
    }

    // ---------- inserting ----------

    private suspend fun insert(at: Int, name: String, what: String, fill: suspend (File) -> Unit) {
        val d = doc ?: return
        say("Added ${plural(d.insert(at, name, fill), what)}")
    }

    fun insertPdf(uri: Uri, at: Int) = work("Inserting") {
        insert(at, library.displayName(uri), "page") { library.fetch(uri, it) }
    }

    fun insertImages(uris: List<Uri>, at: Int) = work("Adding images") {
        insert(at, "images", "page") { f ->
            if (PdfOps.imagesToPdf(ctx, uris, f) == 0) throw IOException("Couldn't read those images")
        }
    }

    fun insertBlank(at: Int) = work("Adding page") {
        val like = pages.getOrNull((at - 1).coerceAtLeast(0))
        val shown = like?.let { PageFrame(it.w.toDouble(), it.h.toDouble(), applied = it.rot) }
        val w = shown?.shownWidth?.toFloat() ?: 595f
        val h = shown?.shownHeight?.toFloat() ?: 842f
        insert(at, "blank", "blank page") { PdfOps.blankPdf(it, w, h) }
    }

    // ---------- saving: Document writes a local file, Library delivers it ----------

    /** Saves over the original. Calls [needSaveAs] if there is no original or it can't be written; the original is then as it was. */
    fun save(needSaveAs: () -> Unit) {
        val d = doc ?: return
        val uri = d.uri ?: return needSaveAs()
        work("Saving") {
            val f = File(ctx.cacheDir, "out/save.pdf")
            d.writeTo(f)
            if (library.replace(f, uri)) {
                d.saved()
                say("Saved")
                refreshFiles()
            } else needSaveAs()
        }
    }

    fun saveAs(uri: Uri) = work("Saving") {
        val d = doc ?: return@work
        val f = File(ctx.cacheDir, "out/save.pdf")
        d.writeTo(f)
        library.writeTo(f, uri)
        val name = library.displayName(uri)
        d.saved(uri, name)
        library.keepPermission(uri)
        library.remember(uri, name)
        refreshFiles()
        say("Saved as $name")
    }

    fun exportPages(keys: Set<Long>, uri: Uri) = work("Exporting") {
        val d = doc ?: return@work
        val f = File(ctx.cacheDir, "out/extract.pdf")
        d.writeTo(f, keys)
        library.writeTo(f, uri)
        say("Exported ${plural(keys.size, "page")}")
    }

    fun share(onReady: (Intent) -> Unit) = work("Preparing") {
        val d = doc ?: return@work
        val dir = File(ctx.cacheDir, "share").apply { deleteRecursively(); mkdirs() }
        val f = File(dir, if (d.name.endsWith(".pdf", true)) d.name else "${d.name}.pdf")
        d.writeTo(f)
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        onReady(Intent.createChooser(send, d.name))
    }

    fun exportForPrint(onReady: (File) -> Unit) = work("Preparing") {
        val d = doc ?: return@work
        val f = File(ctx.cacheDir, "out/print.pdf")
        d.writeTo(f)
        onReady(f)
    }

    // ---------- search & text ----------

    fun search(q: String) = work("Searching") {
        val d = doc ?: return@work
        if (d.search(q) == 0 && q.isNotBlank()) say("No matches for \"$q\"")
    }

    fun clearSearch() { doc?.clearSearch() }

    fun copyPageText(key: Long, onText: (String) -> Unit) = work("Reading text") {
        val t = doc?.pageText(key) ?: return@work
        if (t.isEmpty()) say("No text on this page (it may be a scan)") else onText(t)
    }

    // ---------- signature ----------

    /** Signature strokes normalised to their own box; aspect = height / width. */
    data class Signature(val strokes: List<List<Pt>>, val aspect: Float)

    private fun loadSignature(): Signature? = runCatching {
        val o = JSONObject(prefs.getString("signature", null) ?: return null)
        val s = o.getJSONArray("s")
        Signature((0 until s.length()).map { i ->
            val a = s.getJSONArray(i)
            (0 until a.length() / 2).map { Pt(a.getDouble(it * 2).toFloat(), a.getDouble(it * 2 + 1).toFloat()) }
        }, o.getDouble("a").toFloat())
    }.getOrNull()

    fun saveSignature(sig: Signature) {
        val s = JSONArray()
        sig.strokes.forEach { st -> s.put(JSONArray().apply { st.forEach { put(it.x.toDouble()); put(it.y.toDouble()) } }) }
        prefs.edit().putString("signature", JSONObject().put("s", s).put("a", sig.aspect.toDouble()).toString()).apply()
        signature = sig
    }

    override fun onCleared() {
        slot.clear()
    }
}

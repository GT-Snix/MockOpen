package app.folio

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class EditorVM(app: Application) : AndroidViewModel(app) {
    private val ctx: Context get() = getApplication()
    private val prefs = app.getSharedPreferences("folio", Context.MODE_PRIVATE)

    val sources = ConcurrentHashMap<Int, PdfSource>()
    private val nextSrc = AtomicInteger(1)
    private val srcDir = File(app.cacheDir, "src").apply { deleteRecursively(); mkdirs() }

    var pages by mutableStateOf<List<PageRef>>(emptyList()); private set
    var name by mutableStateOf("Untitled.pdf"); private set
    var docUri: Uri? = null; private set
    var dirty by mutableStateOf(false); private set
    var busy by mutableStateOf<String?>(null); private set
    var message by mutableStateOf<String?>(null)
    var organizing by mutableStateOf(false)
    var pendingOpen by mutableStateOf<Uri?>(null)
    var recents by mutableStateOf(loadRecents()); private set
    var signature by mutableStateOf(loadSignature()); private set

    private val undoStack = ArrayDeque<List<PageRef>>()
    private val redoStack = ArrayDeque<List<PageRef>>()
    var canUndo by mutableStateOf(false); private set
    var canRedo by mutableStateOf(false); private set

    var hits by mutableStateOf<List<Hit>>(emptyList()); private set
    private val textCache = ConcurrentHashMap<Int, List<PageText>>()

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

    private fun resetHistory() {
        undoStack.clear(); redoStack.clear(); syncHistory()
    }

    private fun updatePage(key: Long, f: (PageRef) -> PageRef) = edit(pages.map { if (it.key == key) f(it) else it })

    fun addAnnot(pageKey: Long, a: Annot) = updatePage(pageKey) { it.copy(annots = it.annots + a) }

    fun replaceAnnot(pageKey: Long, a: Annot) =
        updatePage(pageKey) { p -> p.copy(annots = p.annots.map { if (it.id == a.id) a else it }) }

    fun removeAnnots(pageKey: Long, ids: Set<Long>) =
        updatePage(pageKey) { p -> p.copy(annots = p.annots.filterNot { it.id in ids }) }

    // ---------- page operations ----------

    fun rotate(keys: Set<Long>, delta: Int) =
        edit(pages.map { if (it.key in keys) it.copy(rot = ((it.rot + delta) % 360 + 360) % 360) else it })

    fun deletePages(keys: Set<Long>) {
        val left = pages.filterNot { it.key in keys }
        if (left.isEmpty()) { say("A document needs at least one page"); return }
        edit(left)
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

    // ---------- opening ----------

    private fun displayName(uri: Uri): String = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Document.pdf"

    private fun newSource(f: File, name: String): PdfSource {
        val id = f.nameWithoutExtension.toInt()
        val s = try {
            PdfSource(id, f, name)
        } catch (e: SecurityException) {
            throw IOException("This PDF is password protected. Folio can't open those yet.")
        } catch (e: Exception) {
            throw IOException("That file isn't a PDF Folio can read.")
        }
        if (s.sizes.isEmpty()) { s.close(); throw IOException("That PDF has no pages.") }
        sources[id] = s
        return s
    }

    private suspend fun importUri(uri: Uri): PdfSource = withContext(Dispatchers.IO) {
        val f = File(srcDir, "${nextSrc.getAndIncrement()}.pdf")
        val input = try {
            ctx.contentResolver.openInputStream(uri)
        } catch (e: SecurityException) {
            null
        } catch (e: IOException) {
            null
        } ?: throw IOException("Folio wasn't allowed to read that file. Try opening it from Folio instead.")
        input.use { i -> f.outputStream().use { i.copyTo(it) } }
        newSource(f, displayName(uri))
    }

    private suspend fun makeSource(name: String, write: (File) -> Unit): PdfSource = withContext(Dispatchers.IO) {
        val f = File(srcDir, "${nextSrc.getAndIncrement()}.pdf")
        write(f)
        newSource(f, name)
    }

    private fun closeAllExcept(keep: Int) {
        sources.keys.filter { it != keep }.forEach { id -> sources.remove(id)?.close() }
        textCache.keys.filter { it != keep }.forEach { textCache.remove(it) }
        BitmapCache.clear()
    }

    private fun startDoc(src: PdfSource, title: String, uri: Uri?, unsaved: Boolean) {
        closeAllExcept(src.id)
        pages = src.refs()
        name = title
        docUri = uri
        dirty = unsaved
        hits = emptyList()
        organizing = false
        resetHistory()
    }

    fun requestOpen(uri: Uri) {
        if (isOpen && dirty) pendingOpen = uri else open(uri)
    }

    fun open(uri: Uri) = work("Opening") {
        pendingOpen = null
        val src = importUri(uri)
        startDoc(src, src.name, uri, unsaved = false)
        keepPermission(uri)
        remember(uri, src.name)
    }

    fun openImages(uris: List<Uri>) = work("Making PDF") {
        val title = "Scan " + SimpleDateFormat("yyyy-MM-dd HHmm", Locale.US).format(Date()) + ".pdf"
        val src = makeSource(title) { f ->
            if (PdfOps.imagesToPdf(ctx, uris, f) == 0) throw IOException("Couldn't read those images")
        }
        startDoc(src, title, null, unsaved = true)
    }

    fun newBlank() = work("Creating") {
        val src = makeSource("Untitled.pdf") { PdfOps.blankPdf(it) }
        startDoc(src, "Untitled.pdf", null, unsaved = true)
    }

    fun close() {
        closeAllExcept(-1)
        pages = emptyList(); docUri = null; dirty = false; hits = emptyList()
        organizing = false; pendingOpen = null
        resetHistory()
        recents = loadRecents()
    }

    // ---------- inserting ----------

    private fun insertAt(at: Int, refs: List<PageRef>, what: String) {
        val i = at.coerceIn(0, pages.size)
        edit(pages.subList(0, i) + refs + pages.subList(i, pages.size))
        say("Added ${refs.size} $what${if (refs.size == 1) "" else "s"}")
    }

    fun insertPdf(uri: Uri, at: Int) = work("Inserting") {
        insertAt(at, importUri(uri).refs(), "page")
    }

    fun insertImages(uris: List<Uri>, at: Int) = work("Adding images") {
        val src = makeSource("images") { f ->
            if (PdfOps.imagesToPdf(ctx, uris, f) == 0) throw IOException("Couldn't read those images")
        }
        insertAt(at, src.refs(), "page")
    }

    fun insertBlank(at: Int) = work("Adding page") {
        val like = pages.getOrNull((at - 1).coerceAtLeast(0))
        val w = like?.let { if (it.rot % 180 == 0) it.w else it.h } ?: 595f
        val h = like?.let { if (it.rot % 180 == 0) it.h else it.w } ?: 842f
        insertAt(at, makeSource("blank") { PdfOps.blankPdf(it, w, h) }.refs(), "blank page")
    }

    // ---------- saving ----------

    private suspend fun exportTo(file: File, list: List<PageRef> = pages) = withContext(Dispatchers.IO) {
        file.parentFile?.mkdirs()
        PdfOps.export(sources, list, file)
    }

    private suspend fun copyTo(file: File, uri: Uri) = withContext(Dispatchers.IO) {
        val out = runCatching { ctx.contentResolver.openOutputStream(uri, "wt") }.getOrNull()
            ?: ctx.contentResolver.openOutputStream(uri, "w")
            ?: throw IOException("Couldn't write there")
        out.use { o -> file.inputStream().use { it.copyTo(o) } }
    }

    /** Saves over the original. Calls [needSaveAs] if there is no original or it can't be written. */
    fun save(needSaveAs: () -> Unit) {
        val uri = docUri ?: return needSaveAs()
        work("Saving") {
            val f = File(ctx.cacheDir, "out/save.pdf")
            exportTo(f)
            try {
                copyTo(f, uri)
                dirty = false
                say("Saved")
            } catch (e: Exception) {
                needSaveAs()
            }
        }
    }

    fun saveAs(uri: Uri) = work("Saving") {
        val f = File(ctx.cacheDir, "out/save.pdf")
        exportTo(f)
        copyTo(f, uri)
        docUri = uri
        name = displayName(uri)
        dirty = false
        keepPermission(uri)
        remember(uri, name)
        say("Saved as $name")
    }

    fun exportPages(keys: Set<Long>, uri: Uri) = work("Exporting") {
        val f = File(ctx.cacheDir, "out/extract.pdf")
        exportTo(f, pages.filter { it.key in keys })
        copyTo(f, uri)
        say("Exported ${keys.size} page${if (keys.size == 1) "" else "s"}")
    }

    fun share(onReady: (Intent) -> Unit) = work("Preparing") {
        val dir = File(ctx.cacheDir, "share").apply { deleteRecursively(); mkdirs() }
        val f = File(dir, if (name.endsWith(".pdf", true)) name else "$name.pdf")
        exportTo(f)
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        onReady(Intent.createChooser(send, name))
    }

    fun exportForPrint(onReady: (File) -> Unit) = work("Preparing") {
        val f = File(ctx.cacheDir, "out/print.pdf")
        exportTo(f)
        onReady(f)
    }

    // ---------- search & text ----------

    private fun textOf(p: PageRef): PageText? {
        val all = textCache.getOrPut(p.sourceId) {
            sources[p.sourceId]?.let { PdfOps.extractText(it.file) } ?: emptyList()
        }
        return all.getOrNull(p.index)
    }

    fun search(q: String) = work("Searching") {
        if (q.isBlank()) { hits = emptyList(); return@work }
        val snapshot = pages
        val found = withContext(Dispatchers.Default) {
            snapshot.flatMap { p -> textOf(p)?.find(q).orEmpty().map { Hit(p.key, it) } }
        }
        hits = found
        if (found.isEmpty()) say("No matches for \"$q\"")
    }

    fun clearSearch() { hits = emptyList() }

    fun copyPageText(key: Long, onText: (String) -> Unit) = work("Reading text") {
        val p = pages.firstOrNull { it.key == key } ?: return@work
        val t = withContext(Dispatchers.Default) { textOf(p)?.text?.trim().orEmpty() }
        if (t.isEmpty()) say("No text on this page (it may be a scan)") else onText(t)
    }

    // ---------- persistence ----------

    /** [time] is when the file was last opened in Folio (ms), 0 if unknown. */
    data class Recent(val uri: String, val name: String, val time: Long = 0)

    private fun keepPermission(uri: Uri) {
        val cr = ctx.contentResolver
        val rw = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { cr.takePersistableUriPermission(uri, rw) }
            .onFailure { runCatching { cr.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
    }

    private fun loadRecents(): List<Recent> = runCatching {
        val a = JSONArray(prefs.getString("recents", "[]"))
        (0 until a.length()).map { a.getJSONObject(it).let { o -> Recent(o.getString("u"), o.getString("n"), o.optLong("t", 0)) } }
    }.getOrDefault(emptyList())

    private fun saveRecents(list: List<Recent>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("u", it.uri).put("n", it.name).put("t", it.time)) }
        prefs.edit().putString("recents", a.toString()).apply()
        recents = list
    }

    private fun remember(uri: Uri, name: String) =
        saveRecents((listOf(Recent(uri.toString(), name, System.currentTimeMillis())) + recents.filter { it.uri != uri.toString() }).take(20))

    fun forget(r: Recent) = saveRecents(recents.filter { it.uri != r.uri })

    /** File size in bytes, or null if the provider won't say or access was lost. Call off the main thread. */
    fun sizeOf(r: Recent): Long? = runCatching {
        ctx.contentResolver.query(Uri.parse(r.uri), arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }
    }.getOrNull()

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
        closeAllExcept(-1)
    }
}

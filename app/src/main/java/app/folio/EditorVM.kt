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
    init {
        // Files written for saving, printing, compressing and pictures. The print copy of a protected
        // document has no password, so none of these outlive the app.
        File(app.cacheDir, "out").deleteRecursively()
    }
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

    /** Initials, drawn or typed like the signature but kept apart from it. */
    var initials by mutableStateOf(loadSignature("initials")); private set
    /** A file that needs a password: the UI asks for it, then calls [unlock]. */
    var askPassword by mutableStateOf<PasswordAsk?>(null); private set

    data class PasswordAsk(val req: OpenRequest, val name: String, val wrong: Boolean)

    // ---------- scanner, combine, settings (v0.5) ----------

    /** The scan in progress, or null. */
    var scan by mutableStateOf<ScanSession?>(null); private set
    /** Files being combined, or null. */
    var combine by mutableStateOf<CombineSession?>(null); private set
    /** What the viewer should start with after a Home tool opened a PDF; the viewer clears it. */
    enum class StartWith { Sign, Organize, Compress, Password }
    var startWith by mutableStateOf<StartWith?>(null)

    var scanFilter by mutableStateOf(runCatching { ScanFilter.valueOf(prefs.getString("scanFilter", "Auto")!!) }.getOrDefault(ScanFilter.Auto)); private set
    var scanShadows by mutableStateOf(prefs.getBoolean("scanShadows", true)); private set
    fun setScanDefaults(filter: ScanFilter = scanFilter, shadows: Boolean = scanShadows) {
        scanFilter = filter; scanShadows = shadows
        prefs.edit().putString("scanFilter", filter.name).putBoolean("scanShadows", shadows).apply()
    }

    fun startScan() { scan?.end(); scan = ScanSession(ctx, viewModelScope) }
    fun endScan() { scan?.end(); scan = null }

    /** Writes the scan as a PDF into MockOpen's folder and opens it. */
    fun saveScan() {
        val s = scan ?: return
        if (s.pages.isEmpty()) return
        work("Saving scan") {
            val pics = s.render { busy = "Saving page $it of ${s.pages.size}" }
            busy = "Making PDF"
            val pdf = File(s.dir, "scan.pdf")
            withContext(Dispatchers.IO) { PdfOps.imagesToPdf(ctx, pics.map { Uri.fromFile(it) }, pdf) }
            keepAndOpen(s.name, pdf)
            endScan()
        }
    }

    fun startCombine() { combine = CombineSession(ctx, viewModelScope) }
    fun endCombine() { combine?.end(); combine = null }

    fun saveCombine() {
        val c = combine ?: return
        work("Combining") {
            val pdf = c.combine { busy = it }
            keepAndOpen(c.name, pdf)
            endCombine()
        }
    }

    /** Puts [pdf] into MockOpen's folder as [title].pdf and opens it from there. */
    private suspend fun keepAndOpen(title: String, pdf: File) {
        val uri = library.copyFolder.create("$title.pdf") { out -> withContext(Dispatchers.IO) { pdf.inputStream().use { it.copyTo(out) } } }
        library.refreshCopies()
        openRecent(Library.Recent(uri.toString(), library.displayName(uri)))
    }

    fun clearRecents() { library.recents.toList().forEach { library.forget(it) } }

    fun deleteSignature() { signature = null; prefs.edit().remove("signature").apply() }

    fun deleteInitials() { initials = null; prefs.edit().remove("initials").apply() }

    /** A home-screen shortcut asked Home to start a picker. Home clears it once it has. */
    enum class HomeAction { Open, Images }
    var homeAction by mutableStateOf<HomeAction?>(null)

    // The open document as the screens read it (they move to [doc] directly in the next step).
    val pages: List<PageRef> get() = doc?.pages ?: emptyList()
    val name: String get() = doc?.name ?: "Untitled.pdf"
    val dirty: Boolean get() = doc?.dirty ?: false
    val canUndo: Boolean get() = doc?.canUndo ?: false
    val canRedo: Boolean get() = doc?.canRedo ?: false
    val hits: List<Hit> get() = doc?.hits ?: emptyList()
    fun source(id: Int): PageSource? = doc?.source(id)

    val isOpen get() = pages.isNotEmpty()

    // ---------- text, code, Markdown and CSV files ----------

    /** The open text, code or Markdown file, shown instead of Home (never together with a PDF). */
    var text by mutableStateOf<TextDoc?>(null); private set
    /** The open CSV file. */
    var grid by mutableStateOf<GridDoc?>(null); private set
    /** The open Word document. */
    var docx by mutableStateOf<DocxDoc?>(null); private set
    /** The open Excel workbook. */
    var sheet by mutableStateOf<SheetDoc?>(null); private set
    /** The open PowerPoint presentation (shown, not edited). */
    var slides by mutableStateOf<SlidesDoc?>(null); private set
    /** Run before saving: the sheet screen puts a half-typed cell in first. */
    var beforeSave: (() -> Unit)? = null
    /** A file MockOpen can't show yet (Word, Excel, PowerPoint for now): its own screen offers Open with. */
    data class Unsupported(val uri: Uri, val name: String, val kind: FileKind)
    var unsupported by mutableStateOf<Unsupported?>(null)
    /** A PDF just made from the open file, for the "Made a PDF" dialog. */
    var madePdf by mutableStateOf<CopyFolder.Entry?>(null)

    /** Whichever file is open has unsaved changes. */
    val anyDirty: Boolean get() = (isOpen && dirty) || text?.dirty == true || grid?.dirty == true || docx?.dirty == true || sheet?.dirty == true
    val openName: String get() = text?.name ?: grid?.name ?: docx?.name ?: sheet?.name ?: slides?.name ?: name

    private val docxDir = File(app.cacheDir, "docx").apply { deleteRecursively(); mkdirs() }

    /** Opens a .docx: MockOpen reads it from a private copy, so saving can write the original in one go. */
    private suspend fun openDocx(target: Uri, title: String) {
        val f = File(docxDir, "open-${System.nanoTime()}.docx")
        library.fetch(target, f)
        val content = withContext(Dispatchers.IO) {
            try { DocxReader.read(DocxPackage(f)) } catch (e: java.util.zip.ZipException) { f.delete(); throw IOException("MockOpen couldn't read $title. It may be damaged.") } catch (e: IOException) { f.delete(); throw e }
            catch (e: Exception) { f.delete(); throw IOException("MockOpen couldn't read $title. It may be damaged.") }
        }
        closeAll()
        docx = DocxDoc(content, target, title)
    }

    /** Opens an .xlsx from a private copy, like a Word document. */
    private suspend fun openSheet(target: Uri, title: String) {
        val f = File(docxDir, "open-${System.nanoTime()}.xlsx")
        library.fetch(target, f)
        val book = withContext(Dispatchers.Default) {
            try { XlsxReader.read(DocxPackage(f)) } catch (e: java.util.zip.ZipException) { f.delete(); throw IOException("MockOpen couldn't read $title. It may be damaged.") } catch (e: IOException) { f.delete(); throw e }
            catch (e: OutOfMemoryError) { f.delete(); throw IOException("$title is too big for MockOpen") }
            catch (e: Exception) { f.delete(); throw IOException("MockOpen couldn't read $title. It may be damaged.") }
        }
        closeAll()
        sheet = SheetDoc(book, target, title)
    }

    /** Opens a .pptx from a private copy; pictures are read from it as slides are drawn. */
    private suspend fun openSlides(target: Uri, title: String) {
        val f = File(docxDir, "open-${System.nanoTime()}.pptx")
        library.fetch(target, f)
        val deck = withContext(Dispatchers.Default) {
            try { PptxReader.read(DocxPackage(f)) } catch (e: java.util.zip.ZipException) { f.delete(); throw IOException("MockOpen couldn't read $title. It may be damaged.") } catch (e: IOException) { f.delete(); throw e }
            catch (e: OutOfMemoryError) { f.delete(); throw IOException("$title is too big for MockOpen") }
            catch (e: Exception) { f.delete(); throw IOException("MockOpen couldn't read $title. It may be damaged.") }
        }
        closeAll()
        slides = SlidesDoc(deck, target, title)
    }

    /** A new, empty workbook (Create, then "Spreadsheet"), saved into Documents/MockOpen. */
    fun newSheet() = work("Creating") {
        if (anyDirty) return@work say("Save or close $openName first")
        val f = File(docxDir, "new-${System.nanoTime()}.xlsx").apply { writeBytes(XlsxReader.blank()) }
        val book = withContext(Dispatchers.Default) { XlsxReader.read(DocxPackage(f)) }
        closeAll()
        sheet = SheetDoc(book, null, "Sheet " + SimpleDateFormat("d MMM yyyy", Locale.US).format(Date()) + ".xlsx")
    }

    /** A new, empty Word document (Create, then "Word document"), saved into Documents/MockOpen. */
    fun newWord() = work("Creating") {
        if (anyDirty) return@work say("Save or close $openName first")
        val f = File(docxDir, "new-${System.nanoTime()}.docx").apply { writeBytes(DocxPackage.blank()) }
        val content = withContext(Dispatchers.IO) { DocxReader.read(DocxPackage(f)) }
        closeAll()
        val d = DocxDoc(content, null, "Document " + SimpleDateFormat("d MMM yyyy", Locale.US).format(Date()) + ".docx")
        docx = d
        d.blocks.firstOrNull()?.let { d.activate(it.id, 0) }
    }

    /** "Show text" for an old .doc: its text, read-only. */
    fun showOldText(u: Unsupported) = work("Reading") {
        val f = File(ctx.cacheDir, "out/old.doc").apply { parentFile?.mkdirs() }
        library.fetch(u.uri, f)
        val body = withContext(Dispatchers.IO) { try { OldDoc.text(f.readBytes()) } finally { f.delete() } }
        closeAll()
        text = TextDoc(u.uri, u.name, FileKind.OldWord, body, TextFormat.NEW, readOnly = true)
    }

    /** A new, empty text file (Create, then "Text file"). It is saved into Documents/MockOpen. */
    fun newText(markdown: Boolean = false) {
        if (anyDirty) return say("Save or close $openName first")
        closeAll()
        val title = (if (markdown) "Note " else "Text ") + SimpleDateFormat("d MMM yyyy", Locale.US).format(Date())
        text = TextDoc(null, title + if (markdown) ".md" else ".txt", if (markdown) FileKind.Markdown else FileKind.Text, "", TextFormat.NEW)
    }

    /** Text shared from another app (not a file) opens as a new unsaved text. */
    fun newTextFrom(shared: String, subject: String?) {
        if (anyDirty) return say("Save or close $openName first")
        closeAll()
        val title = subject?.take(60)?.replace(Regex("[/\\\\:*?\"<>|]"), " ")?.trim()?.ifEmpty { null } ?: "Shared text"
        text = TextDoc(null, "$title.txt", FileKind.Text, shared, TextFormat.NEW)
    }

    /** Opens a text-like file already resolved by [Library.resolve]. */
    private suspend fun openText(target: Uri, title: String, kind: FileKind) {
        val bytes = withContext(Dispatchers.IO) {
            val bytes = library.sizeOf(Library.Recent(target.toString(), title)) ?: 0
            if (bytes > TextCodec.OPEN_LIMIT) throw IOException("$title is too big to open as text (${size(bytes)})")
            val f = File(ctx.cacheDir, "out/text.bin").apply { parentFile?.mkdirs() }
            library.fetch(target, f)
            f.readBytes().also { f.delete() }
        }
        val (body, format) = withContext(Dispatchers.Default) {
            try { TextCodec.decode(bytes) } catch (e: TextCodec.NotText) { throw IOException("$title doesn't look like a text file") }
        }
        closeAll()
        if (kind == FileKind.Csv) {
            val sep = Csv.separator(body, title)
            grid = GridDoc(target, title, withContext(Dispatchers.Default) { Csv.parse(body, sep) }, sep, format)
        } else {
            text = TextDoc(target, title, kind, body, format, readOnly = body.length > TextCodec.EDIT_LIMIT)
            if (body.length > TextCodec.EDIT_LIMIT) say("$title is very long, so it opens read-only")
        }
    }

    /** A file whose name and type don't say what it is: a PDF if it starts like one, text if it decodes as text. */
    private suspend fun sniff(uri: Uri): FileKind = withContext(Dispatchers.IO) {
        val head = runCatching { ctx.contentResolver.openInputStream(uri)?.use { i -> ByteArray(4096).let { b -> b.copyOf(maxOf(0, i.read(b))) } } }.getOrNull()
            ?: return@withContext FileKind.Pdf // unreadable: the PDF path reports it properly
        when {
            String(head.copyOf(minOf(head.size, 1024)), Charsets.ISO_8859_1).contains("%PDF-") -> FileKind.Pdf
            head.isNotEmpty() && runCatching { TextCodec.decode(head) }.isSuccess -> FileKind.Text
            else -> FileKind.Other
        }
    }

    private fun closeAll() {
        if (isOpen) close()
        text = null; grid = null; unsupported = null; dropDocx()
    }

    private fun dropDocx() {
        docx?.content?.pkg?.file?.delete(); docx = null
        sheet?.book?.pkg?.file?.delete(); sheet = null; beforeSave = null
        slides?.deck?.pkg?.file?.delete(); slides = null
    }

    /** Closes the open text, CSV or Word file without saving. */
    fun closeText() { text = null; grid = null; unsupported = null; dropDocx(); library.reloadRecents(); refreshFiles() }

    /**
     * Saves the open text or CSV file over itself. A new file, or one MockOpen may not write to, is saved
     * into Documents/MockOpen instead, and the editor carries on with that copy.
     */
    fun saveText(close: Boolean = false) = work("Saving") {
        beforeSave?.invoke()
        val t = text; val g = grid; val w = docx; val x = sheet
        val f = File(ctx.cacheDir, "out/save.bin").apply { parentFile?.mkdirs() }
        val name = when {
            t != null -> t.name.also { f.writeBytes(t.format.encode(t.value.text)) }
            g != null -> g.name.also { f.writeBytes(g.format.encode(g.text())) }
            w != null -> w.name.also { val parts = withContext(Dispatchers.Default) { w.bytes() }; withContext(Dispatchers.IO) { w.content.pkg.write(f, parts) } }
            x != null -> x.name.also { withContext(Dispatchers.IO) { x.write(f) } }
            else -> return@work
        }
        val uri = t?.uri ?: g?.uri ?: w?.uri ?: x?.uri
        val wroteOver = uri != null && library.replace(f, uri)
        val at = if (wroteOver) uri!! else {
            library.copyFolder.create(name) { out -> withContext(Dispatchers.IO) { f.inputStream().use { it.copyTo(out) } } }
        }
        f.delete()
        val shown = library.displayName(at)
        t?.apply { this.uri = at; this.name = shown; saved = value.text }
        g?.apply { this.uri = at; this.name = shown; markSaved() }
        w?.apply { this.uri = at; this.name = shown; markSaved() }
        x?.apply { this.uri = at; this.name = shown; markSaved() }
        library.remember(at, shown)
        refreshFiles()
        if (close) closeText()
        say(when {
            wroteOver -> "Saved"
            uri == null -> "Saved $shown in ${library.copyFolder.location}"
            else -> "MockOpen can't change the original, so it saved $shown in ${library.copyFolder.location}"
        })
    }

    /** What the open text, Word, CSV or Excel file can be saved as. */
    fun saveKinds(): List<SaveKind> = when {
        docx != null -> listOf(SaveKind.Pdf, SaveKind.Odt, SaveKind.Rtf, SaveKind.Html, SaveKind.Md, SaveKind.Txt)
        grid != null -> listOf(SaveKind.Pdf, SaveKind.Xlsx)
        sheet != null -> listOf(SaveKind.Pdf, SaveKind.Csv)
        text?.kind == FileKind.Markdown -> listOf(SaveKind.Pdf, SaveKind.Html)
        else -> listOf(SaveKind.Pdf)
    }

    /**
     * Makes the open file as a [k] and calls [pickName] with a name for it, so the screen can ask where it
     * goes; [saveConverted] then writes it there. PDF goes straight into Documents/MockOpen.
     */
    fun saveAsKind(k: SaveKind, pickName: (String) -> Unit) {
        if (k == SaveKind.Pdf) { textToPdf(); return }
        work("Making ${k.label.substringBefore(" (")}") {
            beforeSave?.invoke()
            val w = docx; val g = grid; val x = sheet; val t = text
            val base = (w?.name ?: g?.name ?: x?.name ?: t?.name ?: return@work).substringBeforeLast('.') +
                (x?.let { if (it.book.sheets.count { s -> !s.hidden } > 1) " - " + it.sheet.name else "" } ?: "")
            val out = File(ctx.cacheDir, "out/converted").apply { parentFile?.mkdirs(); delete() }
            withContext(Dispatchers.Default) {
                when {
                    w != null -> {
                        val m = DocxExport.model(w)
                        when (k) {
                            SaveKind.Odt -> out.writeBytes(DocxExport.odt(m))
                            SaveKind.Rtf -> out.writeText(DocxExport.rtf(m), Charsets.US_ASCII)
                            SaveKind.Html -> out.writeText(DocxExport.html(m, base))
                            SaveKind.Md -> out.writeText(DocxExport.markdown(m))
                            else -> out.writeText(DocxExport.text(m))
                        }
                    }
                    g != null -> out.writeBytes(XlsxReader.fromRows(g.rows, base))
                    x != null -> out.writeText(Csv.write(x.shownRows(), ','))
                    t != null -> out.writeText(Markdown.html(t.value.text, base))
                }
            }
            converted = out
            pickName("$base.${k.ext}")
        }
    }

    /** Writes the open text, Markdown or CSV file as a PDF into Documents/MockOpen. */
    fun textToPdf() = work("Making PDF") {
        beforeSave?.invoke()
        val t = text; val g = grid; val w = docx; val x = sheet; val p = slides
        val name = (t?.name ?: g?.name ?: w?.name ?: x?.name ?: p?.name ?: return@work).substringBeforeLast('.') + (x?.let { if (it.book.sheets.count { s -> !s.hidden } > 1) " - " + it.sheet.name else "" } ?: "")
        val f = File(ctx.cacheDir, "out/text.pdf").apply { parentFile?.mkdirs() }
        withContext(Dispatchers.Default) {
            when {
                g != null -> TextPdf.table(g.rows, f)
                w != null -> DocxPdf.write(w, f)
                x != null -> TextPdf.table(x.shownRows(), f)
                p != null -> p.render.pdf(f)
                t!!.kind == FileKind.Markdown -> TextPdf.markdown(Markdown.parse(t.value.text), f)
                else -> TextPdf.text(t.value.text, code = t.kind == FileKind.Code, f)
            }
        }
        val uri = library.copyFolder.create("$name.pdf") { out -> withContext(Dispatchers.IO) { f.inputStream().use { it.copyTo(out) } } }
        f.delete()
        library.refreshCopies()
        madePdf = library.copies.firstOrNull { it.uri == uri } ?: CopyFolder.Entry(uri, library.displayName(uri), 0, System.currentTimeMillis(), library.copyFolder.location)
    }

    fun say(m: String) { message = m }

    /** The name put on comments; blank until the user gives one. */
    var commentName by mutableStateOf(prefs.getString("commentName", "") ?: ""); private set
    fun changeCommentName(n: String) { commentName = n.trim(); prefs.edit().putString("commentName", commentName).apply() }

    /** A file for a new voice clip, in the open document's working folder. */
    fun newVoiceFile(): java.io.File = doc?.voiceFile() ?: java.io.File(getApplication<Application>().cacheDir, "voice-${Ids.next()}.m4a")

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

    private suspend fun openDocument(
        title: String, uri: Uri?, unsaved: Boolean, password: String? = null, fill: suspend (File) -> Unit,
    ): Document = Document.open(pdfSources, srcDir, title, uri, unsaved, password, fill)

    /** Makes [d] the open document; the one it replaces is closed. Its form fields are read in the background. */
    private fun show(d: Document) {
        text = null; grid = null; unsupported = null; dropDocx()
        slot.put(d)
        bitmaps.clear()
        organizing = false
        viewModelScope.launch { d.readForms(PdfExtras::readForm) }
        viewModelScope.launch { d.readAnnots(PdfAnnots::read) }
        signatures = emptyList()
        viewModelScope.launch { readSignatures(d) }
    }

    // ---------- editing the PDF's own text (E1) ----------

    /** The line of the page's text at [pt]; [onLine] gets it, or the user is told why there's none. */
    fun lineAt(p: PageRef, pt: Pt, onLine: (PdfTextEdit.Line) -> Unit) = work("Reading the text") {
        val d = doc ?: return@work
        val src = d.source(p.sourceId) ?: return@work
        val glyphs = withContext(Dispatchers.IO) { runCatching { PdfTextEdit.glyphs(src.file, p.index) }.getOrNull() }
        if (glyphs == null) { say("MockOpen couldn't read this page's text"); return@work }
        if (glyphs.none { it.visible }) {
            say(if (glyphs.isEmpty()) "This page has no text to edit. It may be a scan; cover it and add text instead." else "This page's text is hidden under a scan's picture, so there's nothing to edit")
            return@work
        }
        val line = PdfTextEdit.lineAt(glyphs, pt, p.w, p.h)
        if (line == null) say("Tap right on a line of text. Text that runs up or down the page can't be edited.")
        else onLine(line)
    }

    /** Puts [text] in place of [line] on the page with [key]; an empty [text] just takes the line out. */
    fun editLine(key: Long, line: PdfTextEdit.Line, text: String) = work("Editing") {
        val d = doc ?: return@work
        val p = d.pages.firstOrNull { it.key == key } ?: return@work
        val note = text.trim().takeIf { it.isNotEmpty() }?.let {
            TextNote(
                Ids.next(), Pt(line.rect.l, line.baseline - line.size * TextMeasure.BASELINE / p.h), it, line.size, line.color,
                font = line.font, bold = line.bold, italic = line.italic,
            )
        }
        try {
            d.editLine(key, line, note) { Ids.next() }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            say("MockOpen couldn't take that line out of the page, so nothing was changed"); return@work
        }
        d.readForms(PdfExtras::readForm)
        say(
            when {
                !line.removable -> "That text is inside a drawing, so it was covered with white rather than taken out"
                note == null -> "Line taken out. Undo brings it back."
                else -> "Text changed. It's now a text box you can move or edit with Text."
            },
        )
    }

    // ---------- digital signatures (D6) ----------

    /** The open document's digital signatures, checked when it opened. */
    var signatures by mutableStateOf<List<PdfSign.Found>>(emptyList()); private set
    var digitalIds by mutableStateOf<List<DigitalIds.Id>>(emptyList()); private set

    private suspend fun readSignatures(d: Document) {
        // A password file is read from a decrypted copy, whose bytes aren't the signed ones.
        val file = d.original ?: return
        if (d.password != null) return
        val found = withContext(Dispatchers.IO) {
            runCatching { PdfSign.read(file) { DigitalIds.identity(it) } }.getOrDefault(emptyList())
        }
        if (doc !== d || found.isEmpty()) return
        signatures = found
        val broken = found.count { it.status == PdfSign.Status.Broken }
        say(
            when {
                broken > 0 -> "A digital signature in this file is broken: the file was changed after it was signed"
                found.all { it.status == PdfSign.Status.Good } -> "Signed by " + found.map { it.signer }.distinct().joinToString(", ") + ". Menu, Signatures shows the details."
                else -> "This file has digital signatures. Menu, Signatures shows what MockOpen could check."
            },
        )
    }

    fun refreshIds() { digitalIds = runCatching { DigitalIds.list() }.getOrDefault(emptyList()) }

    fun createId(name: String, email: String?) = work("Making your digital ID") {
        withContext(Dispatchers.Default) { DigitalIds.create(name, email) }
        refreshIds()
        say("Digital ID made for ${name.trim()}")
    }

    /** Imports a .p12 / .pfx file. [onWrongPassword] is called if the password doesn't open it. */
    fun importId(uri: Uri, password: String, onWrongPassword: () -> Unit, onFinished: () -> Unit) = work("Importing") {
        val bytes = withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } } ?: run { say("MockOpen couldn't read that file"); onFinished(); return@work }
        try {
            val id = withContext(Dispatchers.Default) { DigitalIds.import(bytes, password.toCharArray()) }
            refreshIds()
            say("Imported ${id.name}'s digital ID. The file isn't needed any more.")
            onFinished()
        } catch (e: DigitalIds.WrongPassword) { onWrongPassword() } catch (e: DigitalIds.NoKey) {
            say("That file has no private key, so it can't sign. A .cer or .crt file only holds a certificate.")
            onFinished()
        } catch (e: java.io.IOException) {
            say("That isn't a .p12 or .pfx file MockOpen can read")
            onFinished()
        }
    }

    fun deleteId(id: DigitalIds.Id) { runCatching { DigitalIds.delete(id) }; refreshIds(); say("Deleted ${id.name}'s digital ID") }

    /** A file with [id]'s certificate, to send to people so their PDF app can trust signatures made with it. */
    fun shareCertificate(id: DigitalIds.Id, onReady: (Intent) -> Unit) {
        val dir = File(ctx.cacheDir, "share").apply { deleteRecursively(); mkdirs() }
        val f = File(dir, id.name.replace(Regex("[^A-Za-z0-9 ._-]"), "_").ifBlank { "certificate" } + ".cer")
        f.writeBytes(id.cert.encoded)
        val u = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        onReady(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "application/pkix-cert"; putExtra(Intent.EXTRA_STREAM, u); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, id.name))
    }

    /** Where a signature's box goes: [rect] in mark space on the page with [key]. */
    data class SignPlace(val key: Long, val rect: NRect)

    /**
     * Writes the document with every change, signs it with [id] and saves the signed copy to [uri], then
     * opens it. Nothing changed after signing, so its signature checks out.
     */
    fun signTo(uri: Uri, id: DigitalIds.Id, place: SignPlace, reason: String?) = work("Signing") {
        val d = doc ?: return@work
        if (d.password != null) { say("MockOpen can't sign a password-protected PDF yet. Remove the password, sign, then add it back."); return@work }
        val plain = File(ctx.cacheDir, "out/to-sign.pdf")
        val signed = File(ctx.cacheDir, "out/signed.pdf")
        d.writeTo(plain)
        val index = d.pages.indexOfFirst { it.key == place.key }.coerceAtLeast(0)
        try {
            withContext(Dispatchers.IO) {
                PdfSign.sign(plain, signed, id.key, id.chain, PdfSign.Place(index, place.rect), reason, TextFont.Sans.style(false, false).file)
            }
        } catch (e: PdfSign.TooBig) { say(e.message ?: "The ID is too big"); return@work }
        library.writeTo(signed, uri)
        library.keepPermission(uri)
        val name = library.displayName(uri)
        library.remember(uri, name)
        refreshFiles()
        plain.delete()
        signed.delete()
        open(OpenRequest(uri, OpenFrom.Picker), null)
    }

    /** [password] is one the user already typed for this file (in Quick Preview). */
    data class OpenRequest(val uri: Uri, val from: OpenFrom, val recent: Library.Recent? = null, val password: String? = null)

    fun requestOpen(uri: Uri, from: OpenFrom, password: String? = null) = requestOpen(OpenRequest(uri, from, password = password))

    fun openRecent(r: Library.Recent) = requestOpen(OpenRequest(Uri.parse(r.uri), OpenFrom.Recent, r))

    private fun requestOpen(req: OpenRequest) {
        if (anyDirty) pendingOpen = req else open(req)
    }

    fun open(req: OpenRequest) = open(req, req.password)

    /** Tries again with the password the user typed. */
    fun unlock(ask: PasswordAsk, password: String) { askPassword = null; open(ask.req, password) }

    fun cancelPassword() { askPassword = null }

    private fun open(req: OpenRequest, password: String?) = work("Opening") {
        pendingOpen = null
        val file = library.resolve(req.uri, req.from, req.recent) { busy = it }
        if (file.origin != null) busy = "Opening"
        val mime = runCatching { ctx.contentResolver.getType(file.target) }.getOrNull()
        val kind = FileKind.of(file.title, mime).let { if (it == FileKind.Other) sniff(file.target) else it }
        when (kind) {
            FileKind.Pdf -> {}
            FileKind.Text, FileKind.Code, FileKind.Markdown, FileKind.Csv, FileKind.Word, FileKind.Sheet, FileKind.Slides -> {
                val ext = file.title.substringAfterLast('.', "").lowercase()
                if ((kind == FileKind.Word && ext !in setOf("docx", "docm", "dotx")) || (kind == FileKind.Sheet && ext !in setOf("xlsx", "xlsm")) || (kind == FileKind.Slides && ext !in setOf("pptx", "ppsx", "pptm", "potx"))) {
                    closeAll(); unsupported = Unsupported(file.target, file.title, kind)
                    library.remember(file.target, file.title, file.origin); refreshFiles(); return@work
                }
                try { when (kind) { FileKind.Word -> openDocx(file.target, file.title); FileKind.Sheet -> openSheet(file.target, file.title); FileKind.Slides -> openSlides(file.target, file.title); else -> openText(file.target, file.title, kind) } } catch (e: Library.NoAccess) {
                    if (req.from == OpenFrom.Recent && req.recent != null) { lostRecent = req.recent; return@work }
                    throw e
                }
                library.remember(file.target, file.title, file.origin); refreshFiles(); return@work
            }
            else -> {
                closeAll()
                unsupported = Unsupported(file.target, file.title, kind)
                library.remember(file.target, file.title, file.origin); refreshFiles(); return@work
            }
        }
        val d = try {
            openDocument(file.title, file.target, unsaved = false, password) { f ->
                library.fetch(file.target, f)
                if (password != null) PdfExtras.decrypt(f, password)
            }
        } catch (e: Library.NoAccess) {
            if (req.from == OpenFrom.Recent && req.recent != null) { lostRecent = req.recent; return@work }
            throw e
        } catch (e: Document.Locked) {
            askPassword = PasswordAsk(req, file.title, wrong = false); return@work
        } catch (e: com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException) {
            askPassword = PasswordAsk(req, file.title, wrong = true); return@work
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
        val n = try {
            d.insert(at, name, fill)
        } catch (e: Document.Locked) {
            return say("$name has a password. Open it on its own, remove the password, then insert it.")
        }
        say("Added ${plural(n, what)}")
        d.readForms(PdfExtras::readForm)
        d.readAnnots(PdfAnnots::read)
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
        d.writeTo(f, withPassword = null) // the print service can't open a protected file; this copy stays private
        onReady(f)
    }

    // ---------- forms, password, compress, pictures, info ----------

    fun setField(ref: FieldRef, value: String) {
        val d = doc ?: return
        d.setField(ref, value)
        val spec = d.fields[ref.sourceId]?.firstOrNull { it.name == ref.name }
        if (rememberForms && spec?.kind == FieldKind.Text && !spec.multiline) formMemory.remember(spec.label, value)
    }

    /** Remember what is typed into forms and suggest it again (D8). On by default; kept only on the phone. */
    var rememberForms by mutableStateOf(prefs.getBoolean("rememberForms", true)); private set
    val formMemory = FormMemory(prefs.getString("formWords", null)) { prefs.edit().putString("formWords", it).apply() }
    fun changeRememberForms(on: Boolean) { rememberForms = on; prefs.edit().putBoolean("rememberForms", on).apply() }
    fun forgetForms() { formMemory.forget(); say("Form answers forgotten") }
    fun formSuggestions(f: FieldView, typed: String): List<String> = if (!rememberForms) emptyList() else formMemory.suggest(f.spec.label, typed)

    fun changePassword(p: String?) {
        val d = doc ?: return
        d.changePassword(p)
        say(if (p == null) "The password will be removed when you save" else "The password will be set when you save")
    }

    fun changeFlatten(on: Boolean) { doc?.changeFlatten(on) }

    /** Writes a smaller copy to [uri]. [targetKb] tries each level from light to strongest until the copy fits. */
    fun compress(uri: Uri, level: Int, targetKb: Int?, gray: Boolean) = work("Making it smaller") {
        val d = doc ?: return@work
        val plain = File(ctx.cacheDir, "out/plain.pdf")
        d.writeTo(plain, withPassword = null)
        val before = plain.length()
        val out = File(ctx.cacheDir, "out/smaller.pdf")
        val levels = if (targetKb == null) listOf(PdfExtras.LEVELS[level]) else PdfExtras.LEVELS
        var r: PdfExtras.Shrunk? = null
        for (l in levels) {
            r = withContext(Dispatchers.IO) { PdfExtras.compress(plain, out, l, gray, d.password) }
            if (targetKb == null || r.bytes <= targetKb * 1000L) break
        }
        val res = r ?: return@work
        library.writeTo(out, uri)
        val name = library.displayName(uri)
        say(when {
            res.pictures == 0 -> "$name saved. It has no pictures to shrink, so it's about the same size (${size(res.bytes)})."
            targetKb != null && res.bytes > targetKb * 1000L ->
                "$name is ${size(res.bytes)}, the smallest MockOpen can make it (from ${size(before)})"
            else -> "$name: ${size(before)} → ${size(res.bytes)}"
        })
        plain.delete(); out.delete()
    }

    /** Saves every page as a JPEG into the folder [tree], at 200 dpi, marks and form values included. */
    fun exportPictures(tree: Uri) = work("Saving pictures") {
        val d = doc ?: return@work
        val f = File(ctx.cacheDir, "out/pictures.pdf")
        d.writeTo(f, withPassword = null)
        val base = d.name.removeSuffix(".pdf").removeSuffix(".PDF")
        val n = withContext(Dispatchers.IO) { Pictures.write(ctx, f, tree, base) }
        f.delete()
        say("Saved ${plural(n, "picture")}")
    }

    /**
     * Find fields: looks for blanks (lines to write on, empty boxes, small squares) on every page that has no
     * form fields yet, and makes them fields to fill in.
     */
    fun findFields() = work("Looking for blanks") {
        val d = doc ?: return@work
        d.readForms(PdfExtras::readForm)
        val found = HashMap<Long, List<FieldFinder.Found>>()
        for (p in d.pages) {
            if (d.fieldsOn(p).isNotEmpty()) continue
            val bmp = d.source(p.sourceId)?.render(p.index, (p.w * 2).toInt().coerceIn(400, 1800)) ?: continue
            val f = withContext(Dispatchers.Default) { FieldFinder.inPicture(bmp, p.w) }
            if (f.isEmpty()) continue
            val text = d.textFor(p)
            found[p.key] = if (text == null) f else f.map { it.copy(label = FieldFinder.label(it, text, p.w, p.h)) }
        }
        val n = d.addFields(found)
        d.readForms(PdfExtras::readForm)
        say(
            if (n == 0) "No blanks found. Find fields looks for lines to write on, empty boxes and small squares."
            else "Found ${plural(n, "blank")} on ${plural(found.size, "page")}. Tap one to fill it in; Undo takes them away.",
        )
    }

    /**
     * Crops the pages [keys] to [rect], or, when [rect] is null, each page to its own printed part
     * (blank pages are left alone).
     */
    fun cropPages(keys: List<Long>, rect: NRect?) = work("Cropping") {
        val d = doc ?: return@work
        val rects = HashMap<Long, NRect>()
        for (k in keys) {
            val p = d.pages.firstOrNull { it.key == k } ?: continue
            val r = rect ?: d.source(p.sourceId)?.render(p.index, 700)?.let { Trim.printed(it) } ?: continue
            rects[k] = r
        }
        val n = d.crop(rects)
        d.readForms(PdfExtras::readForm)
        d.readAnnots(PdfAnnots::read)
        say(if (n == 0) "Nothing to crop" else "Cropped ${plural(n, "page")}. Undo brings ${if (n == 1) "it" else "them"} back.")
    }

    /** A text or Word file made from the open PDF, waiting for the user to pick where it goes. */
    private var converted: File? = null

    /**
     * Converts the PDF (marks and form values included) to plain text, or to Word when [word], then calls
     * [pickName] with a suggested file name so the screen can ask where to save it; [saveConverted] writes it there.
     */
    fun convert(word: Boolean, pickName: (String) -> Unit) = work(if (word) "Making a Word document" else "Making a text file") {
        val d = doc ?: return@work
        val pdf = File(ctx.cacheDir, "out/convert.pdf")
        d.writeTo(pdf, withPassword = null)
        val base = d.name.removeSuffix(".pdf").removeSuffix(".PDF")
        val out = File(ctx.cacheDir, "out/converted").apply { delete() }
        val ok = withContext(Dispatchers.IO) {
            val pages = PdfConvert.read(pdf)
            val hasText = pages.any { it.paras.isNotEmpty() }
            if (!word && !hasText) return@withContext false
            if (word) out.writeBytes(PdfConvert.docx(pages) { i -> PdfConvert.pagePicture(pdf, i, pages[i]) })
            else out.writeText(PdfConvert.text(pages))
            true
        }
        pdf.delete()
        if (!ok) { say("This PDF has no text to copy. It may be scanned pages."); return@work }
        converted = out
        pickName(if (word) "$base.docx" else "$base.txt")
    }

    fun saveConverted(uri: Uri?) = work("Saving") {
        val f = converted ?: return@work
        converted = null
        if (uri == null) { f.delete(); return@work }
        library.writeTo(f, uri)
        f.delete()
        say("Saved ${library.displayName(uri)}")
    }

    /** Puts page [key] on the clipboard as a PNG (2000 pixels on its longer side), marks and fields included. */
    fun copyPagePicture(key: Long) = work("Copying") {
        val d = doc ?: return@work
        val dir = File(ctx.cacheDir, "clip").apply { deleteRecursively(); mkdirs() }
        val pdf = File(dir, "page.pdf")
        d.writeTo(pdf, setOf(key), withPassword = null)
        val png = File(dir, "${d.name.removeSuffix(".pdf").removeSuffix(".PDF")}-page.png")
        withContext(Dispatchers.IO) {
            val bmp = Pictures.render(pdf, 0, 2000)
            try { png.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } } finally { bmp.recycle() }
            pdf.delete()
        }
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", png)
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newUri(ctx.contentResolver, "Page", uri))
        say("Page copied as a picture")
    }

    /** The file's details for the File info sheet. */
    fun fileInfo(onReady: (List<Pair<String, String>>) -> Unit) = work("Reading") {
        val d = doc ?: return@work
        val f = d.original ?: return@work
        val rows = withContext(Dispatchers.IO) { PdfExtras.info(f) }.toMutableList()
        rows.add(0, "Name" to d.name)
        val fieldCount = d.fields.values.sumOf { it.size }
        rows += "Size" to size(f.length())
        rows += "Password" to if (d.password != null) "Yes" else "No"
        rows += "Form fields" to if (fieldCount == 0) "None" else fieldCount.toString()
        onReady(rows)
    }

    private fun size(b: Long): String = when {
        b >= 1_000_000 -> String.format(Locale.US, "%.1f MB", b / 1e6)
        b >= 1000 -> "${b / 1000} KB"
        else -> "$b bytes"
    }

    // ---------- search & text ----------

    fun search(q: String) = work("Searching") {
        val d = doc ?: return@work
        if (d.search(q) == 0 && q.isNotBlank()) say("No matches for \"$q\"")
    }

    fun clearSearch() { doc?.clearSearch() }

    /** Page [p]'s text for Mark text, or null if the page has none (a scan). */
    suspend fun textFor(p: PageRef): PageText? = doc?.textFor(p)?.takeIf { t -> t.boxes.any { it != null } }

    fun copyPageText(key: Long, onText: (String) -> Unit) = work("Reading text") {
        val t = doc?.pageText(key) ?: return@work
        if (t.isEmpty()) say("No text on this page (it may be a scan)") else onText(t)
    }

    // ---------- signature ----------

    /** Signature strokes normalised to their own box; aspect = height / width. [fill]: a typed one, outlines to fill. */
    data class Signature(val strokes: List<List<Pt>>, val aspect: Float, val fill: Boolean = false)

    private fun loadSignature(key: String = "signature"): Signature? = runCatching {
        val o = JSONObject(prefs.getString(key, null) ?: return null)
        val s = o.getJSONArray("s")
        Signature((0 until s.length()).map { i ->
            val a = s.getJSONArray(i)
            (0 until a.length() / 2).map { Pt(a.getDouble(it * 2).toFloat(), a.getDouble(it * 2 + 1).toFloat()) }
        }, o.getDouble("a").toFloat(), o.optBoolean("f", false))
    }.getOrNull()

    /** Saves [sig] as the signature, or as the initials when [initials]; each is kept separately. */
    fun saveSignature(sig: Signature, initials: Boolean = false) {
        val s = JSONArray()
        sig.strokes.forEach { st -> s.put(JSONArray().apply { st.forEach { put(it.x.toDouble()); put(it.y.toDouble()) } }) }
        prefs.edit().putString(if (initials) "initials" else "signature", JSONObject().put("s", s).put("a", sig.aspect.toDouble()).put("f", sig.fill).toString()).apply()
        if (initials) this.initials = sig else signature = sig
    }

    override fun onCleared() {
        slot.clear()
    }
}

package app.folio

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.BorderColor
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.automirrored.outlined.ShortText
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.CropSquare
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Gesture
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Done
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material.icons.outlined.FormatUnderlined
import androidx.compose.runtime.produceState
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.HighlightAlt
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.outlined.PanTool
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.filled.Rectangle
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.SaveAs
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream

private data class ToolInfo(val tool: Tool, val label: String, val icon: ImageVector)

private val TOOLS = listOf(
    ToolInfo(Tool.Hand, "View", Icons.Outlined.PanTool),
    ToolInfo(Tool.Select, "Select", Icons.Outlined.HighlightAlt),
    ToolInfo(Tool.Pen, "Pen", Icons.Outlined.Draw),
    ToolInfo(Tool.Highlight, "Highlight", Icons.Outlined.BorderColor),
    ToolInfo(Tool.Markup, "Mark text", Icons.Outlined.FormatUnderlined),
    ToolInfo(Tool.Text, "Text", Icons.Outlined.TextFields),
    ToolInfo(Tool.EditText, "Edit text", Icons.Outlined.EditNote),
    ToolInfo(Tool.Comment, "Comment", Icons.Outlined.AddComment),
    ToolInfo(Tool.Box, "Box", Icons.Outlined.CropSquare),
    ToolInfo(Tool.Shapes, "Shapes", Icons.Outlined.Category),
    ToolInfo(Tool.Whiteout, "Cover", Icons.Filled.Rectangle),
    ToolInfo(Tool.Sign, "Sign", Icons.Outlined.Gesture),
    ToolInfo(Tool.Marks, "Marks", Icons.Outlined.Done),
    ToolInfo(Tool.Eraser, "Erase", Icons.Outlined.DeleteSweep),
)

val INK_COLORS = listOf(0xFF1B1B1B, 0xFF1F4FD1, 0xFFC62828, 0xFF2E7D32, 0xFF6A1B9A).map { it.toInt() }
val HL_COLORS = listOf(0xFFFFE14D, 0xFF8BE36B, 0xFFFF8FB8, 0xFF6EC8FF, 0xFFFFB061).map { it.toInt() }
private val WIDTHS = mapOf(
    Tool.Pen to listOf(0.8f, 1.6f, 3f),
    Tool.Highlight to listOf(8f, 13f, 20f),
    Tool.Box to listOf(0.8f, 1.6f, 3f),
    Tool.Shapes to listOf(0.8f, 1.6f, 3f),
    Tool.Marks to listOf(10f, 14f, 20f),
)

/** Opacity choices for the tools that can be see-through. */
private val ALPHAS = listOf(1f, 0.6f, 0.3f)

private data class TextEdit(val pageKey: Long, val at: Pt, val existing: TextNote?)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Viewer(vm: EditorVM) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    val snack = rememberMessages(vm)

    var tool by remember { mutableStateOf(Tool.Hand) }
    val styles = remember {
        mutableStateMapOf(
            Tool.Pen to ToolStyle(INK_COLORS[1], 1.6f),
            Tool.Highlight to ToolStyle(HL_COLORS[0], 13f),
            Tool.Markup to ToolStyle(HL_COLORS[0], 0f, markup = MarkupKind.Highlight),
            Tool.Text to ToolStyle(INK_COLORS[0], 14f),
            Tool.Box to ToolStyle(INK_COLORS[2], 1.6f),
            Tool.Shapes to ToolStyle(INK_COLORS[2], 1.6f, kind = ShapeKind.Arrow),
            Tool.Marks to ToolStyle(INK_COLORS[1], 14f, kind = ShapeKind.Tick),
            Tool.Sign to ToolStyle(INK_COLORS[0], 1.4f),
        )
    }
    var zoom by remember { mutableFloatStateOf(1f) }
    val listState = rememberLazyListState()
    val hScroll = rememberScrollState()

    /** Sets the zoom to [nz] keeping the content under [anchor] (a point in the page area) still. */
    fun zoomAround(nz: Float, anchor: Offset) {
        val was = zoom
        zoom = nz
        scope.launch {
            withFrameNanos { }
            val s = Zoom.keepUnder(was, nz, anchor.x, anchor.y, hScroll.value, listState.firstVisibleItemScrollOffset)
            hScroll.scrollTo(s.x)
            listState.scrollBy(s.yBy)
        }
    }

    var selected by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    var textEdit by remember { mutableStateOf<TextEdit?>(null) }
    var signPad by remember { mutableStateOf(false) }
    var signInitials by remember { mutableStateOf(false) }
    var signDigital by remember { mutableStateOf(false) }
    var pdfSaveAs by remember { mutableStateOf(false) }
    var editingLine by remember { mutableStateOf<Pair<Long, PdfTextEdit.Line>?>(null) }
    var digitalAt by remember { mutableStateOf<EditorVM.SignPlace?>(null) }
    var digitalWith by remember { mutableStateOf<Pair<DigitalIds.Id, String?>?>(null) }
    var idsDialog by remember { mutableStateOf(false) }
    var signaturesList by remember { mutableStateOf(false) }
    var breakAndThen by remember { mutableStateOf<(() -> Unit)?>(null) }
    var textLook by remember { mutableStateOf(TextLook()) }
    var cropPage by remember { mutableStateOf<PageRef?>(null) }
    // A comment being read or answered (page key and comment), or a new one (page key and where).
    var openComment by remember { mutableStateOf<Pair<Long, Comment>?>(null) }
    var newComment by remember { mutableStateOf<Pair<Long, Pt>?>(null) }
    var commentsList by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var hitIndex by remember { mutableIntStateOf(0) }
    var confirmClose by remember { mutableStateOf(false) }
    var fieldEdit by remember { mutableStateOf<FieldView?>(null) }
    var passwordDialog by remember { mutableStateOf(false) }
    var compressDialog by remember { mutableStateOf(false) }
    var compressWith by remember { mutableStateOf<Triple<Int, Int?, Boolean>?>(null) }
    var info by remember { mutableStateOf<List<Pair<String, String>>?>(null) }

    val currentPage by remember { derivedStateOf { listState.firstVisibleItemIndex } }
    // A tool on Home opened this PDF to do one thing.
    LaunchedEffect(vm.startWith) {
        when (vm.startWith) {
            EditorVM.StartWith.Sign -> { tool = Tool.Sign; if (vm.signature == null) signPad = true }
            EditorVM.StartWith.Organize -> vm.organizing = true
            EditorVM.StartWith.Compress -> compressDialog = true
            EditorVM.StartWith.Password -> passwordDialog = true
            null -> {}
        }
        vm.startWith = null
    }
    val hitsByPage = remember(vm.hits) { vm.hits.groupBy({ it.pageKey }, { it.rects }) }

    // ----- launchers -----
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        uri?.let { vm.saveAs(it) }
    }
    val saveSigned = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val w = digitalWith; val at = digitalAt
        digitalWith = null; digitalAt = null
        if (uri != null && w != null && at != null) vm.signTo(uri, w.first, at, w.second)
    }
    /** Saving a signed file rewrites it, which breaks its signatures: say so first. */
    fun guarded(action: () -> Unit) {
        if (vm.signatures.any { it.status == PdfSign.Status.Good }) breakAndThen = action else action()
    }
    val insertPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { vm.insertPdf(it, currentPage + 1) }
    }
    val insertImages = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { uris ->
        if (uris.isNotEmpty()) vm.insertImages(uris, currentPage + 1)
    }
    val saveSmaller = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val c = compressWith
        compressWith = null
        if (uri != null && c != null) vm.compress(uri, c.first, c.second, c.third)
    }
    val pictureFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { vm.exportPictures(it) }
    }
    val saveText = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { vm.saveConverted(it) }
    val saveWord = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    ) { vm.saveConverted(it) }
    val doSave = { guarded { vm.save { saveAs.launch(vm.name) } } }
    val doc = vm.doc

    BackHandler {
        when {
            searching -> { searching = false; vm.clearSearch() }
            selected != null -> selected = null
            tool != Tool.Hand -> tool = Tool.Hand
            vm.dirty -> confirmClose = true
            else -> vm.close()
        }
    }

    // Jump to a search hit when it changes.
    LaunchedEffect(vm.hits, hitIndex) {
        val hit = vm.hits.getOrNull(hitIndex) ?: return@LaunchedEffect
        val idx = vm.pages.indexOfFirst { it.key == hit.pageKey }
        if (idx >= 0) listState.animateScrollToItem(idx)
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
            if (searching) {
                SearchBar(
                    query = query,
                    onQuery = { query = it },
                    onSearch = { hitIndex = 0; vm.search(query) },
                    count = vm.hits.size,
                    index = hitIndex,
                    onPrev = { if (vm.hits.isNotEmpty()) hitIndex = (hitIndex - 1 + vm.hits.size) % vm.hits.size },
                    onNext = { if (vm.hits.isNotEmpty()) hitIndex = (hitIndex + 1) % vm.hits.size },
                    onClose = { searching = false; vm.clearSearch() },
                )
            } else {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                    navigationIcon = {
                        IconButton(onClick = { if (vm.dirty) confirmClose = true else vm.close() }) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Close document")
                        }
                    },
                    title = {
                        Column {
                            Text(vm.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 17.sp)
                            Text(
                                (if (vm.dirty) "Edited · " else "") + plural(vm.pages.size, "page"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = vm::undo, enabled = vm.canUndo) { Icon(Icons.AutoMirrored.Outlined.Undo, "Undo") }
                        IconButton(onClick = vm::redo, enabled = vm.canRedo) { Icon(Icons.AutoMirrored.Outlined.Redo, "Redo") }
                        IconButton(onClick = { searching = true }) { Icon(Icons.Outlined.Search, "Search") }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                                MenuRow("Save", Icons.Outlined.Save) { menu = false; doSave() }
                                MenuRow("Save as…", Icons.Outlined.SaveAs) { menu = false; guarded { saveAs.launch(vm.name) } }
                                MenuRow("Share", Icons.Outlined.Share) { menu = false; vm.share { ctx.startActivity(it) } }
                                MenuRow("Print", Icons.Outlined.Print) { menu = false; vm.exportForPrint { print(ctx, vm.name, it) } }
                                HorizontalDivider()
                                MenuRow("Organize pages", Icons.Outlined.GridView) { menu = false; vm.organizing = true }
                                MenuRow("Crop pages", Icons.Outlined.Crop) { menu = false; cropPage = vm.pages.getOrNull(currentPage) }
                                MenuRow("Comments", Icons.Outlined.Forum) { menu = false; commentsList = true }
                                MenuRow("Find form fields", Icons.Outlined.EditNote) { menu = false; vm.findFields() }
                                MenuRow("Sign with a digital ID", Icons.Outlined.VerifiedUser) {
                                    menu = false; tool = Tool.Sign; signDigital = true; selected = null
                                }
                                if (vm.signatures.isNotEmpty()) MenuRow("Signatures", Icons.Outlined.Verified) { menu = false; signaturesList = true }
                                MenuRow("Insert PDF after this page", Icons.Outlined.PictureAsPdf) {
                                    menu = false; insertPdf.launch(arrayOf("application/pdf"))
                                }
                                MenuRow("Insert images after this page", Icons.Outlined.Image) {
                                    menu = false
                                    insertImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                }
                                MenuRow("Add blank page", Icons.AutoMirrored.Outlined.NoteAdd) { menu = false; vm.insertBlank(currentPage + 1) }
                                HorizontalDivider()
                                MenuRow(if (doc?.password != null) "Password: on" else "Add a password", Icons.Outlined.Lock) {
                                    menu = false; passwordDialog = true
                                }
                                MenuRow("Make a smaller copy", Icons.Outlined.Compress) { menu = false; compressDialog = true }
                                MenuRow("Save as other kinds…", Icons.Outlined.Description) { menu = false; pdfSaveAs = true }
                                if (doc?.hasForm == true) {
                                    MenuRow(
                                        if (doc.flatten) "Flatten form on save: on" else "Flatten form on save: off",
                                        if (doc.flatten) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank,
                                    ) { menu = false; vm.changeFlatten(!doc.flatten) }
                                }
                                MenuRow("File info", Icons.Outlined.Info) { menu = false; vm.fileInfo { info = it } }
                                MenuRow("Copy this page as a picture", Icons.Outlined.Image) {
                                    menu = false
                                    vm.pages.getOrNull(currentPage)?.let { vm.copyPagePicture(it.key) }
                                }
                                MenuRow("Copy text of this page", Icons.Outlined.ContentCopy) {
                                    menu = false
                                    vm.pages.getOrNull(currentPage)?.let { p ->
                                        vm.copyPageText(p.key) { t ->
                                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            cm.setPrimaryClip(ClipData.newPlainText("Page text", t))
                                            vm.say("Copied ${t.length} characters")
                                        }
                                    }
                                }
                            }
                        }
                    },
                )
            }
        },
        bottomBar = {
            Column(Modifier.background(MaterialTheme.colorScheme.surface).navigationBarsPadding()) {
                val sel = selected
                val selAnnot = sel?.let { (pk, id) -> vm.pages.firstOrNull { it.key == pk }?.annots?.firstOrNull { it.id == id } }
                when {
                    selAnnot != null && sel != null -> SelectionBar(
                        isText = selAnnot is TextNote || selAnnot is Comment,
                        onEdit = {
                            when (selAnnot) {
                                is TextNote -> textEdit = TextEdit(sel.first, selAnnot.at, selAnnot)
                                is Comment -> openComment = sel.first to selAnnot
                                else -> {}
                            }
                        },
                        onDelete = { vm.removeAnnots(sel.first, setOf(sel.second)); selected = null },
                        onDone = { selected = null },
                    )
                    tool in WIDTHS || tool == Tool.Text || tool == Tool.Markup -> StyleBar(
                        tool = tool,
                        style = styles.getValue(tool),
                        onStyle = { styles[tool] = it },
                    )
                    tool == Tool.Sign -> Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Chip("Signature", !signInitials && !signDigital) { signInitials = false; signDigital = false }
                        Chip("Initials", signInitials && !signDigital) { signInitials = true; signDigital = false }
                        Chip("Digital ID", signDigital) { signDigital = true }
                        val have = if (signInitials) vm.initials else vm.signature
                        if (signDigital) {
                            Text(
                                "Tap the page",
                                Modifier.weight(1f).padding(start = 6.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(onClick = { idsDialog = true }) { Text("IDs") }
                        } else Text(
                            if (have == null) "" else "Tap the page",
                            Modifier.weight(1f).padding(start = 6.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!signDigital) TextButton(onClick = { signPad = true }) {
                            Text(if (have != null) "Redo" else if (signInitials) "Draw initials" else "Draw signature")
                        }
                    }
                    tool == Tool.Whiteout -> Hint("Drag over anything to cover it with white. Add text on top to replace it.")
                    tool == Tool.Eraser -> Hint("Drag across marks to remove them.")
                    tool == Tool.Select -> Hint("Tap a mark to select it, drag to move it.")
                    tool == Tool.Comment -> Hint("Tap the page to add a comment. Tap a comment to read or answer it.")
                    tool == Tool.EditText -> Hint("Tap a line of the PDF's own text to change it.")
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ToolBar(tool) { t -> tool = t; selected = null }
            }
        },
    ) { padding ->
        BoxWithConstraints(
            Modifier.padding(padding).fillMaxSize().background(Palette.Background)
                .pointerInput(Unit) {
                    // Pinch to zoom. Runs before the list so two fingers never scroll or draw.
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        do {
                            val ev = awaitPointerEvent(PointerEventPass.Initial)
                            if (ev.changes.count { it.pressed } >= 2) {
                                val z = ev.calculateZoom()
                                if (z != 1f) {
                                    zoomAround(Zoom.pinch(zoom, z), ev.calculateCentroid())
                                }
                                ev.changes.forEach { it.consume() }
                            }
                        } while (ev.changes.any { it.pressed })
                    }
                }
                .pointerInput(tool) {
                    if (tool == Tool.Hand) detectTapGestures(onDoubleTap = { o -> zoomAround(Zoom.doubleTap(zoom), o) })
                },
        ) {
            val density = LocalDensity.current
            val gutter = 12.dp
            val contentWidth = maxWidth * zoom
            val pageWidthPx = with(density) { (contentWidth - gutter * 2).toPx() }
            Box(Modifier.fillMaxSize().horizontalScroll(hScroll, enabled = zoom > 1.01f)) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.requiredWidth(contentWidth).fillMaxHeight(),
                    contentPadding = PaddingValues(vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    itemsIndexed(vm.pages, key = { _, p -> p.key }) { _, p ->
                        val activeHit = vm.hits.getOrNull(hitIndex)?.takeIf { it.pageKey == p.key }?.rects
                        val marking = tool == Tool.Markup
                        val pageText by produceState<PageTextState?>(null, p.sourceId, p.index, marking) {
                            if (marking) value = PageTextState(vm.textFor(p))
                        }
                        PageView(
                            page = p,
                            source = vm.source(p.sourceId),
                            displayWidthPx = pageWidthPx,
                            tool = tool,
                            style = styles[tool] ?: ToolStyle(INK_COLORS[0], 1.5f),
                            selectedId = selected?.takeIf { it.first == p.key }?.second,
                            hits = hitsByPage[p.key]?.flatten().orEmpty(),
                            activeHit = activeHit,
                            onAdd = { vm.addAnnot(p.key, it) },
                            onReplace = { vm.replaceAnnot(p.key, it) },
                            onRemove = { vm.removeAnnots(p.key, it) },
                            onSelect = { id -> selected = id?.let { p.key to it } },
                            pageText = pageText,
                            onNoText = { loading ->
                                vm.say(if (loading) "Still reading this page's text" else "This page has no text to mark. It may be a scan; the Highlight pen works on any page.")
                            },
                            fields = doc?.fieldsOn(p).orEmpty(),
                            onField = { f ->
                                when {
                                    f.spec.readOnly -> vm.say("${f.spec.label} can't be changed")
                                    f.spec.kind == FieldKind.Check -> vm.setField(f.ref, if (f.on) "Off" else f.widget.onValue!!)
                                    f.spec.kind == FieldKind.Radio -> vm.setField(f.ref, f.widget.onValue!!)
                                    else -> fieldEdit = f
                                }
                            },
                            onComment = { c -> openComment = p.key to c },
                            onTap = { pt, existing ->
                                when (tool) {
                                    Tool.EditText -> vm.lineAt(p, pt) { editingLine = p.key to it }
                                    Tool.Comment -> newComment = p.key to Pt(
                                        (pt.x - Comment.ICON / 2 / p.w).coerceIn(0f, 1f - Comment.ICON / p.w),
                                        (pt.y - Comment.ICON / 2 / p.h).coerceIn(0f, 1f - Comment.ICON / p.h),
                                    )
                                    Tool.Text -> textEdit = TextEdit(p.key, existing?.let { (it as TextNote).at } ?: pt, existing as? TextNote)
                                    Tool.Sign -> if (signDigital) {
                                        // a box 200 by 56 points, centred on the tap and kept on the page
                                        val bw = (200f / p.w).coerceAtMost(0.9f); val bh = (56f / p.h).coerceAtMost(0.3f)
                                        val l = (pt.x - bw / 2).coerceIn(0f, 1f - bw); val t = (pt.y - bh / 2).coerceIn(0f, 1f - bh)
                                        digitalAt = EditorVM.SignPlace(p.key, NRect(l, t, l + bw, t + bh))
                                    } else {
                                        val sig = if (signInitials) vm.initials else vm.signature
                                        if (sig == null) signPad = true
                                        else vm.addAnnot(p.key, placeSignature(sig, pt, p, styles.getValue(Tool.Sign), if (signInitials) 0.12f else 0.32f))
                                    }
                                    else -> {}
                                }
                            },
                        )
                    }
                }
            }
            // Page indicator
            Surface(
                Modifier.align(Alignment.TopEnd).padding(10.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                shadowElevation = 1.dp,
            ) {
                Text(
                    "${(currentPage + 1).coerceAtMost(vm.pages.size)} / ${vm.pages.size}" +
                        if (zoom > 1.01f) "  ·  ${(zoom * 100).toInt()}%" else "",
                    Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }

    if (digitalAt != null && digitalWith == null) DigitalSignDialog(
        vm,
        onManage = { idsDialog = true },
        onDismiss = { digitalAt = null },
        onSign = { id, reason ->
            digitalWith = id to reason
            saveSigned.launch(vm.name.removeSuffix(".pdf").removeSuffix(".PDF") + " (signed).pdf")
        },
    )
    if (idsDialog) DigitalIdsDialog(vm) { idsDialog = false }
    if (pdfSaveAs) SaveAsDialog(
        listOf(
            SaveOption("Word document (.docx)", "Paragraphs you can edit; scanned pages come out as pictures") { vm.convert(word = true) { saveWord.launch(it) } },
            SaveOption("Plain text (.txt)", "Just the words, line by line") { vm.convert(word = false) { saveText.launch(it) } },
            SaveOption("Pictures (.jpg)", "One picture per page, into a folder you choose") { pictureFolder.launch(null) },
        ),
    ) { pdfSaveAs = false }
    editingLine?.let { (key, line) ->
        EditLineDialog(line, onDismiss = { editingLine = null }) { text -> editingLine = null; vm.editLine(key, line, text) }
    }
    if (signaturesList) SignaturesDialog(vm.signatures) { signaturesList = false }
    breakAndThen?.let { then ->
        AlertDialog(
            onDismissRequest = { breakAndThen = null },
            title = { Text("This file is digitally signed") },
            text = { Text("Saving writes the file again, so its signatures will no longer match it and will show as broken. Save as a new file to keep the signed one as it is.") },
            confirmButton = { TextButton(onClick = { breakAndThen = null; then() }) { Text("Save anyway") } },
            dismissButton = { TextButton(onClick = { breakAndThen = null }) { Text("Cancel") } },
        )
    }

    textEdit?.let { te ->
        TextDialog(
            initial = te.existing,
            defaults = textLook.copy(color = styles.getValue(Tool.Text).color, size = styles.getValue(Tool.Text).width),
            onDismiss = { textEdit = null },
            onDone = { text, look ->
                textEdit = null
                styles[Tool.Text] = ToolStyle(look.color, look.size)
                textLook = look
                val ex = te.existing
                when {
                    ex != null && text.isBlank() -> { vm.removeAnnots(te.pageKey, setOf(ex.id)); selected = null }
                    ex != null -> vm.replaceAnnot(
                        te.pageKey,
                        ex.copy(text = text, size = look.size, color = look.color, font = look.font, bold = look.bold, italic = look.italic, align = look.align),
                    )
                    text.isNotBlank() -> vm.addAnnot(
                        te.pageKey,
                        TextNote(
                            Ids.next(), te.at, text, look.size, look.color, vm.pages.firstOrNull { it.key == te.pageKey }?.rot ?: 0,
                            look.font, look.bold, look.italic, look.align,
                        ),
                    )
                }
            },
        )
    }

    cropPage?.let { p -> CropDialog(vm, p) { cropPage = null } }

    openComment?.let { (pk, c) ->
        CommentDialog(
            comment = c, name = vm.commentName, newVoiceFile = vm::newVoiceFile, onName = vm::changeCommentName,
            onSave = { vm.replaceAnnot(pk, it); openComment = null },
            onDelete = { vm.removeAnnots(pk, setOf(c.id)); openComment = null; selected = null },
            onDismiss = { openComment = null },
        )
    }
    newComment?.let { (pk, at) ->
        CommentDialog(
            comment = null, name = vm.commentName, newVoiceFile = vm::newVoiceFile, onName = vm::changeCommentName,
            onSave = { vm.addAnnot(pk, it); newComment = null },
            onDelete = {}, onDismiss = { newComment = null }, newAt = at,
        )
    }
    if (commentsList) CommentsListDialog(vm.pages, onOpen = { p, c ->
        commentsList = false
        openComment = p.key to c
        val idx = vm.pages.indexOfFirst { it.key == p.key }
        if (idx >= 0) scope.launch { listState.animateScrollToItem(idx) }
    }) { commentsList = false }

    if (signPad) {
        val ini = signInitials
        SignatureDialog(
            onDismiss = { signPad = false },
            initials = ini,
            onDone = { vm.saveSignature(it, ini); signPad = false; tool = Tool.Sign },
        )
    }

    fieldEdit?.let { f ->
        if (f.spec.kind == FieldKind.Choice) {
            FieldChoiceDialog(f, onPick = { vm.setField(f.ref, it); fieldEdit = null }, onDismiss = { fieldEdit = null })
        } else {
            FieldTextDialog(f, onDone = { vm.setField(f.ref, it); fieldEdit = null }, onDismiss = { fieldEdit = null }, suggest = { vm.formSuggestions(f, it) })
        }
    }

    if (passwordDialog) {
        PasswordDialog(
            has = doc?.password != null,
            onSet = { vm.changePassword(it); passwordDialog = false },
            onRemove = { vm.changePassword(null); passwordDialog = false },
            onDismiss = { passwordDialog = false },
        )
    }

    if (compressDialog) {
        CompressDialog(
            onGo = { level, kb, gray ->
                compressDialog = false
                compressWith = Triple(level, kb, gray)
                saveSmaller.launch(vm.name.removeSuffix(".pdf").removeSuffix(".PDF") + " (smaller).pdf")
            },
            onDismiss = { compressDialog = false },
        )
    }

    info?.let { rows -> InfoDialog(rows) { info = null } }

    if (confirmClose) {
        AlertDialog(
            onDismissRequest = { confirmClose = false },
            title = { Text("Save changes?") },
            text = { Text("${vm.name} has changes that aren't saved.") },
            confirmButton = { TextButton(onClick = { confirmClose = false; doSave() }) { Text("Save") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { confirmClose = false; vm.close() }) { Text("Discard") }
                    TextButton(onClick = { confirmClose = false }) { Text("Cancel") }
                }
            },
        )
    }
}

/** Places the signature centred on [at], upright as the page is currently shown. */
private fun placeSignature(sig: EditorVM.Signature, at: Pt, page: PageRef, style: ToolStyle, share: Float = 0.32f): Ink {
    val shownW = PageFrame(page.w.toDouble(), page.h.toDouble(), applied = page.rot).shownWidth.toFloat()
    // [share] of the page's width, but never taller than a fifth of it for very upright signatures
    val sw = minOf(shownW * share, shownW * 0.2f / sig.aspect.coerceAtLeast(0.01f))
    val sh = sw * sig.aspect
    return Ink(
        Ids.next(),
        sig.strokes.map { s ->
            s.map {
                val d = PageFrame.upright(((it.x - 0.5f) * sw).toDouble(), ((it.y - 0.5f) * sh).toDouble(), page.rot)
                Pt(at.x + d.x.toFloat() / page.w, at.y + d.y.toFloat() / page.h)
            }
        },
        style.color,
        style.width,
        fill = sig.fill,
    )
}

@Composable
private fun MenuRow(label: String, icon: ImageVector, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(label) }, leadingIcon = { Icon(icon, null) }, onClick = onClick)
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun ToolBar(current: Tool, onPick: (Tool) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for (t in TOOLS) {
            val on = t.tool == current
            Column(
                Modifier.clip(MaterialTheme.shapes.medium)
                    .background(if (on) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                    .clickable { onPick(t.tool) }
                    .width(62.dp)
                    .padding(vertical = 7.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    t.icon, null, Modifier.size(22.dp),
                    tint = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    t.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun ColorDot(color: Int, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(30.dp).clip(CircleShape)
            .border(2.dp, if (selected) MaterialTheme.colorScheme.primary else Color.Transparent, CircleShape)
            .clickable(onClick = onClick)
            .padding(4.dp)
            .clip(CircleShape)
            .background(Color(color))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
    )
}

@Composable
private fun StyleBar(tool: Tool, style: ToolStyle, onStyle: (ToolStyle) -> Unit) {
    val colors = if (tool == Tool.Highlight || style.markup == MarkupKind.Highlight) HL_COLORS else INK_COLORS
    val kinds = when (tool) { Tool.Shapes -> ShapeKind.SHAPES; Tool.Marks -> ShapeKind.MARKS; else -> null }
    val seeThrough = tool == Tool.Pen || tool == Tool.Box || tool == Tool.Shapes
    if (tool == Tool.Markup) Row(
        Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        MarkupKind.entries.forEach { k ->
            Chip(k.label, k == style.markup) {
                // Highlights use the light highlighter colours, lines the ink colours.
                val color = when {
                    k == MarkupKind.Highlight && style.color !in HL_COLORS -> HL_COLORS[0]
                    k != MarkupKind.Highlight && style.color !in INK_COLORS -> INK_COLORS[2]
                    else -> style.color
                }
                onStyle(style.copy(markup = k, color = color))
            }
        }
        Spacer(Modifier.weight(1f))
        Text("Drag across text", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (kinds != null || seeThrough) Row(
        Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        kinds?.forEach { k -> Chip(k.label, k == style.kind) { onStyle(style.copy(kind = k)) } }
        if (seeThrough) {
            if (kinds != null) Spacer(Modifier.weight(1f))
            // One chip that steps through the opacities, so it fits beside the shape names.
            Chip("Opacity ${(style.alpha * 100).toInt()}%", style.alpha < 1f) {
                onStyle(style.copy(alpha = ALPHAS[(ALPHAS.indexOf(style.alpha) + 1) % ALPHAS.size]))
            }
        }
    }
    if (tool == Tool.Shapes && style.kind == ShapeKind.Polygon) Hint("Tap each corner, then the first one again to close it.")
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        colors.forEach { c -> ColorDot(c, c == style.color) { onStyle(style.copy(color = c)) } }
        Spacer(Modifier.weight(1f))
        WIDTHS[tool]?.forEach { w ->
            val on = w == style.width
            Box(
                Modifier.size(34.dp).clip(CircleShape)
                    .background(if (on) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                    .clickable { onStyle(style.copy(width = w)) },
                contentAlignment = Alignment.Center,
            ) {
                val list = WIDTHS.getValue(tool)
                val d = (4 + 5 * list.indexOf(w)).dp
                Box(Modifier.size(d).clip(CircleShape).background(MaterialTheme.colorScheme.onSurfaceVariant))
            }
        }
        if (tool == Tool.Text) {
            Text(
                "Tap the page to type",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SelectionBar(isText: Boolean, onEdit: () -> Unit, onDelete: () -> Unit, onDone: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "1 mark selected", Modifier.weight(1f).padding(start = 8.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (isText) TextButton(onClick = onEdit) {
            Icon(Icons.Outlined.Edit, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Edit")
        }
        TextButton(onClick = onDelete) {
            Icon(Icons.Outlined.Delete, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Delete")
        }
        TextButton(onClick = onDone) { Text("Done") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchBar(
    query: String, onQuery: (String) -> Unit, onSearch: () -> Unit,
    count: Int, index: Int, onPrev: () -> Unit, onNext: () -> Unit, onClose: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { focus.requestFocus() }
    Surface(color = MaterialTheme.colorScheme.surface) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "Close search") }
            TextField(
                value = query,
                onValueChange = onQuery,
                modifier = Modifier.weight(1f).focusRequester(focus),
                placeholder = { Text("Find in document") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide(); onSearch() }),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                ),
            )
            if (count > 0) Text("${index + 1}/$count", style = MaterialTheme.typography.labelMedium)
            IconButton(onClick = onPrev, enabled = count > 0) { Icon(Icons.Outlined.KeyboardArrowUp, "Previous") }
            IconButton(onClick = onNext, enabled = count > 0) { Icon(Icons.Outlined.KeyboardArrowDown, "Next") }
        }
    }
}

internal fun print(ctx: Context, name: String, file: File) {
    val pm = ctx.getSystemService(Context.PRINT_SERVICE) as PrintManager
    pm.print(name, object : PrintDocumentAdapter() {
        override fun onLayout(
            old: PrintAttributes?, new: PrintAttributes?, cancel: CancellationSignal?,
            cb: LayoutResultCallback, extras: Bundle?,
        ) {
            if (cancel?.isCanceled == true) { cb.onLayoutCancelled(); return }
            cb.onLayoutFinished(
                PrintDocumentInfo.Builder(name).setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build(),
                true,
            )
        }

        override fun onWrite(
            pages: Array<out PageRange>?, dest: ParcelFileDescriptor, cancel: CancellationSignal?,
            cb: WriteResultCallback,
        ) {
            runCatching {
                file.inputStream().use { i -> FileOutputStream(dest.fileDescriptor).use { i.copyTo(it) } }
            }.onSuccess { cb.onWriteFinished(arrayOf(PageRange.ALL_PAGES)) }
                .onFailure { cb.onWriteFailed(it.message) }
        }
    }, null)
}

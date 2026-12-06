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
import androidx.compose.material.icons.outlined.CropSquare
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Gesture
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
import androidx.compose.material3.SnackbarHostState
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
    ToolInfo(Tool.Text, "Text", Icons.Outlined.TextFields),
    ToolInfo(Tool.Box, "Box", Icons.Outlined.CropSquare),
    ToolInfo(Tool.Whiteout, "Cover", Icons.Filled.Rectangle),
    ToolInfo(Tool.Sign, "Sign", Icons.Outlined.Gesture),
    ToolInfo(Tool.Eraser, "Erase", Icons.Outlined.DeleteSweep),
)

val INK_COLORS = listOf(0xFF1B1B1B, 0xFF1F4FD1, 0xFFC62828, 0xFF2E7D32, 0xFF6A1B9A).map { it.toInt() }
val HL_COLORS = listOf(0xFFFFE14D, 0xFF8BE36B, 0xFFFF8FB8, 0xFF6EC8FF, 0xFFFFB061).map { it.toInt() }
private val WIDTHS = mapOf(
    Tool.Pen to listOf(0.8f, 1.6f, 3f),
    Tool.Highlight to listOf(8f, 13f, 20f),
    Tool.Box to listOf(0.8f, 1.6f, 3f),
)

private data class TextEdit(val pageKey: Long, val at: Pt, val existing: TextNote?)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Viewer(vm: EditorVM) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(vm.message) { vm.message?.let { snack.showSnackbar(it); vm.message = null } }

    var tool by remember { mutableStateOf(Tool.Hand) }
    val styles = remember {
        mutableStateMapOf(
            Tool.Pen to ToolStyle(INK_COLORS[1], 1.6f),
            Tool.Highlight to ToolStyle(HL_COLORS[0], 13f),
            Tool.Text to ToolStyle(INK_COLORS[0], 14f),
            Tool.Box to ToolStyle(INK_COLORS[2], 1.6f),
            Tool.Sign to ToolStyle(INK_COLORS[0], 1.4f),
        )
    }
    var zoom by remember { mutableFloatStateOf(1f) }
    val listState = rememberLazyListState()
    val hScroll = rememberScrollState()
    var selected by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    var textEdit by remember { mutableStateOf<TextEdit?>(null) }
    var signPad by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var hitIndex by remember { mutableIntStateOf(0) }
    var confirmClose by remember { mutableStateOf(false) }

    val currentPage by remember { derivedStateOf { listState.firstVisibleItemIndex } }
    val hitsByPage = remember(vm.hits) { vm.hits.groupBy({ it.pageKey }, { it.rects }) }

    // ----- launchers -----
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        uri?.let { vm.saveAs(it) }
    }
    val insertPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { vm.insertPdf(it, currentPage + 1) }
    }
    val insertImages = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { uris ->
        if (uris.isNotEmpty()) vm.insertImages(uris, currentPage + 1)
    }
    val doSave = { vm.save { saveAs.launch(vm.name) } }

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
                                (if (vm.dirty) "Edited · " else "") + "${vm.pages.size} page${if (vm.pages.size == 1) "" else "s"}",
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
                                MenuRow("Save as…", Icons.Outlined.SaveAs) { menu = false; saveAs.launch(vm.name) }
                                MenuRow("Share", Icons.Outlined.Share) { menu = false; vm.share { ctx.startActivity(it) } }
                                MenuRow("Print", Icons.Outlined.Print) { menu = false; vm.exportForPrint { print(ctx, vm.name, it) } }
                                HorizontalDivider()
                                MenuRow("Organize pages", Icons.Outlined.GridView) { menu = false; vm.organizing = true }
                                MenuRow("Insert PDF after this page", Icons.Outlined.PictureAsPdf) {
                                    menu = false; insertPdf.launch(arrayOf("application/pdf"))
                                }
                                MenuRow("Insert images after this page", Icons.Outlined.Image) {
                                    menu = false
                                    insertImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                }
                                MenuRow("Add blank page", Icons.AutoMirrored.Outlined.NoteAdd) { menu = false; vm.insertBlank(currentPage + 1) }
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
                        isText = selAnnot is TextNote,
                        onEdit = {
                            val t = selAnnot as TextNote
                            textEdit = TextEdit(sel.first, t.at, t)
                        },
                        onDelete = { vm.removeAnnots(sel.first, setOf(sel.second)); selected = null },
                        onDone = { selected = null },
                    )
                    tool in WIDTHS || tool == Tool.Text -> StyleBar(
                        tool = tool,
                        style = styles.getValue(tool),
                        onStyle = { styles[tool] = it },
                    )
                    tool == Tool.Sign -> Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (vm.signature == null) "No signature yet" else "Tap the page to place your signature",
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = { signPad = true }) {
                            Text(if (vm.signature == null) "Draw signature" else "Redraw")
                        }
                    }
                    tool == Tool.Whiteout -> Hint("Drag over anything to cover it with white. Add text on top to replace it.")
                    tool == Tool.Eraser -> Hint("Drag across marks to remove them.")
                    tool == Tool.Select -> Hint("Tap a mark to select it, drag to move it.")
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ToolBar(tool) { t -> tool = t; selected = null }
            }
        },
    ) { padding ->
        BoxWithConstraints(
            Modifier.padding(padding).fillMaxSize().background(deskColor())
                .pointerInput(Unit) {
                    // Pinch to zoom. Runs before the list so two fingers never scroll or draw.
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        do {
                            val ev = awaitPointerEvent(PointerEventPass.Initial)
                            if (ev.changes.count { it.pressed } >= 2) {
                                val z = ev.calculateZoom()
                                if (z != 1f) {
                                    val c = ev.calculateCentroid()
                                    val nz = (zoom * z).coerceIn(1f, 5f)
                                    val ratio = nz / zoom
                                    zoom = nz
                                    scope.launch {
                                        withFrameNanos { }
                                        hScroll.scrollTo(((hScroll.value + c.x) * ratio - c.x).toInt())
                                        listState.scrollBy((listState.firstVisibleItemScrollOffset + c.y) * (ratio - 1))
                                    }
                                }
                                ev.changes.forEach { it.consume() }
                            }
                        } while (ev.changes.any { it.pressed })
                    }
                }
                .pointerInput(tool) {
                    if (tool == Tool.Hand) detectTapGestures(onDoubleTap = { o ->
                        val nz = if (zoom > 1.2f) 1f else 2.5f
                        val ratio = nz / zoom
                        zoom = nz
                        scope.launch {
                            withFrameNanos { }
                            hScroll.scrollTo(((hScroll.value + o.x) * ratio - o.x).toInt())
                            listState.scrollBy((listState.firstVisibleItemScrollOffset + o.y) * (ratio - 1))
                        }
                    })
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
                        PageView(
                            page = p,
                            source = vm.sources[p.sourceId],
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
                            onTap = { pt, existing ->
                                when (tool) {
                                    Tool.Text -> textEdit = TextEdit(p.key, existing?.let { (it as TextNote).at } ?: pt, existing as? TextNote)
                                    Tool.Sign -> {
                                        val sig = vm.signature
                                        if (sig == null) signPad = true
                                        else vm.addAnnot(p.key, placeSignature(sig, pt, p, styles.getValue(Tool.Sign)))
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

    textEdit?.let { te ->
        TextDialog(
            initial = te.existing,
            defaultColor = styles.getValue(Tool.Text).color,
            defaultSize = styles.getValue(Tool.Text).width,
            onDismiss = { textEdit = null },
            onDone = { text, size, color ->
                textEdit = null
                styles[Tool.Text] = ToolStyle(color, size)
                val ex = te.existing
                when {
                    ex != null && text.isBlank() -> { vm.removeAnnots(te.pageKey, setOf(ex.id)); selected = null }
                    ex != null -> vm.replaceAnnot(te.pageKey, ex.copy(text = text, size = size, color = color))
                    text.isNotBlank() -> vm.addAnnot(
                        te.pageKey,
                        TextNote(Ids.next(), te.at, text, size, color, vm.pages.firstOrNull { it.key == te.pageKey }?.rot ?: 0),
                    )
                }
            },
        )
    }

    if (signPad) {
        SignatureDialog(
            onDismiss = { signPad = false },
            onDone = { vm.saveSignature(it); signPad = false; tool = Tool.Sign },
        )
    }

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
private fun placeSignature(sig: EditorVM.Signature, at: Pt, page: PageRef, style: ToolStyle): Ink {
    val shownW = if (page.rot % 180 == 0) page.w else page.h
    val sw = shownW * 0.32f
    val sh = sw * sig.aspect
    val probe = TextNote(0, at, "", 0f, 0, page.rot)
    return Ink(
        Ids.next(),
        sig.strokes.map { s ->
            s.map {
                val (dx, dy) = probe.turn((it.x - 0.5f) * sw, (it.y - 0.5f) * sh)
                Pt(at.x + dx / page.w, at.y + dy / page.h)
            }
        },
        style.color,
        style.width,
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
    val colors = if (tool == Tool.Highlight) HL_COLORS else INK_COLORS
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

private fun print(ctx: Context, name: String, file: File) {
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

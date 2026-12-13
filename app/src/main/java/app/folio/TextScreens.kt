package app.folio

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The design's bottom bar: plain text actions on the left, one lime action on the right. */
@Composable
fun ActionBar(main: String?, onMain: () -> Unit, mainEnabled: Boolean = true, left: @Composable RowScope.() -> Unit) {
    Column {
        HorizontalDivider(color = Line)
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            left()
            Spacer(Modifier.weight(1f))
            if (main != null) LimeButton(main, Modifier.padding(end = 8.dp), enabled = mainEnabled, onClick = onMain)
        }
    }
}

@Composable
fun BarAction(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        text, Modifier.clip(RoundedCornerShape(12.dp)).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        color = if (enabled) Palette.Heading else Palette.Subtle, fontSize = 16.sp,
    )
}

/** Asks before leaving a file with unsaved changes. */
@Composable
private fun LeaveDialog(name: String, onSave: () -> Unit, onDiscard: () -> Unit, onStay: () -> Unit) = AlertDialog(
    onDismissRequest = onStay,
    title = { Text("Save changes?") },
    text = { Text("$name has changes that aren't saved.") },
    confirmButton = { TextButton(onClick = onSave) { Text("Save") } },
    dismissButton = { Row { TextButton(onClick = onDiscard) { Text("Don't save") }; TextButton(onClick = onStay) { Text("Cancel") } } },
)

/** Text, code and Markdown files: the code editor design, with Preview and Edit for Markdown. */
@Composable
fun TextScreen(vm: EditorVM, doc: TextDoc) {
    val ctx = LocalContext.current
    val md = doc.kind == FileKind.Markdown
    val code = doc.kind == FileKind.Code
    var preview by rememberSaveable(doc) { mutableStateOf(md && doc.value.text.isNotBlank()) }
    var finding by remember { mutableStateOf(false) }
    var replacing by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    var current by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val matches = remember(doc.value.text, query, finding) { if (finding) findAll(doc.value.text, query) else emptyList() }
    if (current >= matches.size) current = 0
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    fun leave() { if (doc.dirty) leaving = true else vm.closeText() }
    fun go(i: Int) {
        if (matches.isEmpty()) return
        current = (i + matches.size) % matches.size
        val r = matches[current]
        doc.change(doc.value.copy(selection = TextRange(r.first, r.last + 1)))
    }
    BackHandler { if (finding) finding = false else leave() }

    Column(Modifier.fillMaxSize().background(Palette.Background).windowInsetsPadding(WindowInsets.safeDrawing)) {
        TopBar(doc.name, ::leave, chip = doc.kind.badge, small = true) {
            if (!preview && !doc.readOnly) {
                IconButton(onClick = doc::undo, enabled = doc.history.canUndo) { Icon(Icons.AutoMirrored.Outlined.Undo, "Undo", tint = if (doc.history.canUndo) Palette.Heading else Palette.Subtle) }
                IconButton(onClick = doc::redo, enabled = doc.history.canRedo) { Icon(Icons.AutoMirrored.Outlined.Redo, "Redo", tint = if (doc.history.canRedo) Palette.Heading else Palette.Subtle) }
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "More", tint = Palette.Heading) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Find") }, { menu = false; preview = false; finding = true; replacing = false })
                    if (!doc.readOnly) DropdownMenuItem({ Text("Find and replace") }, { menu = false; preview = false; finding = true; replacing = true })
                    if (doc.uri == null) DropdownMenuItem({ Text("Rename") }, { menu = false; renaming = true })
                    DropdownMenuItem({ Text("Save as PDF") }, { menu = false; vm.textToPdf() })
                    doc.uri?.let { u ->
                        DropdownMenuItem({ Text("Share") }, { menu = false; sendFile(ctx, u, doc.name, openWith = false) })
                        DropdownMenuItem({ Text("Open with") }, { menu = false; sendFile(ctx, u, doc.name, openWith = true) })
                    }
                }
            }
        }
        if (md) Row(Modifier.padding(12.dp).fillMaxWidth().clip(Shape16).background(Palette.Card).padding(4.dp)) {
            listOf("Preview" to true, "Edit" to false).forEach { (label, p) ->
                Text(
                    label,
                    Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(if (preview == p) Color(0xFF2E3442) else Color.Transparent)
                        .clickable(role = Role.Tab) { preview = p; if (p) finding = false }.padding(vertical = 10.dp),
                    color = if (preview == p) Palette.Heading else Palette.Subtle, textAlign = TextAlign.Center, fontSize = 16.sp,
                )
            }
        }
        if (finding && !preview) FindPanel(
            query, { query = it; current = 0 }, if (replacing && !doc.readOnly) replacement else null, { replacement = it },
            matches.size, current, { go(current - 1) }, { go(current + 1) },
            onReplaceAll = {
                val n = matches.size
                doc.replaceAll(doc.value.text.replace(query, replacement, ignoreCase = true))
                vm.say(if (n == 1) "Replaced 1 match" else "Replaced $n matches")
            },
            onClose = { finding = false },
        )
        Box(Modifier.weight(1f)) {
            if (preview) MarkdownView(remember(doc.value.text) { Markdown.parse(doc.value.text) })
            else CodeEditor(
                doc, code = code || doc.kind == FileKind.Text && doc.language != Language.Plain, matches, current,
                scrollTo = matches.getOrNull(current)?.first, focus = focus, modifier = Modifier.fillMaxSize(),
            )
        }
        if (preview) ActionBar(main = "Save as PDF", onMain = vm::textToPdf) {
            BarAction("Edit") { preview = false }
            if (doc.dirty) BarAction("Save") { vm.saveText() }
        } else Column {
            HorizontalDivider(color = Line)
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (doc.kind == FileKind.OldWord) "Text only • Read-only" else
                        "${doc.value.position()} • ${doc.format.label} • ${doc.language.label}" + if (doc.readOnly) " • Read-only" else "",
                    color = Palette.Subtle, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1,
                )
                if (!doc.readOnly) LimeButton("Save", enabled = doc.dirty) { vm.saveText() }
            }
            if (keyboard && (code || md) && !doc.readOnly) KeyRow { open, close -> doc.change(doc.value.insert(open, close)) }
        }
    }
    if (leaving) LeaveDialog(doc.name, { leaving = false; vm.saveText(close = true) }, { leaving = false; vm.closeText() }, { leaving = false })
    if (renaming) RenameDialog("Rename", doc.name, { renaming = false }) { n ->
        renaming = false
        val ext = doc.name.substringAfterLast('.', "")
        doc.name = if (ext.isNotEmpty() && !n.contains('.')) "$n.$ext" else n
    }
}

/** A CSV file as the design's spreadsheet grid: cell name and an edit line on top, column letters and row numbers. */
@Composable
fun CsvScreen(vm: EditorVM, g: GridDoc) {
    val ctx = LocalContext.current
    var sel by remember { mutableStateOf(0 to 0) }
    var leaving by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var sorting by remember { mutableStateOf(false) }
    var finding by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var current by remember { mutableIntStateOf(0) }
    val hits = remember(g.rows, query, finding) {
        if (!finding || query.isEmpty()) emptyList()
        else g.rows.flatMapIndexed { r, row -> row.mapIndexedNotNull { c, v -> if (v.contains(query, true)) r to c else null } }
    }
    fun leave() { if (g.dirty) leaving = true else vm.closeText() }
    fun go(i: Int) { if (hits.isNotEmpty()) { current = (i + hits.size) % hits.size; sel = hits[current] } }
    BackHandler { if (finding) finding = false else leave() }

    Column(Modifier.fillMaxSize().background(Palette.Background).windowInsetsPadding(WindowInsets.safeDrawing)) {
        TopBar(g.name, ::leave, chip = FileKind.Csv.badge, small = true) {
            IconButton(onClick = g::undo, enabled = g.canUndo) { Icon(Icons.AutoMirrored.Outlined.Undo, "Undo", tint = if (g.canUndo) Palette.Heading else Palette.Subtle) }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "More", tint = Palette.Heading) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Redo") }, { menu = false; g.redo() }, enabled = g.canRedo)
                    DropdownMenuItem({ Text("Add row below") }, { menu = false; g.insertRow(sel.first + 1); sel = sel.first + 1 to sel.second })
                    DropdownMenuItem({ Text("Add column right") }, { menu = false; g.insertColumn(sel.second + 1); sel = sel.first to sel.second + 1 })
                    DropdownMenuItem({ Text("Delete row ${sel.first + 1}") }, { menu = false; g.deleteRow(sel.first) }, enabled = g.rows.size > 1)
                    DropdownMenuItem({ Text("Delete column ${Csv.column(sel.second)}") }, { menu = false; g.deleteColumn(sel.second) }, enabled = g.columns > 1)
                    g.uri?.let { u ->
                        DropdownMenuItem({ Text("Share") }, { menu = false; sendFile(ctx, u, g.name, openWith = false) })
                        DropdownMenuItem({ Text("Open with") }, { menu = false; sendFile(ctx, u, g.name, openWith = true) })
                    }
                }
            }
        }
        if (finding) FindPanel(query, { query = it; current = 0 }, null, {}, hits.size, current, { go(current - 1) }, { go(current + 1) }, null) { finding = false }
        else CellBar(g, sel)
        CsvGrid(g, sel, { sel = it }, hits.toSet(), Modifier.weight(1f))
        ActionBar("Save", { vm.saveText() }, mainEnabled = g.dirty) {
            BarAction("Find") { finding = true }
            BarAction("Sort") { sorting = true }
            BarAction("Export") { vm.textToPdf() }
        }
    }
    if (sorting) AlertDialog(
        onDismissRequest = { sorting = false },
        title = { Text("Sort by column ${Csv.column(sel.second)}") },
        text = { Text(if (g.hasHeader) "The first row stays on top." else "Every row is sorted, the first one too.") },
        confirmButton = { TextButton(onClick = { sorting = false; g.sort(sel.second, true, g.hasHeader) }) { Text("A to Z, 1 to 9") } },
        dismissButton = { TextButton(onClick = { sorting = false; g.sort(sel.second, false, g.hasHeader) }) { Text("Z to A, 9 to 1") } },
    )
    if (leaving) LeaveDialog(g.name, { leaving = false; vm.saveText(close = true) }, { leaving = false; vm.closeText() }, { leaving = false })
}

/** The name of the selected cell and a line to edit it, like a spreadsheet's formula bar. */
@Composable
private fun CellBar(g: GridDoc, sel: Pair<Int, Int>) {
    val (r, c) = sel
    var draft by remember(r, c, g.cell(r, c)) { mutableStateOf(g.cell(r, c)) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("${Csv.column(c)}${r + 1}", color = Palette.Heading, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, modifier = Modifier.width(56.dp))
        androidx.compose.foundation.text.BasicTextField(
            draft, { draft = it; g.set(r, c, it) },
            Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(Palette.Card).border(1.dp, Line, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
            textStyle = Mono.copy(fontSize = 15.sp), singleLine = true,
            cursorBrush = androidx.compose.ui.graphics.SolidColor(Palette.Lime),
        )
    }
}

/** A file kind MockOpen can't show yet: what it is, and Open with. */
@Composable
fun UnsupportedScreen(vm: EditorVM, u: EditorVM.Unsupported) {
    val ctx = LocalContext.current
    BackHandler { vm.closeText() }
    val (title, body) = when (u.kind) {
        FileKind.OldWord -> "This is an older Word file" to "MockOpen can show its text only. Layout and pictures may be missing."
        FileKind.Word -> "MockOpen opens .docx files" to "This kind of document (.${u.name.substringAfterLast('.', "")}) isn't supported yet. Another app on your phone may open it."
        FileKind.Sheet -> "Spreadsheets come soon" to "MockOpen can show CSV files, but not Excel ones yet. Until it can, open this one in another app."
        FileKind.Slides -> "Slides come soon" to "MockOpen can't show PowerPoint files yet. Until it can, open this one in another app."
        FileKind.Image -> "This is a picture" to "To make it a PDF, use Images to PDF on Home."
        else -> "MockOpen can't open this file" to "It isn't a PDF, a text, code or Markdown file, or a CSV. Another app on your phone may open it."
    }
    Column(Modifier.fillMaxSize().background(Palette.Background).windowInsetsPadding(WindowInsets.safeDrawing)) {
        TopBar(u.name, vm::closeText, chip = u.kind.badge, small = true)
        Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Image(painterResource(if (u.kind == FileKind.OldWord) R.drawable.art_doc_old_format else R.drawable.art_doc_unknown), null, Modifier.size(150.dp))
            Spacer(Modifier.height(24.dp))
            Text(title, color = Palette.Heading, fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(body, color = Palette.Subtle, fontSize = 16.sp, textAlign = TextAlign.Center)
        }
        Column(Modifier.padding(16.dp)) {
            if (u.kind == FileKind.OldWord) {
                LimeButton("Show text", Modifier.fillMaxWidth()) { vm.showOldText(u) }
                Spacer(Modifier.height(10.dp))
                OutlineButton("Open with", Modifier.fillMaxWidth()) { sendFile(ctx, u.uri, u.name, openWith = true) }
            } else {
                LimeButton("Open with", Modifier.fillMaxWidth()) { sendFile(ctx, u.uri, u.name, openWith = true) }
                Spacer(Modifier.height(10.dp))
                OutlineButton("Share", Modifier.fillMaxWidth()) { sendFile(ctx, u.uri, u.name, openWith = false) }
            }
        }
    }
}

/** After "Save as PDF" from a text or CSV file: where it went, and Open or Share. */
@Composable
fun MadePdfDialog(vm: EditorVM, e: CopyFolder.Entry) {
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = { vm.madePdf = null },
        title = { Text("Made ${e.name}") },
        text = { Text("It's in ${e.location}.") },
        confirmButton = { TextButton(onClick = { vm.madePdf = null; vm.openFile(e) }) { Text("Open") } },
        dismissButton = {
            Row {
                TextButton(onClick = { vm.madePdf = null; sendFile(ctx, e.uri, e.name, openWith = false) }) { Text("Share") }
                TextButton(onClick = { vm.madePdf = null }) { Text("Done") }
            }
        },
    )
}

/** The cells, with sticky row numbers; columns sized to their contents (within limits) and scrolled together. */
@Composable
private fun CsvGrid(g: GridDoc, sel: Pair<Int, Int>, onSelect: (Pair<Int, Int>) -> Unit, hits: Set<Pair<Int, Int>>, modifier: Modifier) {
    val h = androidx.compose.foundation.rememberScrollState()
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    val cols = g.columns
    val widths = remember(g.rows, cols) {
        (0 until cols).map { c -> val chars = g.rows.take(300).maxOfOrNull { it.getOrElse(c) { "" }.length } ?: 0; (chars * 9 + 28).coerceIn(72, 240).dp }
    }
    val header = g.hasHeader
    androidx.compose.runtime.LaunchedEffect(sel) {
        val visible = list.layoutInfo.visibleItemsInfo
        if (visible.none { it.index == sel.first + 1 }) list.animateScrollToItem((sel.first - 3).coerceAtLeast(0))
    }
    val grid = Color(0xFF2E323C)
    androidx.compose.foundation.lazy.LazyColumn(modifier.fillMaxWidth(), state = list) {
        item {
            Row(Modifier.background(Color(0xFF1B1E25))) {
                Box(Modifier.width(48.dp).height(40.dp).border(0.5.dp, grid))
                Row(Modifier.horizontalScrollShared(h)) {
                    for (c in 0 until cols) Box(
                        Modifier.width(widths[c]).height(40.dp).background(if (c == sel.second) Color(0xFF3A3F2A) else Color.Transparent).border(0.5.dp, grid),
                        contentAlignment = Alignment.Center,
                    ) { Text(Csv.column(c), color = if (c == sel.second) Palette.Lime else Palette.Subtle, fontSize = 14.sp) }
                }
            }
        }
        items(g.rows.size) { r ->
            val row = g.rows[r]
            Row {
                Box(
                    Modifier.width(48.dp).height(44.dp).background(if (r == sel.first) Color(0xFF3A3F2A) else Color(0xFF1B1E25)).border(0.5.dp, grid),
                    contentAlignment = Alignment.Center,
                ) { Text("${r + 1}", color = if (r == sel.first) Palette.Lime else Palette.Subtle, fontSize = 13.sp) }
                Row(Modifier.horizontalScrollShared(h)) {
                    for (c in 0 until cols) {
                        val v = row.getOrElse(c) { "" }
                        val chosen = r == sel.first && c == sel.second
                        val num = !(header && r == 0) && Csv.number(v) != null
                        Box(
                            Modifier.width(widths[c]).height(44.dp)
                                .background(if ((r to c) in hits) Color(0x55E8A33D) else Color.Transparent)
                                .border(if (chosen) 2.dp else 0.5.dp, if (chosen) Palette.Lime else grid)
                                .clickable(onClickLabel = "Cell ${Csv.column(c)}${r + 1}") { onSelect(r to c) }
                                .padding(horizontal = 10.dp),
                            contentAlignment = if (num) Alignment.CenterEnd else Alignment.CenterStart,
                        ) {
                            Text(
                                v, color = Palette.Heading, fontSize = 15.sp, maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                fontWeight = if (header && r == 0) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Every row scrolls sideways with the same state, so the columns stay lined up. */
private fun Modifier.horizontalScrollShared(state: androidx.compose.foundation.ScrollState) = this.then(Modifier.horizontalScroll(state))

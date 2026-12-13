package app.folio

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private fun rgb(s: String?): Color? = s?.toLongOrNull(16)?.let { Color(0xFF000000 or it) }

/** A text colour readable on the dark grid: dark document colours are left out. */
private fun readable(c: Color?): Color? = c?.takeIf { 0.299f * it.red + 0.587f * it.green + 0.114f * it.blue > 0.45f }

@Composable
fun SheetScreen(vm: EditorVM, d: SheetDoc) {
    val ctx = LocalContext.current
    val focus = LocalFocusManager.current
    // One state object each for the whole screen: grid cells keep the click handler from when they were
    // last drawn, so a new object per selection would leave them reading an old draft.
    var sel by remember { mutableStateOf(0 to 0) }
    var menu by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var sorting by remember { mutableStateOf(false) }
    var finding by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var current by remember { mutableIntStateOf(0) }
    val hits = remember(d.version, query, finding) { if (finding) d.search(query) else emptyList() }
    if (current >= hits.size) current = 0
    val sheetHits = remember(hits, d.current) { hits.filter { it.sheet == d.current }.map { it.r to it.c }.toSet() }
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    var draft by remember { mutableStateOf(d.raw(0, 0)) }
    var draftFor by remember { mutableStateOf(Triple(sel, d.current, d.version)) }
    val now = Triple(sel, d.current, d.version)
    if (draftFor != now) { draftFor = now; draft = d.raw(sel.first, sel.second) }
    var editingCell by remember { mutableStateOf(false) }

    fun commit(): Boolean {
        if (draft == d.raw(sel.first, sel.second)) return true
        val err = d.set(sel.first, sel.second, draft)
        if (err != null) { vm.say(err); return false }
        return true
    }
    fun pick(p: Pair<Int, Int>) { if (editingCell && !commit()) return; sel = p }
    fun leave() { if (editingCell) commit(); if (d.dirty) leaving = true else vm.closeText() }
    fun go(i: Int) {
        if (hits.isEmpty()) return
        current = (i + hits.size) % hits.size
        val h = hits[current]
        d.current = h.sheet; sel = h.r to h.c
    }
    vm.beforeSave = { if (editingCell) commit() }
    var saveAs by remember { mutableStateOf(false) }
    SaveAsHost(vm, saveAs) { saveAs = false }
    BackHandler { if (finding) finding = false else if (editingCell) { commit(); focus.clearFocus() } else leave() }

    val s = d.sheet
    val widths = remember(d.current, d.version) {
        (0 until maxOf(s.cols, 1) + 3).map { c ->
            val w = s.widths[c]
            when {
                w == 0f -> 0.dp
                w != null -> (w * 8f).coerceIn(40f, 320f).dp
                else -> {
                    // No saved width: wide enough for what's in the column, as a phone has no room to spill text over.
                    val chars = (0 until minOf(s.rows, 300)).maxOfOrNull { r -> d.shown(r, c).length } ?: 0
                    (chars * 11 + 32).coerceIn(88, 240).dp
                }
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Palette.Background).windowInsetsPadding(WindowInsets.safeDrawing)) {
        TopBar(d.name, ::leave, chip = FileKind.Sheet.badge, small = true) {
            IconButton(onClick = { if (editingCell) commit(); d.undo() }, enabled = d.canUndo) { Icon(Icons.AutoMirrored.Outlined.Undo, "Undo", tint = if (d.canUndo) Palette.Heading else Palette.Subtle) }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "More", tint = Palette.Heading) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Redo") }, { menu = false; d.redo() }, enabled = d.canRedo)
                    DropdownMenuItem({ Text("Clear cell ${Addr.name(sel.first, sel.second)}") }, { menu = false; d.set(sel.first, sel.second, "") })
                    HorizontalDivider()
                    val row = sel.first + 1; val col = Csv.column(sel.second)
                    fun shape(rows: Boolean, at: Int, n: Int, after: Pair<Int, Int> = sel) {
                        menu = false
                        if (editingCell && !commit()) return
                        val why = d.shape(rows, at, n)
                        if (why != null) vm.say(why) else sel = after
                    }
                    DropdownMenuItem({ Text("Insert row above $row") }, { shape(true, sel.first, 1, sel.first to sel.second) })
                    DropdownMenuItem({ Text("Insert row below $row") }, { shape(true, sel.first + 1, 1, sel.first + 1 to sel.second) })
                    DropdownMenuItem({ Text("Delete row $row") }, { shape(true, sel.first, -1) })
                    DropdownMenuItem({ Text("Insert column left of $col") }, { shape(false, sel.second, 1, sel.first to sel.second) })
                    DropdownMenuItem({ Text("Insert column right of $col") }, { shape(false, sel.second + 1, 1, sel.first to sel.second + 1) })
                    DropdownMenuItem({ Text("Delete column $col") }, { shape(false, sel.second, -1) })
                    HorizontalDivider()
                    d.uri?.let { u ->
                        DropdownMenuItem({ Text("Share") }, { menu = false; sendFile(ctx, u, d.name, openWith = false) })
                        DropdownMenuItem({ Text("Open with") }, { menu = false; sendFile(ctx, u, d.name, openWith = true) })
                    }
                }
            }
        }
        if (finding) FindPanel(query, { query = it; current = 0 }, null, {}, hits.size, current, { go(current - 1) }, { go(current + 1) }, null) { finding = false }
        else Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(Addr.name(sel.first, sel.second), color = Palette.Heading, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, modifier = Modifier.width(56.dp))
            Text("fx", color = Palette.Subtle, fontStyle = FontStyle.Italic, fontSize = 16.sp, modifier = Modifier.padding(end = 10.dp))
            BasicTextField(
                draft, { draft = it },
                Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(Palette.Card).border(1.dp, if (editingCell) Palette.Lime else Line, RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp).onFocusChanged { editingCell = it.isFocused },
                textStyle = Mono.copy(fontSize = 15.sp), singleLine = true, cursorBrush = SolidColor(Palette.Lime),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (commit()) { sel = (sel.first + 1) to sel.second } }),
            )
        }
        SheetGrid(
            s.rows, s.cols, { widths.getOrElse(it) { 88.dp } },
            { r, c ->
                val cell = s.cells[Addr.key(r, c)]
                if (cell == null) CellLook("") else {
                    val st = d.style(cell.style)
                    val v = d.value(d.current, Addr.key(r, c))
                    CellLook(
                        d.shown(r, c), right = st.align == "right" || (st.align == null && v is CellValue.Num), bold = st.bold, italic = st.italic,
                        fill = rgb(st.fill)?.takeIf { st.fill != "FFFFFF" }, color = if (st.fill != null && st.fill != "FFFFFF") rgb(st.color) else readable(rgb(st.color)),
                        center = st.align == "center" || (st.align == null && (v is CellValue.Bool || v is CellValue.Err)),
                    )
                }
            },
            sel, ::pick, sheetHits, Modifier.weight(1f), d.version to d.current,
        )
        run {
            HorizontalDivider(color = Line)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                d.book.sheets.forEachIndexed { i, sh ->
                    if (sh.hidden) return@forEachIndexed
                    val on = i == d.current
                    Text(
                        sh.name,
                        Modifier.clip(RoundedCornerShape(10.dp)).background(if (on) Color(0xFF2E3442) else Color.Transparent)
                            .clickable(role = Role.Tab) { if (editingCell && !commit()) return@clickable; d.current = i; sel = 0 to 0 }.padding(horizontal = 14.dp, vertical = 8.dp),
                        color = if (on) Palette.Heading else Palette.Subtle, fontSize = 15.sp,
                    )
                }
                Text(
                    "+",
                    Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = "Add a sheet") { if (editingCell && !commit()) return@clickable; d.addSheet(); sel = 0 to 0 }
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    color = Palette.Subtle, fontSize = 20.sp,
                )
            }
        }
        if (!keyboard) ActionBar("Save", { vm.saveText() }, mainEnabled = d.dirty || d.uri == null) {
            BarAction("Find") { finding = true }
            BarAction("Sort") { sorting = true }
            BarAction("Save as") { if (editingCell) commit(); saveAs = true }
        }
    }
    if (sorting) AlertDialog(
        onDismissRequest = { sorting = false },
        title = { Text("Sort by column ${Csv.column(sel.second)}") },
        text = { Text(if (d.hasHeader) "The first row stays on top." else "Every row is sorted, the first one too.") },
        confirmButton = { TextButton(onClick = { sorting = false; vm.say(d.sort(sel.second, true, d.hasHeader)) }) { Text("A to Z, 1 to 9") } },
        dismissButton = { TextButton(onClick = { sorting = false; vm.say(d.sort(sel.second, false, d.hasHeader)) }) { Text("Z to A, 9 to 1") } },
    )
    if (leaving) AlertDialog(
        onDismissRequest = { leaving = false },
        title = { Text("Save changes?") },
        text = { Text("${d.name} has changes that aren't saved.") },
        confirmButton = { TextButton(onClick = { leaving = false; vm.saveText(close = true) }) { Text("Save") } },
        dismissButton = { Row { TextButton(onClick = { leaving = false; vm.closeText() }) { Text("Don't save") }; TextButton(onClick = { leaving = false }) { Text("Cancel") } } },
    )
}

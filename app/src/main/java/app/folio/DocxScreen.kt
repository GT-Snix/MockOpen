package app.folio

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatAlignLeft
import androidx.compose.material.icons.automirrored.outlined.FormatAlignRight
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.FormatAlignCenter
import androidx.compose.material.icons.outlined.FormatBold
import androidx.compose.material.icons.outlined.FormatItalic
import androidx.compose.material.icons.outlined.FormatListNumbered
import androidx.compose.material.icons.outlined.FormatUnderlined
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Points of the document to sp on screen: a little bigger than print, so 11 pt reads as 14 sp. */
private const val SCALE = 1.25f
private val DocInk = Color(0xFF1F2328)
private val PageGrey = Color(0xFFD0D4DA)
private val HitColor = Color(0x66FFC83D)

private fun hex(s: String?): Color? = s?.takeIf { it.length == 6 }?.toLongOrNull(16)?.let { Color(0xFF000000 or it) }
private fun highlight(s: String?): Color? = when (s) {
    "yellow" -> Color(0xFFFFF176); "green" -> Color(0xFFA5D6A7); "cyan" -> Color(0xFF80DEEA); "magenta" -> Color(0xFFF48FB1)
    "blue" -> Color(0xFF90CAF9); "red" -> Color(0xFFEF9A9A); "lightGray" -> Color(0xFFE0E0E0); "darkGray" -> Color(0xFFBDBDBD)
    null, "none" -> null; else -> Color(0xFFFFF59D)
}

/** The look of characters [from]..[to] of [p], as a span. */
private fun span(d: DocxDoc, f: RunFormat, look: DocStyles.Look): SpanStyle = SpanStyle(
    fontWeight = if (f.b ?: look.b) FontWeight.Bold else FontWeight.Normal,
    fontStyle = if (f.i ?: look.i) FontStyle.Italic else FontStyle.Normal,
    textDecoration = when {
        f.link >= 0 || (f.u == true && f.strike == true) -> if (f.strike == true) TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough)) else TextDecoration.Underline
        f.u == true -> TextDecoration.Underline
        f.strike == true -> TextDecoration.LineThrough
        else -> null
    },
    fontSize = ((f.size ?: look.size) / 2f * SCALE).sp,
    color = if (f.link >= 0) Color(0xFF3B5BDB) else hex(f.color) ?: hex(look.color) ?: DocInk,
    background = highlight(f.highlight) ?: Color.Unspecified,
)

/**
 * Paragraph [p] as styled text. [edit] keeps one character per character (for the text field, with the
 * invisible first one); otherwise pictures become inline content named "obj<n>".
 */
private fun paraText(d: DocxDoc, p: Para, edit: Boolean, hits: List<IntRange>, current: IntRange?): AnnotatedString = buildAnnotatedString {
    val look = d.styles.look(p.style.styleId)
    if (edit) append(DocxDoc.START)
    val shift = if (edit) 1 else 0
    var i = 0
    while (i < p.text.length) {
        val f = d.formats[p.fmt[i]]
        if (f.obj >= 0 && p.text[i] == Marks.OBJECT && !edit) {
            appendInlineContent("obj${f.obj}", "▣"); i++; continue
        }
        var j = i + 1
        while (j < p.text.length && p.fmt[j] == p.fmt[i]) j++
        val start = length
        for (k in i until j) append(when (val c = p.text[k]) { Marks.LINE -> '\n'; Marks.OBJECT -> '▣'; else -> c })
        addStyle(span(d, f, look), start, length)
        i = j
    }
    if (p.text.isEmpty() && !edit) append("")
    for (h in hits) if (h.last < p.text.length && (edit || !p.text.contains(Marks.OBJECT))) {
        addStyle(SpanStyle(background = if (h == current) Color(0xFFFFA726) else HitColor), h.first + shift, h.last + 1 + shift)
    }
}

private class EditLook(val text: AnnotatedString) : VisualTransformation {
    override fun filter(text: AnnotatedString) = TransformedText(if (text.text == this.text.text) this.text else text, OffsetMapping.Identity)
    override fun equals(other: Any?) = other is EditLook && other.text == text
    override fun hashCode() = text.hashCode()
}

@Composable
fun DocxScreen(vm: EditorVM, d: DocxDoc) {
    val ctx = LocalContext.current
    val focus = LocalFocusManager.current
    var menu by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var saveAs by remember { mutableStateOf(false) }
    SaveAsHost(vm, saveAs) { saveAs = false }
    var finding by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var current by remember { mutableIntStateOf(0) }
    val list = rememberLazyListState()
    val hits = remember(d.blocks, query, finding) { if (finding) d.search(query) else emptyList() }
    if (current >= hits.size) current = 0
    val byPara = remember(hits) { hits.groupBy({ it.para }, { it.range }) }
    val markers = remember(d.blocks) { listMarkers(d.blocks, d.numbering) }
    val images = remember { mutableStateMapOf<String, ImageBitmap?>() }
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    fun leave() { if (d.dirty) leaving = true else vm.closeText() }
    fun go(i: Int) {
        if (hits.isEmpty()) return
        current = (i + hits.size) % hits.size
    }
    LaunchedEffect(current, hits) { hits.getOrNull(current)?.let { h -> d.topIndex(h.para).takeIf { it >= 0 }?.let { list.animateScrollToItem(it) } } }
    BackHandler {
        when {
            finding -> finding = false
            d.active != null -> { d.deactivate(); focus.clearFocus() }
            else -> leave()
        }
    }

    Column(Modifier.fillMaxSize().background(Palette.Background).windowInsetsPadding(WindowInsets.safeDrawing)) {
        TopBar(d.name, ::leave, chip = FileKind.Word.badge, small = true) {
            IconButton(onClick = d::undo, enabled = d.canUndo) { Icon(Icons.AutoMirrored.Outlined.Undo, "Undo", tint = if (d.canUndo) Palette.Heading else Palette.Subtle) }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "More", tint = Palette.Heading) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Redo") }, { menu = false; d.redo() }, enabled = d.canRedo)
                    DropdownMenuItem({ Text("Save as…") }, { menu = false; saveAs = true })
                    d.uri?.let { u -> DropdownMenuItem({ Text("Open with") }, { menu = false; sendFile(ctx, u, d.name, openWith = true) }) }
                }
            }
        }
        if (finding) FindPanel(query, { query = it; current = 0 }, null, {}, hits.size, current, { go(current - 1) }, { go(current + 1) }, null) { finding = false }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 14.dp)) {
            itemsIndexed(d.blocks, key = { _, b -> b.id }) { i, b ->
                val shape = when {
                    d.blocks.size == 1 -> RoundedCornerShape(6.dp)
                    i == 0 -> RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)
                    i == d.blocks.lastIndex -> RoundedCornerShape(bottomStart = 6.dp, bottomEnd = 6.dp)
                    else -> RoundedCornerShape(0.dp)
                }
                Box(
                    Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(shape).background(Color.White)
                        .padding(start = 22.dp, end = 22.dp, top = if (i == 0) 26.dp else 0.dp, bottom = if (i == d.blocks.lastIndex) 40.dp else 0.dp),
                ) { BlockView(d, b, markers, byPara, hits.getOrNull(current), images) }
            }
        }
        if (d.active != null) FormatBar(d)
        if (!keyboard) ActionBar("Save", { vm.saveText() }, mainEnabled = d.dirty || d.uri == null) {
            BarAction("Find") { d.deactivate(); focus.clearFocus(); finding = true }
            BarAction("Share", enabled = d.uri != null) { d.uri?.let { sendFile(ctx, it, d.name, openWith = false) } }
            BarAction("Save as") { saveAs = true }
        }
    }
    if (leaving) AlertDialog(
        onDismissRequest = { leaving = false },
        title = { Text("Save changes?") },
        text = { Text("${d.name} has changes that aren't saved.") },
        confirmButton = { TextButton(onClick = { leaving = false; vm.saveText(close = true) }) { Text("Save") } },
        dismissButton = { Row { TextButton(onClick = { leaving = false; vm.closeText() }) { Text("Don't save") }; TextButton(onClick = { leaving = false }) { Text("Cancel") } } },
    )
}

@Composable
private fun BlockView(
    d: DocxDoc, b: Block, markers: Map<Int, String>, hits: Map<Int, List<IntRange>>, current: DocxDoc.Hit?,
    images: MutableMap<String, ImageBitmap?>,
) {
    when (b) {
        is Para -> ParaView(d, b, markers[b.id], hits[b.id].orEmpty(), current?.takeIf { it.para == b.id }?.range, images)
        is Table -> TableView(d, b, markers, hits, current, images)
        is Raw -> if (b.text.isNotBlank()) Text(b.text, color = Color(0xFF6B7280), fontSize = 13.sp, fontStyle = FontStyle.Italic, modifier = Modifier.padding(vertical = 4.dp))
    }
}

@Composable
private fun ParaView(
    d: DocxDoc, p: Para, marker: String?, hits: List<IntRange>, current: IntRange?, images: MutableMap<String, ImageBitmap?>,
) {
    val look = d.styles.look(p.style.styleId)
    val level = d.styles.level(p.style.styleId)
    val align = when (p.style.jc ?: look.jc) { "center" -> TextAlign.Center; "right", "end" -> TextAlign.End; "both", "distribute" -> TextAlign.Justify; else -> TextAlign.Start }
    val base = TextStyle(color = DocInk, fontSize = (look.size / 2f * SCALE).sp, lineHeight = (look.size / 2f * SCALE * 1.35f).sp, textAlign = align)
    val active = d.active == p.id
    val top = when { level != 0 -> 14.dp; marker != null -> 2.dp; else -> 6.dp }
    Row(Modifier.fillMaxWidth().padding(top = top, bottom = if (level != 0) 4.dp else 2.dp, start = (if (marker != null) 6 + 18 * p.style.ilvl else 0).dp)) {
        if (marker != null) Text(marker, style = base, modifier = Modifier.widthIn(min = 24.dp).padding(end = 6.dp))
        if (active) {
            val focus = remember { FocusRequester() }
            LaunchedEffect(d.focusTick) { runCatching { focus.requestFocus() } }
            val shown = remember(p, hits, current) { paraText(d, p, true, hits, current) }
            BasicTextField(
                value = d.editing, onValueChange = { d.typed(p.id, it) },
                textStyle = base, cursorBrush = SolidColor(Palette.Violet),
                visualTransformation = EditLook(shown),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.weight(1f).focusRequester(focus).background(Color(0x0F7646D8)),
            )
        } else {
            var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
            val text = remember(p, hits, current) { paraText(d, p, false, hits, current) }
            val inline = pictures(d, p, images)
            Text(
                text, style = base, inlineContent = inline, onTextLayout = { layout = it },
                modifier = Modifier.weight(1f).pointerInput(p.id) {
                    detectTapGestures { pos ->
                        val at = layout?.getOffsetForPosition(pos) ?: 0
                        // Pictures take one place in the text either way, so the offset is the same.
                        d.activate(p.id, at)
                    }
                },
            )
        }
    }
}

/** The pictures in [p], loaded from the document in the background and sized as in the document. */
@Composable
private fun pictures(d: DocxDoc, p: Para, images: MutableMap<String, ImageBitmap?>): Map<String, InlineTextContent> {
    val out = HashMap<String, InlineTextContent>()
    for (i in p.text.indices) {
        if (p.text[i] != Marks.OBJECT) continue
        val o = d.formats[p.fmt[i]].obj
        val obj = d.content.objs.getOrNull(o) ?: continue
        val path = obj.image
        val w = (if (obj.wPt > 0) obj.wPt else 60f) * SCALE
        val h = (if (obj.hPt > 0) obj.hPt else 40f) * SCALE
        val fit = minOf(1f, 300f / w)
        out["obj$o"] = InlineTextContent(Placeholder((w * fit).sp, (h * fit).sp, PlaceholderVerticalAlign.TextBottom)) {
            if (path != null) {
                LaunchedEffect(path) {
                    if (!images.containsKey(path)) images[path] = withContext(Dispatchers.IO) {
                        runCatching {
                            val bytes = d.content.pkg.read(path) ?: return@runCatching null
                            val o2 = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o2)
                            var s = 1; while (o2.outWidth / s > 1400) s *= 2
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = s })?.asImageBitmap()
                        }.getOrNull()
                    }
                }
            }
            val bmp = path?.let { images[it] }
            if (bmp != null) Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            else Box(Modifier.fillMaxSize().background(Color(0xFFF1F3F5)).border(1.dp, PageGrey))
        }
    }
    return out
}

@Composable
private fun TableView(
    d: DocxDoc, t: Table, markers: Map<Int, String>, hits: Map<Int, List<IntRange>>, current: DocxDoc.Hit?,
    images: MutableMap<String, ImageBitmap?>,
) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        val cols = maxOf(t.grid.size, t.rows.maxOfOrNull { r -> r.sumOf { it.span } } ?: 1)
        val grid = if (t.grid.size == cols && t.grid.sum() > 0) t.grid else List(cols) { 1 }
        val total = grid.sum().toFloat()
        val widths = grid.map { maxOf(64f, maxWidth.value * it / total).dp }
        val scroll = rememberScrollState()
        Column(Modifier.horizontalScroll(scroll).border(0.5.dp, PageGrey)) {
            for (row in t.rows) Row(Modifier.height(IntrinsicSize.Min)) {
                var g = 0
                for (cell in row) {
                    var w = 0.dp
                    repeat(cell.span) { w += widths.getOrElse(g++) { 64.dp } }
                    Column(
                        Modifier.width(w).fillMaxHeight().background(hex(cell.fill) ?: Color.White).border(0.5.dp, PageGrey).padding(horizontal = 6.dp, vertical = 2.dp),
                    ) { if (!cell.merged) cell.blocks.forEach { BlockView(d, it, markers, hits, current, images) } }
                }
            }
        }
    }
}

@Composable
private fun FormatBar(d: DocxDoc) {
    var headings by remember { mutableStateOf(false) }
    Column {
        HorizontalDivider(color = Line)
        Row(Modifier.fillMaxWidth().background(Palette.Card).horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            FmtButton(Icons.Outlined.FormatBold, "Bold", d.isOn(DocxDoc.Mark.Bold)) { d.toggle(DocxDoc.Mark.Bold) }
            FmtButton(Icons.Outlined.FormatItalic, "Italic", d.isOn(DocxDoc.Mark.Italic)) { d.toggle(DocxDoc.Mark.Italic) }
            FmtButton(Icons.Outlined.FormatUnderlined, "Underline", d.isOn(DocxDoc.Mark.Underline)) { d.toggle(DocxDoc.Mark.Underline) }
            Spacer(Modifier.width(4.dp))
            Box {
                Row(
                    Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Paragraph style") { headings = true }.heightIn(min = 44.dp).padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(when (val l = d.headingLevel) { -1 -> "Title"; 0 -> "Normal"; else -> "Heading $l" }, color = Palette.Heading, fontSize = 15.sp)
                    Icon(Icons.Outlined.ArrowDropDown, null, tint = Palette.Subtle)
                }
                DropdownMenu(headings, { headings = false }) {
                    listOf(0 to "Normal", -1 to "Title", 1 to "Heading 1", 2 to "Heading 2", 3 to "Heading 3").forEach { (lvl, label) ->
                        DropdownMenuItem({ Text(label) }, { headings = false; d.setHeading(lvl) })
                    }
                }
            }
            Spacer(Modifier.width(4.dp))
            FmtButton(Icons.AutoMirrored.Outlined.FormatListBulleted, "Bulleted list", d.listKind == true) { d.setList(true) }
            FmtButton(Icons.Outlined.FormatListNumbered, "Numbered list", d.listKind == false) { d.setList(false) }
            FmtButton(Icons.AutoMirrored.Outlined.FormatAlignLeft, "Align left", d.align in setOf("left", "start")) { d.setAlign("left") }
            FmtButton(Icons.Outlined.FormatAlignCenter, "Center", d.align == "center") { d.setAlign("center") }
            FmtButton(Icons.AutoMirrored.Outlined.FormatAlignRight, "Align right", d.align in setOf("right", "end")) { d.setAlign("right") }
        }
    }
}

@Composable
private fun FmtButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.padding(2.dp).clip(RoundedCornerShape(10.dp)).background(if (on) Color(0xFF3A3550) else Color.Transparent),
    ) {
        IconButton(onClick = onClick) { Icon(icon, label, tint = if (on) Palette.Lime else Palette.Heading) }
    }
}

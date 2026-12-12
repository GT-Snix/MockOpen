package app.folio

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp, lineHeight = 22.sp, color = CodeColors.Text)
private val MatchColor = Color(0x66E8A33D)
private val CurrentMatchColor = Color(0xCCE8A33D)
private val CurrentLine = Color(0x14FFFFFF)

/** Every place [query] occurs in [text], ignoring case; at most 5000. */
fun findAll(text: String, query: String): List<IntRange> {
    if (query.isEmpty()) return emptyList()
    val out = ArrayList<IntRange>()
    var i = text.indexOf(query, 0, ignoreCase = true)
    while (i >= 0 && out.size < 5000) { out += i until i + query.length; i = text.indexOf(query, i + maxOf(1, query.length), ignoreCase = true) }
    return out
}

/** Colours code and marks search results, keeping offsets as they are. Remembers its last result. */
private class Paint(val lang: Language, val matches: List<IntRange>, val current: Int) : VisualTransformation {
    private var lastText: String? = null
    private var last: AnnotatedString? = null
    override fun filter(text: AnnotatedString): TransformedText {
        val s = text.text
        val base = if (s == lastText) last!! else Highlighter.highlight(s, lang).also { lastText = s; last = it }
        if (matches.isEmpty()) return TransformedText(base, OffsetMapping.Identity)
        val b = AnnotatedString.Builder(base)
        matches.forEachIndexed { i, r ->
            if (r.last < s.length) b.addStyle(SpanStyle(background = if (i == current) CurrentMatchColor else MatchColor), r.first, r.last + 1)
        }
        return TransformedText(b.toAnnotatedString(), OffsetMapping.Identity)
    }
    override fun equals(other: Any?) = other is Paint && other.lang == lang && other.matches == matches && other.current == current
    override fun hashCode() = lang.hashCode() * 31 + matches.size * 7 + current
}

/**
 * A plain-text editor: line numbers and no wrapping for code (long lines scroll sideways), wrapping and
 * no numbers for prose. [scrollTo] moves the view to show that character, for search results.
 */
@Composable
fun CodeEditor(
    doc: TextDoc, code: Boolean, matches: List<IntRange>, current: Int, scrollTo: Int?, focus: FocusRequester, modifier: Modifier = Modifier,
) {
    val v = rememberScrollState()
    val h = rememberScrollState()
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val paint = remember(doc.language, matches, current) { Paint(if (code) doc.language else Language.Plain, matches, current) }
    val lines = remember(doc.value.text) { doc.value.text.count { it == '\n' } + 1 }
    val numbers = remember(lines) { (1..lines).joinToString("\n") }
    val density = LocalDensity.current
    val pad = 12.dp

    LaunchedEffect(scrollTo, layout) {
        val l = layout ?: return@LaunchedEffect
        val at = scrollTo?.coerceIn(0, doc.value.text.length) ?: return@LaunchedEffect
        val line = l.getLineForOffset(at)
        val top = l.getLineTop(line).toInt() + with(density) { pad.roundToPx() }
        if (top < v.value || top > v.value + v.viewportSize - 200) v.animateScrollTo((top - v.viewportSize / 3).coerceAtLeast(0))
        if (code) {
            val x = l.getHorizontalPosition(at, true).toInt()
            if (x < h.value || x > h.value + h.viewportSize - 120) h.animateScrollTo((x - h.viewportSize / 3).coerceAtLeast(0))
        }
    }

    BoxWithConstraints(modifier.verticalScroll(v)) {
        val width = maxWidth
        Row {
            if (code) Text(
                numbers, Modifier.padding(start = 10.dp, end = 12.dp, top = pad, bottom = pad),
                style = Mono.copy(color = Color(0xFF5C6370), textAlign = androidx.compose.ui.text.style.TextAlign.End),
            )
            Box(if (code) Modifier.horizontalScroll(h) else Modifier.weight(1f)) {
                BasicTextField(
                    value = doc.value,
                    onValueChange = doc::change,
                    readOnly = doc.readOnly,
                    textStyle = if (code) Mono else Mono.copy(fontFamily = FontFamily.Default, fontSize = 16.sp, lineHeight = 24.sp),
                    cursorBrush = SolidColor(Palette.Lime),
                    visualTransformation = paint,
                    keyboardOptions = KeyboardOptions(capitalization = if (code) KeyboardCapitalization.None else KeyboardCapitalization.Sentences, autoCorrectEnabled = !code),
                    onTextLayout = { layout = it },
                    modifier = Modifier
                        .focusRequester(focus)
                        .then(if (code) Modifier.defaultMinSize(minWidth = width - 56.dp) else Modifier.fillMaxWidth())
                        .drawBehind {
                            val l = layout ?: return@drawBehind
                            val line = l.getLineForOffset(doc.value.selection.start.coerceIn(0, doc.value.text.length))
                            val top = l.getLineTop(line) + pad.toPx(); val bottom = l.getLineBottom(line) + pad.toPx()
                            drawRect(CurrentLine, Offset(-2000f, top), Size(size.width + 4000f, bottom - top))
                        }
                        .padding(vertical = pad, horizontal = if (code) 0.dp else 16.dp),
                )
            }
        }
    }
}

/** Find and replace, as in the design: the count, previous and next, and Replace all. */
@Composable
fun FindPanel(
    query: String, onQuery: (String) -> Unit, replace: String?, onReplace: (String) -> Unit,
    count: Int, index: Int, onPrev: () -> Unit, onNext: () -> Unit, onReplaceAll: (() -> Unit)?, onClose: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Column(Modifier.padding(12.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Palette.Card).border(1.dp, Line, RoundedCornerShape(20.dp)).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                query, onQuery, Modifier.weight(1f).focusRequester(focus), singleLine = true, label = { Text("Find") }, shape = Shape16,
                suffix = { if (query.isNotEmpty()) Text(if (count == 0) "None" else "${index + 1} of $count", color = Palette.Subtle) },
            )
            IconButton(onClick = onPrev, enabled = count > 0) { Icon(Icons.Outlined.KeyboardArrowUp, "Previous") }
            IconButton(onClick = onNext, enabled = count > 0) { Icon(Icons.Outlined.KeyboardArrowDown, "Next") }
            IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "Close find") }
        }
        if (replace != null && onReplaceAll != null) {
            Spacer(Modifier.heightIn(min = 8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(replace, onReplace, Modifier.weight(1f), singleLine = true, label = { Text("Replace") }, shape = Shape16)
                Spacer(Modifier.width(10.dp))
                Text(
                    "Replace all",
                    Modifier.clip(Shape16).border(1.dp, Line, Shape16).clickable(enabled = count > 0, role = Role.Button, onClick = onReplaceAll).padding(horizontal = 14.dp, vertical = 14.dp),
                    color = if (count > 0) Palette.Heading else Palette.Subtle,
                )
            }
        }
    }
}

/** The keys a phone keyboard hides: Tab and brackets. A pair puts the cursor between its two halves. */
@Composable
fun KeyRow(onInsert: (String, String) -> Unit) {
    val keys = listOf("Tab" to ("    " to ""), "{ }" to ("{" to "}"), "( )" to ("(" to ")"), "[ ]" to ("[" to "]"), ":" to (":" to ""), "=" to ("=" to ""), "\"" to ("\"" to "\""), "'" to ("'" to "'"), "<>" to ("<" to ">"), ";" to (";" to ""), "#" to ("#" to ""))
    Row(Modifier.fillMaxWidth().background(Palette.Background).horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        keys.forEach { (label, ins) ->
            Text(
                label,
                Modifier.clip(RoundedCornerShape(10.dp)).border(1.dp, Line, RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClickLabel = "Insert $label") { onInsert(ins.first, ins.second) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                color = Palette.Heading, style = Mono,
            )
        }
    }
}

/** [v] with [open] and [close] typed around the selection. */
fun TextFieldValue.insert(open: String, close: String): TextFieldValue {
    val s = selection.min; val e = selection.max
    val t = text.substring(0, s) + open + text.substring(s, e) + close + text.substring(e)
    return TextFieldValue(t, TextRange(s + open.length + (e - s)))
}

/** "Line 14, Col 8" for the cursor. */
fun TextFieldValue.position(): String {
    val at = selection.start.coerceIn(0, text.length)
    val line = text.substring(0, at).count { it == '\n' } + 1
    val col = at - (text.lastIndexOf('\n', at - 1) + 1) + 1
    return "Line $line, Col $col"
}

package app.folio

import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.width

import androidx.compose.material3.SnackbarHostState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val SIZES = listOf(10f, 12f, 14f, 18f, 24f, 32f)
private const val BULLET = "• "

/** How new text looks; the text dialog remembers the last choices for the next box. */
data class TextLook(
    val size: Float = 14f,
    val color: Int = INK_COLORS[0],
    val font: TextFont = TextFont.Sans,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val align: TextAlign = TextAlign.Left,
)

/** Shows [EditorVM.message] as a snackbar once, then clears it. Pass the result to a SnackbarHost. */
@Composable
fun rememberMessages(vm: EditorVM): SnackbarHostState {
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(vm.message) { vm.message?.let { snack.showSnackbar(it); vm.message = null } }
    return snack
}

@Composable
fun TextDialog(
    initial: TextNote?,
    defaults: TextLook,
    onDismiss: () -> Unit,
    onDone: (String, TextLook) -> Unit,
) {
    var text by remember { mutableStateOf(initial?.text ?: "") }
    var size by remember { mutableFloatStateOf(initial?.size ?: defaults.size) }
    var color by remember { mutableIntStateOf(initial?.color ?: defaults.color) }
    var font by remember { mutableStateOf(initial?.font ?: defaults.font) }
    var bold by remember { mutableStateOf(initial?.bold ?: defaults.bold) }
    var italic by remember { mutableStateOf(initial?.italic ?: defaults.italic) }
    var align by remember { mutableStateOf(initial?.align ?: defaults.align) }
    fun look() = TextLook(size, color, font, bold, italic, align)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Add text" else "Edit text") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp).focusRequester(focus),
                    placeholder = { Text("Type here") },
                    textStyle = androidx.compose.ui.text.TextStyle(
                        fontFamily = androidx.compose.ui.text.font.FontFamily(font.style(bold, italic).typeface),
                        fontWeight = if (bold && font.style(bold, italic).fakeBold) androidx.compose.ui.text.font.FontWeight.Bold else null,
                        fontStyle = if (italic && font.style(bold, italic).fakeItalic) androidx.compose.ui.text.font.FontStyle.Italic else null,
                        textAlign = when (align) {
                            TextAlign.Left -> androidx.compose.ui.text.style.TextAlign.Start
                            TextAlign.Center -> androidx.compose.ui.text.style.TextAlign.Center
                            TextAlign.Right -> androidx.compose.ui.text.style.TextAlign.End
                        },
                    ),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextFont.entries.forEach { f -> Chip(f.label, f == font) { font = f } }
                    Spacer(Modifier.width(8.dp))
                    Chip("B", bold) { bold = !bold }
                    Chip("I", italic) { italic = !italic }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Chip("Left", align == TextAlign.Left) { align = TextAlign.Left }
                    Chip("Centre", align == TextAlign.Center) { align = TextAlign.Center }
                    Chip("Right", align == TextAlign.Right) { align = TextAlign.Right }
                    Spacer(Modifier.width(8.dp))
                    // Adds a bullet in front of every line, or takes them all away again.
                    Chip("• List", text.isNotBlank() && text.lines().filter { it.isNotBlank() }.all { it.startsWith(BULLET) }) {
                        val ls = text.lines()
                        val on = ls.filter { it.isNotBlank() }.let { it.isNotEmpty() && it.all { l -> l.startsWith(BULLET) } }
                        text = ls.joinToString("\n") { l -> if (on) l.removePrefix(BULLET) else if (l.isBlank() || l.startsWith(BULLET)) l else BULLET + l }
                            .ifEmpty { BULLET }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SIZES.forEach { s ->
                        val on = s == size
                        Box(
                            Modifier.clip(MaterialTheme.shapes.small)
                                .background(if (on) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                                .clickable { size = s }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        ) { Text(s.toInt().toString(), fontSize = 14.sp) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (INK_COLORS + 0xFFFFFFFF.toInt()).forEach { c -> ColorDot(c, c == color) { color = c } }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDone(text.trimEnd(), look()) }) { Text("Done") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Draw a signature once; it is stored on the phone and reused. */
@Composable
fun SignatureDialog(onDismiss: () -> Unit, initials: Boolean = false, onDone: (EditorVM.Signature) -> Unit) {
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    val current = remember { mutableStateListOf<Offset>() }
    var typing by remember { mutableStateOf(false) }
    var fromPhoto by remember { mutableStateOf(false) }
    var photoSig by remember { mutableStateOf<EditorVM.Signature?>(null) }
    var name by remember { mutableStateOf("") }
    var font by remember { mutableStateOf(SignatureFont.Script) }
    val typed = remember(name, font) { TypedSignature.make(name, font) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initials) "Your initials" else "Your signature") },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 10.dp)) {
                    Chip("Draw", !typing && !fromPhoto) { typing = false; fromPhoto = false }
                    Chip("Type", typing) { typing = true; fromPhoto = false }
                    Chip("Photo", fromPhoto) { fromPhoto = true; typing = false }
                }
                if (fromPhoto) {
                    SignaturePhotoPanel { photoSig = it }
                } else if (typing) {
                    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text(if (initials) "Your initials" else "Your name") })
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                        SignatureFont.entries.forEach { f -> Chip(f.label, f == font) { font = f } }
                    }
                    Canvas(Modifier.fillMaxWidth().height(110.dp).clip(MaterialTheme.shapes.medium).background(Color.White)) {
                        val sig = typed ?: return@Canvas
                        val pad = 16.dp.toPx()
                        val w = minOf(size.width - 2 * pad, (size.height - 2 * pad) / sig.aspect)
                        val h = w * sig.aspect
                        val x0 = (size.width - w) / 2; val y0 = (size.height - h) / 2
                        val path = Path().apply { fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd }
                        sig.strokes.forEach { c ->
                            path.moveTo(x0 + c[0].x * w, y0 + c[0].y * h)
                            c.drop(1).forEach { path.lineTo(x0 + it.x * w, y0 + it.y * h) }
                            path.close()
                        }
                        drawPath(path, Color(0xFF1B1B1B))
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Uses the phone's own fonts. The letters are saved as shapes, so it looks the same in every app.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else BoxWithConstraints(
                    Modifier.fillMaxWidth().height(190.dp).clip(MaterialTheme.shapes.medium).background(Color.White),
                ) {
                    Canvas(
                        Modifier.matchParentSize().pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                down.consume()
                                current.clear(); current.add(down.position)
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val c = ev.changes[0]
                                    if (!c.pressed) break
                                    if (c.positionChange() != Offset.Zero) { current.add(c.position); c.consume() }
                                }
                                strokes.add(current.toList())
                                current.clear()
                            }
                        },
                    ) {
                        // Baseline guide
                        drawLine(Color(0xFFD0D0D0), Offset(24f, size.height * 0.72f), Offset(size.width - 24f, size.height * 0.72f), 2f)
                        val path = Path()
                        (strokes + listOf(current.toList())).forEach { s ->
                            if (s.isEmpty()) return@forEach
                            path.moveTo(s[0].x, s[0].y)
                            if (s.size == 1) path.lineTo(s[0].x + 0.5f, s[0].y)
                            s.drop(1).forEach { path.lineTo(it.x, it.y) }
                        }
                        drawPath(path, Color(0xFF1B1B1B), style = Stroke(5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
                if (!typing && !fromPhoto) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Sign with your finger. It's saved only on this phone.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            if (fromPhoto) TextButton(enabled = photoSig != null, onClick = { photoSig?.let(onDone) }) { Text("Use") }
            else if (typing) TextButton(enabled = typed != null, onClick = { typed?.let(onDone) }) { Text("Use") }
            else TextButton(enabled = strokes.isNotEmpty(), onClick = {
                val all = strokes.flatten()
                val l = all.minOf { it.x }; val t = all.minOf { it.y }
                val w = (all.maxOf { it.x } - l).coerceAtLeast(1f)
                val h = (all.maxOf { it.y } - t).coerceAtLeast(1f)
                onDone(EditorVM.Signature(strokes.map { s -> s.map { Pt((it.x - l) / w, (it.y - t) / h) } }, h / w))
            }) { Text("Use") }
        },
        dismissButton = {
            Row {
                if (!typing && !fromPhoto) TextButton(onClick = { strokes.clear() }) { Text("Clear") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

@Composable
fun Chip(label: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(MaterialTheme.shapes.small)
            .background(if (on) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) { Text(label, fontSize = 14.sp) }
}

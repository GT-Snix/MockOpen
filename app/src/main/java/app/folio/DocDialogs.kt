package app.folio

import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.SuggestionChip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

private val dim @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant

/** Asks for the password of a file being opened. */
@Composable
fun PasswordPrompt(ask: EditorVM.PasswordAsk, onDone: (String) -> Unit, onCancel: () -> Unit) {
    var pw by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Password needed") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (ask.wrong) "That password didn't open ${ask.name}. Try again." else "${ask.name} is protected with a password.")
                OutlinedTextField(
                    pw, { pw = it }, Modifier.fillMaxWidth().focusRequester(focus),
                    singleLine = true, label = { Text("Password") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    isError = ask.wrong,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onDone(pw) }, enabled = pw.isNotEmpty()) { Text("Open") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

/** Add, change or remove the document's password. It takes effect on the next save. */
@Composable
fun PasswordDialog(has: Boolean, onSet: (String) -> Unit, onRemove: () -> Unit, onDismiss: () -> Unit) {
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    val mismatch = b.isNotEmpty() && a != b
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (has) "Change password" else "Add a password") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    (if (has) "This PDF has a password. " else "") +
                        "Anyone opening the saved file will need the password. MockOpen can't recover a forgotten one.",
                    color = dim, style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    a, { a = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("New password") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                OutlinedTextField(
                    b, { b = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Type it again") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    isError = mismatch,
                    supportingText = { if (mismatch) Text("The two don't match") },
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSet(a) }, enabled = a.isNotEmpty() && a == b) { Text("Set") } },
        dismissButton = {
            Row {
                if (has) TextButton(onClick = onRemove) { Text("Remove password") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

/** Types into a text field of a form. */
@Composable
fun FieldTextDialog(f: FieldView, onDone: (String) -> Unit, onDismiss: () -> Unit, suggest: (String) -> List<String> = { emptyList() }) {
    var text by remember { mutableStateOf(f.value) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val max = f.spec.maxLen
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(f.spec.label) },
        text = { Column {
            OutlinedTextField(
                text, { if (max < 0 || it.length <= max) text = it },
                Modifier.fillMaxWidth().then(if (f.spec.multiline) Modifier.heightIn(min = 120.dp) else Modifier).focusRequester(focus),
                singleLine = !f.spec.multiline,
                supportingText = { if (max >= 0) Text("${text.length} / $max") },
            )
            // Answers typed into fields like this one before.
            val offers = remember(text) { if (f.spec.multiline) emptyList() else suggest(text) }
            if (offers.isNotEmpty()) Row(
                Modifier.padding(top = 4.dp).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                offers.forEach { o -> SuggestionChip(onClick = { onDone(o) }, label = { Text(o, maxLines = 1) }) }
            }
        } },
        confirmButton = { TextButton(onClick = { onDone(text) }) { Text("Done") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Picks one option of a list field. */
@Composable
fun FieldChoiceDialog(f: FieldView, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(f.spec.label) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                f.spec.options.forEachIndexed { i, opt ->
                    val on = opt == f.value
                    Row(
                        Modifier.fillMaxWidth().selectable(on) { onPick(opt) }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(on, { onPick(opt) })
                        Text(f.spec.optionLabels.getOrNull(i) ?: opt)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** How much smaller to make the copy: a level, or a size to fit under, plus grey pictures. */
@Composable
fun CompressDialog(onGo: (level: Int, targetKb: Int?, gray: Boolean) -> Unit, onDismiss: () -> Unit) {
    var level by remember { mutableIntStateOf(1) }
    var byTarget by remember { mutableStateOf(false) }
    var kb by remember { mutableStateOf("") }
    var gray by remember { mutableStateOf(false) }
    val target = kb.toIntOrNull()?.takeIf { it > 0 }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Make a smaller copy") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Pictures and scans are re-saved smaller. Text stays sharp. The open file isn't changed.", color = dim, style = MaterialTheme.typography.bodyMedium)
                PdfExtras.LEVELS.forEachIndexed { i, l ->
                    Row(Modifier.fillMaxWidth().selectable(!byTarget && level == i) { byTarget = false; level = i }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(!byTarget && level == i, { byTarget = false; level = i })
                        Text(l.label)
                    }
                }
                Row(Modifier.fillMaxWidth().selectable(byTarget) { byTarget = true }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(byTarget, { byTarget = true })
                    Text("Under", Modifier.padding(end = 8.dp))
                    OutlinedTextField(
                        kb, { kb = it.filter(Char::isDigit).take(6); byTarget = true }, Modifier.width(110.dp),
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        suffix = { Text("KB") },
                    )
                }
                Row(Modifier.fillMaxWidth().clickable { gray = !gray }.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Grey pictures", Modifier.weight(1f))
                    Switch(gray, { gray = it })
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onGo(level, if (byTarget) target else null, gray) }, enabled = !byTarget || target != null) { Text("Choose where to save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun InfoDialog(rows: List<Pair<String, String>>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("File info") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                rows.forEach { (k, v) ->
                    Column {
                        Text(k, style = MaterialTheme.typography.labelMedium, color = dim)
                        Text(v, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

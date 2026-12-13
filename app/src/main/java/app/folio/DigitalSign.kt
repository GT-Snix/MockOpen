package app.folio

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.focus.focusRequester
import java.text.DateFormat
import java.util.Date

/** The user's digital IDs: make one, import one, share its certificate, delete it. */
@Composable
fun DigitalIdsDialog(vm: EditorVM, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { vm.refreshIds() }
    var creating by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf<android.net.Uri?>(null) }
    var deleting by remember { mutableStateOf<DigitalIds.Id?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { u -> importing = u } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Digital IDs") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "A digital ID signs a PDF so anyone can check who signed it and that nothing changed since. It stays in this phone's key store and can't be copied out.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (vm.digitalIds.isEmpty()) Text("No digital IDs yet.")
                vm.digitalIds.forEach { id ->
                    HorizontalDivider()
                    Column {
                        Text(id.name, fontWeight = FontWeight.Medium)
                        Text(
                            (if (id.selfMade) "Made on this phone" else "Issued by ${id.issuer}") + " · until " + DateFormat.getDateInstance().format(id.expires),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row {
                            TextButton(onClick = { vm.shareCertificate(id) { ctx.startActivity(it) } }) { Text("Share certificate") }
                            TextButton(onClick = { deleting = id }) { Text("Delete") }
                        }
                    }
                }
                HorizontalDivider()
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { creating = true }) { Text("Make an ID") }
                    OutlinedButton(onClick = { pick.launch(arrayOf("application/x-pkcs12", "application/pkcs12", "application/octet-stream", "*/*")) }) { Text("Import .p12") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
    if (creating) CreateIdDialog(onDismiss = { creating = false }) { n, e -> creating = false; vm.createId(n, e) }
    importing?.let { u -> ImportIdDialog(vm, u) { importing = null } }
    deleting?.let { id ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${id.name}'s ID?") },
            text = { Text("Files already signed with it stay signed. You can't sign with it again unless you import it again from its .p12 file; an ID made on this phone is gone for good.") },
            confirmButton = { TextButton(onClick = { vm.deleteId(id); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun CreateIdDialog(onDismiss: () -> Unit, onCreate: (String, String?) -> Unit) {
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Make a digital ID") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(64) }, label = { Text("Your name") }, singleLine = true)
                OutlinedTextField(
                    email, { email = it.take(80) }, label = { Text("Email (optional)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                )
                Text(
                    "An ID you make yourself proves a file wasn't changed after you signed it. It doesn't prove to others who you are, unless they trust your certificate (Share certificate sends it).",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onCreate(name, email.ifBlank { null }) }) { Text("Make") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ImportIdDialog(vm: EditorVM, uri: android.net.Uri, onDone: () -> Unit) {
    var pw by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Password for this ID") },
        text = {
            OutlinedTextField(
                pw, { pw = it; wrong = false }, singleLine = true, label = { Text("Password") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                isError = wrong,
                supportingText = { Text(if (wrong) "That password doesn't open it" else "The one the ID file was saved with") },
            )
        },
        confirmButton = {
            TextButton(onClick = { vm.importId(uri, pw, onWrongPassword = { wrong = true }, onFinished = onDone) }) { Text("Import") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } },
    )
}

/** Choosing the ID and reason to sign with, at a place already tapped. [onSign] gets the ID and the reason. */
@Composable
fun DigitalSignDialog(vm: EditorVM, onManage: () -> Unit, onDismiss: () -> Unit, onSign: (DigitalIds.Id, String?) -> Unit) {
    LaunchedEffect(Unit) { vm.refreshIds() }
    var chosen by remember { mutableStateOf<String?>(null) }
    var reason by remember { mutableStateOf("") }
    val ids = vm.digitalIds
    val id = ids.firstOrNull { it.alias == chosen } ?: ids.firstOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sign with a digital ID") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (ids.isEmpty()) Text("You have no digital ID yet. Make one, or import one from a .p12 or .pfx file.")
                ids.forEach { i ->
                    Row(
                        Modifier.fillMaxWidth().selectable(i == id) { chosen = i.alias },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(i == id, { chosen = i.alias })
                        Column {
                            Text(i.name)
                            Text(if (i.selfMade) "Made on this phone" else "Issued by ${i.issuer}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                TextButton(onClick = onManage) { Text(if (ids.isEmpty()) "Make or import an ID" else "Manage IDs") }
                if (id != null) {
                    OutlinedTextField(reason, { reason = it.take(80) }, label = { Text("Reason (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text(
                        "MockOpen saves a signed copy with all your changes in it. Change the signed copy later and the signature breaks, so sign last.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = { TextButton(enabled = id != null, onClick = { id?.let { onSign(it, reason.ifBlank { null }) } }) { Text("Sign and save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** What the open file's signatures say, each checked. */
@Composable
fun SignaturesDialog(list: List<PdfSign.Found>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Signatures") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                list.forEachIndexed { i, f ->
                    if (i > 0) HorizontalDivider()
                    SignatureRow(f)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

@Composable
private fun SignatureRow(f: PdfSign.Found) {
    val good = Color(0xFF7BC47F)
    val bad = MaterialTheme.colorScheme.error
    val (icon, tint, head) = when (f.status) {
        PdfSign.Status.Good -> Triple(Icons.Outlined.CheckCircle, good, "Signed by ${f.signer}")
        PdfSign.Status.Broken -> Triple(Icons.Outlined.ErrorOutline, bad, "Broken: ${f.signer}'s signature")
        PdfSign.Status.Unknown -> Triple(Icons.Outlined.HelpOutline, MaterialTheme.colorScheme.onSurfaceVariant, "Not checked: ${f.signer}")
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, tint = tint, modifier = Modifier.padding(top = 2.dp).size(20.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(head, fontWeight = FontWeight.Medium)
            val small = MaterialTheme.typography.bodySmall
            val dim = MaterialTheme.colorScheme.onSurfaceVariant
            f.timeMs?.let { Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it)) + (f.page?.let { p -> " · page ${p + 1}" } ?: ""), style = small, color = dim) }
            f.reason?.takeIf { it.isNotBlank() }?.let { Text("Reason: $it", style = small, color = dim) }
            val lines = buildList {
                when (f.status) {
                    PdfSign.Status.Good -> add(
                        if (f.wholeFile) "Nothing in the file has changed since it was signed."
                        else "What was signed is unchanged, but more was added to the file afterwards (another signature, filled-in fields or other changes).",
                    )
                    PdfSign.Status.Broken -> add("The file was changed after it was signed, so this signature no longer matches it.")
                    PdfSign.Status.Unknown -> add("MockOpen can't check it: ${f.problem}.")
                }
                if (f.status != PdfSign.Status.Unknown) add(
                    when (f.identity) {
                        PdfSign.Identity.Own -> "Signed with your own digital ID."
                        PdfSign.Identity.Trusted -> "The ID was issued by ${f.issuer}, an authority Android trusts."
                        PdfSign.Identity.SelfMade -> "The signer made this ID themselves, so nothing confirms who they are. Trust it only if you know the signer sent it."
                        PdfSign.Identity.Unknown -> "The ID was issued by ${f.issuer ?: "an authority"}, which MockOpen can't confirm. Acrobat may know it."
                    },
                )
                if (f.expired) add("The ID wasn't valid on the date it signed.")
            }
            lines.forEach { Text(it, style = small, color = if (f.status == PdfSign.Status.Broken && it === lines.first()) bad else dim) }
        }
    }
}

/** Changing a line of the PDF's own text: the words, and the font MockOpen will use for them. */
@Composable
fun EditLineDialog(line: PdfTextEdit.Line, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    // the cursor starts at the end of the line
    var field by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(line.text, androidx.compose.ui.text.TextRange(line.text.length))) }
    val text = field.text
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit text") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(field, { field = it.copy(text = it.text.replace("\n", " ")) }, Modifier.fillMaxWidth().focusRequester(focus))
                val look = buildList {
                    add(line.font.name); if (line.bold) add("bold"); if (line.italic) add("italic")
                    add("%.1f pt".format(line.size))
                }.joinToString(" ")
                Text(
                    "The file's font is ${line.fontName}; the new text uses MockOpen's $look, so it can look a little different. Leave it empty to take the line out.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(enabled = text.trim() != line.text, onClick = { onDone(text) }) { Text("Done") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

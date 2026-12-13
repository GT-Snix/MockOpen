package app.folio

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** The kinds of file Save as can make, beyond saving the file itself. */
enum class SaveKind(val label: String, val sub: String, val ext: String, val mime: String) {
    Pdf("PDF", "Saved in Documents/MockOpen, to read, print or send anywhere", "pdf", "application/pdf"),
    Odt("OpenDocument text (.odt)", "For LibreOffice and other office apps", "odt", "application/vnd.oasis.opendocument.text"),
    Rtf("Rich text (.rtf)", "Opens in almost any word processor", "rtf", "application/rtf"),
    Html("Web page (.html)", "Opens in any browser; pictures are kept inside it", "html", "text/html"),
    Md("Markdown (.md)", "Headings, lists, bold and tables as plain text marks", "md", "text/markdown"),
    Txt("Plain text (.txt)", "Just the words", "txt", "text/plain"),
    Xlsx("Excel workbook (.xlsx)", "Numbers as numbers, the rest as text", "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    Csv("CSV (.csv)", "This sheet's values as they're shown", "csv", "text/csv"),
}

/** One row of the Save as sheet. */
class SaveOption(val label: String, val sub: String, val action: () -> Unit)

/** "Create a file called this, of this type": the system's save screen, for any kind of file. */
class CreateFile : ActivityResultContract<Pair<String, String>, Uri?>() {
    override fun createIntent(context: Context, input: Pair<String, String>) =
        Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(input.second).putExtra(Intent.EXTRA_TITLE, input.first)
    override fun parseResult(resultCode: Int, intent: Intent?): Uri? = intent?.data
}

@Composable
fun SaveAsDialog(options: List<SaveOption>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Save as") },
        text = {
            Column {
                options.forEachIndexed { i, o ->
                    if (i > 0) HorizontalDivider()
                    Column(Modifier.fillMaxWidth().clickable { onDismiss(); o.action() }.padding(vertical = 10.dp)) {
                        Text(o.label, fontWeight = FontWeight.Medium)
                        Text(o.sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * Save as for the open text, Word, CSV or Excel file: the dialog while [show], and the save screen after a
 * kind is picked. PDF goes into Documents/MockOpen as before; the others ask where to save.
 */
@Composable
fun SaveAsHost(vm: EditorVM, show: Boolean, onClose: () -> Unit) {
    val create = rememberLauncherForActivityResult(CreateFile()) { vm.saveConverted(it) }
    if (!show) return
    SaveAsDialog(vm.saveKinds().map { k -> SaveOption(k.label, k.sub) { vm.saveAsKind(k) { name -> create.launch(name to k.mime) } } }, onClose)
}

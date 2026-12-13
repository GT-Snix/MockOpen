package app.folio

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat

class MainActivity : ComponentActivity() {
    companion object {
        /** The password Quick Preview unlocked the file with, so the full viewer doesn't ask again. */
        const val EXTRA_PASSWORD = "app.folio.password"
        // Home-screen shortcuts (res/xml/shortcuts.xml)
        const val ACTION_OPEN = "app.folio.action.OPEN"
        const val ACTION_IMAGES = "app.folio.action.IMAGES"
        const val ACTION_BLANK = "app.folio.action.BLANK"
    }

    private val vm: EditorVM by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        PdfOps.init(this)
        if (savedInstanceState == null) handle(intent)
        setContent { FolioTheme { App(vm) } }
    }

    override fun onResume() {
        super.onResume()
        vm.refreshFiles() // files may have been deleted or renamed in the Files app meanwhile
    }

        override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** For a shortcut: back to Home, unless the open document has unsaved changes. */
    private fun toHome(): Boolean {
        if (vm.anyDirty) { vm.say("Save or close ${vm.openName} first"); return false }
        if (vm.isOpen) vm.close()
        vm.closeText()
        return true
    }

    private fun handle(i: Intent?) {
        i ?: return
        when (i.action) {
            // From Quick Preview's "Open in MockOpen" (and the Recent-flow check, which calls MainActivity directly).
            Intent.ACTION_VIEW -> i.data?.let { vm.requestOpen(it, OpenFrom.OtherApp, i.getStringExtra(EXTRA_PASSWORD)) }
            ACTION_OPEN -> if (toHome()) vm.homeAction = EditorVM.HomeAction.Open
            ACTION_IMAGES -> if (toHome()) vm.homeAction = EditorVM.HomeAction.Images
            ACTION_BLANK -> if (toHome()) vm.newBlank()
            Intent.ACTION_SEND -> {
                val uri = IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java)
                if (uri == null) { i.getStringExtra(Intent.EXTRA_TEXT)?.let { vm.newTextFrom(it, i.getStringExtra(Intent.EXTRA_SUBJECT)) }; return }
                if (i.type?.startsWith("image/") == true) vm.openImages(listOf(uri)) else vm.requestOpen(uri, OpenFrom.OtherApp)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = IntentCompat.getParcelableArrayListExtra(i, Intent.EXTRA_STREAM, Uri::class.java)
                if (!uris.isNullOrEmpty()) vm.openImages(uris)
            }
        }
    }
}

@Composable
fun App(vm: EditorVM) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
    Box(Modifier.fillMaxSize()) {
        when {
            vm.text != null -> TextScreen(vm, vm.text!!)
            vm.grid != null -> CsvScreen(vm, vm.grid!!)
            vm.docx != null -> androidx.compose.runtime.key(vm.docx) { DocxScreen(vm, vm.docx!!) }
            vm.sheet != null -> androidx.compose.runtime.key(vm.sheet) { SheetScreen(vm, vm.sheet!!) }
            vm.slides != null -> androidx.compose.runtime.key(vm.slides) { SlidesScreen(vm, vm.slides!!) }
            vm.unsupported != null -> UnsupportedScreen(vm, vm.unsupported!!)
            vm.scan != null && !vm.isOpen -> ScanFlow(vm)
            vm.combine != null && !vm.isOpen -> CombineScreen(vm)
            !vm.isOpen -> Home(vm)
            vm.organizing -> Organizer(vm)
            else -> Viewer(vm)
        }

        vm.pendingOpen?.let { req ->
            AlertDialog(
                onDismissRequest = { vm.pendingOpen = null },
                title = { Text("Discard changes?") },
                text = { Text("${vm.openName} has unsaved changes. Opening another file will lose them.") },
                confirmButton = { TextButton(onClick = { vm.open(req) }) { Text("Discard and open") } },
                dismissButton = { TextButton(onClick = { vm.pendingOpen = null }) { Text("Keep editing") } },
            )
        }

        vm.madePdf?.let { MadePdfDialog(vm, it) }

        vm.askPassword?.let { ask ->
            PasswordPrompt(ask, onDone = { vm.unlock(ask, it) }, onCancel = vm::cancelPassword)
        }

        vm.busy?.let { label ->
            Box(
                Modifier.fillMaxSize().background(Color(0x66000000))
                    .clickable(remember { MutableInteractionSource() }, null) {},
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier.background(Palette.Card, MaterialTheme.shapes.large)
                        .then(Modifier.size(160.dp, 120.dp)),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 3.dp)
                    Spacer(Modifier.height(12.dp))
                    Text(label, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
    }
}

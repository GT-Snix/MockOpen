package app.folio

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Preview
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Switch
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun SettingsScreen(vm: EditorVM, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val ctx = LocalContext.current
    val snack = rememberMessages(vm)
    var pickFilter by remember { mutableStateOf(false) }
    var signatures by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var idsDialog by remember { mutableStateOf(false) }
    val version = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "" }

    Box(Modifier.fillMaxSize().background(Palette.Background).windowInsetsPadding(WindowInsets.safeDrawing)) {
        Column(Modifier.fillMaxSize()) {
            TopBar("Settings", onBack)
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp)) {
                Head("APPEARANCE")
                GroupCard { SetRow(Icons.Outlined.Palette, "Theme", "Dark", last = true) { vm.say("Only the dark theme for now. A light one comes later.") } }
                Head("SCANNER")
                GroupCard {
                    SetRow(Icons.Outlined.DocumentScanner, "Default filter", vm.scanFilter.label) { pickFilter = true }
                    SwitchRow(Icons.Outlined.AutoFixHigh, "Remove shadows", vm.scanShadows, last = true) { vm.setScanDefaults(shadows = it) }
                }
                Head("SIGNATURES")
                GroupCard {
                    SetRow(Icons.Outlined.Draw, "Manage signatures", listOfNotNull(vm.signature, vm.initials).size.let { if (it == 0) "None saved" else "$it saved" }) { signatures = true }
                    SetRow(Icons.Outlined.Person, "Your name on comments", vm.commentName.ifBlank { "Not set" }) { naming = true }
                    SetRow(Icons.Outlined.VerifiedUser, "Digital IDs", "For signatures anyone can check") { idsDialog = true }
                    SwitchRow(Icons.Outlined.History, "Suggest form answers", vm.rememberForms) { vm.changeRememberForms(it) }
                    SetRow(Icons.Outlined.DeleteSweep, "Forget form answers", "What you typed into forms, kept on this phone", chevron = false, last = true) { vm.forgetForms() }
                }
                Head("OPENING FILES")
                GroupCard { SetRow(Icons.Outlined.Preview, "Quick Preview", if (QuickPreview.enabled(ctx)) "On" else "Off", last = true) { preview = true } }
                Head("STORAGE")
                GroupCard {
                    SetRow(Icons.Outlined.Folder, "Save location", vm.library.copyFolder.location, chevron = false) {}
                    SetRow(Icons.Outlined.CleaningServices, "Clear recent files", null, last = true) { clearing = true }
                }
                Head("ABOUT")
                GroupCard {
                    SetRow(Icons.Outlined.Info, "Version", version, chevron = false, trailing = "v$version") {}
                    SetRow(Icons.Outlined.CloudOff, "No internet permission", "Local data only, no network access", chevron = false, last = true) {}
                }
                Spacer(Modifier.height(24.dp))
            }
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter))
    }

    if (pickFilter) AlertDialog(
        onDismissRequest = { pickFilter = false },
        title = { Text("Default filter") },
        text = {
            Column {
                ScanFilter.entries.forEach { f ->
                    Row(
                        Modifier.fillMaxWidth().selectable(f == vm.scanFilter, role = Role.RadioButton) { vm.setScanDefaults(filter = f); pickFilter = false }.heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) { RadioButton(f == vm.scanFilter, null); Spacer(Modifier.width(12.dp)); Text(f.label) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { pickFilter = false }) { Text("Close") } },
    )
    if (signatures) SignaturesDialog(vm) { signatures = false }
    if (idsDialog) DigitalIdsDialog(vm) { idsDialog = false }
    if (naming) {
        var n by remember { mutableStateOf(vm.commentName) }
        AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text("Your name on comments") },
            text = { OutlinedTextField(n, { n = it }, singleLine = true, label = { Text("Name") }) },
            confirmButton = { TextButton(onClick = { vm.changeCommentName(n); naming = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { naming = false }) { Text("Cancel") } },
        )
    }
    if (clearing) AlertDialog(
        onDismissRequest = { clearing = false },
        title = { Text("Clear recent files?") },
        text = { Text("The list of recent files is cleared. The files themselves stay where they are.") },
        confirmButton = { TextButton(onClick = { vm.clearRecents(); clearing = false; vm.say("Recent files cleared") }) { Text("Clear") } },
        dismissButton = { TextButton(onClick = { clearing = false }) { Text("Cancel") } },
    )
    if (preview) QuickPreviewSettings { preview = false }
}

@Composable
private fun Head(text: String) {
    Text(text, color = Palette.Subtle, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp, modifier = Modifier.padding(top = 22.dp, bottom = 8.dp, start = 4.dp))
}

@Composable
private fun SetRow(icon: ImageVector, title: String, sub: String?, chevron: Boolean = true, trailing: String? = null, last: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = chevron, role = Role.Button, onClick = onClick).heightIn(min = 72.dp).padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = Purple, modifier = Modifier.size(26.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Palette.Heading, fontSize = 18.sp)
            if (sub != null) Text(sub, color = Palette.Subtle, fontSize = 15.sp)
        }
        if (trailing != null) Text(trailing, color = Palette.Subtle, fontSize = 16.sp)
        if (chevron) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Palette.Subtle)
    }
    if (!last) HorizontalDivider(color = Line)
}

@Composable
private fun SwitchRow(icon: ImageVector, title: String, on: Boolean, last: Boolean = false, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Switch) { onChange(!on) }.heightIn(min = 72.dp).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = Purple, modifier = Modifier.size(26.dp))
        Spacer(Modifier.width(16.dp))
        Text(title, color = Palette.Heading, fontSize = 18.sp, modifier = Modifier.weight(1f))
        Switch(on, null, colors = SwitchDefaults.colors(checkedTrackColor = Palette.Lime, checkedThumbColor = Color.White))
    }
    if (!last) HorizontalDivider(color = Line)
}

/** The saved signature, with Delete and Draw new. */
@Composable
private fun SignaturesDialog(vm: EditorVM, onDismiss: () -> Unit) {
    var drawing by remember { mutableStateOf(false) }
    var drawingInitials by remember { mutableStateOf(false) }
    if (drawing || drawingInitials) {
        val ini = drawingInitials
        SignatureDialog(onDismiss = { drawing = false; drawingInitials = false }, initials = ini) {
            vm.saveSignature(it, ini); drawing = false; drawingInitials = false
        }
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Signatures") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val sig = vm.signature
                if (sig == null) Text("No signature saved yet. Make one here or with the Sign tool in a PDF.")
                else Box(Modifier.fillMaxWidth().height(110.dp).background(Color.White, Shape16).padding(16.dp)) { SignaturePreview(sig) }
                Text("Initials")
                val ini = vm.initials
                if (ini == null) Text("None saved.")
                else Box(Modifier.fillMaxWidth().height(70.dp).background(Color.White, Shape16).padding(12.dp)) { SignaturePreview(ini) }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { drawingInitials = true }) { Text(if (ini == null) "Make initials" else "Replace initials") }
                    if (ini != null) TextButton(onClick = { vm.deleteInitials() }) { Text("Delete initials") }
                }
            }
        },
        confirmButton = { TextButton(onClick = { drawing = true }) { Text(if (vm.signature == null) "Make one" else "Replace") } },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (vm.signature != null) TextButton(onClick = { vm.deleteSignature() }) { Text("Delete") }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
    )
}

@Composable
fun SignaturePreview(sig: EditorVM.Signature, color: Color = Color(0xFF1B1B1B)) {
    Canvas(Modifier.fillMaxSize()) {
        val w = minOf(size.width, size.height / sig.aspect); val h = w * sig.aspect
        val x0 = (size.width - w) / 2; val y0 = (size.height - h) / 2
        val path = Path().apply { if (sig.fill) fillType = PathFillType.EvenOdd }
        sig.strokes.forEach { s ->
            if (s.isEmpty()) return@forEach
            path.moveTo(x0 + s[0].x * w, y0 + s[0].y * h)
            s.drop(1).forEach { path.lineTo(x0 + it.x * w, y0 + it.y * h) }
            if (sig.fill) path.close()
        }
        if (sig.fill) drawPath(path, color) else drawPath(path, color, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

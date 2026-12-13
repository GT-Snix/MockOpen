package app.folio

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DragIndicator
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun CombineScreen(vm: EditorVM) {
    val c = vm.combine ?: return
    var renaming by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty() && c.items.isEmpty()) { vm.endCombine(); return@rememberLauncherForActivityResult }
        val left = c.add(uris)
        if (left > 0) vm.say("Only ${CombineSession.MAX} files can be combined at once; $left weren't added")
    }
    fun add() = pick.launch(arrayOf("application/pdf", "image/*", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/vnd.openxmlformats-officedocument.presentationml.presentation"))
    LaunchedEffect(Unit) { if (c.items.isEmpty()) add() }
    fun leave() { if (c.items.isEmpty()) vm.endCombine() else confirmLeave = true }
    BackHandler { leave() }

    Column(Modifier.fillMaxSize().background(Palette.Background).windowInsetsPadding(WindowInsets.safeDrawing)) {
        TopBar("Combine files", ::leave, chip = "${c.items.size} of ${CombineSession.MAX}")
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
            ReorderGrid(c.items.size, columns = 1, canMove = { true }, onMove = c::move) { i, lifted -> ItemRow(c, i, lifted) }
            Spacer(Modifier.height(12.dp))
            if (c.items.size < CombineSession.MAX) Row(
                Modifier.fillMaxWidth().heightIn(min = 60.dp).dashed().clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button, onClick = ::add),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Add, null, tint = Color(0xFFB9A6F0))
                Spacer(Modifier.width(8.dp))
                Text("Add file", color = Color(0xFFB9A6F0), fontSize = 17.sp)
            }
            if (c.items.size == 1) Text("Add at least one more file.", color = Palette.Subtle, fontSize = 14.sp, modifier = Modifier.padding(top = 12.dp))
            Text("Hold a file and drag it to change the order. PDFs, pictures, Word files, spreadsheets and slides.", color = Palette.Subtle, fontSize = 14.sp, modifier = Modifier.padding(top = 12.dp))
        }
        Column(Modifier.clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).background(Palette.Card).padding(16.dp)) {
            Row(
                Modifier.fillMaxWidth().clip(Shape16).background(Palette.Background).border(1.dp, Line, Shape16)
                    .clickable(role = Role.Button, onClickLabel = "Rename") { renaming = true }.heightIn(min = 56.dp).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.AutoMirrored.Outlined.InsertDriveFile, null, tint = Palette.Subtle)
                Spacer(Modifier.width(12.dp))
                Text(c.name, color = Palette.Heading, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Icon(Icons.Outlined.Edit, "Rename", tint = Palette.Subtle, modifier = Modifier.size(20.dp))
            }
            Text(
                "${c.items.size} file${if (c.items.size == 1) "" else "s"} • ${c.pageCount} page${if (c.pageCount == 1) "" else "s"}",
                color = Palette.Subtle, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp, start = 4.dp),
            )
            Spacer(Modifier.height(12.dp))
            LimeButton("Combine into PDF", Modifier.fillMaxWidth(), enabled = c.ready) { vm.saveCombine() }
        }
    }
    if (renaming) RenameDialog("Name the combined file", c.name, { renaming = false }) { c.name = it; renaming = false }
    if (confirmLeave) AlertDialog(
        onDismissRequest = { confirmLeave = false },
        title = { Text("Stop combining?") },
        text = { Text("The files stay where they are; only this list is cleared.") },
        confirmButton = { TextButton(onClick = { confirmLeave = false; vm.endCombine() }) { Text("Stop") } },
        dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("Keep going") } },
    )
}

@Composable
private fun ItemRow(c: CombineSession, i: Int, lifted: Boolean) {
    val item = c.items[i]
    Row(
        Modifier.fillMaxWidth().clip(Shape16).background(Palette.Card).border(if (lifted) 2.dp else 1.dp, if (lifted) Purple else Line, Shape16)
            .heightIn(min = 76.dp).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("${i + 1}", color = Palette.Subtle, fontSize = 16.sp, modifier = Modifier.width(22.dp))
        KindPage(item.kind, 38.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(item.name, color = Palette.Heading, fontSize = 17.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            when {
                item.problem != null -> Text(item.problem, color = Color(0xFFFF8A80), fontSize = 14.sp)
                item.pages == null -> Text("Counting pages…", color = Palette.Subtle, fontSize = 14.sp)
                else -> Text("${item.pages} page" + if (item.pages == 1) "" else "s", color = Palette.Subtle, fontSize = 14.sp)
            }
        }
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { Icon(Icons.Outlined.DragIndicator, "Hold to move", tint = Palette.Subtle) }
        IconButton(onClick = { c.remove(i) }) { Icon(Icons.Outlined.Close, "Remove ${item.name}", tint = Palette.Subtle) }
    }
}

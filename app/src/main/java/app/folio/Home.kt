package app.folio

import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class Tab(val label: String, val icon: ImageVector) {
    Home("Home", Icons.Outlined.Home), Files("Files", Icons.Outlined.Folder), Tools("Tools", Icons.Outlined.GridView),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Home(vm: EditorVM) {
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<CopyFolder.Entry?>(null) }
    var pendingTool by rememberSaveable { mutableStateOf<EditorVM.StartWith?>(null) }

    val openPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { vm.requestOpen(it, OpenFrom.Picker) }
    }
    // A tool on Home or in Tools that works on a PDF: pick one, open it, start with the tool.
    val openForTool = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { vm.startWith = pendingTool; vm.requestOpen(uri, OpenFrom.Picker) }
        pendingTool = null
    }
    val pickAgain = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val lost = vm.lostRecent
        if (uri != null && lost != null) vm.replaceLost(lost, uri) else vm.lostRecent = null
    }
    val pickImages = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { uris ->
        if (uris.isNotEmpty()) vm.openImages(uris)
    }
    val snack = rememberMessages(vm)
    val actions = HomeActions(
        open = { openPdf.launch(arrayOf("*/*")) },
        scan = { vm.startScan() },
        create = { creating = true },
        images = { pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        combine = { vm.startCombine() },
        blank = { vm.newBlank() },
        tool = { t -> pendingTool = t; openForTool.launch(arrayOf("application/pdf")) },
        allTools = { tab = Tab.Tools },
        text = { md -> vm.newText(md) },
        word = { vm.newWord() },
        sheet = { vm.newSheet() },
    )

    // A home-screen shortcut asked for a picker.
    LaunchedEffect(vm.homeAction) {
        when (vm.homeAction) {
            EditorVM.HomeAction.Open -> actions.open()
            EditorVM.HomeAction.Images -> actions.images()
            null -> {}
        }
        vm.homeAction = null
    }

    if (settings) {
        SettingsScreen(vm, onBack = { settings = false })
        return
    }
    BackHandler(enabled = tab != Tab.Home) { tab = Tab.Home }

    Box(Modifier.fillMaxSize().background(Palette.Background).windowInsetsPadding(WindowInsets.safeDrawing)) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                when (tab) {
                    Tab.Home -> HomeTab(vm, actions, onSettings = { settings = true })
                    Tab.Files -> FilesTab(vm, onDelete = { deleting = it })
                    Tab.Tools -> ToolsTab(actions)
                }
            }
            BottomBar(tab) { tab = it }
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(bottom = 80.dp))
    }

    if (creating) {
        ModalBottomSheet(onDismissRequest = { creating = false }, containerColor = Palette.Card) {
            CreateSheet(actions, onClose = { creating = false })
        }
    }
    deleting?.let { f ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${f.name}?") },
            text = { Text("It will be removed from ${f.location} for good. The original in WhatsApp or the app you opened it from is not affected.") },
            confirmButton = { TextButton(onClick = { vm.deleteFile(f); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
    vm.lostRecent?.let { lost ->
        AlertDialog(
            onDismissRequest = { vm.lostRecent = null },
            title = { Text("Can't open ${lost.name}") },
            text = { Text("MockOpen no longer has permission to read this file. Pick it again to reopen it; it will replace this entry in Recent.") },
            confirmButton = { TextButton(onClick = { pickAgain.launch(arrayOf("*/*")) }) { Text("Pick file again") } },
            dismissButton = { TextButton(onClick = { vm.lostRecent = null }) { Text("Cancel") } },
        )
    }
}

private class HomeActions(
    val open: () -> Unit, val scan: () -> Unit, val create: () -> Unit, val images: () -> Unit,
    val combine: () -> Unit, val blank: () -> Unit, val tool: (EditorVM.StartWith?) -> Unit, val allTools: () -> Unit,
    val text: (markdown: Boolean) -> Unit, val word: () -> Unit, val sheet: () -> Unit,
)

// ---------------------------------------------------------------- Home tab

@Composable
private fun HomeTab(vm: EditorVM, a: HomeActions, onSettings: () -> Unit) {
    val recents = vm.library.recents
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 24.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("MockOpen", color = Palette.Heading, fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).semantics { heading() })
                IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, "Settings", tint = Purple, modifier = Modifier.size(28.dp)) }
            }
            Spacer(Modifier.height(16.dp))
            Hero(a)
            Spacer(Modifier.height(16.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ToolCard("Images to PDF", art = R.drawable.art_tool_images_to_pdf, onClick = a.images)
                ToolCard("Combine", art = R.drawable.art_tool_combine, onClick = a.combine)
                ToolCard("Sign", art = R.drawable.art_tool_sign) { a.tool(EditorVM.StartWith.Sign) }
                ToolCard("All tools", icon = Icons.Outlined.Apps, onClick = a.allTools)
            }
            Spacer(Modifier.height(28.dp))
            if (recents.isNotEmpty()) {
                Text("PICK UP WHERE YOU LEFT OFF", color = Palette.Heading, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
                Spacer(Modifier.height(8.dp))
            } else EmptyState()
        }
        items(recents, key = { it.uri }) { r -> RecentRow(vm, r) }
    }
}

@Composable
private fun Hero(a: HomeActions) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Purple).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(painterResource(R.drawable.art_hero_folder), contentDescription = null, modifier = Modifier.size(112.dp))
        Spacer(Modifier.height(4.dp))
        LimeButton("Open a file", Modifier.fillMaxWidth(), icon = Icons.Outlined.FolderOpen, onClick = a.open)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            HeroButton("Scan", Icons.Outlined.DocumentScanner, Modifier.weight(1f), a.scan)
            HeroButton("Create", Icons.AutoMirrored.Outlined.NoteAdd, Modifier.weight(1f), a.create)
        }
    }
}

@Composable
private fun HeroButton(text: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.heightIn(min = 52.dp).clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.18f))
            .border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(14.dp)).clickable(role = Role.Button, onClick = onClick),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(text, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun ToolCard(label: String, art: Int? = null, icon: ImageVector? = null, onClick: () -> Unit) {
    Column(
        Modifier.width(134.dp).height(112.dp).clip(Shape16).background(Palette.Card).border(1.dp, Line, Shape16)
            .clickable(role = Role.Button, onClick = onClick).padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        if (art != null) Image(painterResource(art), null, Modifier.size(56.dp))
        else if (icon != null) Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) { Icon(icon, null, tint = Purple, modifier = Modifier.size(36.dp)) }
        Spacer(Modifier.height(8.dp))
        Text(label, color = Palette.Heading, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun EmptyState() {
    Column(Modifier.fillMaxWidth().padding(top = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Image(painterResource(R.drawable.art_empty_folder), contentDescription = null, modifier = Modifier.size(180.dp, 150.dp))
        Spacer(Modifier.height(16.dp))
        Text("Nothing here yet", color = Palette.Heading, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text("Open a file to get started.", color = Palette.Subtle, fontSize = 16.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun RecentRow(vm: EditorVM, r: Library.Recent) {
    val ctx = LocalContext.current
    val size by produceState<Long?>(null, r.uri) { value = withContext(Dispatchers.IO) { vm.library.sizeOf(r) } }
    val meta = listOfNotNull(size?.let { Formatter.formatShortFileSize(ctx, it) }, whenText(ctx, r.time).ifEmpty { null }).joinToString(" • ")
    FileRowBase(
        kind = FileKind.of(r.name), name = r.name, meta = meta, onOpen = { vm.openRecent(r) },
        menu = listOf(
            "Open" to { vm.openRecent(r) },
            "Share" to { sendFile(ctx, Uri.parse(r.uri), r.name, openWith = false) },
            "Open with" to { sendFile(ctx, Uri.parse(r.uri), r.name, openWith = true) },
            "Remove from recent" to { vm.library.forget(r) },
        ),
    )
}

@Composable
private fun FileRowBase(kind: FileKind, name: String, meta: String, onOpen: () -> Unit, menu: List<Pair<String, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Open", onClick = onOpen).heightIn(min = 72.dp).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KindTile(kind)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(name, color = Palette.Heading, fontSize = 17.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (meta.isNotEmpty()) Text(meta, color = Palette.Subtle, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box {
            IconButton(onClick = { open = true }) { Icon(Icons.Outlined.MoreHoriz, "More options for $name", tint = Purple) }
            DropdownMenu(open, onDismissRequest = { open = false }) {
                menu.forEach { (label, act) -> DropdownMenuItem(text = { Text(label) }, onClick = { open = false; act() }) }
            }
        }
    }
}

// ---------------------------------------------------------------- Files tab

@Composable
private fun FilesTab(vm: EditorVM, onDelete: (CopyFolder.Entry) -> Unit) {
    val ctx = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var byName by rememberSaveable { mutableStateOf(false) }
    val q = query.trim()
    val recents = vm.library.recents.filter { q.isEmpty() || it.name.contains(q, true) }.let { l -> if (byName) l.sortedBy { it.name.lowercase() } else l }
    val copies = vm.library.copies.filter { q.isEmpty() || it.name.contains(q, true) }.let { l -> if (byName) l.sortedBy { it.name.lowercase() } else l.sortedByDescending { it.modified } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 24.dp)) {
        item {
            Text("Files", color = Palette.Heading, fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, shape = Shape16,
                placeholder = { Text("Search your files") }, leadingIcon = { Icon(Icons.Outlined.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, "Clear search") } },
            )
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Sort:", color = Palette.Subtle, fontSize = 14.sp)
                TextButton(onClick = { byName = false }) { Text("Recent first", color = if (!byName) Palette.Lime else Palette.Subtle) }
                TextButton(onClick = { byName = true }) { Text("Name", color = if (byName) Palette.Lime else Palette.Subtle) }
            }
            Section("RECENT")
            if (recents.isEmpty()) Note(if (q.isEmpty()) "Files you open show up here." else "No recent file matches.")
        }
        items(recents, key = { "r:" + it.uri }) { r -> RecentRow(vm, r) }
        item {
            Section("MOCKOPEN FILES")
            Note(
                if (vm.library.copyFolder.shared) "Scans, combined files and PDFs you open from WhatsApp, Gmail and other apps are kept in ${vm.library.copyFolder.location} on your phone."
                else "Scans, combined files and PDFs you open from other apps are kept inside MockOpen.",
            )
        }
        items(copies, key = { "f:" + it.uri }) { f ->
            FileRowBase(
                kind = FileKind.of(f.name), name = f.name,
                meta = Formatter.formatShortFileSize(ctx, f.bytes) + " • " + whenText(ctx, f.modified),
                onOpen = { vm.openFile(f) },
                menu = listOf(
                    "Open" to { vm.openFile(f) },
                    "Share" to { sendFile(ctx, f.uri, f.name, openWith = false) },
                    "Open with" to { sendFile(ctx, f.uri, f.name, openWith = true) },
                    "Delete" to { onDelete(f) },
                ),
            )
        }
    }
}

@Composable
private fun Section(title: String) {
    Spacer(Modifier.height(20.dp))
    Text(title, color = Palette.Subtle, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.4.sp, modifier = Modifier.semantics { heading() })
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun Note(text: String) { Text(text, color = Palette.Subtle, fontSize = 14.sp, modifier = Modifier.padding(bottom = 6.dp)) }

// ---------------------------------------------------------------- Tools tab

@Composable
private fun ToolsTab(a: HomeActions) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 24.dp)) {
        item {
            Text("Tools", color = Palette.Heading, fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
            Section("CREATE")
            GroupCard {
                ToolRow("Scan a document", "Take photos of paper and save them as a PDF", Icons.Outlined.DocumentScanner, a.scan)
                ToolRow("Images to PDF", "Turn photos into one PDF", R.drawable.art_tool_images_to_pdf, a.images)
                ToolRow("Combine files", "Join up to 12 PDFs and pictures into one PDF", R.drawable.art_tool_combine, a.combine)
                ToolRow("Blank PDF", "Start from an empty A4 page", Icons.AutoMirrored.Outlined.NoteAdd, a.blank)
                ToolRow("Word document", "Write with headings, lists and bold; saved as .docx", Icons.Outlined.EditNote) { a.word() }
                ToolRow("Spreadsheet", "Numbers and formulas in cells; saved as .xlsx", Icons.Outlined.EditNote) { a.sheet() }
                ToolRow("Text file", "Write plain text or code; save it, or make it a PDF", Icons.Outlined.EditNote) { a.text(false) }
                ToolRow("Markdown note", "Headings, lists and tables, with a preview", Icons.Outlined.EditNote, last = true) { a.text(true) }
            }
            Section("WORK ON A PDF")
            GroupCard {
                ToolRow("Sign", "Draw or type your signature on a PDF", R.drawable.art_tool_sign) { a.tool(EditorVM.StartWith.Sign) }
                ToolRow("Fill in a form", "Type into a PDF's form fields", Icons.Outlined.EditNote) { a.tool(null) }
                ToolRow("Organize pages", "Reorder, rotate, delete and extract pages", Icons.Outlined.GridView) { a.tool(EditorVM.StartWith.Organize) }
                ToolRow("Make smaller", "A smaller copy for upload limits", Icons.Outlined.Compress) { a.tool(EditorVM.StartWith.Compress) }
                ToolRow("Password", "Add, change or remove a PDF's password", Icons.Outlined.Lock, last = true) { a.tool(EditorVM.StartWith.Password) }
            }
        }
    }
}

@Composable
private fun ToolRow(title: String, body: String, icon: Any, onClick: () -> Unit, last: Boolean = false) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 68.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            when (icon) {
                is Int -> Image(painterResource(icon), null, Modifier.size(40.dp))
                is ImageVector -> Icon(icon, null, tint = Purple, modifier = Modifier.size(28.dp))
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Palette.Heading, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            Text(body, color = Palette.Subtle, fontSize = 14.sp)
        }
    }
    if (!last) androidx.compose.material3.HorizontalDivider(color = Line)
}

@Composable
private fun ToolRow(title: String, body: String, icon: Any, last: Boolean = false, onClick: () -> Unit) = ToolRow(title, body, icon, onClick, last)

// ---------------------------------------------------------------- bottom bar and Create sheet

@Composable
private fun BottomBar(current: Tab, onPick: (Tab) -> Unit) {
    Column {
        androidx.compose.material3.HorizontalDivider(color = Line)
        Row(Modifier.fillMaxWidth().height(68.dp)) {
            Tab.entries.forEach { t ->
                val on = t == current
                Column(
                    Modifier.weight(1f).fillMaxSize().clickable(role = Role.Tab, onClickLabel = t.label) { onPick(t) },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    Icon(t.icon, null, tint = if (on) Palette.Lime else Palette.Subtle, modifier = Modifier.size(26.dp))
                    Text(t.label, color = if (on) Palette.Lime else Palette.Subtle, fontSize = 14.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
        }
    }
}

@Composable
private fun CreateSheet(a: HomeActions, onClose: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Create", color = Palette.Heading, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "Close", tint = Palette.Heading) }
        }
        Spacer(Modifier.height(12.dp))
        GroupCard(Modifier.background(Palette.Background)) {
            CreateRow("Blank PDF", { KindPage(FileKind.Pdf, 40.dp) }) { onClose(); a.blank() }
            CreateRow("Word document", { KindPage(FileKind.Word, 40.dp) }) { onClose(); a.word() }
            CreateRow("Spreadsheet", { KindPage(FileKind.Sheet, 40.dp) }) { onClose(); a.sheet() }
            CreateRow("Text file", { KindPage(FileKind.Code, 40.dp) }) { onClose(); a.text(false) }
            CreateRow("Markdown note", { KindPage(FileKind.Markdown, 40.dp) }) { onClose(); a.text(true) }
            CreateRow("Images to PDF", { Image(painterResource(R.drawable.art_tool_images_to_pdf), null, Modifier.size(44.dp)) }) { onClose(); a.images() }
            CreateRow("Scan a document", { Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Icon(Icons.Outlined.DocumentScanner, null, tint = Purple, modifier = Modifier.size(30.dp)) } }) { onClose(); a.scan() }
            CreateRow("Combine files", { Image(painterResource(R.drawable.art_tool_combine), null, Modifier.size(44.dp)) }, last = true) { onClose(); a.combine() }
        }
    }
}

@Composable
private fun CreateRow(label: String, icon: @Composable () -> Unit, last: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 72.dp).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { icon() }
        Spacer(Modifier.width(16.dp))
        Text(label, color = Palette.Heading, fontSize = 18.sp)
    }
    if (!last) androidx.compose.material3.HorizontalDivider(color = Line)
}

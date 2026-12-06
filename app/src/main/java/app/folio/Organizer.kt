package app.folio

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.RotateLeft
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Organizer(vm: EditorVM) {
    var sel by remember { mutableStateOf(setOf<Long>()) }
    var addMenu by remember { mutableStateOf(false) }
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(vm.message) { vm.message?.let { snack.showSnackbar(it); vm.message = null } }

    // Drop selections for pages that no longer exist (after delete / undo).
    val live = vm.pages.map { it.key }.toSet()
    if (!live.containsAll(sel)) sel = sel intersect live

    val insertAt = (vm.pages.indexOfLast { it.key in sel }.takeIf { it >= 0 } ?: (vm.pages.size - 1)) + 1
    val insertPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { vm.insertPdf(it, insertAt) }
    }
    val insertImages = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { uris ->
        if (uris.isNotEmpty()) vm.insertImages(uris, insertAt)
    }
    val extract = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        uri?.let { vm.exportPages(sel, it) }
    }

    BackHandler { if (sel.isNotEmpty()) sel = emptySet() else vm.organizing = false }

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                navigationIcon = {
                    IconButton(onClick = { vm.organizing = false }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
                },
                title = { Text(if (sel.isEmpty()) "Pages" else "${sel.size} selected") },
                actions = {
                    IconButton(onClick = {
                        sel = if (sel.size == vm.pages.size) emptySet() else vm.pages.map { it.key }.toSet()
                    }) { Icon(Icons.Outlined.SelectAll, "Select all") }
                    Box {
                        IconButton(onClick = { addMenu = true }) { Icon(Icons.Outlined.Add, "Add pages") }
                        DropdownMenu(addMenu, onDismissRequest = { addMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("Pages from a PDF") },
                                leadingIcon = { Icon(Icons.Outlined.PictureAsPdf, null) },
                                onClick = { addMenu = false; insertPdf.launch(arrayOf("application/pdf")) },
                            )
                            DropdownMenuItem(
                                text = { Text("Images") },
                                leadingIcon = { Icon(Icons.Outlined.Image, null) },
                                onClick = {
                                    addMenu = false
                                    insertImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Blank page") },
                                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.NoteAdd, null) },
                                onClick = { addMenu = false; vm.insertBlank(insertAt) },
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            Column(Modifier.background(MaterialTheme.colorScheme.surface).navigationBarsPadding()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                val on = sel.isNotEmpty()
                Row(Modifier.fillMaxWidth().padding(4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    BarButton(Icons.AutoMirrored.Outlined.RotateLeft, "Left", on) { vm.rotate(sel, -90) }
                    BarButton(Icons.AutoMirrored.Outlined.RotateRight, "Right", on) { vm.rotate(sel, 90) }
                    BarButton(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Earlier", on) { vm.move(sel, -1) }
                    BarButton(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "Later", on) { vm.move(sel, 1) }
                    BarButton(Icons.Outlined.ContentCopy, "Copy", on) { vm.duplicate(sel) }
                    BarButton(Icons.Outlined.FileUpload, "Extract", on) {
                        extract.launch(vm.name.removeSuffix(".pdf") + " (pages).pdf")
                    }
                    BarButton(Icons.Outlined.Delete, "Delete", on) { vm.deletePages(sel); sel = emptySet() }
                }
            }
        },
    ) { padding ->
        BoxWithConstraints(Modifier.padding(padding).fillMaxSize().background(deskColor())) {
            val density = LocalDensity.current
            val cols = (maxWidth / 120.dp).toInt().coerceAtLeast(2)
            val cellPx = with(density) { ((maxWidth - 16.dp * (cols + 1)) / cols).toPx() * 0.86f }
            LazyVerticalGrid(
                columns = GridCells.Fixed(cols),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                itemsIndexed(vm.pages, key = { _, p -> p.key }) { i, p ->
                    val picked = p.key in sel
                    Column(
                        Modifier.clip(MaterialTheme.shapes.medium)
                            .background(if (picked) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                            .clickable { sel = if (picked) sel - p.key else sel + p.key }
                            .padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        // Fit landscape and portrait pages into the same cell.
                        val odd = p.rot % 180 != 0
                        val aspect = if (odd) p.w / p.h else p.h / p.w
                        val w = if (aspect > 1.42f) cellPx * 1.42f / aspect else cellPx
                        Box(contentAlignment = Alignment.TopEnd) {
                            PageView(page = p, source = vm.sources[p.sourceId], displayWidthPx = w)
                            if (picked) Box(
                                Modifier.padding(4.dp).size(22.dp).clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary)
                                    .border(1.5.dp, Color.White, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Outlined.Check, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onPrimary) }
                        }
                        Text(
                            "${i + 1}",
                            Modifier.padding(top = 6.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BarButton(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    val tint = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
    Column(
        Modifier.clip(MaterialTheme.shapes.medium).clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, label, tint = tint)
        Text(label, style = MaterialTheme.typography.labelSmall, color = tint)
    }
}

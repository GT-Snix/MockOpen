package app.folio

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material.icons.outlined.Settings
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val CardShape = RoundedCornerShape(20.dp)
private val TileShape = RoundedCornerShape(12.dp)

@Composable
fun Home(vm: EditorVM) {
    val openPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { vm.requestOpen(it, OpenFrom.Picker) }
    }
    val pickAgain = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val lost = vm.lostRecent
        if (uri != null && lost != null) vm.replaceLost(lost, uri) else vm.lostRecent = null
    }
    val pickImages = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { uris ->
        if (uris.isNotEmpty()) vm.openImages(uris)
    }
    val snack = rememberMessages(vm)
    var deleting by remember { mutableStateOf<CopyFolder.Entry?>(null) }
    var previewSettings by remember { mutableStateOf(false) }

    // A home-screen shortcut asked for a picker.
    LaunchedEffect(vm.homeAction) {
        when (vm.homeAction) {
            EditorVM.HomeAction.Open -> openPdf.launch(arrayOf("application/pdf"))
            EditorVM.HomeAction.Images -> pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            null -> {}
        }
        vm.homeAction = null
    }

    Box(Modifier.fillMaxSize().background(Palette.Background).windowInsetsPadding(WindowInsets.safeDrawing)) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 40.dp, bottom = 24.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "MockOpen",
                        style = Type.Display,
                        color = Palette.Heading,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                    IconButton(onClick = { previewSettings = true }) {
                        Icon(Icons.Outlined.Settings, "Settings", tint = Palette.Subtle)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("Read, mark up and make PDFs.", style = Type.Tagline, color = Palette.Subtle)
                Spacer(Modifier.height(32.dp))

                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ActionCard(
                        icon = Icons.Outlined.FolderOpen,
                        iconLabel = "Folder",
                        title = "Open a PDF",
                        subtitle = "From your phone, Drive or Downloads",
                        hero = true,
                    ) { openPdf.launch(arrayOf("application/pdf")) }
                    ActionCard(
                        icon = Icons.Outlined.PhotoLibrary,
                        iconLabel = "Photos",
                        title = "Images to PDF",
                        subtitle = "Turn photos or scans into one PDF",
                    ) { pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                    ActionCard(
                        icon = Icons.AutoMirrored.Outlined.NoteAdd,
                        iconLabel = "New page",
                        title = "Blank PDF",
                        subtitle = "Start from an empty A4 page",
                    ) { vm.newBlank() }
                }

                Spacer(Modifier.height(40.dp))
                Text(
                    "RECENT",
                    style = Type.Overline,
                    color = Palette.Subtle,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.height(8.dp))
                if (vm.library.recents.isEmpty()) EmptyRecents()
            }
            items(vm.library.recents, key = { it.uri }) { r ->
                RecentRow(
                    recent = r,
                    details = { vm.library.sizeOf(r) to vm.library.locationOf(r) },
                    onOpen = { vm.openRecent(r) },
                    onRemove = { vm.library.forget(r) },
                )
            }
            item {
                Spacer(Modifier.height(40.dp))
                Text(
                    "MOCKOPEN FILES",
                    style = Type.Overline,
                    color = Palette.Subtle,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    if (vm.library.copyFolder.shared) "PDFs you open from WhatsApp, Gmail and other apps are kept here, in ${vm.library.copyFolder.location} on your phone."
                    else "PDFs you open from WhatsApp, Gmail and other apps are kept here, inside MockOpen.",
                    style = Type.CardBody,
                    color = Palette.Subtle,
                )
                Spacer(Modifier.height(8.dp))
            }
            items(vm.library.copies, key = { "f:" + it.uri }) { f ->
                FileRow(f, onOpen = { vm.openFile(f) }, onDelete = { deleting = f })
            }
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter))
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
                confirmButton = { TextButton(onClick = { pickAgain.launch(arrayOf("application/pdf")) }) { Text("Pick file again") } },
                dismissButton = { TextButton(onClick = { vm.lostRecent = null }) { Text("Cancel") } },
            )
        }
    }
    if (previewSettings) QuickPreviewSettings { previewSettings = false }
}

/**
 * The hero card is lime, and it also differs in shape: its arrow sits in a filled
 * circle while the others end in a plain chevron, so it doesn't rely on colour alone.
 */
@Composable
private fun ActionCard(
    icon: ImageVector,
    iconLabel: String,
    title: String,
    subtitle: String,
    hero: Boolean = false,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.98f else 1f, tween(100), label = "scale")
    val shade by animateFloatAsState(if (pressed) 0.14f else 0f, tween(100), label = "shade")

    val container = if (hero) Palette.Lime else Palette.Card
    val titleColor = if (hero) Palette.OnLime else Palette.Heading
    val bodyColor = if (hero) Palette.OnLime else Palette.Subtle

    Row(
        Modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CardShape)
            .background(container)
            .then(if (hero) Modifier else Modifier.border(1.dp, Palette.Divider, CardShape))
            .drawWithContent {
                drawContent()
                drawRect(Palette.Background.copy(alpha = shade))
            }
            .clickable(interaction, indication = null, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(44.dp).clip(TileShape).background(if (hero) Palette.OnLime else Palette.Divider),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = iconLabel,
                tint = if (hero) Palette.Lime else Palette.IconOnCard,
                modifier = Modifier.size(24.dp),
            )
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.CardTitle, color = titleColor)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, style = Type.CardBody, color = bodyColor)
        }
        Spacer(Modifier.width(12.dp))
        if (hero) {
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(Palette.OnLime),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.AutoMirrored.Outlined.ArrowForward,
                    contentDescription = "Main action",
                    tint = Palette.Lime,
                    modifier = Modifier.size(20.dp),
                )
            }
        } else {
            Icon(
                Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = "Go",
                tint = Palette.Subtle,
            )
        }
    }
}

@Composable
private fun RecentRow(
    recent: Library.Recent,
    details: () -> Pair<Long?, String?>,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
) {
    val ctx = LocalContext.current
    val info by produceState<Pair<Long?, String?>>(null to null, recent.uri) { value = withContext(Dispatchers.IO) { details() } }
    val meta = listOfNotNull(
        info.first?.let { Formatter.formatShortFileSize(ctx, it) },
        recent.time.takeIf { it > 0 }?.let {
            "Opened " + DateUtils.formatDateTime(
                ctx, it, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH,
            )
        },
        info.second,
    ).joinToString("  ·  ").ifEmpty { "PDF" }

    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClickLabel = "Open", onClick = onOpen)
                .heightIn(min = 64.dp)
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Outlined.PictureAsPdf,
                contentDescription = "PDF file",
                tint = Palette.Violet,
                modifier = Modifier.size(24.dp),
            )
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    recent.name,
                    style = Type.RowTitle,
                    color = Palette.Heading,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    meta,
                    style = Type.CardBody,
                    color = Palette.Subtle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onRemove, modifier = Modifier.size(48.dp)) {
                Icon(
                    Icons.Outlined.Close,
                    contentDescription = "Remove ${recent.name} from recent files",
                    tint = Palette.Subtle,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        HorizontalDivider(thickness = 1.dp, color = Palette.Divider)
    }
}

/** One of MockOpen's own files: name, size and where it is on the phone. */
@Composable
private fun FileRow(file: CopyFolder.Entry, onOpen: () -> Unit, onDelete: () -> Unit) {
    val ctx = LocalContext.current
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClickLabel = "Open", onClick = onOpen)
                .heightIn(min = 64.dp)
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Folder, contentDescription = "MockOpen file", tint = Palette.Violet, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(file.name, style = Type.RowTitle, color = Palette.Heading, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    Formatter.formatShortFileSize(ctx, file.bytes) + "  ·  " + file.location,
                    style = Type.CardBody,
                    color = Palette.Subtle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Outlined.Delete, contentDescription = "Delete ${file.name}", tint = Palette.Subtle, modifier = Modifier.size(20.dp))
            }
        }
        HorizontalDivider(thickness = 1.dp, color = Palette.Divider)
    }
}

@Composable
private fun EmptyRecents() {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            Icons.Outlined.History,
            contentDescription = "No recent files",
            tint = Palette.Violet,
            modifier = Modifier.size(32.dp),
        )
        Spacer(Modifier.height(12.dp))
        Text(
            "No recent files. Open a PDF to get started.",
            style = Type.CardBody,
            color = Palette.Subtle,
            textAlign = TextAlign.Center,
        )
    }
}

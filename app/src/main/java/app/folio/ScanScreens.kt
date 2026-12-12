package app.folio

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DragIndicator
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.RotateRight
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.hypot
import kotlin.math.roundToInt

/** The scanner: the phone's camera app takes each page, then Adjust corners, then the list of pages. */
@Composable
fun ScanFlow(vm: EditorVM) {
    val s = vm.scan ?: return
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        s.shotTaken(ok, vm.scanFilter, vm.scanShadows) { vm.endScan() }
    }
    fun shoot(replace: Int? = null) = runCatching { camera.launch(s.cameraTarget(replace)) }
        .onFailure { vm.say("No camera app found on this phone"); if (s.pages.isEmpty()) vm.endScan() }

    LaunchedEffect(Unit) { if (s.starting && s.pages.isEmpty() && s.shot == null) shoot() }

    Box(Modifier.fillMaxSize().background(Palette.Background).windowInsetsPadding(WindowInsets.safeDrawing)) {
        val editing = s.editing?.takeIf { it in s.pages.indices }
        when {
            editing != null -> AdjustScreen(
                s, editing,
                onBack = { s.editing = null },
                onRetake = { shoot(editing) },
                onNext = { if (editing == s.pages.lastIndex) shoot() else s.editing = null },
            )
            s.pages.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> PagesScreen(vm, s, onAdd = { shoot() })
        }
    }
}

// ---------------------------------------------------------------- Adjust corners

@Composable
private fun AdjustScreen(s: ScanSession, index: Int, onBack: () -> Unit, onRetake: () -> Unit, onNext: () -> Unit) {
    BackHandler(onBack = onBack)
    val page = s.pages[index]
    val photo = s.photos[page.id]
    val thumbs by produceState<Map<ScanFilter, ImageBitmap>>(emptyMap(), page.id, page.corners.contentHashCode(), page.shadows) { value = s.filterThumbs(page) }

    Column(Modifier.fillMaxSize()) {
        TopBar("Adjust corners", onBack, chip = "Page ${index + 1} of ${s.pages.size}") {
            IconButton(onClick = { s.update(index) { it.copy(corners = ScanEngine.turn(it.corners)) } }) {
                Icon(Icons.Outlined.RotateRight, "Turn the page", tint = Palette.Heading)
            }
        }
        Box(
            Modifier.weight(1f).fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(24.dp)).background(Palette.Card).border(1.dp, Line, RoundedCornerShape(24.dp)).padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (photo == null) CircularProgressIndicator()
            else CornerEditor(photo, page.corners) { c -> s.update(index) { it.copy(corners = c) } }
        }
        LazyRow(Modifier.fillMaxWidth(), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(ScanFilter.entries) { f ->
                val on = f == page.filter
                Column(
                    Modifier.width(96.dp).clip(RoundedCornerShape(14.dp)).background(Palette.Card)
                        .border(if (on) 2.dp else 1.dp, if (on) Palette.Lime else Line, RoundedCornerShape(14.dp))
                        .clickable(role = Role.RadioButton, onClickLabel = f.label) { s.update(index) { it.copy(filter = f) } }.padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.size(64.dp, 76.dp).clip(RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
                        thumbs[f]?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(f.label, color = if (on) Palette.Lime else Palette.Heading, fontSize = 13.sp, maxLines = 1, softWrap = false)
                }
            }
        }
        Row(
            Modifier.padding(16.dp).fillMaxWidth().clip(Shape16).background(Palette.Card).border(1.dp, Line, Shape16)
                .clickable(role = Role.Switch) { s.update(index) { it.copy(shadows = !it.shadows) } }.heightIn(min = 60.dp).padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Remove shadows", color = Palette.Heading, fontSize = 17.sp, modifier = Modifier.weight(1f))
            Switch(page.shadows, null, colors = SwitchDefaults.colors(checkedTrackColor = Palette.Lime, checkedThumbColor = Palette.Background))
        }
        Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlineButton("Retake", Modifier.weight(1f), onRetake)
            LimeButton(if (index == s.pages.lastIndex) "Next page" else "Done", Modifier.weight(1.3f), arrow = index == s.pages.lastIndex, onClick = onNext)
        }
    }
}

/**
 * The photo with its four corners. Dragging a corner shows a magnifier on the other side of the photo,
 * so the finger doesn't hide where the corner is going.
 */
@Composable
private fun CornerEditor(photo: ImageBitmap, corners: FloatArray, onChange: (FloatArray) -> Unit) {
    val aspect = photo.width.toFloat() / photo.height
    var c by remember(corners.contentHashCode()) { mutableStateOf(corners.copyOf()) }
    var dragging by remember { mutableIntStateOf(-1) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    val lime = Palette.Lime
    val density = LocalDensity.current
    val grab = with(density) { 36.dp.toPx() }

    Box(
        Modifier.aspectRatio(aspect, matchHeightConstraintsFirst = aspect < 1f).onSizeChanged { box = it }
            .semantics { contentDescription = "Page photo. Drag the four corners to the page's corners." }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { p ->
                        val w = size.width; val h = size.height
                        dragging = (0..3).minByOrNull { i -> hypot(c[2 * i] * w - p.x, c[2 * i + 1] * h - p.y) }
                            ?.takeIf { i -> hypot(c[2 * i] * w - p.x, c[2 * i + 1] * h - p.y) < grab * 1.6f } ?: -1
                    },
                    onDrag = { ch, d ->
                        if (dragging >= 0) {
                            ch.consume()
                            val n = c.copyOf()
                            n[2 * dragging] = (n[2 * dragging] + d.x / size.width).coerceIn(0f, 1f)
                            n[2 * dragging + 1] = (n[2 * dragging + 1] + d.y / size.height).coerceIn(0f, 1f)
                            c = n
                        }
                    },
                    onDragEnd = { if (dragging >= 0) onChange(c); dragging = -1 },
                    onDragCancel = { dragging = -1 },
                )
            },
    ) {
        Image(photo, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height
            val outline = Path().apply {
                moveTo(c[0] * w, c[1] * h); for (i in 1..3) lineTo(c[2 * i] * w, c[2 * i + 1] * h); close()
            }
            drawPath(outline, Color.Black.copy(alpha = 0.25f), style = Stroke(7.dp.toPx()))
            drawPath(outline, lime, style = Stroke(3.dp.toPx()))
            for (i in 0..3) {
                drawCircle(Color.Black.copy(alpha = 0.3f), 13.dp.toPx(), Offset(c[2 * i] * w, c[2 * i + 1] * h))
                drawCircle(lime, 11.dp.toPx(), Offset(c[2 * i] * w, c[2 * i + 1] * h))
            }
            if (dragging >= 0) {
                val fx = c[2 * dragging] * w; val fy = c[2 * dragging + 1] * h
                val r = 58.dp.toPx(); val zoom = 2.5f
                val center = Offset(if (fx < w / 2) w - r - 8.dp.toPx() else r + 8.dp.toPx(), r + 8.dp.toPx())
                val circle = Path().apply { addOval(androidx.compose.ui.geometry.Rect(center, r)) }
                clipPath(circle) {
                    drawRect(Color.Black, center - Offset(r, r), Size(2 * r, 2 * r))
                    val sx = photo.width / w; val sy = photo.height / h
                    val half = r / zoom
                    drawImage(
                        photo,
                        srcOffset = androidx.compose.ui.unit.IntOffset(((fx - half) * sx).roundToInt(), ((fy - half) * sy).roundToInt()),
                        srcSize = IntSize((2 * half * sx).roundToInt(), (2 * half * sy).roundToInt()),
                        dstOffset = androidx.compose.ui.unit.IntOffset((center.x - r).roundToInt(), (center.y - r).roundToInt()),
                        dstSize = IntSize((2 * r).roundToInt(), (2 * r).roundToInt()),
                    )
                    drawLine(lime, Offset(center.x - r, center.y), Offset(center.x + r, center.y), 2.dp.toPx())
                    drawLine(lime, Offset(center.x, center.y - r), Offset(center.x, center.y + r), 2.dp.toPx())
                }
                drawCircle(lime, r, center, style = Stroke(3.dp.toPx()))
            }
        }
    }
}

// ---------------------------------------------------------------- Your scan

@Composable
private fun PagesScreen(vm: EditorVM, s: ScanSession, onAdd: () -> Unit) {
    val ctx = LocalContext.current
    var confirmLeave by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    BackHandler { confirmLeave = true }
    s.pages.forEach { s.preview(it) }

    Column(Modifier.fillMaxSize()) {
        TopBar("Your scan", { confirmLeave = true }, chip = "${s.pages.size} page" + if (s.pages.size == 1) "" else "s")
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
            Box(Modifier.clip(RoundedCornerShape(24.dp)).background(Palette.Card).border(1.dp, Line, RoundedCornerShape(24.dp)).padding(14.dp)) {
                ReorderGrid(s.pages.size + 1, columns = 2, canMove = { it < s.pages.size }, onMove = s::move) { i, lifted ->
                    if (i == s.pages.size) AddTile(onAdd) else PageTile(s, i, lifted)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.SwapHoriz, null, tint = Palette.Subtle, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Hold and drag to reorder. Tap a page to adjust it.", color = Palette.Subtle, fontSize = 14.sp)
            }
        }
        Column(Modifier.clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).background(Palette.Card).padding(16.dp)) {
            Row(
                Modifier.fillMaxWidth().clip(Shape16).background(Palette.Background).border(1.dp, Line, Shape16)
                    .clickable(role = Role.Button, onClickLabel = "Rename") { renaming = true }.heightIn(min = 56.dp).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.AutoMirrored.Outlined.InsertDriveFile, null, tint = Palette.Subtle)
                Spacer(Modifier.width(12.dp))
                Text(s.name, color = Palette.Heading, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Icon(Icons.Outlined.Edit, "Rename", tint = Palette.Subtle, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Text("about " + Formatter.formatShortFileSize(ctx, s.estimate), color = Palette.Subtle, fontSize = 14.sp)
            }
            Spacer(Modifier.height(12.dp))
            LimeButton("Save as PDF", Modifier.fillMaxWidth(), arrow = true) { vm.saveScan() }
        }
    }
    if (renaming) RenameDialog("Name the scan", s.name, { renaming = false }) { s.name = it; renaming = false }
    if (confirmLeave) AlertDialog(
        onDismissRequest = { confirmLeave = false },
        title = { Text("Discard this scan?") },
        text = { Text("The ${s.pages.size} page(s) you took will be deleted.") },
        confirmButton = { TextButton(onClick = { confirmLeave = false; vm.endScan() }) { Text("Discard") } },
        dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("Keep scanning") } },
    )
}

@Composable
private fun PageTile(s: ScanSession, i: Int, lifted: Boolean) {
    val page = s.pages[i]
    val img = s.previews[page.look]
    Box(
        Modifier.fillMaxWidth().aspectRatio(0.75f).clip(RoundedCornerShape(16.dp)).background(Palette.Background)
            .border(if (lifted) 3.dp else 1.dp, if (lifted) Purple else Line, RoundedCornerShape(16.dp))
            .clickable(onClickLabel = "Adjust page ${i + 1}") { s.editing = i },
    ) {
        if (img != null) Image(img, "Page ${i + 1}", Modifier.fillMaxSize().padding(8.dp), contentScale = ContentScale.Fit)
        else CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp))
        Text(
            "${i + 1}", Modifier.align(Alignment.BottomStart).padding(8.dp).clip(RoundedCornerShape(8.dp)).background(Palette.Card).padding(horizontal = 10.dp, vertical = 4.dp),
            color = Palette.Heading, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
        )
        IconButton(onClick = { s.remove(i) }, Modifier.align(Alignment.TopEnd).padding(4.dp).size(36.dp).clip(CircleShape).background(Palette.Card.copy(alpha = 0.85f))) {
            Icon(Icons.Outlined.Close, "Delete page ${i + 1}", tint = Palette.Heading, modifier = Modifier.size(18.dp))
        }
        Box(
            Modifier.align(Alignment.BottomEnd).padding(8.dp).size(34.dp).clip(CircleShape).background(if (lifted) Purple else Palette.Card),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Outlined.DragIndicator, null, tint = Palette.Heading, modifier = Modifier.size(18.dp)) }
    }
}

@Composable
private fun AddTile(onAdd: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().aspectRatio(0.75f).dashed().clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button, onClick = onAdd),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Outlined.Add, null, tint = Palette.Subtle, modifier = Modifier.size(32.dp))
        Spacer(Modifier.height(6.dp))
        Text("Add page", color = Palette.Subtle, fontSize = 16.sp)
    }
}

/**
 * A grid whose cells can be picked up with a long press and dropped elsewhere. Cells are all the same
 * size, so where a cell lands follows from how far it has moved.
 */
@Composable
fun ReorderGrid(count: Int, columns: Int, canMove: (Int) -> Boolean, onMove: (Int, Int) -> Unit, cell: @Composable (Int, Boolean) -> Unit) {
    var lifted by remember { mutableIntStateOf(-1) }
    var drag by remember { mutableStateOf(Offset.Zero) }
    var cellSize by remember { mutableStateOf(IntSize.Zero) }
    val gap = with(LocalDensity.current) { 12.dp.toPx() }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (row in 0 until (count + columns - 1) / columns) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (col in 0 until columns) {
                    val i = row * columns + col
                    Box(Modifier.weight(1f)) {
                        if (i < count) {
                            val me = i == lifted
                            Box(
                                Modifier.onSizeChanged { cellSize = it }
                                    .then(if (me) Modifier.offset { IntOffset(drag.x.roundToInt(), drag.y.roundToInt()) } else Modifier)
                                    .pointerInput(i, count) {
                                        if (!canMove(i)) return@pointerInput
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = { lifted = i; drag = Offset.Zero },
                                            onDrag = { ch, d ->
                                                ch.consume(); drag += d
                                                val cw = cellSize.width + gap; val chh = cellSize.height + gap
                                                val dc = (drag.x / cw).roundToInt(); val dr = (drag.y / chh).roundToInt()
                                                val from = lifted
                                                val to = (from + dc + dr * columns).coerceIn(0, count - 1)
                                                if (to != from && canMove(to)) {
                                                    onMove(from, to)
                                                    val moved = to - from
                                                    drag -= Offset(((to % columns) - (from % columns)) * cw, ((to / columns) - (from / columns)) * chh)
                                                    lifted = from + moved
                                                }
                                            },
                                            onDragEnd = { lifted = -1; drag = Offset.Zero },
                                            onDragCancel = { lifted = -1; drag = Offset.Zero },
                                        )
                                    },
                            ) { cell(i, me) }
                        }
                    }
                }
            }
        }
    }
}

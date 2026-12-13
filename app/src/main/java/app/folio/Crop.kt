package app.folio

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Finding the printed part of a page, for Trim margins. */
object Trim {
    /**
     * The part of a page picture ([px], [w] by [h] ARGB pixels) that isn't blank paper, in 0..1 coordinates
     * with a small margin kept, or null if the page is blank. Near-white and see-through pixels count as paper,
     * and a row or column needs two marked pixels, so a speck of dust doesn't stop the trim.
     */
    fun printed(px: IntArray, w: Int, h: Int, margin: Float = 0.015f): NRect? {
        val rows = IntArray(h); val cols = IntArray(w)
        for (y in 0 until h) for (x in 0 until w) {
            val c = px[y * w + x]
            if ((c ushr 24) < 128) continue
            if (((c shr 16) and 255) < 235 || ((c shr 8) and 255) < 235 || (c and 255) < 235) { rows[y]++; cols[x]++ }
        }
        val top = rows.indexOfFirst { it >= 2 }
        if (top < 0) return null
        val bottom = rows.indexOfLast { it >= 2 }
        val left = cols.indexOfFirst { it >= 2 }
        val right = cols.indexOfLast { it >= 2 }
        if (left < 0 || right <= left || bottom <= top) return null
        return NRect(
            (left.toFloat() / w - margin).coerceAtLeast(0f), (top.toFloat() / h - margin).coerceAtLeast(0f),
            ((right + 1f) / w + margin).coerceAtMost(1f), ((bottom + 1f) / h + margin).coerceAtMost(1f),
        )
    }

    fun printed(bmp: Bitmap): NRect? {
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        return printed(px, bmp.width, bmp.height)
    }
}

private val FULL = NRect(0f, 0f, 1f, 1f)

/**
 * Crop: a frame over the page to drag by its corners or its middle, Trim margins to find the printed part,
 * and whether to crop this page or all of them. The page is shown as the file shows it, before any turn
 * made in MockOpen.
 */
@Composable
fun CropDialog(vm: EditorVM, page: PageRef, onDismiss: () -> Unit) {
    val bmp by produceState<Bitmap?>(null, page.sourceId, page.index) { value = vm.source(page.sourceId)?.render(page.index, 1200) }
    var rect by remember { mutableStateOf(FULL) }
    // Trim margins was used and the frame not moved since: "All pages" then trims every page by itself.
    var auto by remember { mutableStateOf(false) }
    var all by remember { mutableStateOf(false) }
    val count = vm.pages.size

    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxSize().background(Palette.Background).windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Crop", color = Palette.Heading, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "Drag the corners or the frame, or let Trim margins find the printed part.",
                color = Palette.Subtle, fontSize = 14.sp,
            )
            FrameEditor(bmp, page.w / page.h, rect, Modifier.weight(1f).fillMaxWidth()) { rect = it; auto = false }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Chip("This page", !all) { all = false }
                if (count > 1) Chip("All $count pages", all) { all = true }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    val b = bmp ?: return@TextButton
                    val found = Trim.printed(b)
                    if (found == null) vm.say("This page looks blank") else { rect = found; auto = true }
                }) { Text("Trim margins") }
                TextButton(onClick = { rect = FULL; auto = false }) { Text("Reset") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("Cancel") }
                LimeButton("Crop", enabled = rect != FULL) {
                    val keys = if (all) vm.pages.map { it.key } else listOf(page.key)
                    vm.cropPages(keys, if (all && auto) null else rect)
                    onDismiss()
                }
            }
        }
    }
}

/**
 * A picture with a frame over it to drag by its corners or its middle. [rect] is the frame in 0..1 of the
 * picture; [aspect] is the picture's width over its height.
 */
@Composable
fun FrameEditor(bmp: Bitmap?, aspect: Float, rect: NRect, modifier: Modifier = Modifier, onRect: (NRect) -> Unit) {
    val cur by androidx.compose.runtime.rememberUpdatedState(rect)
    // Kept clear of the screen edges, where a swipe is the system back gesture.
            BoxWithConstraints(modifier.padding(horizontal = 20.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
                val boxW = if (maxWidth / maxHeight > aspect) maxHeight * aspect else maxWidth
                val boxH = boxW / aspect
                val grab = with(LocalDensity.current) { 36.dp.toPx() }
                Box(Modifier.size(boxW, boxH)) {
                    Canvas(
                        Modifier.fillMaxSize().systemGestureExclusion().pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                val w = size.width.toFloat(); val h = size.height.toFloat()
                                val r0 = cur
                                val corners = listOf(Pt(r0.l, r0.t), Pt(r0.r, r0.t), Pt(r0.l, r0.b), Pt(r0.r, r0.b))
                                val near = corners.indices.minBy { hypot(corners[it].x * w - down.position.x, corners[it].y * h - down.position.y) }
                                val onCorner = hypot(corners[near].x * w - down.position.x, corners[near].y * h - down.position.y) <= grab
                                val inside = r0.contains(Pt(down.position.x / w, down.position.y / h))
                                if (!onCorner && !inside) return@awaitEachGesture
                                down.consume()
                                val minW = 0.05f
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val c = ev.changes.firstOrNull() ?: break
                                    if (!c.pressed) break
                                    if (c.positionChange() == Offset.Zero) continue
                                    c.consume()
                                    val dx = (c.position.x - down.position.x) / w
                                    val dy = (c.position.y - down.position.y) / h
                                    onRect(if (onCorner) {
                                        var (l, t, r, b) = listOf(r0.l, r0.t, r0.r, r0.b)
                                        if (near == 0 || near == 2) l = (r0.l + dx).coerceIn(0f, r0.r - minW) else r = (r0.r + dx).coerceIn(r0.l + minW, 1f)
                                        if (near == 0 || near == 1) t = (r0.t + dy).coerceIn(0f, r0.b - minW) else b = (r0.b + dy).coerceIn(r0.t + minW, 1f)
                                        NRect(l, t, r, b)
                                    } else {
                                        val mx = dx.coerceIn(-r0.l, 1f - r0.r); val my = dy.coerceIn(-r0.t, 1f - r0.b)
                                        NRect(r0.l + mx, r0.t + my, r0.r + mx, r0.b + my)
                                    })
                                }
                            }
                        },
                    ) {
                        drawRect(Color.White)
                        bmp?.let {
                            drawImage(
                                it.asImageBitmap(), srcOffset = IntOffset.Zero, srcSize = IntSize(it.width, it.height),
                                dstOffset = IntOffset.Zero, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                            )
                        }
                        val l = rect.l * size.width; val t = rect.t * size.height
                        val r = rect.r * size.width; val b = rect.b * size.height
                        val dim = Color(0xAA000000)
                        clipRect(l, t, r, b, ClipOp.Difference) { drawRect(dim) }
                        drawRect(Palette.Lime, Offset(l, t), Size(r - l, b - t), style = Stroke(2.dp.toPx()))
                        for (p in listOf(Offset(l, t), Offset(r, t), Offset(l, b), Offset(r, b))) drawCircle(Palette.Lime, 8.dp.toPx(), p)
                    }
                }
            }
}

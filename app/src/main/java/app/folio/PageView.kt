package app.folio

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.border
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt

enum class Tool { Hand, Select, Pen, Highlight, Markup, Text, EditText, Comment, Box, Shapes, Whiteout, Sign, Marks, Eraser }

/**
 * How the tool draws. [width] is the line width in points, the text size for Text, and the mark size for Marks.
 * [kind] is the shape or mark the Shapes and Marks tools make.
 */
data class ToolStyle(
    val color: Int, val width: Float, val alpha: Float = 1f, val kind: ShapeKind? = null, val markup: MarkupKind? = null,
)

/** A page's own text for the Mark text tool: null [text] once read means the page has none (a scan). */
class PageTextState(val text: PageText?)

/**
 * One page: the rendered bitmap, the user's annotations on top, and the touch handling for the
 * active tool. [displayWidthPx] is the on-screen width of the page box (after MockOpen rotation).
 */
@Composable
fun PageView(
    page: PageRef,
    source: PageSource?,
    displayWidthPx: Float,
    modifier: Modifier = Modifier,
    tool: Tool = Tool.Hand,
    style: ToolStyle = ToolStyle(0xFF000000.toInt(), 1.5f),
    selectedId: Long? = null,
    hits: List<NRect> = emptyList(),
    activeHit: List<NRect>? = null,
    onAdd: (Annot) -> Unit = {},
    onReplace: (Annot) -> Unit = {},
    onRemove: (Set<Long>) -> Unit = {},
    onSelect: (Long?) -> Unit = {},
    onTap: (Pt, Annot?) -> Unit = { _, _ -> },
    /** Form fields on this page. They are drawn always and can be tapped with the View tool. */
    fields: List<FieldView> = emptyList(),
    onField: (FieldView) -> Unit = {},
    /** The page's text, for Mark text; null while it is still being read. */
    pageText: PageTextState? = null,
    /** Mark text was used on a page with no text ([loading] false) or before its text was read. */
    onNoText: (loading: Boolean) -> Unit = {},
    /** A comment's icon was tapped (with the View or Comment tool). */
    onComment: (Comment) -> Unit = {},
) {
    val frame = PageFrame(page.w.toDouble(), page.h.toDouble(), applied = page.rot)
    val rot = frame.applied
    val dw = displayWidthPx
    val dh = frame.screenHeight(dw.toDouble()).toFloat()
    val ppp = frame.pixelsPerPoint(dw.toDouble())
    // the page drawn in mark space, before the canvas turns it by the applied rotation
    val cw = (frame.width * ppp).toFloat()
    val ch = (frame.height * ppp).toFloat()
    val scale = ppp.toFloat()

    // Render in coarse width steps so small zoom changes reuse the same bitmap.
    val bucket = (ceil(cw / 384f).toInt() * 384).coerceIn(384, 2688)
    val bmp by produceState<Bitmap?>(null, source, page.index, bucket) {
        if (source != null) source.render(page.index, bucket)?.let { value = it }
    }

    val draft = remember { mutableStateListOf<Pt>() }
    var draftRect by remember { mutableStateOf<NRect?>(null) }
    var movingId by remember { mutableStateOf<Long?>(null) }
    var moveDelta by remember { mutableStateOf<Pt?>(null) }
    val erased = remember { mutableStateListOf<Long>() }
    var draftShape by remember { mutableStateOf<Shape?>(null) }
    val markDraft = remember { mutableStateListOf<NRect>() }
    val curText by rememberUpdatedState(pageText)
    val noText by rememberUpdatedState(onNoText)
    val polyDraft = remember(tool, style.kind) { mutableStateListOf<Pt>() }

    val cur by rememberUpdatedState(page)
    val curStyle by rememberUpdatedState(style)
    val add by rememberUpdatedState(onAdd)
    val replace by rememberUpdatedState(onReplace)
    val remove by rememberUpdatedState(onRemove)
    val select by rememberUpdatedState(onSelect)
    val tap by rememberUpdatedState(onTap)
    val curFields by rememberUpdatedState(fields)
    val fieldTap by rememberUpdatedState(onField)
    val commentTap by rememberUpdatedState(onComment)

    /** The comment whose icon is under [p], with a little room around it for a finger. */
    fun commentAt(p: Pt): Comment? {
        val padX = 8f / cur.w; val padY = 8f / cur.h
        return cur.annots.lastOrNull { it is Comment && it.bounds(cur.w, cur.h).let { b -> NRect(b.l - padX, b.t - padY, b.r + padX, b.b + padY).contains(p) } } as? Comment
    }

    fun norm(o: Offset): Pt =
        frame.screenToMark(o.x.toDouble(), o.y.toDouble(), dw.toDouble()).let { Pt(it.x.toFloat(), it.y.toFloat()) }

    fun hit(p: Pt): Annot? {
        val padX = 6f / cur.w
        return cur.annots.lastOrNull {
            when (it) {
                is Ink -> it.near(p, cur.w, cur.h, 8f)
                is TextMark -> it.rects.any { r -> r.contains(p, padX) }
                else -> it.bounds(cur.w, cur.h).contains(p, padX)
            }
        }
    }

    // Follows one finger until it lifts. Returns false if a second finger joined (a pinch).
    suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.track(
        onMove: (PointerInputChange) -> Unit,
    ): Boolean {
        while (true) {
            val ev = awaitPointerEvent()
            if (ev.changes.size > 1) return false
            val c = ev.changes[0]
            if (!c.pressed) return true
            if (c.positionChange() != Offset.Zero) { onMove(c); c.consume() }
        }
    }

    val gestures = when (tool) {
        // A tap on a field. Nothing is consumed, so the page still scrolls and double-tap still zooms.
        Tool.Hand -> if (fields.isEmpty() && page.annots.none { it is Comment }) Modifier else Modifier.pointerInput(tool, dw, rot) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                if (up.uptimeMillis - down.uptimeMillis > 500) return@awaitEachGesture
                if ((up.position - down.position).getDistance() > viewConfiguration.touchSlop) return@awaitEachGesture
                val p = norm(up.position)
                commentAt(p)?.let { commentTap(it); return@awaitEachGesture }
                val pad = 3f / cur.w
                curFields.lastOrNull { it.widget.rect.contains(p, pad) }?.let { fieldTap(it) }
            }
        }
        Tool.Pen, Tool.Highlight -> Modifier.pointerInput(tool, dw, rot) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                draft.clear(); draft.add(norm(down.position))
                var last = down.position
                val ok = track { c ->
                    if (hypot(c.position.x - last.x, c.position.y - last.y) > 1.5f) {
                        last = c.position; draft.add(norm(c.position))
                    }
                }
                if (ok && draft.isNotEmpty()) {
                    add(Ink(Ids.next(), listOf(draft.toList()), curStyle.color, curStyle.width, tool == Tool.Highlight, alpha = curStyle.alpha))
                }
                draft.clear()
            }
        }
        Tool.Box, Tool.Whiteout -> Modifier.pointerInput(tool, dw, rot) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                val a = norm(down.position)
                val ok = track { c -> draftRect = NRect.of(a, norm(c.position)) }
                val r = draftRect
                draftRect = null
                if (ok && r != null && (r.r - r.l) * cur.w > 3 && (r.b - r.t) * cur.h > 3) {
                    val white = tool == Tool.Whiteout
                    add(Box(Ids.next(), r, if (white) 0xFFFFFFFF.toInt() else curStyle.color, curStyle.width, white, if (white) 1f else curStyle.alpha))
                }
            }
        }
        Tool.Shapes, Tool.Marks -> {
            val kind = style.kind ?: ShapeKind.Line
            val markStroke = { s: ToolStyle -> if (tool == Tool.Marks) maxOf(1.2f, s.width * 0.1f) else s.width }
            when {
                kind == ShapeKind.Polygon -> Modifier.pointerInput(tool, dw, rot, kind) {
                    detectTapGestures { o ->
                        val p = norm(o)
                        val first = polyDraft.firstOrNull()
                        if (first != null && polyDraft.size >= 3 && hypot((p.x - first.x) * cur.w, (p.y - first.y) * cur.h) <= 16f) {
                            add(Shape(Ids.next(), ShapeKind.Polygon, polyDraft.toList(), curStyle.color, curStyle.width, curStyle.alpha))
                            polyDraft.clear()
                        } else polyDraft.add(p)
                    }
                }
                kind.byTap -> Modifier.pointerInput(tool, dw, rot, kind) {
                    detectTapGestures { o ->
                        val p = norm(o)
                        val hx = curStyle.width / 2 / cur.w; val hy = curStyle.width / 2 / cur.h
                        add(Shape(Ids.next(), kind, listOf(Pt(p.x - hx, p.y - hy), Pt(p.x + hx, p.y + hy)), curStyle.color, markStroke(curStyle), curStyle.alpha, cur.rot))
                    }
                }
                else -> Modifier.pointerInput(tool, dw, rot, kind) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        val a = norm(down.position)
                        val ok = track { c -> draftShape = Shape(0, kind, listOf(a, norm(c.position)), curStyle.color, markStroke(curStyle), curStyle.alpha, cur.rot) }
                        val s = draftShape
                        draftShape = null
                        if (ok && s != null) {
                            val dx = (s.pts[1].x - s.pts[0].x) * cur.w; val dy = (s.pts[1].y - s.pts[0].y) * cur.h
                            val big = if (kind.isLine) hypot(dx, dy) > 4f else kotlin.math.abs(dx) > 4f && kotlin.math.abs(dy) > 4f
                            if (big) add(s.copy(id = Ids.next()))
                        }
                    }
                }
            }
        }
        Tool.Markup -> Modifier.pointerInput(tool, dw, rot) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val state = curText
                val t = state?.text
                if (t == null) {
                    // Not consumed, so the page still scrolls.
                    if (waitForUpOrCancellation() != null) noText(state == null)
                    return@awaitEachGesture
                }
                down.consume()
                val a = norm(down.position)
                markDraft.clear(); markDraft.addAll(t.span(a, a, cur.w, cur.h))
                val ok = track { c -> markDraft.clear(); markDraft.addAll(t.span(a, norm(c.position), cur.w, cur.h)) }
                if (ok && markDraft.isNotEmpty()) {
                    add(TextMark(Ids.next(), curStyle.markup ?: MarkupKind.Highlight, markDraft.toList(), curStyle.color))
                }
                markDraft.clear()
            }
        }
        Tool.Select -> Modifier.pointerInput(tool, dw, rot) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val p0 = norm(down.position)
                val target = hit(p0)
                if (target == null) {
                    select(null)
                    return@awaitEachGesture // not consumed, so the page still scrolls
                }
                down.consume()
                select(target.id)
                movingId = target.id
                val ok = track { c ->
                    val p = norm(c.position)
                    moveDelta = Pt(p.x - p0.x, p.y - p0.y)
                }
                val d = moveDelta
                moveDelta = null
                movingId = null
                if (ok && d != null) replace(target.offset(d.x, d.y))
            }
        }
        Tool.Eraser -> Modifier.pointerInput(tool, dw, rot) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                erased.clear()
                fun eraseAt(o: Offset) {
                    val p = norm(o)
                    cur.annots.forEach { a ->
                        val touching = when (a) {
                            is Ink -> a.near(p, cur.w, cur.h, 10f)
                            is TextMark -> a.rects.any { r -> r.contains(p) }
                            else -> a.bounds(cur.w, cur.h).contains(p)
                        }
                        if (touching && a.id !in erased) erased.add(a.id)
                    }
                }
                eraseAt(down.position)
                val ok = track { c -> eraseAt(c.position) }
                if (ok && erased.isNotEmpty()) remove(erased.toSet())
                erased.clear()
            }
        }
        Tool.Text, Tool.EditText, Tool.Sign, Tool.Comment -> Modifier.pointerInput(tool, dw, rot) {
            detectTapGestures { o ->
                val p = norm(o)
                if (tool == Tool.Comment) commentAt(p)?.let { commentTap(it); return@detectTapGestures }
                tap(p, if (tool == Tool.Text) hit(p)?.takeIf { it is TextNote } else null)
            }
        }
    }

    val density = LocalDensity.current
    val sizeMod = with(density) { Modifier.size(dw.toDp(), dh.toDp()) }
    val accent = MaterialTheme.colorScheme.tertiary

    Canvas(modifier.then(sizeMod).border(0.5.dp, Palette.Divider).then(gestures)) {
        withTransform({
            translate(dw / 2, dh / 2)
            rotate(rot.toFloat(), Offset.Zero)
            translate(-cw / 2, -ch / 2)
        }) {
            drawRect(Color.White, size = Size(cw, ch))
            bmp?.let {
                drawImage(
                    it.asImageBitmap(),
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(it.width, it.height),
                    dstOffset = IntOffset.Zero,
                    dstSize = IntSize(cw.roundToInt(), ch.roundToInt()),
                    filterQuality = FilterQuality.Medium,
                )
            }
            for (f in fields) drawField(f, cw, ch, scale)
            for (r in hits) drawNRect(r, cw, ch, Color(0x66FFC400), BlendMode.Multiply)
            activeHit?.forEach { drawNRect(it, cw, ch, Color(0x99FF7A00), BlendMode.Multiply) }

            for (a in page.annots) {
                if (a.id in erased) continue
                val d = moveDelta
                drawAnnot(if (a.id == movingId && d != null) a.offset(d.x, d.y) else a, cw, ch, scale)
            }
            if (draft.isNotEmpty()) {
                drawAnnot(Ink(0, listOf(draft.toList()), style.color, style.width, tool == Tool.Highlight, alpha = style.alpha), cw, ch, scale)
            }
            draftShape?.let { drawAnnot(it, cw, ch, scale) }
            if (markDraft.isNotEmpty()) drawAnnot(TextMark(0, style.markup ?: MarkupKind.Highlight, markDraft.toList(), style.color), cw, ch, scale)
            if (polyDraft.isNotEmpty()) {
                val col = Color(style.color).copy(alpha = style.alpha)
                val path = Path()
                path.moveTo(polyDraft[0].x * cw, polyDraft[0].y * ch)
                for (i in 1 until polyDraft.size) path.lineTo(polyDraft[i].x * cw, polyDraft[i].y * ch)
                drawPath(path, col, style = Stroke(style.width * scale, cap = StrokeCap.Round, join = StrokeJoin.Round))
                polyDraft.forEachIndexed { i, p -> drawCircle(if (i == 0) accent else col, (if (i == 0) 6 else 4).dp.toPx(), Offset(p.x * cw, p.y * ch)) }
            }
            draftRect?.let {
                val white = tool == Tool.Whiteout
                drawAnnot(Box(0, it, if (white) 0xFFFFFFFF.toInt() else style.color, style.width, white, if (white) 1f else style.alpha), cw, ch, scale)
                if (white) drawNRectOutline(it, cw, ch, Color(0xFF9E9E9E), 1.dp.toPx())
            }
            val sel = page.annots.firstOrNull { it.id == selectedId }
            if (sel != null) {
                val d = moveDelta
                val b = (if (sel.id == movingId && d != null) sel.offset(d.x, d.y) else sel).bounds(page.w, page.h)
                val pad = 4.dp.toPx()
                drawRect(
                    accent,
                    topLeft = Offset(b.l * cw - pad, b.t * ch - pad),
                    size = Size((b.r - b.l) * cw + 2 * pad, (b.b - b.t) * ch + 2 * pad),
                    style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f))),
                )
            }
        }
    }
}

private fun DrawScope.drawNRect(r: NRect, cw: Float, ch: Float, color: Color, blend: BlendMode) =
    drawRect(color, Offset(r.l * cw, r.t * ch), Size((r.r - r.l) * cw, (r.b - r.t) * ch), blendMode = blend)

private fun DrawScope.drawNRectOutline(r: NRect, cw: Float, ch: Float, color: Color, w: Float) =
    drawRect(color, Offset(r.l * cw, r.t * ch), Size((r.r - r.l) * cw, (r.b - r.t) * ch), style = Stroke(w))

private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = TextMeasure.typeface }

fun DrawScope.drawAnnot(a: Annot, cw: Float, ch: Float, scale: Float) {
    when (a) {
        is Ink -> if (a.fill) {
            val path = Path().apply { fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd }
            for (s in a.strokes) {
                if (s.size < 3) continue
                path.moveTo(s[0].x * cw, s[0].y * ch)
                for (i in 1 until s.size) path.lineTo(s[i].x * cw, s[i].y * ch)
                path.close()
            }
            drawPath(path, Color(a.color))
        } else {
            val path = Path()
            for (s in a.strokes) {
                if (s.isEmpty()) continue
                path.moveTo(s[0].x * cw, s[0].y * ch)
                if (s.size == 1) path.lineTo(s[0].x * cw + 0.1f, s[0].y * ch)
                else for (i in 1 until s.size) path.lineTo(s[i].x * cw, s[i].y * ch)
            }
            drawPath(
                path,
                Color(a.color).copy(alpha = if (a.highlighter) 0.4f else a.alpha),
                style = Stroke(a.width * scale, cap = StrokeCap.Round, join = StrokeJoin.Round),
                blendMode = if (a.highlighter) BlendMode.Multiply else BlendMode.SrcOver,
            )
        }
        is Box -> {
            val tl = Offset(a.rect.l * cw, a.rect.t * ch)
            val sz = Size((a.rect.r - a.rect.l) * cw, (a.rect.b - a.rect.t) * ch)
            val col = Color(a.color).copy(alpha = a.alpha)
            if (a.filled) drawRect(col, tl, sz)
            else drawRect(col, tl, sz, style = Stroke(a.width * scale))
        }
        is TextMark -> {
            if (a.kind == MarkupKind.Highlight) {
                for (r in a.rects) drawNRect(r, cw, ch, Color(a.color).copy(alpha = 0.4f), BlendMode.Multiply)
            } else for (r in a.rects) {
                val (y, w) = a.lineAt(r, ch / scale)
                drawLine(Color(a.color), Offset(r.l * cw, y * ch), Offset(r.r * cw, y * ch), w * scale)
            }
        }
        is Shape -> {
            val col = Color(a.color).copy(alpha = a.alpha)
            for (poly in ShapeGeometry.polys(a, cw / scale, ch / scale)) {
                if (poly.pts.isEmpty()) continue
                val path = Path()
                path.moveTo(poly.pts[0].x * cw, poly.pts[0].y * ch)
                for (i in 1 until poly.pts.size) path.lineTo(poly.pts[i].x * cw, poly.pts[i].y * ch)
                if (poly.closed) path.close()
                if (poly.fill) drawPath(path, col)
                else drawPath(path, col, style = Stroke(a.width * scale, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
        is TextNote -> {
            val px = a.size * scale
            synchronized(textPaint) {
                textPaint.textSize = px
                textPaint.color = a.color
                val st = a.style
                textPaint.typeface = st.typeface
                textPaint.isFakeBoldText = st.fakeBold
                textPaint.textSkewX = if (st.fakeItalic) -TextMeasure.SLANT else 0f
                val nc = drawContext.canvas.nativeCanvas
                val x = a.at.x * cw
                val y = a.at.y * ch
                nc.save()
                nc.rotate(-a.rot.toFloat(), x, y)
                a.lines.forEachIndexed { i, line ->
                    nc.drawText(line, x + a.lineStart(i) * scale, y + px * (TextMeasure.BASELINE + TextMeasure.LINE * i), textPaint)
                }
                nc.restore()
                textPaint.isFakeBoldText = false
                textPaint.textSkewX = 0f
            }
        }
        is Foreign -> drawImage(
            a.picture.asImageBitmap(),
            srcOffset = IntOffset.Zero, srcSize = IntSize(a.picture.width, a.picture.height),
            dstOffset = IntOffset((a.rect.l * cw).roundToInt(), (a.rect.t * ch).roundToInt()),
            dstSize = IntSize(((a.rect.r - a.rect.l) * cw).roundToInt().coerceAtLeast(1), ((a.rect.b - a.rect.t) * ch).roundToInt().coerceAtLeast(1)),
            filterQuality = FilterQuality.Medium,
        )
        is Comment -> drawCommentIcon(a, cw, ch, scale)
    }
}

/** A comment's icon: a speech bubble in its colour, with the number of answers when there are any. */
private fun DrawScope.drawCommentIcon(a: Comment, cw: Float, ch: Float, scale: Float) {
    val s = Comment.ICON * scale
    val x = a.at.x * cw; val y = a.at.y * ch
    val r = s * 0.18f
    val body = Path().apply {
        addRoundRect(androidx.compose.ui.geometry.RoundRect(x, y, x + s, y + s * 0.78f, r, r))
        moveTo(x + s * 0.22f, y + s * 0.74f); lineTo(x + s * 0.2f, y + s); lineTo(x + s * 0.48f, y + s * 0.74f); close()
    }
    drawPath(body, Color(a.color))
    drawPath(body, Color(0x99000000), style = Stroke(maxOf(1f, s * 0.05f)))
    val ink = Color(0xCC1B1B1B)
    for (k in 0..2) {
        val ly = y + s * (0.2f + 0.17f * k)
        drawLine(ink, Offset(x + s * 0.2f, ly), Offset(x + s * (if (k == 2) 0.55f else 0.8f), ly), maxOf(1f, s * 0.06f))
    }
    if (a.replies.isNotEmpty() || a.audio != null) {
        val c = Offset(x + s, y)
        drawCircle(Color(0xFF7646D8), s * 0.3f, c)
        synchronized(textPaint) {
            textPaint.textSize = s * 0.36f
            textPaint.color = android.graphics.Color.WHITE
            textPaint.typeface = TextMeasure.typeface
            val label = if (a.replies.isNotEmpty()) "${a.replies.size}" else "\u266A"
            val w = textPaint.measureText(label)
            drawContext.canvas.nativeCanvas.drawText(label, c.x - w / 2, c.y + s * 0.13f, textPaint)
        }
    }
}

private val fieldTint = Color(0x1A2F6FEB)
private val fieldLine = Color(0x662F6FEB)
private val fieldInk = Color(0xFF111111)

/**
 * A form field: a light blue tint shows it can be filled. A value changed in MockOpen is drawn over a white
 * box hiding the file's old value; saving writes it into the file, which then draws it itself.
 */
private fun DrawScope.drawField(f: FieldView, cw: Float, ch: Float, scale: Float) {
    val r = f.widget.rect
    val tl = Offset(r.l * cw, r.t * ch)
    val sz = Size((r.r - r.l) * cw, (r.b - r.t) * ch)
    if (f.changed) drawRect(Color.White, tl, sz)
    if (!f.spec.readOnly) {
        drawRect(fieldTint, tl, sz)
        drawRect(fieldLine, tl, sz, style = Stroke(0.75f * scale))
    }
    if (!f.changed) return
    when (f.spec.kind) {
        FieldKind.Check -> if (f.on) {
            val p = Path().apply {
                moveTo(tl.x + sz.width * 0.2f, tl.y + sz.height * 0.52f)
                lineTo(tl.x + sz.width * 0.42f, tl.y + sz.height * 0.75f)
                lineTo(tl.x + sz.width * 0.8f, tl.y + sz.height * 0.25f)
            }
            drawPath(p, fieldInk, style = Stroke(sz.minDimension * 0.12f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        FieldKind.Radio -> if (f.on) drawCircle(fieldInk, sz.minDimension * 0.25f, Offset(tl.x + sz.width / 2, tl.y + sz.height / 2))
        FieldKind.Text, FieldKind.Choice -> {
            val text = f.shown
            if (text.isEmpty()) return
            synchronized(textPaint) {
                val px = if (f.spec.multiline) 11f * scale else minOf(sz.height * 0.68f, 12f * scale)
                textPaint.textSize = px
                textPaint.color = android.graphics.Color.BLACK
                val nc = drawContext.canvas.nativeCanvas
                nc.save()
                nc.clipRect(tl.x, tl.y, tl.x + sz.width, tl.y + sz.height)
                val pad = 2f * scale
                if (f.spec.multiline) {
                    text.split('\n').forEachIndexed { i, line -> nc.drawText(line, tl.x + pad, tl.y + pad + px * (0.93f + 1.2f * i), textPaint) }
                } else {
                    nc.drawText(text, tl.x + pad, tl.y + sz.height / 2 + px * 0.35f, textPaint)
                }
                nc.restore()
            }
        }
    }
}

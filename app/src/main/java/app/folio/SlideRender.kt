package app.folio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.SuperscriptSpan
import android.text.style.SubscriptSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import android.util.LruCache
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Draws slides onto any Canvas, in points: on screen through a bitmap, and into PDF pages as vector
 * text and shapes. Pictures are decoded once at the size asked for and kept in a small cache.
 */
class SlideRender(private val deck: Deck) {
    private val pictures = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    /** A picture at about [maxPx] on its longer side, or null if it can't be read (EMF, SVG, missing). */
    private fun picture(path: String, maxPx: Int): Bitmap? {
        val bucket = when { maxPx <= 256 -> 256; maxPx <= 1024 -> 1024; else -> 2048 }
        val key = "$path@$bucket"
        pictures.get(key)?.let { return it }
        val bytes = deck.pkg.read(path) ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= bucket) sample *= 2
        val bmp = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) }.getOrNull() ?: return null
        pictures.put(key, bmp)
        return bmp
    }

    /** The slide as a bitmap [widthPx] wide. */
    fun bitmap(slide: Slide, widthPx: Int): Bitmap {
        val h = (widthPx * deck.height / deck.width).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(widthPx, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val s = widthPx / deck.width
        c.scale(s, s)
        draw(c, slide, widthPx)
        return bmp
    }

    /** The slides as pages of a PDF the slides' size. Like PowerPoint, hidden slides stay out unless every slide is hidden. */
    fun pdf(out: File, slides: List<Slide> = deck.slides.filter { !it.hidden }.ifEmpty { deck.slides }) {
        val doc = PdfDocument()
        try {
            slides.forEachIndexed { i, s ->
                val page = doc.startPage(PdfDocument.PageInfo.Builder(deck.width.toInt(), deck.height.toInt(), i + 1).create())
                draw(page.canvas, s, 1600)
                doc.finishPage(page)
            }
            out.outputStream().use { doc.writeTo(it) }
        } finally { doc.close() }
    }

    /** Draws [slide] in points; [px] is about how many pixels wide it will end up, for picking picture sizes. */
    fun draw(c: Canvas, slide: Slide, px: Int) {
        val all = RectF(0f, 0f, deck.width, deck.height)
        c.save()
        c.clipRect(all)
        paintFill(c, slide.background ?: SFill.Solid(0xFFFFFFFF.toInt()), all, null, px)
        val pxPerPt = px / deck.width
        for (shape in slide.shapes) runCatching { drawShape(c, shape, pxPerPt) }
        c.restore()
    }

    private fun drawShape(c: Canvas, s: SShape, pxPerPt: Float) {
        val f = s.frame
        c.save()
        if (f.rot != 0f || f.flipH || f.flipV) {
            val cx = f.x + f.w / 2; val cy = f.y + f.h / 2
            c.rotate(f.rot, cx, cy)
            c.scale(if (f.flipH) -1f else 1f, if (f.flipV) -1f else 1f, cx, cy)
        }
        val r = RectF(f.x, f.y, f.x + f.w, f.y + f.h)
        when (s) {
            is SShape.Box -> {
                val path = geometry(s, r)
                if (s.fill != null && path != null) paintFill(c, s.fill, r, path, (f.w * pxPerPt).toInt())
                if (s.line != null && path != null) {
                    val p = stroke(s.line)
                    c.drawPath(path, p)
                    if (s.arrowEnd && (s.geom == "line" || s.geom.contains("Connector"))) arrowHead(c, r, p, s.line.width)
                }
                if (s.text != null) {
                    // Flipped text still reads normally.
                    if (f.flipH || f.flipV) c.scale(if (f.flipH) -1f else 1f, if (f.flipV) -1f else 1f, r.centerX(), r.centerY())
                    drawText(c, s.text, textArea(s, r))
                }
            }
            is SShape.Pic -> {
                val bmp = picture(s.path, (max(f.w, f.h) * pxPerPt).toInt())
                if (bmp != null) {
                    val crop = s.crop
                    val src = if (crop != null) android.graphics.Rect(
                        (bmp.width * crop[0]).toInt(), (bmp.height * crop[1]).toInt(),
                        (bmp.width * (1 - crop[2])).toInt(), (bmp.height * (1 - crop[3])).toInt(),
                    ).takeIf { it.width() > 0 && it.height() > 0 } else null
                    c.drawBitmap(bmp, src, r, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
                } else {
                    c.drawRect(r, Paint().apply { color = 0xFFEDEEF1.toInt() })
                }
                s.line?.let { c.drawRect(r, stroke(it)) }
            }
            is SShape.Table -> drawTable(c, s)
            is SShape.Chart -> drawChart(c, s, r)
        }
        c.restore()
    }

    private fun stroke(l: SLine) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = l.color; strokeWidth = max(l.width, 0.25f)
        strokeJoin = Paint.Join.ROUND
        if (l.dashed) pathEffect = DashPathEffect(floatArrayOf(l.width * 4, l.width * 3), 0f)
    }

    private fun arrowHead(c: Canvas, r: RectF, p: Paint, w: Float) {
        val size = max(w * 4, 5f)
        val ang = Math.atan2((r.bottom - r.top).toDouble(), (r.right - r.left).toDouble())
        val path = Path().apply {
            moveTo(r.right, r.bottom)
            lineTo((r.right - size * cos(ang - 0.45)).toFloat(), (r.bottom - size * sin(ang - 0.45)).toFloat())
            lineTo((r.right - size * cos(ang + 0.45)).toFloat(), (r.bottom - size * sin(ang + 0.45)).toFloat())
            close()
        }
        c.drawPath(path, Paint(p).apply { style = Paint.Style.FILL })
    }

    private fun paintFill(c: Canvas, fill: SFill, r: RectF, path: Path?, px: Int) {
        when (fill) {
            is SFill.Solid -> if (fill.color ushr 24 != 0) {
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill.color }
                if (path != null) c.drawPath(path, p) else c.drawRect(r, p)
            }
            is SFill.Gradient -> {
                val a = Math.toRadians(fill.angle.toDouble())
                val dx = (cos(a) * r.width() / 2).toFloat(); val dy = (sin(a) * r.height() / 2).toFloat()
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = if (fill.radial) android.graphics.RadialGradient(r.centerX(), r.centerY(), max(r.width(), r.height()) * 0.7f, fill.from, fill.to, Shader.TileMode.CLAMP)
                        else LinearGradient(r.centerX() - dx, r.centerY() - dy, r.centerX() + dx, r.centerY() + dy, fill.from, fill.to, Shader.TileMode.CLAMP)
                }
                if (path != null) c.drawPath(path, p) else c.drawRect(r, p)
            }
            is SFill.Picture -> {
                val bmp = picture(fill.path, max(px, 64)) ?: return
                c.save()
                if (path != null) c.clipPath(path)
                // Fill the box, cropping the picture's longer side like "stretch" with the picture's own shape kept.
                val scale = max(r.width() / bmp.width, r.height() / bmp.height)
                val w = bmp.width * scale; val h = bmp.height * scale
                c.drawBitmap(bmp, null, RectF(r.centerX() - w / 2, r.centerY() - h / 2, r.centerX() + w / 2, r.centerY() + h / 2), Paint(Paint.FILTER_BITMAP_FLAG))
                c.restore()
            }
        }
    }

    // ------------------------------------------------------------------ shapes

    private fun geometry(s: SShape.Box, r: RectF): Path? {
        val w = r.width(); val h = r.height(); val x = r.left; val y = r.top
        val ss = min(w, h)
        fun adj(name: String, def: Float) = (s.adj[name] ?: def) / 100000f
        val p = Path()
        s.custom?.let { paths ->
            for (cp in paths) {
                val sx = if (cp.w > 0) w / cp.w else 1f; val sy = if (cp.h > 0) h / cp.h else 1f
                var cx = 0f; var cy = 0f
                for (op in cp.ops) when (op) {
                    is PathOp.Move -> { cx = op.x; cy = op.y; p.moveTo(x + op.x * sx, y + op.y * sy) }
                    is PathOp.Line -> { cx = op.x; cy = op.y; p.lineTo(x + op.x * sx, y + op.y * sy) }
                    is PathOp.Cubic -> { cx = op.x; cy = op.y; p.cubicTo(x + op.x1 * sx, y + op.y1 * sy, x + op.x2 * sx, y + op.y2 * sy, x + op.x * sx, y + op.y * sy) }
                    is PathOp.Quad -> { cx = op.x; cy = op.y; p.quadTo(x + op.x1 * sx, y + op.y1 * sy, x + op.x * sx, y + op.y * sy) }
                    is PathOp.Arc -> {
                        val st = Math.toRadians(op.start.toDouble())
                        val ocx = cx - op.wr * cos(st).toFloat(); val ocy = cy - op.hr * sin(st).toFloat()
                        val oval = RectF(x + (ocx - op.wr) * sx, y + (ocy - op.hr) * sy, x + (ocx + op.wr) * sx, y + (ocy + op.hr) * sy)
                        p.arcTo(oval, op.start, op.sweep)
                        val en = Math.toRadians((op.start + op.sweep).toDouble())
                        cx = ocx + op.wr * cos(en).toFloat(); cy = ocy + op.hr * sin(en).toFloat()
                    }
                    PathOp.Close -> p.close()
                }
            }
            return p
        }
        when (s.geom) {
            "line", "straightConnector1", "bentConnector2", "bentConnector3", "curvedConnector3" -> { p.moveTo(r.left, r.top); p.lineTo(r.right, r.bottom) }
            "ellipse", "donut", "flowChartConnector" -> p.addOval(r, Path.Direction.CW)
            "roundRect", "flowChartAlternateProcess" -> { val k = ss * adj("adj", 16667f); p.addRoundRect(r, k, k, Path.Direction.CW) }
            "round2SameRect" -> { val k = ss * adj("adj1", 16667f); p.addRoundRect(r, floatArrayOf(k, k, k, k, 0f, 0f, 0f, 0f), Path.Direction.CW) }
            "triangle", "flowChartExtract" -> { val a = adj("adj", 50000f); p.moveTo(x + w * a, y); p.lineTo(r.right, r.bottom); p.lineTo(x, r.bottom); p.close() }
            "rtTriangle" -> { p.moveTo(x, y); p.lineTo(r.right, r.bottom); p.lineTo(x, r.bottom); p.close() }
            "diamond", "flowChartDecision" -> { p.moveTo(r.centerX(), y); p.lineTo(r.right, r.centerY()); p.lineTo(r.centerX(), r.bottom); p.lineTo(x, r.centerY()); p.close() }
            "parallelogram", "flowChartInputOutput" -> { val k = ss * adj("adj", 25000f); p.moveTo(x + k, y); p.lineTo(r.right, y); p.lineTo(r.right - k, r.bottom); p.lineTo(x, r.bottom); p.close() }
            "trapezoid" -> { val k = ss * adj("adj", 25000f); p.moveTo(x + k, y); p.lineTo(r.right - k, y); p.lineTo(r.right, r.bottom); p.lineTo(x, r.bottom); p.close() }
            "homePlate" -> { val k = ss * adj("adj", 50000f); p.moveTo(x, y); p.lineTo(r.right - k, y); p.lineTo(r.right, r.centerY()); p.lineTo(r.right - k, r.bottom); p.lineTo(x, r.bottom); p.close() }
            "chevron" -> { val k = ss * adj("adj", 50000f); p.moveTo(x, y); p.lineTo(r.right - k, y); p.lineTo(r.right, r.centerY()); p.lineTo(r.right - k, r.bottom); p.lineTo(x, r.bottom); p.lineTo(x + k, r.centerY()); p.close() }
            "pentagon" -> polygon(p, r, 5, -90.0)
            "hexagon" -> polygon(p, r, 6, 0.0)
            "octagon" -> polygon(p, r, 8, 22.5)
            "star5" -> star(p, r, 5, 0.38f)
            "star6" -> star(p, r, 6, 0.5f)
            "plus", "mathPlus" -> { val k = ss * adj("adj", 25000f); p.moveTo(x + k, y); p.lineTo(r.right - k, y); p.lineTo(r.right - k, y + k); p.lineTo(r.right, y + k); p.lineTo(r.right, r.bottom - k); p.lineTo(r.right - k, r.bottom - k); p.lineTo(r.right - k, r.bottom); p.lineTo(x + k, r.bottom); p.lineTo(x + k, r.bottom - k); p.lineTo(x, r.bottom - k); p.lineTo(x, y + k); p.lineTo(x + k, y + k); p.close() }
            "rightArrow", "leftArrow", "upArrow", "downArrow" -> arrow(p, r, s.geom, adj("adj1", 50000f), adj("adj2", 50000f))
            else -> p.addRect(r, Path.Direction.CW)
        }
        return p
    }

    /** Where a shape's text goes: PowerPoint keeps it inside the curve or notch of most shapes. */
    private fun textArea(s: SShape.Box, r: RectF): RectF {
        val w = r.width(); val h = r.height(); val ss = min(w, h)
        fun adj(name: String, def: Float) = (s.adj[name] ?: def) / 100000f
        return when (s.geom) {
            "ellipse", "flowChartConnector", "donut" -> RectF(r.left + w * 0.1464f, r.top + h * 0.1464f, r.right - w * 0.1464f, r.bottom - h * 0.1464f)
            "chevron" -> { val k = ss * adj("adj", 50000f); RectF(r.left + k, r.top, r.right - k, r.bottom) }
            "homePlate" -> { val k = ss * adj("adj", 50000f); RectF(r.left, r.top, r.right - k / 2, r.bottom) }
            "roundRect" -> { val k = ss * adj("adj", 16667f) * 0.29289f; RectF(r.left + k, r.top + k, r.right - k, r.bottom - k) }
            "diamond", "flowChartDecision" -> RectF(r.left + w / 4, r.top + h / 4, r.right - w / 4, r.bottom - h / 4)
            "triangle" -> RectF(r.left + w / 4, r.top + h / 2, r.right - w / 4, r.bottom)
            "parallelogram", "trapezoid" -> { val k = ss * adj("adj", 25000f); RectF(r.left + k * 0.85f, r.top, r.right - k * 0.85f, r.bottom) }
            "hexagon", "octagon" -> RectF(r.left + w * 0.15f, r.top, r.right - w * 0.15f, r.bottom)
            "pentagon", "star5", "star6" -> RectF(r.left + w * 0.2f, r.top + h * 0.3f, r.right - w * 0.2f, r.bottom - h * 0.15f)
            else -> r
        }
    }

    private fun polygon(p: Path, r: RectF, n: Int, startDeg: Double) {
        for (i in 0 until n) {
            val a = Math.toRadians(startDeg + 360.0 * i / n)
            val px = r.centerX() + r.width() / 2 * cos(a).toFloat(); val py = r.centerY() + r.height() / 2 * sin(a).toFloat()
            if (i == 0) p.moveTo(px, py) else p.lineTo(px, py)
        }
        p.close()
    }

    private fun star(p: Path, r: RectF, n: Int, inner: Float) {
        for (i in 0 until n * 2) {
            val a = Math.toRadians(-90.0 + 180.0 * i / n)
            val k = if (i % 2 == 0) 1f else inner
            val px = r.centerX() + r.width() / 2 * k * cos(a).toFloat(); val py = r.centerY() + r.height() / 2 * k * sin(a).toFloat()
            if (i == 0) p.moveTo(px, py) else p.lineTo(px, py)
        }
        p.close()
    }

    private fun arrow(p: Path, r: RectF, kind: String, shaft: Float, head: Float) {
        // Drawn pointing right in a unit box, then turned.
        val m = android.graphics.Matrix()
        val horizontal = kind == "rightArrow" || kind == "leftArrow"
        val w = if (horizontal) r.width() else r.height(); val h = if (horizontal) r.height() else r.width()
        val hl = min(w, h * head * 2).coerceAtMost(w)
        val t = h * (1 - shaft) / 2
        p.moveTo(0f, t); p.lineTo(w - hl, t); p.lineTo(w - hl, 0f); p.lineTo(w, h / 2); p.lineTo(w - hl, h); p.lineTo(w - hl, h - t); p.lineTo(0f, h - t); p.close()
        when (kind) {
            "rightArrow" -> m.setTranslate(r.left, r.top)
            "leftArrow" -> { m.setScale(-1f, 1f); m.postTranslate(r.right, r.top) }
            "downArrow" -> { m.setRotate(90f); m.postTranslate(r.right, r.top) }
            else -> { m.setRotate(-90f); m.postTranslate(r.left, r.bottom) }
        }
        p.transform(m)
    }

    // ------------------------------------------------------------------ text

    private fun typeface(font: String?, bold: Boolean, italic: Boolean): Typeface {
        val name = font.orEmpty().lowercase()
        val family = when {
            listOf("mono", "courier", "consolas", "menlo").any { it in name } -> Typeface.MONOSPACE
            listOf("times", "georgia", "cambria", "garamond", "palatino", "book", "serif", "baskerville", "constantia").any { it in name } && "sans" !in name -> Typeface.SERIF
            else -> Typeface.SANS_SERIF
        }
        val style = (if (bold) Typeface.BOLD else 0) or (if (italic) Typeface.ITALIC else 0)
        return Typeface.create(family, style)
    }

    /** Lays out each paragraph; [scale] shrinks text that should fit its box. */
    private fun layouts(t: SText, width: Float, scale: Float): List<Triple<SPara, StaticLayout, Float>> = t.paras.map { para ->
        val sb = SpannableStringBuilder()
        for (run in para.runs) {
            val st = sb.length
            sb.append(run.text)
            val en = sb.length
            if (st == en) continue
            sb.setSpan(AbsoluteSizeSpan(maxOf(1, (run.size * scale * 4).toInt()), false), st, en, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(ForegroundColorSpan(run.color), st, en, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(TypefaceSpanCompat(typeface(run.font, run.bold, run.italic)), st, en, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (run.underline) sb.setSpan(UnderlineSpan(), st, en, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (run.strike) sb.setSpan(StrikethroughSpan(), st, en, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (run.baseline > 0) sb.setSpan(SuperscriptSpan(), st, en, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (run.baseline < 0) sb.setSpan(SubscriptSpan(), st, en, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (sb.isEmpty()) sb.append(" ").setSpan(AbsoluteSizeSpan(maxOf(1, (para.emptySize * scale * 4).toInt()), false), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        val first = when {
            para.bullet == null -> para.marL + para.indent
            para.indent < 0 -> para.marL
            else -> para.marL + para.indent + bulletWidth(para, scale)
        }.coerceAtLeast(0f)
        sb.setSpan(LeadingMarginSpan.Standard((first * 4).toInt(), (para.marL * 4).toInt()), 0, sb.length, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply { textSize = 72f; color = 0xFF000000.toInt() }
        val align = when (para.align) { "ctr" -> Layout.Alignment.ALIGN_CENTER; "r" -> Layout.Alignment.ALIGN_OPPOSITE; else -> Layout.Alignment.ALIGN_NORMAL }
        // Laid out 4x larger then drawn at a quarter, so small point sizes keep good letter spacing.
        val layout = StaticLayout.Builder.obtain(sb, 0, sb.length, paint, (max(width, 1f) * 4).toInt())
            .setAlignment(align).setLineSpacing(0f, para.lineSpacing * 0.95f).setIncludePad(false)
            .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE).build()
        Triple(para, layout, layout.height / 4f)
    }

    private fun bulletWidth(para: SPara, scale: Float): Float {
        val run = para.runs.firstOrNull { it.text.isNotBlank() }
        val paint = TextPaint().apply { textSize = (run?.size ?: para.emptySize) * scale * para.bulletScale; typeface = typeface(run?.font, false, false) }
        return paint.measureText("${para.bullet} ")
    }

    private fun height(ls: List<Triple<SPara, StaticLayout, Float>>, scale: Float): Float =
        ls.withIndex().sumOf { (i, it) -> (it.third + (if (i > 0) it.first.spaceBefore * scale else 0f) + it.first.spaceAfter * scale).toDouble() }.toFloat()

    fun drawText(c: Canvas, t: SText, box: RectF) {
        if (t.paras.isEmpty()) return
        val ins = t.insets
        val inner = RectF(box.left + ins[0], box.top + ins[1], box.right - ins[2], box.bottom - ins[3])
        val width = if (t.wrap) inner.width() else 4000f
        var scale = 1f
        var ls = layouts(t, width, scale)
        if (t.shrink) {
            while (height(ls, scale) > inner.height() && scale > 0.4f) { scale -= 0.1f; ls = layouts(t, width, scale) }
        }
        val total = height(ls, scale)
        var y = when (t.anchor) { "ctr" -> inner.top + (inner.height() - total) / 2; "b" -> inner.bottom - total; else -> inner.top }
        val left = if (t.wrap) inner.left else when (t.paras.first().align) { "ctr" -> inner.centerX() - 2000f; "r" -> inner.right - 4000f; else -> inner.left }
        ls.forEachIndexed { i, (para, layout, h) ->
            if (i > 0) y += para.spaceBefore * scale
            c.save()
            c.translate(left, y)
            c.scale(0.25f, 0.25f)
            layout.draw(c)
            c.restore()
            para.bullet?.let { b ->
                val run = para.runs.firstOrNull { it.text.isNotBlank() }
                val size = (run?.size ?: para.emptySize) * scale * para.bulletScale
                val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = size; color = para.bulletColor ?: run?.color ?: 0xFF000000.toInt()
                    typeface = typeface(run?.font, false, false)
                }
                val x = if (para.align == "l") left + (para.marL + para.indent).coerceAtLeast(0f)
                    else left + layout.getLineLeft(0) / 4f - paint.measureText("$b ")
                c.drawText(b, x, y + layout.getLineBaseline(0) / 4f, paint)
            }
            y += h + para.spaceAfter * scale
        }
    }

    // ------------------------------------------------------------------ tables and charts

    private fun drawTable(c: Canvas, t: SShape.Table) {
        val f = t.frame
        val cols = t.cols.ifEmpty { return }
        val sx = if (cols.sum() > 0) f.w / cols.sum() else 1f
        val colX = cols.runningFold(f.x) { acc, w -> acc + w * sx }
        val line = Paint().apply { color = 0xFFFFFFFF.toInt(); style = Paint.Style.STROKE; strokeWidth = 1f }
        val grid = Paint().apply { color = 0xFF9AA0AA.toInt(); style = Paint.Style.STROKE; strokeWidth = 0.5f }
        val anyFill = t.rows.any { r -> r.cells.any { it.fill != null } }
        // Rows grow to fit their text, as in PowerPoint.
        val heights = t.rows.map { row ->
            var h = row.h
            var ci = 0
            for (cell in row.cells) {
                val w = (colX.getOrElse(ci + cell.span) { colX.last() } - colX[ci]).coerceAtLeast(1f)
                if (!cell.merged && cell.rowSpan == 1) {
                    val ls = layouts(cell.text, w - cell.text.insets[0] - cell.text.insets[2], 1f)
                    h = max(h, height(ls, 1f) + cell.text.insets[1] + cell.text.insets[3])
                }
                ci += cell.span
            }
            h
        }
        var y = f.y
        t.rows.forEachIndexed { ri, row ->
            var ci = 0
            for (cell in row.cells) {
                if (ci >= cols.size) break
                val right = colX.getOrElse(ci + cell.span) { colX.last() }
                val bottom = y + (ri until min(t.rows.size, ri + cell.rowSpan)).sumOf { heights[it].toDouble() }.toFloat()
                if (!cell.merged) {
                    val r = RectF(colX[ci], y, right, bottom)
                    cell.fill?.let { c.drawRect(r, Paint().apply { color = it }) }
                    c.drawRect(r, if (anyFill) line else grid)
                    drawText(c, cell.text, r)
                }
                ci += cell.span
            }
            y += heights[ri]
        }
    }

    private fun drawChart(c: Canvas, s: SShape.Chart, r: RectF) {
        val d = s.chart
        val label = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF555A64.toInt(); textSize = (min(r.width(), r.height()) / 22).coerceIn(6f, 14f) }
        if (d == null || d.series.isEmpty() || d.series.all { it.second.isEmpty() }) {
            c.drawRect(r, Paint().apply { color = 0xFFF1F2F4.toInt() })
            c.drawText("Chart", r.centerX() - label.measureText("Chart") / 2, r.centerY(), label)
            return
        }
        var area = RectF(r.left + r.width() * 0.08f, r.top + r.height() * 0.1f, r.right - r.width() * 0.04f, r.bottom - r.height() * 0.16f)
        d.title?.let { t ->
            val tp = TextPaint(label).apply { textSize = label.textSize * 1.4f; color = 0xFF333740.toInt() }
            c.drawText(t, r.centerX() - tp.measureText(t) / 2, r.top + tp.textSize * 1.2f, tp)
            area = RectF(area.left, area.top + tp.textSize, area.right, area.bottom)
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        when (d.kind) {
            "pie", "doughnut" -> {
                val vals = d.series.first().second
                val total = vals.sumOf { abs(it) }.takeIf { it > 0 } ?: return
                val size = min(area.width(), area.height())
                val oval = RectF(area.centerX() - size / 2, area.centerY() - size / 2, area.centerX() + size / 2, area.centerY() + size / 2)
                var start = -90f
                vals.forEachIndexed { i, v ->
                    val sweep = (abs(v) / total * 360).toFloat()
                    fill.color = PALETTE[i % PALETTE.size].let { if (d.colors.size > 1) d.colors.getOrElse(i) { it } else it }
                    c.drawArc(oval, start, sweep, true, fill)
                    start += sweep
                }
                if (d.kind == "doughnut") c.drawOval(RectF(oval.centerX() - size / 4, oval.centerY() - size / 4, oval.centerX() + size / 4, oval.centerY() + size / 4), Paint().apply { color = 0xFFFFFFFF.toInt() })
            }
            else -> {
                val all = d.series.flatMap { it.second }
                val top = max(all.maxOrNull() ?: 1.0, 0.0); val bottom = min(all.minOrNull() ?: 0.0, 0.0)
                val span = (top - bottom).takeIf { it > 0 } ?: 1.0
                val n = d.series.maxOf { it.second.size }
                val axis = Paint().apply { color = 0xFFB8BCC6.toInt(); strokeWidth = 0.75f }
                fun yOf(v: Double) = (area.bottom - (v - bottom) / span * area.height()).toFloat()
                c.drawLine(area.left, yOf(0.0), area.right, yOf(0.0), axis)
                val slot = area.width() / max(n, 1)
                when (d.kind) {
                    "line", "area", "scatter", "radar" -> d.series.forEachIndexed { si, (_, vs) ->
                        val p = Path()
                        vs.forEachIndexed { i, v -> val px = area.left + slot * (i + 0.5f); val py = yOf(v); if (i == 0) p.moveTo(px, py) else p.lineTo(px, py) }
                        c.drawPath(p, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f; color = d.colors[si] })
                    }
                    else -> {
                        val bw = slot * 0.7f / d.series.size
                        d.series.forEachIndexed { si, (_, vs) ->
                            fill.color = d.colors[si]
                            vs.forEachIndexed { i, v ->
                                val bx = area.left + slot * i + slot * 0.15f + bw * si
                                c.drawRect(bx, min(yOf(v), yOf(0.0)), bx + bw, max(yOf(v), yOf(0.0)), fill)
                            }
                        }
                    }
                }
                d.categories.take(n).forEachIndexed { i, cat ->
                    val t = if (label.measureText(cat) > slot) android.text.TextUtils.ellipsize(cat, label, slot, android.text.TextUtils.TruncateAt.END).toString() else cat
                    c.drawText(t, area.left + slot * (i + 0.5f) - label.measureText(t) / 2, area.bottom + label.textSize * 1.4f, label)
                }
            }
        }
    }

    private class TypefaceSpanCompat(private val tf: Typeface) : android.text.style.MetricAffectingSpan() {
        override fun updateDrawState(tp: TextPaint) { tp.typeface = tf }
        override fun updateMeasureState(tp: TextPaint) { tp.typeface = tf }
    }

    companion object {
        private val PALETTE = listOf(0xFF4472C4, 0xFFED7D31, 0xFFA5A5A5, 0xFFFFC000, 0xFF5B9BD5, 0xFF70AD47).map { it.toInt() }
    }
}

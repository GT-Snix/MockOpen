package app.folio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.AbsoluteSizeSpan
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import java.io.File

/**
 * A Word document drawn as PDF pages, the document's own page size and margins: paragraphs with their
 * styles, lists, tables with shading and borders, and pictures. Headers, footers, text boxes and
 * columns aren't drawn. Pages break between lines and between table rows.
 */
object DocxPdf {
    private const val GAP = 6f

    private interface Piece {
        val height: Float
        /** Draws the part from [from] (points down from its top) that fits in [room]; returns how far it got. */
        fun draw(c: Canvas, x: Float, y: Float, from: Float, room: Float): Float
    }

    private class TextPiece(val layout: StaticLayout, val marker: StaticLayout?, val indent: Float, val before: Float) : Piece {
        override val height = before + layout.height
        override fun draw(c: Canvas, x: Float, y: Float, from: Float, room: Float): Float {
            if (from == 0f && room < before + (if (layout.lineCount > 0) layout.getLineBottom(0) else 0).toFloat()) return 0f
            val top = (from - before).coerceAtLeast(0f)
            val startLine = layout.getLineForVertical(top.toInt()).let { if (layout.getLineTop(it) < top) it + 1 else it }.coerceAtMost(layout.lineCount)
            var end = startLine
            val y0 = layout.getLineTop(startLine.coerceAtMost(layout.lineCount - 1)).toFloat()
            val pad = if (from == 0f) before else 0f
            while (end < layout.lineCount && layout.getLineBottom(end) - y0 + pad <= room) end++
            if (end == startLine) return from
            c.save(); c.translate(x + indent, y + pad - y0)
            c.clipRect(0f, y0, layout.width.toFloat(), layout.getLineBottom(end - 1).toFloat())
            layout.draw(c); c.restore()
            if (startLine == 0 && marker != null) { c.save(); c.translate(x + indent - marker.width - 4, y + pad); marker.draw(c); c.restore() }
            return if (end >= layout.lineCount) height else before + layout.getLineTop(end)
        }
    }

    private class PicturePiece(val bmp: Bitmap, val w: Float, val h: Float) : Piece {
        override val height = h + GAP
        override fun draw(c: Canvas, x: Float, y: Float, from: Float, room: Float): Float {
            if (from > 0f) return height
            if (room < h) return 0f
            c.drawBitmap(bmp, null, RectF(x, y, x + w, y + h), Paint(Paint.FILTER_BITMAP_FLAG))
            return height
        }
    }

    private class RowPiece(val cells: List<Triple<Float, Float, List<Piece>>>, val fills: List<Int?>, val merged: List<Boolean>) : Piece {
        override val height = (cells.maxOfOrNull { c -> c.third.sumOf { it.height.toDouble() }.toFloat() } ?: 0f) + 8f
        override fun draw(c: Canvas, x: Float, y: Float, from: Float, room: Float): Float {
            if (from > 0f) return height
            if (room < height && room < 200f) return 0f
            val line = Paint().apply { color = 0xFF9AA0A6.toInt(); style = Paint.Style.STROKE; strokeWidth = 0.5f }
            cells.forEachIndexed { k, (cx, w, pieces) ->
                fills[k]?.let { c.drawRect(x + cx, y, x + cx + w, y + height, Paint().apply { color = it }) }
                c.drawLine(x + cx, y, x + cx + w, y, line)
                c.drawLine(x + cx, y, x + cx, y + height, line); c.drawLine(x + cx + w, y, x + cx + w, y + height, line)
                if (!merged[k]) { var yy = y + 4f; for (p in pieces) { p.draw(c, x + cx + 4f, yy, 0f, Float.MAX_VALUE); yy += p.height } }
            }
            val right = cells.lastOrNull()?.let { it.first + it.second } ?: 0f
            c.drawLine(x, y + height, x + right, y + height, line)
            return height
        }
    }

    fun write(d: DocxDoc, out: File) {
        val page = d.content.page
        val width = page.w - page.left - page.right
        val markers = listMarkers(d.blocks, d.numbering)
        val pieces = ArrayList<Piece>()
        for (b in d.blocks) pieces += pieces(d, b, width, markers)
        val doc = PdfDocument()
        try {
            var n = 1
            var p = doc.startPage(PdfDocument.PageInfo.Builder(page.w.toInt(), page.h.toInt(), n).create())
            var y = page.top
            val bottom = page.h - page.bottom
            for (piece in pieces) {
                var from = 0f
                while (from < piece.height) {
                    val got = piece.draw(p.canvas, page.left, y, from, bottom - y)
                    if (got > from) { y += got - from; from = got }
                    if (from < piece.height) {
                        if (y == page.top && got == from) { from = piece.height; break } // too big for a page: skip the rest
                        doc.finishPage(p); n++
                        p = doc.startPage(PdfDocument.PageInfo.Builder(page.w.toInt(), page.h.toInt(), n).create()); y = page.top
                    }
                }
            }
            doc.finishPage(p)
            out.outputStream().use { doc.writeTo(it) }
        } finally { doc.close() }
    }

    private fun pieces(d: DocxDoc, b: Block, width: Float, markers: Map<Int, String>): List<Piece> = when (b) {
        is Para -> para(d, b, width, markers[b.id])
        is Raw -> if (b.text.isBlank()) emptyList() else listOf(TextPiece(layout(SpannableStringBuilder(b.text), width, Layout.Alignment.ALIGN_NORMAL, 10f), null, 0f, GAP))
        is Table -> {
            val cols = maxOf(b.grid.size, b.rows.maxOfOrNull { r -> r.sumOf { it.span } } ?: 1)
            // Column widths in twips (1/20 point); squeezed to the text width if wider. Without a grid, equal columns.
            val pts = if (b.grid.size == cols && b.grid.sum() > 0) b.grid.map { it / 20f } else List(cols) { width / cols }
            val cw = pts.map { it * minOf(1f, width / pts.sum()) }
            listOf(object : Piece { override val height = GAP; override fun draw(c: Canvas, x: Float, y: Float, from: Float, room: Float) = height }) +
                b.rows.map { row ->
                    var g = 0; var x = 0f
                    val cells = row.map { cell ->
                        var w = 0f; repeat(cell.span) { w += cw.getOrElse(g++) { 40f } }
                        val inner = cell.blocks.flatMap { pieces(d, it, w - 8f, markers) }
                        Triple(x, w, inner).also { x += w }
                    }
                    RowPiece(cells, row.map { c -> c.fill?.toLongOrNull(16)?.let { (0xFF000000 or it).toInt() } }, row.map { it.merged })
                }
        }
    }

    private fun para(d: DocxDoc, p: Para, width: Float, marker: String?): List<Piece> {
        val look = d.styles.look(p.style.styleId)
        val heading = d.styles.level(p.style.styleId) != 0
        val out = ArrayList<Piece>()
        for (i in p.text.indices) if (p.text[i] == Marks.OBJECT) {
            val obj = d.content.objs.getOrNull(d.formats[p.fmt[i]].obj) ?: continue
            val bytes = obj.image?.let { runCatching { d.content.pkg.read(it) }.getOrNull() } ?: continue
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = 2 }) ?: continue
            var w = if (obj.wPt > 0) obj.wPt else bmp.width * 0.75f
            var h = if (obj.hPt > 0) obj.hPt else bmp.height * 0.75f
            if (w > width) { h *= width / w; w = width }
            out += PicturePiece(bmp, w, h)
        }
        val sb = SpannableStringBuilder()
        var i = 0
        while (i < p.text.length) {
            var j = i + 1
            while (j < p.text.length && p.fmt[j] == p.fmt[i]) j++
            val f = d.formats[p.fmt[i]]
            val start = sb.length
            for (k in i until j) when (val ch = p.text[k]) { Marks.OBJECT, Marks.HIDDEN -> {}; Marks.LINE -> sb.append('\n'); else -> sb.append(ch) }
            val end = sb.length
            if (end > start) {
                fun span(o: Any) = sb.setSpan(o, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                val bold = f.b ?: look.b; val italic = f.i ?: look.i
                if (bold || italic) span(StyleSpan(if (bold && italic) Typeface.BOLD_ITALIC else if (bold) Typeface.BOLD else Typeface.ITALIC))
                if (f.u == true || f.link >= 0) span(UnderlineSpan())
                if (f.strike == true) span(StrikethroughSpan())
                span(AbsoluteSizeSpan(((f.size ?: look.size) / 2f).toInt().coerceAtLeast(4)))
                val color = if (f.link >= 0) "3B5BDB" else f.color ?: look.color
                color?.toLongOrNull(16)?.let { span(ForegroundColorSpan((0xFF000000 or it).toInt())) }
                when (f.highlight) { null, "none" -> {}; "yellow" -> span(BackgroundColorSpan(0xFFFFF176.toInt())); else -> span(BackgroundColorSpan(0xFFE6EE9C.toInt())) }
            }
            i = j
        }
        if (sb.isEmpty() && out.isNotEmpty()) return out
        val align = when (p.style.jc ?: look.jc) { "center" -> Layout.Alignment.ALIGN_CENTER; "right", "end" -> Layout.Alignment.ALIGN_OPPOSITE; else -> Layout.Alignment.ALIGN_NORMAL }
        val indent = if (marker != null) 18f + 18f * p.style.ilvl else 0f
        val size = look.size / 2f
        val layout = layout(sb, width - indent, align, size, justify = (p.style.jc ?: look.jc) == "both")
        val mark = marker?.let { layout(SpannableStringBuilder(it), 16f, Layout.Alignment.ALIGN_OPPOSITE, size) }
        out += TextPiece(layout, mark, indent, if (heading) 12f else if (marker != null) 2f else GAP)
        return out
    }

    private fun layout(text: CharSequence, width: Float, align: Layout.Alignment, size: Float, justify: Boolean = false): StaticLayout {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; color = 0xFF000000.toInt() }
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, width.toInt().coerceAtLeast(10))
            .setAlignment(align).setLineSpacing(0f, 1.15f).setIncludePad(false)
            .apply { if (justify) setJustificationMode(Layout.JUSTIFICATION_MODE_INTER_WORD) }.build()
    }
}

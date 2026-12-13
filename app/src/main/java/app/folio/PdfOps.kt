package app.folio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.net.Uri
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.blend.BlendMode
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

class PageText(val text: String, val boxes: List<NRect?>) {
    /** Every occurrence of [q], each as a list of line rectangles. */
    fun find(q: String): List<List<NRect>> {
        if (q.isBlank()) return emptyList()
        val hay = text.lowercase()
        val needle = q.lowercase()
        if (hay.length != text.length) return emptyList()
        val out = ArrayList<List<NRect>>()
        var i = hay.indexOf(needle)
        while (i >= 0) {
            val rects = lines(i, i + needle.length - 1)
            if (rects.isNotEmpty()) out += rects
            i = hay.indexOf(needle, i + 1)
        }
        return out
    }

    /** The characters [from] to [to] (inclusive) as one rectangle per line. */
    fun lines(from: Int, to: Int): List<NRect> {
        val rects = ArrayList<NRect>()
        for (j in from.coerceAtLeast(0)..minOf(to, boxes.size - 1)) {
            val b = boxes[j] ?: continue
            val last = rects.lastOrNull()
            if (last != null && b.t < last.b && b.b > last.t) rects[rects.size - 1] = last.union(b)
            else rects += b
        }
        return rects
    }

    /**
     * The character nearest [p] on a page of [pw] by [ph] points, if one is within [maxPt] points. Distance up
     * and down counts three times, so a finger between two lines picks the line it is on.
     */
    fun indexAt(p: Pt, pw: Float, ph: Float, maxPt: Float = 40f): Int? {
        var best = -1; var bestD = Float.MAX_VALUE
        boxes.forEachIndexed { i, b ->
            if (b == null) return@forEachIndexed
            val dx = (if (p.x < b.l) b.l - p.x else if (p.x > b.r) p.x - b.r else 0f) * pw
            val dy = (if (p.y < b.t) b.t - p.y else if (p.y > b.b) p.y - b.b else 0f) * ph
            val d = dx + dy * 3
            if (d < bestD) { bestD = d; best = i }
        }
        return best.takeIf { it >= 0 && bestD <= maxPt }
    }

    /** The text from the character nearest [a] to the one nearest [b], in reading order, as line rectangles. */
    fun span(a: Pt, b: Pt, pw: Float, ph: Float): List<NRect> {
        val i = indexAt(a, pw, ph) ?: return emptyList()
        val j = indexAt(b, pw, ph) ?: return emptyList()
        return lines(minOf(i, j), maxOf(i, j))
    }

    /** The words of [span], for showing or copying. */
    fun textOf(a: Pt, b: Pt, pw: Float, ph: Float): String {
        val i = indexAt(a, pw, ph) ?: return ""
        val j = indexAt(b, pw, ph) ?: return ""
        return text.substring(minOf(i, j), maxOf(i, j) + 1).trim()
    }
}

object PdfOps {
    fun init(ctx: Context) {
        PDFBoxResourceLoader.init(ctx.applicationContext)
        FontFiles.init(ctx.applicationContext)
    }

    private fun load(f: File): PDDocument = PDDocument.load(f, MemoryUsageSetting.setupMixed(64L shl 20))

    /**
     * Writes [pages] (from any number of sources) into one new PDF, burning in the marks and writing comments
     * as real annotations. Annotations read from a page as marks ([imported], by source and page index) stay
     * in the file as they were while their marks are unchanged. [opts] fills form fields, keeps the forms
     * fillable (or flattens them) and sets a password.
     */
    fun export(
        sources: Map<Int, PageSource>, pages: List<PageRef>, out: File, opts: SaveOptions = SaveOptions(),
        imported: Map<Pair<Int, Int>, List<Annot>> = emptyMap(),
    ) {
        val docs = HashMap<Int, PDDocument>()
        val outDoc = PDDocument()
        try {
            val fonts = HashMap<File?, PDFont>()
            for (p in pages) {
                val src = docs.getOrPut(p.sourceId) {
                    load(sources.getValue(p.sourceId).file).also { d -> opts.values[p.sourceId]?.let { PdfExtras.fill(d, it) } }
                }
                val sp = src.getPage(p.index)
                val np = outDoc.importPage(sp)
                val orig = PageFrame.normalize(sp.rotation)
                np.rotation = PageFrame.combine(orig, p.rot)
                val imp = imported[p.sourceId to p.index].orEmpty()
                val unchanged = p.annots.filter { a -> a.origin != null && imp.any { it == a } }
                val draw = p.annots.filter { it !is Comment && it !in unchanged }
                val comments = p.annots.filter { it is Comment && it !in unchanged }.map { it as Comment }
                val cb = sp.cropBox
                val frame = PageFrame.forUserBox(cb.width.toDouble(), cb.height.toDouble(), orig)
                val o = XY(cb.lowerLeftX.toDouble(), cb.lowerLeftY.toDouble())
                val added = comments.flatMap { c ->
                    PdfAnnots.writeComment(outDoc, np, c, frame.width.toFloat(), frame.height.toFloat()) { u, v ->
                        frame.markToUser(u.toDouble(), v.toDouble(), o).let { floatArrayOf(it.x.toFloat(), it.y.toFloat()) }
                    }
                }
                PdfAnnots.setAnnots(
                    np, sp, imp.flatMap { it.origin?.indices.orEmpty() }.toSet(),
                    unchanged.flatMap { it.origin?.indices.orEmpty() }.toSet(), added,
                )
                if (draw.isNotEmpty()) {
                    for (t in draw) if (t is TextNote) t.style.let { st -> fonts.getOrPut(st.file) { loadFont(outDoc, st.file, t.font) } }
                    drawAnnots(outDoc, np, sp.cropBox, orig, draw, fonts)
                }
            }
            PdfExtras.carryForms(outDoc, docs.values)
            if (opts.flatten) outDoc.documentCatalog.acroForm?.flatten()
            opts.password?.let { PdfExtras.protect(outDoc, it) }
            outDoc.save(out)
        } finally {
            runCatching { outDoc.close() }
            docs.values.forEach { runCatching { it.close() } }
        }
    }

    /**
     * A PDF of [pages], each set to show only its rectangle (mark space, as the page is displayed) by moving
     * its crop box. Nothing else on the page changes; marks are not drawn.
     */
    fun cropPages(sources: Map<Int, PageSource>, pages: List<Pair<PageRef, NRect>>, out: File) {
        val docs = HashMap<Int, PDDocument>()
        val outDoc = PDDocument()
        try {
            for ((p, r) in pages) {
                val src = docs.getOrPut(p.sourceId) { load(sources.getValue(p.sourceId).file) }
                val sp = src.getPage(p.index)
                val np = outDoc.importPage(sp)
                np.mediaBox = sp.mediaBox
                np.rotation = sp.rotation
                np.cropBox = cropBoxFor(sp, r)
            }
            outDoc.save(out)
        } finally {
            outDoc.close()
            docs.values.forEach { it.close() }
        }
    }

    /**
     * A copy of the whole file [src] with the pages in [rects] (page index to the part to keep, mark space)
     * cropped. Everything else, form fields included, stays as it was.
     */
    fun cropFile(src: File, rects: Map<Int, NRect>, out: File) = load(src).use { doc ->
        for ((i, r) in rects) doc.getPage(i).let { it.cropBox = cropBoxFor(it, r) }
        doc.save(out)
    }

    /** The crop box that shows only [r] (mark space, as [page] is displayed) of [page]. */
    private fun cropBoxFor(page: PDPage, r: NRect): PDRectangle {
        val cb = page.cropBox
        val frame = PageFrame.forUserBox(cb.width.toDouble(), cb.height.toDouble(), PageFrame.normalize(page.rotation))
        val origin = XY(cb.lowerLeftX.toDouble(), cb.lowerLeftY.toDouble())
        val a = frame.markToUser(r.l.toDouble(), r.t.toDouble(), origin)
        val b = frame.markToUser(r.r.toDouble(), r.b.toDouble(), origin)
        return PDRectangle(minOf(a.x, b.x).toFloat(), minOf(a.y, b.y).toFloat(), abs(a.x - b.x).toFloat(), abs(a.y - b.y).toFloat())
    }

    /** The same font [file] the screen uses, embedded (only the letters used), or a standard font. */
    private fun loadFont(doc: PDDocument, file: File?, font: TextFont = TextFont.Sans): PDFont {
        for (f in listOfNotNull(file, TextFont.Sans.style(false, false).file)) runCatching { return PDType0Font.load(doc, f) }
        return when (font) { TextFont.Serif -> PDType1Font.TIMES_ROMAN; TextFont.Mono -> PDType1Font.COURIER; else -> PDType1Font.HELVETICA }
    }

    /** Replaces characters the font cannot encode with '?', instead of failing the whole save. */
    private fun safeText(font: PDFont, s: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val ch = String(Character.toChars(cp))
            sb.append(if (runCatching { font.encode(ch) }.isSuccess) ch else "?")
            i += Character.charCount(cp)
        }
        return sb.toString()
    }

    private fun rgb(c: Int) = floatArrayOf(
        ((c shr 16) and 0xFF) / 255f,
        ((c shr 8) and 0xFF) / 255f,
        (c and 0xFF) / 255f,
    )

    private fun drawAnnots(
        doc: PDDocument, page: PDPage, box: PDRectangle, rot: Int,
        annots: List<Annot>, fonts: Map<File?, PDFont>,
    ) {
        val frame = PageFrame.forUserBox(box.width.toDouble(), box.height.toDouble(), rot)
        val origin = XY(box.lowerLeftX.toDouble(), box.lowerLeftY.toDouble())
        val dispW = frame.width.toFloat()
        val dispH = frame.height.toFloat()

        // Mark space -> PDF user space.
        fun map(u: Float, v: Float): FloatArray =
            frame.markToUser(u.toDouble(), v.toDouble(), origin).let { floatArrayOf(it.x.toFloat(), it.y.toFloat()) }

        PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
            for (a in annots) {
                cs.saveGraphicsState()
                val c = rgb(a.color)
                val alpha = when (a) { is Ink -> if (a.highlighter) 1f else a.alpha; is Box -> a.alpha; is Shape -> a.alpha; else -> 1f }
                if (alpha < 1f) cs.setGraphicsStateParameters(PDExtendedGraphicsState().apply {
                    strokingAlphaConstant = alpha
                    nonStrokingAlphaConstant = alpha
                })
                when (a) {
                    is Ink -> if (a.fill) {
                        cs.setNonStrokingColor(c[0], c[1], c[2])
                        for (s in a.strokes) {
                            if (s.size < 3) continue
                            val p0 = map(s[0].x, s[0].y)
                            cs.moveTo(p0[0], p0[1])
                            for (i in 1 until s.size) map(s[i].x, s[i].y).let { cs.lineTo(it[0], it[1]) }
                            cs.closePath()
                        }
                        cs.fillEvenOdd()
                    } else {
                        if (a.highlighter) {
                            val gs = PDExtendedGraphicsState()
                            gs.strokingAlphaConstant = 0.4f
                            gs.blendMode = BlendMode.MULTIPLY
                            cs.setGraphicsStateParameters(gs)
                        }
                        cs.setStrokingColor(c[0], c[1], c[2])
                        cs.setLineWidth(a.width)
                        cs.setLineCapStyle(1)
                        cs.setLineJoinStyle(1)
                        for (s in a.strokes) {
                            if (s.isEmpty()) continue
                            val p0 = map(s[0].x, s[0].y)
                            cs.moveTo(p0[0], p0[1])
                            if (s.size == 1) cs.lineTo(p0[0] + 0.01f, p0[1])
                            else for (i in 1 until s.size) {
                                val q = map(s[i].x, s[i].y)
                                cs.lineTo(q[0], q[1])
                            }
                            cs.stroke()
                        }
                    }
                    is Box -> {
                        val p = map(a.rect.l, a.rect.t)
                        val q = map(a.rect.r, a.rect.b)
                        val rx = minOf(p[0], q[0]); val ry = minOf(p[1], q[1])
                        val rw = abs(p[0] - q[0]); val rh = abs(p[1] - q[1])
                        if (a.filled) {
                            cs.setNonStrokingColor(c[0], c[1], c[2])
                            cs.addRect(rx, ry, rw, rh)
                            cs.fill()
                        } else {
                            cs.setStrokingColor(c[0], c[1], c[2])
                            cs.setLineWidth(a.width)
                            cs.addRect(rx, ry, rw, rh)
                            cs.stroke()
                        }
                    }
                    is TextMark -> {
                        if (a.kind == MarkupKind.Highlight) {
                            cs.setGraphicsStateParameters(PDExtendedGraphicsState().apply {
                                nonStrokingAlphaConstant = 0.4f
                                blendMode = BlendMode.MULTIPLY
                            })
                            cs.setNonStrokingColor(c[0], c[1], c[2])
                            for (r in a.rects) {
                                val p = map(r.l, r.t); val q = map(r.r, r.b)
                                cs.addRect(minOf(p[0], q[0]), minOf(p[1], q[1]), abs(p[0] - q[0]), abs(p[1] - q[1]))
                            }
                            cs.fill()
                        } else {
                            cs.setStrokingColor(c[0], c[1], c[2])
                            for (r in a.rects) {
                                val (y, w) = a.lineAt(r, dispH)
                                cs.setLineWidth(w)
                                val p = map(r.l, y); val q = map(r.r, y)
                                cs.moveTo(p[0], p[1]); cs.lineTo(q[0], q[1]); cs.stroke()
                            }
                        }
                    }
                    is Shape -> {
                        cs.setStrokingColor(c[0], c[1], c[2])
                        cs.setNonStrokingColor(c[0], c[1], c[2])
                        cs.setLineWidth(a.width)
                        cs.setLineCapStyle(1)
                        cs.setLineJoinStyle(1)
                        for (poly in ShapeGeometry.polys(a, dispW, dispH)) {
                            if (poly.pts.isEmpty()) continue
                            val p0 = map(poly.pts[0].x, poly.pts[0].y)
                            cs.moveTo(p0[0], p0[1])
                            for (i in 1 until poly.pts.size) map(poly.pts[i].x, poly.pts[i].y).let { cs.lineTo(it[0], it[1]) }
                            if (poly.closed) cs.closePath()
                            if (poly.fill) cs.fill() else cs.stroke()
                        }
                    }
                    is TextNote -> fonts[a.style.file]?.let { font ->
                        val st = a.style
                        cs.setNonStrokingColor(c[0], c[1], c[2])
                        if (st.fakeBold) {
                            // Bold is drawn by outlining the letters as well as filling them, as the screen does.
                            cs.setStrokingColor(c[0], c[1], c[2])
                            cs.setLineWidth(a.size / 28f)
                        }
                        a.lines.forEachIndexed { i, line ->
                            if (line.isEmpty()) return@forEachIndexed
                            val (ox, oy) = a.turn(a.lineStart(i), a.size * (TextMeasure.BASELINE + TextMeasure.LINE * i))
                            val p = map(a.at.x + ox / dispW, a.at.y + oy / dispH)
                            cs.beginText()
                            cs.setFont(font, a.size)
                            if (st.fakeBold) cs.setRenderingMode(com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode.FILL_STROKE)
                            val turn = Matrix.getRotateInstance(Math.toRadians(frame.userTextAngle(a.rot).toDouble()), p[0], p[1])
                            // Italic leans the letters: x moves right as y goes up in the text's own space.
                            cs.setTextMatrix(if (st.fakeItalic) Matrix(1f, 0f, TextMeasure.SLANT, 1f, 0f, 0f).multiply(turn) else turn)
                            cs.showText(safeText(font, line))
                            cs.endText()
                        }
                    }
                    is Foreign -> {
                        // The picture is upright as the page is shown: its corners give the image's axes.
                        val tl = map(a.rect.l, a.rect.t); val tr = map(a.rect.r, a.rect.t); val bl = map(a.rect.l, a.rect.b)
                        val img = com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory.createFromImage(doc, a.picture)
                        cs.drawImage(img, Matrix(tr[0] - tl[0], tr[1] - tl[1], tl[0] - bl[0], tl[1] - bl[1], bl[0], bl[1]))
                    }
                    is Comment -> {}
                }
                cs.restoreGraphicsState()
            }
        }
    }

    /**
     * Text with per-character boxes, for search and copy. [sorted] orders it top to bottom across the page;
     * otherwise it comes in the file's own order, which usually follows each column down, as Mark text needs.
     */
    fun extractText(file: File, sorted: Boolean = true): List<PageText> = load(file).use { doc ->
        (0 until doc.numberOfPages).map { i ->
            val page = doc.getPage(i)
            val cb = page.cropBox
            val frame = PageFrame.forUserBox(cb.width.toDouble(), cb.height.toDouble(), page.rotation)
            val st = Collector(frame)
            st.sortByPosition = sorted
            st.startPage = i + 1
            st.endPage = i + 1
            runCatching { st.getText(doc) }
            PageText(st.sb.toString(), st.boxes.toList())
        }
    }

    private class Collector(val frame: PageFrame) : PDFTextStripper() {
        val sb = StringBuilder()
        val boxes = ArrayList<NRect?>()

        override fun writeString(text: String?, textPositions: MutableList<TextPosition>?) {
            for (tp in textPositions ?: return) {
                val u = tp.unicode ?: continue
                val hgt = max(tp.height, tp.fontSizeInPt * 0.7f).toDouble()
                // pdfbox gives positions in user space measured from the CropBox corner; the text matrix's
                // second column is the glyphs' "up", so this works however the text runs on the page
                val m = tp.textMatrix
                val (tl, br) = frame.userTextBoxToMark(
                    XY(m.translateX.toDouble(), m.translateY.toDouble()), XY(tp.endX.toDouble(), tp.endY.toDouble()),
                    XY(m.getValue(1, 0).toDouble(), m.getValue(1, 1).toDouble()), hgt, hgt * 0.2,
                )
                val r = NRect(tl.x.toFloat(), tl.y.toFloat(), br.x.toFloat(), br.y.toFloat())
                for (ch in u) { sb.append(ch); boxes.add(r) }
            }
        }

        override fun writeWordSeparator() { sb.append(' '); boxes.add(null) }
        override fun writeLineSeparator() { sb.append('\n'); boxes.add(null) }
    }

    /** One page per image, A4 width, page height follows the image. Returns pages written. */
    fun imagesToPdf(ctx: Context, uris: List<Uri>, out: File): Int = PDDocument().use { doc ->
        var n = 0
        for (u in uris) {
            val bmp = decode(ctx, u) ?: continue
            val img = JPEGFactory.createFromImage(doc, bmp, 0.88f)
            val pw = 595f
            val ph = pw * bmp.height / bmp.width
            val page = PDPage(PDRectangle(pw, ph))
            doc.addPage(page)
            PDPageContentStream(doc, page).use { it.drawImage(img, 0f, 0f, pw, ph) }
            bmp.recycle()
            n++
        }
        if (n > 0) doc.save(out)
        n
    }

    private fun decode(ctx: Context, uri: Uri): Bitmap? = runCatching {
        val src = ImageDecoder.createSource(ctx.contentResolver, uri)
        val bmp = ImageDecoder.decodeBitmap(src) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val m = max(info.size.width, info.size.height)
            if (m > 2400) {
                val f = 2400f / m
                d.setTargetSize((info.size.width * f).roundToInt(), (info.size.height * f).roundToInt())
            }
        }
        if (!bmp.hasAlpha()) bmp
        else {
            // JPEG has no alpha: flatten onto white so transparent areas don't turn black.
            val flat = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
            Canvas(flat).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(bmp, 0f, 0f, null) }
            bmp.recycle()
            flat
        }
    }.getOrNull()

    fun blankPdf(out: File, w: Float = 595f, h: Float = 842f) = PDDocument().use {
        it.addPage(PDPage(PDRectangle(w, h)))
        it.save(out)
    }
}

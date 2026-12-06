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
            val rects = ArrayList<NRect>()
            for (j in i until minOf(i + needle.length, boxes.size)) {
                val b = boxes[j] ?: continue
                val last = rects.lastOrNull()
                if (last != null && b.t < last.b && b.b > last.t) rects[rects.size - 1] = last.union(b)
                else rects += b
            }
            if (rects.isNotEmpty()) out += rects
            i = hay.indexOf(needle, i + 1)
        }
        return out
    }
}

object PdfOps {
    fun init(ctx: Context) = PDFBoxResourceLoader.init(ctx.applicationContext)

    private fun load(f: File): PDDocument = PDDocument.load(f, MemoryUsageSetting.setupMixed(64L shl 20))

    private fun norm(deg: Int) = ((deg % 360) + 360) % 360

    /** Writes [pages] (from any number of sources) into one new PDF, burning in the annotations. */
    fun export(sources: Map<Int, PdfSource>, pages: List<PageRef>, out: File) {
        val docs = HashMap<Int, PDDocument>()
        val outDoc = PDDocument()
        try {
            var font: PDFont? = null
            for (p in pages) {
                val src = docs.getOrPut(p.sourceId) { load(sources.getValue(p.sourceId).file) }
                val sp = src.getPage(p.index)
                val np = outDoc.importPage(sp)
                val orig = norm(sp.rotation)
                np.rotation = norm(orig + p.rot)
                if (p.annots.isNotEmpty()) {
                    if (font == null && p.annots.any { it is TextNote }) font = loadFont(outDoc)
                    drawAnnots(outDoc, np, sp.cropBox, orig, p.annots, font)
                }
            }
            outDoc.save(out)
        } finally {
            runCatching { outDoc.close() }
            docs.values.forEach { runCatching { it.close() } }
        }
    }

    private fun loadFont(doc: PDDocument): PDFont {
        val candidates = listOf(
            "/system/fonts/Roboto-Regular.ttf",
            "/system/fonts/NotoSans-Regular.ttf",
            "/system/fonts/DroidSans.ttf",
        )
        for (path in candidates) {
            val f = File(path)
            if (!f.exists()) continue
            runCatching { return PDType0Font.load(doc, f) }
        }
        return PDType1Font.HELVETICA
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
        annots: List<Annot>, font: PDFont?,
    ) {
        val x0 = box.lowerLeftX; val y0 = box.lowerLeftY
        val w = box.width; val h = box.height
        val dispW = if (rot % 180 == 0) w else h
        val dispH = if (rot % 180 == 0) h else w

        // Normalised display coordinates (top-left origin) -> PDF user space.
        fun map(u: Float, v: Float): FloatArray = when (rot) {
            90 -> floatArrayOf(x0 + v * w, y0 + u * h)
            180 -> floatArrayOf(x0 + (1 - u) * w, y0 + v * h)
            270 -> floatArrayOf(x0 + (1 - v) * w, y0 + (1 - u) * h)
            else -> floatArrayOf(x0 + u * w, y0 + (1 - v) * h)
        }

        PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
            for (a in annots) {
                cs.saveGraphicsState()
                val c = rgb(a.color)
                when (a) {
                    is Ink -> {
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
                    is TextNote -> if (font != null) {
                        cs.setNonStrokingColor(c[0], c[1], c[2])
                        a.lines.forEachIndexed { i, line ->
                            if (line.isEmpty()) return@forEachIndexed
                            val (ox, oy) = a.turn(0f, a.size * (TextMeasure.BASELINE + TextMeasure.LINE * i))
                            val p = map(a.at.x + ox / dispW, a.at.y + oy / dispH)
                            cs.beginText()
                            cs.setFont(font, a.size)
                            cs.setTextMatrix(Matrix.getRotateInstance(Math.toRadians((rot + a.rot).toDouble()), p[0], p[1]))
                            cs.showText(safeText(font, line))
                            cs.endText()
                        }
                    }
                }
                cs.restoreGraphicsState()
            }
        }
    }

    /** Text with per-character boxes, for search and copy. */
    fun extractText(file: File): List<PageText> = load(file).use { doc ->
        (0 until doc.numberOfPages).map { i ->
            val page = doc.getPage(i)
            val cb = page.cropBox
            val rot = norm(page.rotation)
            val pw = if (rot % 180 == 0) cb.width else cb.height
            val ph = if (rot % 180 == 0) cb.height else cb.width
            val st = Collector(pw, ph)
            st.sortByPosition = true
            st.startPage = i + 1
            st.endPage = i + 1
            runCatching { st.getText(doc) }
            PageText(st.sb.toString(), st.boxes.toList())
        }
    }

    private class Collector(val pw: Float, val ph: Float) : PDFTextStripper() {
        val sb = StringBuilder()
        val boxes = ArrayList<NRect?>()

        override fun writeString(text: String?, textPositions: MutableList<TextPosition>?) {
            for (tp in textPositions ?: return) {
                val u = tp.unicode ?: continue
                val hgt = max(tp.height, tp.fontSizeInPt * 0.7f)
                val r = NRect(tp.x / pw, (tp.y - hgt) / ph, (tp.x + tp.width) / pw, (tp.y + hgt * 0.2f) / ph)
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

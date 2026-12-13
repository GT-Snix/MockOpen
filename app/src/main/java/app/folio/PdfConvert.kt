package app.folio

import android.graphics.Bitmap
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * PDF to plain text and PDF to Word. Both read the PDF's text the way pdfbox splits it into lines and
 * paragraphs. The text keeps the PDF's own lines; the Word file joins each paragraph's lines, turns
 * paragraphs set clearly larger than the body text into headings, keeps bold and italic, and starts
 * each PDF page on a new Word page. Pages with no text (scans) become pictures in the Word file.
 * Tables, columns side by side and text in shapes come out as plain paragraphs, as in every such converter.
 */
object PdfConvert {
    data class Run(val text: String, val size: Float, val bold: Boolean, val italic: Boolean)

    /** One paragraph: its lines, each a list of runs. */
    data class Para(val lines: List<List<Run>>) {
        val text: String get() = lines.joinToString("\n") { l -> l.joinToString("") { it.text } }
        val chars: Int get() = lines.sumOf { l -> l.sumOf { it.text.length } }
    }

    /** One page: its paragraphs and its size in points (as shown, rotation applied). */
    data class Page(val paras: List<Para>, val width: Float, val height: Float)

    // ---------- reading ----------

    fun read(file: File): List<Page> = PDDocument.load(file, MemoryUsageSetting.setupMixed(64L shl 20)).use { doc ->
        (0 until doc.numberOfPages).map { i ->
            val page = doc.getPage(i)
            val st = Collector()
            st.startPage = i + 1
            st.endPage = i + 1
            runCatching { st.getText(doc) }
            st.finish()
            val box = page.cropBox
            val turned = page.rotation % 180 != 0
            Page(st.paras.filter { p -> p.text.isNotBlank() }, if (turned) box.height else box.width, if (turned) box.width else box.height)
        }
    }

    private class Collector : PDFTextStripper() {
        val paras = ArrayList<Para>()
        private var lines = ArrayList<List<Run>>()
        private var line = ArrayList<Run>()

        private fun add(text: String, size: Float, bold: Boolean, italic: Boolean) {
            val last = line.lastOrNull()
            if (last != null && abs(last.size - size) < 0.6f && last.bold == bold && last.italic == italic) line[line.size - 1] = last.copy(text = last.text + text)
            else line.add(Run(text, size, bold, italic))
        }

        private fun spaceRun() {
            val last = line.lastOrNull() ?: return
            if (!last.text.endsWith(" ")) line[line.size - 1] = last.copy(text = last.text + " ")
        }

        private fun endLine() {
            if (line.isNotEmpty()) {
                val last = line.last()
                line[line.size - 1] = last.copy(text = last.text.trimEnd())
                if (line.any { it.text.isNotEmpty() }) lines.add(line.filter { it.text.isNotEmpty() })
            }
            line = ArrayList()
        }

        fun finish() {
            endLine()
            if (lines.isNotEmpty()) paras.add(Para(lines))
            lines = ArrayList()
        }

        override fun writeString(text: String?, textPositions: MutableList<TextPosition>?) {
            for (tp in textPositions ?: return) {
                val u = tp.unicode ?: continue
                val (b, i) = style(tp.font)
                add(clean(u), tp.fontSizeInPt.takeIf { it > 0f } ?: tp.heightDir, b, i)
            }
        }

        override fun writeWordSeparator() = spaceRun()
        override fun writeLineSeparator() = endLine()
        override fun writeParagraphStart() = finish()
        override fun writeParagraphEnd() = finish()
        override fun writePageStart() {}
        override fun writePageEnd() = finish()
        override fun startPage(page: PDPage?) {}
        override fun endPage(page: PDPage?) {}
    }

    private val styleCache = HashMap<PDFont, Pair<Boolean, Boolean>>()

    private fun style(f: PDFont?): Pair<Boolean, Boolean> {
        f ?: return false to false
        return synchronized(styleCache) {
            styleCache.getOrPut(f) {
                val name = (f.name ?: "").substringAfter('+').lowercase()
                val d = runCatching { f.fontDescriptor }.getOrNull()
                val bold = listOf("bold", "black", "heavy", "semibold", "demi").any { it in name } ||
                    (d?.isForceBold == true) || ((d?.fontWeight ?: 0f) >= 600f)
                val italic = "italic" in name || "oblique" in name || (d?.isItalic == true) || abs(d?.italicAngle ?: 0f) > 1f
                bold to italic
            }
        }
    }

    /** Characters XML 1.0 can't hold are dropped (tabs stay), and ligatures such as "ﬁ" become their letters. */
    private fun clean(s: String) = s.filter { it == '\t' || it >= ' ' && it != '\uFFFE' && it != '\uFFFF' }
        .let { t -> if (t.any { it in '\uFB00'..'\uFB06' }) java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFKC) else t }

    // ---------- plain text ----------

    /** The PDF's lines, a blank line between paragraphs, and a form feed between pages. */
    fun text(pages: List<Page>): String = pages.joinToString("\n\u000C\n") { p -> p.paras.joinToString("\n\n") { it.text } }.trimEnd() + "\n"

    // ---------- Word ----------

    enum class Kind { Title, Heading1, Heading2, Heading3, Normal }

    /** The size most of the text is set in. */
    fun bodySize(pages: List<Page>): Float {
        val count = HashMap<Int, Int>()
        for (p in pages) for (para in p.paras) for (l in para.lines) for (r in l) count.merge((r.size * 2).roundToInt(), r.text.length, Int::plus)
        return (count.maxByOrNull { it.value }?.key ?: 22) / 2f
    }

    fun kind(p: Para, body: Float, first: Boolean): Kind {
        val runs = p.lines.flatten().filter { it.text.isNotBlank() }
        if (runs.isEmpty() || p.chars > 400 || p.lines.size > 6) return Kind.Normal
        val size = runs.sumOf { (it.size * it.text.length).toDouble() } / runs.sumOf { it.text.length }
        val r = size / body
        return when {
            p.chars > 200 && r < 1.2 -> Kind.Normal
            r >= 1.9 && first -> Kind.Title
            r >= 1.45 -> Kind.Heading1
            r >= 1.2 -> Kind.Heading2
            r >= 1.05 && runs.all { it.bold } -> Kind.Heading3
            r >= 0.95 && runs.all { it.bold } && p.chars <= 80 && p.lines.size == 1 && !p.text.trimEnd().endsWith('.') -> Kind.Heading3
            else -> Kind.Normal
        }
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun runXml(r: Run, keepSize: Boolean): String {
        val pr = buildString {
            if (r.bold) append("<w:b/>")
            if (r.italic) append("<w:i/>")
            if (keepSize) { val hp = (r.size * 2).roundToInt().coerceIn(2, 3276); append("<w:sz w:val=\"$hp\"/><w:szCs w:val=\"$hp\"/>") }
        }
        val parts = r.text.split('\t')
        val body = parts.mapIndexed { i, t -> (if (i > 0) "<w:tab/>" else "") + (if (t.isEmpty()) "" else "<w:t xml:space=\"preserve\">${esc(t)}</w:t>") }.joinToString("")
        return "<w:r>${if (pr.isEmpty()) "" else "<w:rPr>$pr</w:rPr>"}$body</w:r>"
    }

    /**
     * Joins a paragraph's lines with spaces. A word broken over two lines ("infor-" then "mation") is put back
     * together; any other hyphen at the end of a line stays, with no space after it.
     */
    fun joined(p: Para): List<Run> {
        val out = ArrayList<Run>()
        p.lines.forEachIndexed { i, l ->
            val last = out.lastOrNull()
            val next = l.firstOrNull()?.text?.firstOrNull()
            if (last != null && last.text.length >= 3 && last.text.endsWith("-") && last.text[last.text.length - 2].isLowerCase() &&
                last.text[last.text.length - 3].isLetter() && next != null && next.isLowerCase()
            ) out[out.size - 1] = last.copy(text = last.text.dropLast(1))
            for (r in l) {
                val last = out.lastOrNull()
                if (last != null && last.size == r.size && last.bold == r.bold && last.italic == r.italic) out[out.size - 1] = last.copy(text = last.text + r.text) else out.add(r)
            }
            if (i < p.lines.size - 1 && out.isNotEmpty()) {
                val last = out.last()
                if (!last.text.endsWith("-") && !last.text.endsWith(" ")) out[out.size - 1] = last.copy(text = last.text + " ")
            }
        }
        return out
    }

    /**
     * A .docx of [pages]. [picture] gives a JPEG of a page by index, for pages with no text, or null to leave
     * them as an empty page.
     */
    fun docx(pages: List<Page>, picture: (Int) -> ByteArray?): ByteArray {
        val body = bodySize(pages)
        val first = pages.firstOrNull()
        val pw = ((first?.width ?: 595f) * 20).roundToInt().coerceIn(2880, 31680)
        val ph = ((first?.height ?: 842f) * 20).roundToInt().coerceIn(2880, 31680)
        val margin = 1080
        val media = ArrayList<Pair<String, ByteArray>>()
        val sb = StringBuilder()
        var firstPara = true
        val merged = pages.map { it.copy(paras = mergeHeadings(it.paras, body)) }
        merged.forEachIndexed { i, page ->
            val brk = if (i > 0) "<w:pPr><w:pageBreakBefore/></w:pPr>" else ""
            var started = false
            if (page.paras.isEmpty()) {
                val jpg = picture(i)
                if (jpg != null) {
                    media += "page${i + 1}.jpeg" to jpg
                    val n = media.size
                    // Fit the page picture into the text area, keeping its shape.
                    val areaW = (pw - 2 * margin) * 635L; val areaH = (ph - 2 * margin) * 635L - 200000L
                    val aspect = page.height / page.width
                    var cx = areaW; var cy = (cx * aspect).toLong()
                    if (cy > areaH) { cy = areaH; cx = (cy / aspect).toLong() }
                    sb.append("<w:p>$brk<w:r><w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\"><wp:extent cx=\"$cx\" cy=\"$cy\"/><wp:docPr id=\"$n\" name=\"Page ${i + 1}\"/>" +
                        "<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><pic:pic><pic:nvPicPr><pic:cNvPr id=\"$n\" name=\"page${i + 1}.jpeg\"/><pic:cNvPicPr/></pic:nvPicPr>" +
                        "<pic:blipFill><a:blip r:embed=\"rIdM$n\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr></pic:pic>" +
                        "</a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>")
                } else sb.append("<w:p>$brk</w:p>")
                return@forEachIndexed
            }
            for (p in page.paras) {
                val k = kind(p, body, firstPara)
                firstPara = false
                val style = if (k == Kind.Normal) "" else "<w:pStyle w:val=\"${k.name}\"/>"
                val pPr = (if (!started && i > 0) "<w:pageBreakBefore/>" else "").let { pb -> if (style.isEmpty() && pb.isEmpty()) "" else "<w:pPr>$style$pb</w:pPr>" }
                started = true
                val runs = joined(p).map { if (k == Kind.Normal) it else it.copy(bold = false) }
                sb.append("<w:p>$pPr${runs.joinToString("") { runXml(it, k == Kind.Normal) }}</w:p>")
            }
        }
        if (sb.isEmpty()) sb.append("<w:p/>")
        return DocxPackage.build(sb.toString(), pw, ph, margin, media)
    }

    /**
     * Big type is often split into a paragraph per line. Joins a run of single-line paragraphs of the same
     * heading kind and size, while the one before doesn't end a sentence.
     */
    fun mergeHeadings(paras: List<Para>, body: Float): List<Para> {
        val out = ArrayList<Para>()
        for (p in paras) {
            val prev = out.lastOrNull()
            if (prev != null && p.lines.size == 1) {
                val k = kind(p, body, false)
                val pk = kind(Para(listOf(prev.lines.last())), body, false)
                val ps = prev.lines.last().maxOf { it.size }
                val sz = p.lines[0].maxOf { it.size }
                val ends = prev.text.trimEnd().let { it.endsWith('.') || it.endsWith(':') || it.endsWith('?') || it.endsWith('!') }
                if (k != Kind.Normal && k == pk && abs(ps - sz) < 0.6f && prev.chars + p.chars <= 400 && !ends) {
                    out[out.size - 1] = Para(prev.lines + p.lines); continue
                }
            }
            out.add(p)
        }
        return out
    }

    /** A JPEG of page [index] of [pdf], about 150 dpi, for a page with no text. */
    fun pagePicture(pdf: File, index: Int, page: Page): ByteArray? = runCatching {
        val longSide = (maxOf(page.width, page.height) / 72f * 150f).roundToInt().coerceIn(800, 2000)
        val bmp = Pictures.render(pdf, index, longSide)
        try { ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray() } finally { bmp.recycle() }
    }.getOrNull()
}

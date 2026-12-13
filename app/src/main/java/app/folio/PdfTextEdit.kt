package app.folio

import com.tom_roush.pdfbox.contentstream.PDFStreamEngine
import com.tom_roush.pdfbox.contentstream.operator.DrawObject
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingColor
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingColorN
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingColorSpace
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingDeviceCMYKColor
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingDeviceGrayColor
import com.tom_roush.pdfbox.contentstream.operator.color.SetNonStrokingDeviceRGBColor
import com.tom_roush.pdfbox.contentstream.operator.state.Concatenate
import com.tom_roush.pdfbox.contentstream.operator.state.Restore
import com.tom_roush.pdfbox.contentstream.operator.state.Save
import com.tom_roush.pdfbox.contentstream.operator.state.SetGraphicsStateParameters
import com.tom_roush.pdfbox.contentstream.operator.state.SetMatrix
import com.tom_roush.pdfbox.contentstream.operator.text.BeginText
import com.tom_roush.pdfbox.contentstream.operator.text.EndText
import com.tom_roush.pdfbox.contentstream.operator.text.MoveText
import com.tom_roush.pdfbox.contentstream.operator.text.MoveTextSetLeading
import com.tom_roush.pdfbox.contentstream.operator.text.NextLine
import com.tom_roush.pdfbox.contentstream.operator.text.SetCharSpacing
import com.tom_roush.pdfbox.contentstream.operator.text.SetFontAndSize
import com.tom_roush.pdfbox.contentstream.operator.text.SetTextHorizontalScaling
import com.tom_roush.pdfbox.contentstream.operator.text.SetTextLeading
import com.tom_roush.pdfbox.contentstream.operator.text.SetTextRenderingMode
import com.tom_roush.pdfbox.contentstream.operator.text.SetTextRise
import com.tom_roush.pdfbox.contentstream.operator.text.SetWordSpacing
import com.tom_roush.pdfbox.contentstream.operator.text.ShowText
import com.tom_roush.pdfbox.contentstream.operator.text.ShowTextAdjusted
import com.tom_roush.pdfbox.contentstream.operator.text.ShowTextLine
import com.tom_roush.pdfbox.contentstream.operator.text.ShowTextLineAndSpace
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdfwriter.ContentStreamWriter
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.util.Matrix
import com.tom_roush.pdfbox.util.Vector
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Editing a PDF's own text, a line at a time (E1). The page's content stream is read for every glyph: where
 * it is, its font, size and colour, and which text operator drew it. A line's glyphs are then taken out of
 * the stream, each run of them replaced by a gap of the same width so nothing after them moves, and the new
 * words go on the line as a text box in the closest of MockOpen's fonts.
 */
object PdfTextEdit {
    /** One glyph as drawn: [op] is the text operator's place among the page's operators (-1 inside a form). */
    data class Glyph(
        val op: Int, val idx: Int, val unicode: String,
        /** In mark space. */
        val box: NRect, val baseline: Float, val x0: Float, val x1: Float,
        /** Size in points, as seen on the page. */
        val size: Float,
        val font: String, val serif: Boolean, val mono: Boolean, val bold: Boolean, val italic: Boolean,
        val color: Int, val visible: Boolean, val upright: Boolean,
    )

    /** A line of the page's text, found around a tap. */
    data class Line(
        val glyphs: List<Glyph>, val text: String, val rect: NRect, val baseline: Float, val size: Float,
        val font: TextFont, val bold: Boolean, val italic: Boolean, val color: Int, val fontName: String,
    ) {
        /** Every glyph is in the page's own stream (not inside a form object), so it can be taken out. */
        val removable get() = glyphs.all { it.op >= 0 }
    }

    // ---------- reading ----------

    private class Reader(private val page: PDPage, private val frame: PageFrame, private val origin: XY, private val pw: Float, private val ph: Float) : PDFStreamEngine() {
        val glyphs = ArrayList<Glyph>()
        private var depth = 0
        private var opIndex = -1
        private var glyphInOp = 0

        init {
            listOf(
                BeginText(), EndText(), MoveText(), MoveTextSetLeading(), NextLine(), SetCharSpacing(), SetFontAndSize(),
                SetTextHorizontalScaling(), SetTextLeading(), SetTextRenderingMode(), SetTextRise(), SetWordSpacing(),
                ShowText(), ShowTextAdjusted(), ShowTextLine(), ShowTextLineAndSpace(), SetMatrix(),
                Save(), Restore(), Concatenate(), SetGraphicsStateParameters(), DrawObject(),
                SetNonStrokingColor(), SetNonStrokingColorN(), SetNonStrokingColorSpace(), SetNonStrokingDeviceCMYKColor(),
                SetNonStrokingDeviceGrayColor(), SetNonStrokingDeviceRGBColor(),
            ).forEach { addOperator(it) }
        }

        override fun processOperator(operator: Operator, operands: MutableList<COSBase>) {
            if (depth == 0) { opIndex++; glyphInOp = 0 }
            super.processOperator(operator, operands)
        }

        override fun showForm(form: PDFormXObject) { depth++; try { super.showForm(form) } finally { depth-- } }
        override fun processType3Stream(charProc: com.tom_roush.pdfbox.pdmodel.font.PDType3CharProc, m: Matrix) {
            depth++; try { super.processType3Stream(charProc, m) } finally { depth-- }
        }

        override fun showGlyph(trm: Matrix, font: PDFont, code: Int, unicode: String?, displacement: Vector) {
            val inStream = depth == 0
            val idx = if (inStream) glyphInOp++ else 0
            val d = font.fontDescriptor
            val asc = (d?.ascent?.takeIf { it > 0 } ?: 750f) / 1000f
            val desc = (d?.descent?.takeIf { it < 0 } ?: -220f) / 1000f
            val adv = displacement.x.takeIf { it > 0 } ?: 0.5f
            fun mark(x: Float, y: Float): Pt {
                val ux = trm.scaleX * x + trm.shearX * y + trm.translateX
                val uy = trm.shearY * x + trm.scaleY * y + trm.translateY
                val m = frame.userToMark(ux.toDouble(), uy.toDouble(), origin)
                return Pt(m.x.toFloat(), m.y.toFloat())
            }
            val o = mark(0f, 0f); val e = mark(adv, 0f); val top = mark(0f, asc); val bot = mark(0f, desc); val te = mark(adv, asc)
            val xs = listOf(o.x, e.x, top.x, bot.x, te.x); val ys = listOf(o.y, e.y, top.y, bot.y, te.y)
            val dx = (e.x - o.x) * pw; val dy = (e.y - o.y) * ph
            val name = font.name?.substringAfter('+') ?: "?"
            val lower = name.lowercase()
            val gs = graphicsState
            val mode = gs.textState.renderingMode
            val rgb = runCatching { gs.nonStrokingColor.toRGB() }.getOrDefault(0)
            glyphs += Glyph(
                op = if (inStream) opIndex else -1, idx = idx, unicode = unicode ?: "",
                box = NRect(xs.min(), ys.min(), xs.max(), ys.max()), baseline = o.y, x0 = min(o.x, e.x), x1 = max(o.x, e.x),
                size = hypot(trm.shearX, trm.scaleY).toFloat(),
                font = name,
                serif = d?.isSerif == true || listOf("times", "serif", "roman", "georgia", "garamond", "cambria", "minion", "book", "palatino", "caslon", "baskerville").any { it in lower } && "sans" !in lower,
                mono = d?.isFixedPitch == true || listOf("courier", "mono", "consol", "menlo", "typewriter").any { it in lower },
                bold = (d?.fontWeight ?: 0f) >= 600f || d?.isForceBold == true || listOf("bold", "black", "heavy", "semibold", "demi").any { it in lower },
                italic = d?.isItalic == true || (d?.italicAngle ?: 0f) != 0f || "italic" in lower || "oblique" in lower,
                color = 0xFF000000.toInt() or (rgb and 0xFFFFFF),
                visible = mode != RenderingMode.NEITHER && mode != RenderingMode.NEITHER_CLIP,
                upright = dx > 0 && abs(dy) < dx * 0.15f,
            )
        }
    }

    /** Every glyph on page [index] of [file]. */
    fun glyphs(file: File, index: Int): List<Glyph> = PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
        val page = doc.getPage(index)
        val cb = page.cropBox
        val rot = PageFrame.normalize(page.rotation)
        val frame = PageFrame.forUserBox(cb.width.toDouble(), cb.height.toDouble(), rot)
        val turned = rot == 90 || rot == 270
        val pw = if (turned) cb.height else cb.width
        val ph = if (turned) cb.width else cb.height
        Reader(page, frame, XY(cb.lowerLeftX.toDouble(), cb.lowerLeftY.toDouble()), pw, ph).apply { processPage(page) }.glyphs
    }

    /**
     * The line of text at [pt] (mark space) on a page [pw] by [ph] points: the glyph under the finger, and its
     * neighbours on the same baseline up to a gap wider than a column gap.
     */
    fun lineAt(glyphs: List<Glyph>, pt: Pt, pw: Float, ph: Float): Line? {
        val shown = glyphs.filter { it.visible && it.unicode.isNotEmpty() }
        val slop = 3f
        val hit = shown.filter { g ->
            pt.x >= g.box.l - slop / pw && pt.x <= g.box.r + slop / pw && pt.y >= g.box.t - slop / ph && pt.y <= g.box.b + slop / ph
        }.minByOrNull { g -> abs((g.box.l + g.box.r) / 2 - pt.x) * pw + abs((g.box.t + g.box.b) / 2 - pt.y) * ph } ?: return null
        if (!hit.upright) return null
        val tol = hit.size * 0.3f / ph
        val row = shown.filter { it.upright && abs(it.baseline - hit.baseline) < tol }.sortedBy { it.x0 }
        val at = row.indexOf(hit)
        val maxGap = hit.size * 1.6f / pw
        var lo = at; var hi = at
        while (lo > 0 && row[lo].x0 - row[lo - 1].x1 < maxGap) lo--
        while (hi < row.size - 1 && row[hi + 1].x0 - row[hi].x1 < maxGap) hi++
        // Every glyph of those, including blanks (spaces) between them, so they are taken out too.
        val l = row[lo].x0; val r = row[hi].x1
        val all = glyphs.filter { it.upright && abs(it.baseline - hit.baseline) < tol && it.x0 >= l - 0.5f / pw && it.x1 <= r + 0.5f / pw }.sortedBy { it.x0 }
        val text = buildString {
            var prev: Glyph? = null
            for (g in all) {
                if (g.unicode.isBlank() && g.unicode.isNotEmpty()) { if (isNotEmpty() && !endsWith(" ")) append(' '); prev = g; continue }
                if (prev != null && (g.x0 - prev.x1) * pw > g.size * 0.18f && !endsWith(" ")) append(' ')
                append(g.unicode); prev = g
            }
        }.trim()
        if (text.isEmpty()) return null
        val main = all.filter { it.unicode.isNotBlank() }.groupingBy { it.font }.eachCount().maxByOrNull { it.value }!!.key
        val m = all.first { it.font == main }
        return Line(
            glyphs = all, text = text,
            rect = NRect(all.minOf { it.box.l }, all.minOf { it.box.t }, all.maxOf { it.box.r }, all.maxOf { it.box.b }),
            baseline = hit.baseline, size = m.size,
            font = if (m.mono) TextFont.Mono else if (m.serif) TextFont.Serif else TextFont.Sans,
            bold = m.bold, italic = m.italic, color = m.color, fontName = m.font,
        )
    }

    // ---------- taking glyphs out ----------

    /**
     * Writes [src] to [out] with [glyphs] (all from page [index], all removable) taken out of the page's
     * content. Each run of taken glyphs becomes a TJ gap of the same width, so the rest of the line stays put.
     */
    fun remove(src: File, index: Int, glyphs: List<Glyph>, out: File) {
        val gone = glyphs.filter { it.op >= 0 }.groupBy({ it.op }, { it.idx }).mapValues { it.value.toSet() }
        PDDocument.load(src, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            val page = doc.getPage(index)
            val tokens = PDFStreamParser(page).apply { parse() }.tokens
            // The text state at each text operator, from a second pass, to size the gaps.
            val states = TextStates(page).apply { processPage(page) }.states
            val outTokens = ArrayList<Any>(tokens.size)
            val operands = ArrayList<Any>()
            var op = -1
            for (t in tokens) {
                if (t !is Operator) { operands.add(t); continue }
                op++
                val drop = gone[op]
                val name = t.name
                if (drop == null || name !in setOf("Tj", "TJ", "'", "\"")) { outTokens.addAll(operands); outTokens.add(t); operands.clear(); continue }
                val st = states[op] ?: throw IllegalStateException("no text state at operator $op")
                // the move a ' or " makes first, kept
                when (name) {
                    "'" -> outTokens.add(Operator.getOperator("T*"))
                    "\"" -> {
                        outTokens.add(operands[0]); outTokens.add(Operator.getOperator("Tw"))
                        outTokens.add(operands[1]); outTokens.add(Operator.getOperator("Tc"))
                        outTokens.add(Operator.getOperator("T*"))
                    }
                }
                val items: List<COSBase> = when (name) {
                    "TJ" -> (operands.lastOrNull() as? COSArray)?.toList() ?: emptyList()
                    else -> listOfNotNull(operands.lastOrNull() as? COSString)
                }
                val arr = COSArray()
                var g = 0
                var gap = 0f // text-space units still to move for glyphs taken out
                fun flushGap() { if (gap != 0f) { arr.add(COSFloat(-gap * 1000f / (st.size * st.scale))); gap = 0f } }
                for (it in items) {
                    if (it is COSNumber) { flushGap(); arr.add(it); continue }
                    val bytes = (it as? COSString)?.bytes ?: continue
                    val input = ByteArrayInputStream(bytes)
                    val kept = java.io.ByteArrayOutputStream()
                    while (input.available() > 0) {
                        val before = input.available()
                        val code = st.font.readCode(input)
                        val len = before - input.available()
                        val start = bytes.size - before
                        if (g in drop) {
                            if (kept.size() > 0) { arr.add(COSString(kept.toByteArray())); kept.reset() }
                            val w = st.font.getDisplacement(code).x
                            gap += (w * st.size + st.charSpacing + if (code == 32 && len == 1) st.wordSpacing else 0f) * st.scale
                        } else {
                            flushGap()
                            kept.write(bytes, start, len)
                        }
                        g++
                    }
                    if (kept.size() > 0) arr.add(COSString(kept.toByteArray()))
                }
                flushGap()
                if (arr.size() > 0) { outTokens.add(arr); outTokens.add(Operator.getOperator("TJ")) }
                operands.clear()
            }
            outTokens.addAll(operands)
            val stream = PDStream(doc)
            stream.createOutputStream(COSName.FLATE_DECODE).use { os -> ContentStreamWriter(os).writeTokens(outTokens) }
            page.setContents(stream)
            doc.save(out)
        }
    }

    private class State(val font: PDFont, val size: Float, val scale: Float, val charSpacing: Float, val wordSpacing: Float)

    /** The text state in force at each of the page's own text operators. */
    private class TextStates(page: PDPage) : PDFStreamEngine() {
        val states = HashMap<Int, State>()
        private var depth = 0
        private var op = -1
        init {
            listOf(
                BeginText(), EndText(), MoveText(), MoveTextSetLeading(), NextLine(), SetCharSpacing(), SetFontAndSize(),
                SetTextHorizontalScaling(), SetTextLeading(), SetTextRise(), SetWordSpacing(), SetMatrix(),
                Save(), Restore(), Concatenate(), SetGraphicsStateParameters(),
            ).forEach { addOperator(it) }
        }
        override fun processOperator(operator: Operator, operands: MutableList<COSBase>) {
            if (depth == 0) {
                op++
                when (operator.name) {
                    "Tj", "TJ" -> record()
                    "'" -> record()
                    // " sets word and character spacing first; they count for its glyphs
                    "\"" -> {
                        val ts = graphicsState.textState
                        val keepW = ts.wordSpacing; val keepC = ts.characterSpacing
                        (operands.getOrNull(0) as? COSNumber)?.let { ts.wordSpacing = it.floatValue() }
                        (operands.getOrNull(1) as? COSNumber)?.let { ts.characterSpacing = it.floatValue() }
                        record()
                        ts.wordSpacing = keepW; ts.characterSpacing = keepC
                    }
                }
            }
            super.processOperator(operator, operands)
        }
        private fun record() {
            val ts = graphicsState.textState
            val f = ts.font ?: return
            states[op] = State(f, ts.fontSize, ts.horizontalScaling / 100f, ts.characterSpacing, ts.wordSpacing)
        }
        override fun showForm(form: PDFormXObject) { depth++; try { super.showForm(form) } finally { depth-- } }
    }
}

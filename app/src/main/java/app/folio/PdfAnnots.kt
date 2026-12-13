package app.folio

import android.graphics.Bitmap
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification
import com.tom_roush.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotation
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationFileAttachment
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import com.tom_roush.pdfbox.rendering.ImageType
import com.tom_roush.pdfbox.rendering.PDFRenderer
import java.io.File
import java.util.Calendar
import java.util.IdentityHashMap
import kotlin.math.max
import kotlin.math.min

/**
 * Annotations in PDF files: reading other apps' annotations as marks MockOpen can show and edit, and writing
 * comments back as real annotations. Marks drawn in MockOpen are still drawn into the page; only comments
 * (which other apps need to list and answer) are written as annotations.
 */
object PdfAnnots {
    private val IRT = COSName.getPDFName("IRT")
    private val RT = COSName.getPDFName("RT")
    private val POPUP = COSName.getPDFName("Popup")
    private val FS = COSName.getPDFName("FS")
    private val VOICE = COSName.getPDFName("MockOpenVoice")
    private val VOICE_MS = COSName.getPDFName("MockOpenMs")

    /** Annotation kinds that aren't marks on the page: kept in the file as they are and never shown as marks. */
    private val NOT_MARKS = setOf("Link", "Widget", "Popup", "PrinterMark", "TrapNet", "Screen", "Movie", "3D", "RichMedia", "Projection")

    // ---------- reading ----------

    /**
     * The marks for every page of [file] that has annotations, by page index. Voice clips are copied into
     * [dir]. Annotations that are hidden, or aren't marks (links, form fields), are left out.
     */
    fun read(file: File, dir: File): Map<Int, List<Annot>> =
        PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            val out = HashMap<Int, List<Annot>>()
            for (i in 0 until doc.numberOfPages) {
                val page = doc.getPage(i)
                val arr = page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray ?: continue
                val marks = runCatching { readPage(page, arr, dir) }.getOrDefault(emptyList())
                if (marks.isNotEmpty()) out[i] = marks
            }
            out
        }

    private class Entry(val i: Int, val d: COSDictionary, val type: String)

    private fun readPage(page: PDPage, arr: COSArray, dir: File): List<Annot> {
        val cb = page.cropBox
        val frame = PageFrame.forUserBox(cb.width.toDouble(), cb.height.toDouble(), page.rotation)
        val origin = XY(cb.lowerLeftX.toDouble(), cb.lowerLeftY.toDouble())
        val pw = frame.width.toFloat(); val ph = frame.height.toFloat()
        fun m(x: Float, y: Float): Pt = frame.userToMark(x.toDouble(), y.toDouble(), origin).let { Pt(it.x.toFloat(), it.y.toFloat()) }
        fun rectOf(r: PDRectangle) = NRect.of(m(r.lowerLeftX, r.lowerLeftY), m(r.upperRightX, r.upperRightY))

        val entries = ArrayList<Entry>()
        val index = IdentityHashMap<COSDictionary, Int>()
        for (i in 0 until arr.size()) {
            val d = arr.getObject(i) as? COSDictionary ?: continue
            index[d] = i
            entries += Entry(i, d, d.getNameAsString(COSName.SUBTYPE) ?: continue)
        }
        fun popupOf(d: COSDictionary): List<Int> = listOfNotNull((d.getDictionaryObject(POPUP) as? COSDictionary)?.let { index[it] })
        fun parentOf(d: COSDictionary) = d.getDictionaryObject(IRT) as? COSDictionary
        fun hidden(d: COSDictionary) = (d.getInt(COSName.F, 0) and (2 or 32)) != 0

        // Voice clips belong to the comment or reply they are grouped with.
        val voice = IdentityHashMap<COSDictionary, Pair<Entry, Pair<String, Int>?>>()
        for (e in entries) if (e.type == "FileAttachment" && e.d.getBoolean(VOICE, false)) {
            val owner = parentOf(e.d) ?: continue
            voice[owner] = e to saveVoice(e.d, dir)
        }
        val voiceEntries = voice.values.map { it.first }.toSet()

        // Replies, by the comment at the top of their thread.
        fun rootOf(d: COSDictionary): COSDictionary {
            var cur = d
            repeat(20) { cur = parentOf(cur)?.takeIf { it.getNameAsString(RT) != "Group" } ?: return cur }
            return cur
        }
        val replies = IdentityHashMap<COSDictionary, MutableList<Entry>>()
        for (e in entries) if (e.type == "Text" && parentOf(e.d) != null && e.d.getNameAsString(RT) != "Group") {
            val root = rootOf(e.d)
            if (root !== e.d && index.containsKey(root)) replies.getOrPut(root) { ArrayList() } += e
        }
        val replyEntries = replies.values.flatten().toSet()

        val out = ArrayList<Annot>()
        for (e in entries) {
            if (e in voiceEntries || e in replyEntries || e.type in NOT_MARKS || hidden(e.d)) continue
            val d = e.d
            val ids = listOf(e.i) + popupOf(d)
            val color = colorOf(d.getDictionaryObject(COSName.C)) ?: 0xFF000000.toInt()
            val alpha = if (d.containsKey(COSName.CA)) d.getFloat(COSName.CA).coerceIn(0f, 1f) else 1f
            val width = borderWidth(d)
            val rect = (d.getDictionaryObject(COSName.RECT) as? COSArray)?.let { PDRectangle(it) }
            val mark: Annot? = runCatching {
                when (e.type) {
                    "Ink" -> {
                        val strokes = (d.getDictionaryObject(COSName.INKLIST) as? COSArray)?.mapNotNull { s ->
                            (deref(s) as? COSArray)?.let { pts(it).map { (x, y) -> m(x, y) } }?.takeIf { it.isNotEmpty() }
                        }.orEmpty()
                        if (strokes.isEmpty()) null else Ink(Ids.next(), strokes, color, width, alpha = alpha, origin = Origin(ids))
                    }
                    "Highlight", "Underline", "StrikeOut", "Squiggly" -> {
                        val q = (d.getDictionaryObject(COSName.QUADPOINTS) as? COSArray)?.let { nums(it) }.orEmpty()
                        val rects = q.chunked(8).filter { it.size == 8 }.map { c ->
                            val ps = c.chunked(2).map { (x, y) -> m(x, y) }
                            NRect(ps.minOf { it.x }, ps.minOf { it.y }, ps.maxOf { it.x }, ps.maxOf { it.y })
                        }
                        val kind = when (e.type) { "Highlight" -> MarkupKind.Highlight; "StrikeOut" -> MarkupKind.Strike; else -> MarkupKind.Underline }
                        val c = colorOf(d.getDictionaryObject(COSName.C)) ?: if (kind == MarkupKind.Highlight) HL_COLORS[0] else color
                        if (rects.isEmpty()) null else TextMark(Ids.next(), kind, rects, c, origin = Origin(ids))
                    }
                    "Square" -> rect?.let { r ->
                        val fill = colorOf(d.getDictionaryObject(COSName.IC))
                        val inset = rectOf(inset(r, width / 2))
                        if (fill != null && width == 0f) Box(Ids.next(), inset, fill, 0f, true, alpha, origin = Origin(ids))
                        else Box(Ids.next(), inset, color, width.coerceAtLeast(0.5f), false, alpha, origin = Origin(ids))
                    }
                    "Circle" -> rect?.let { r ->
                        val b = rectOf(inset(r, width / 2))
                        Shape(Ids.next(), ShapeKind.Oval, listOf(Pt(b.l, b.t), Pt(b.r, b.b)), color, width.coerceAtLeast(0.5f), alpha, origin = Origin(ids))
                    }
                    "Line" -> {
                        val l = (d.getDictionaryObject(COSName.L) as? COSArray)?.let { nums(it) }.orEmpty()
                        if (l.size < 4) null else {
                            val ends = (d.getDictionaryObject(COSName.LE) as? COSArray)?.let { a -> (0 until a.size()).map { (a.getObject(it) as? COSName)?.name } }.orEmpty()
                            fun arrow(n: String?) = n != null && n.contains("Arrow")
                            var a = m(l[0], l[1]); var b = m(l[2], l[3])
                            val kind = when {
                                arrow(ends.getOrNull(1)) -> ShapeKind.Arrow
                                arrow(ends.getOrNull(0)) -> { val t = a; a = b; b = t; ShapeKind.Arrow }
                                else -> ShapeKind.Line
                            }
                            Shape(Ids.next(), kind, listOf(a, b), color, width.coerceAtLeast(0.5f), alpha, origin = Origin(ids))
                        }
                    }
                    "Polygon", "PolyLine" -> {
                        val v = (d.getDictionaryObject(COSName.VERTICES) as? COSArray)?.let { pts(it) }.orEmpty().map { (x, y) -> m(x, y) }
                        when {
                            v.size < 2 -> null
                            e.type == "Polygon" && v.size >= 3 ->
                                Shape(Ids.next(), ShapeKind.Polygon, v, color, width.coerceAtLeast(0.5f), alpha, origin = Origin(ids))
                            else -> Ink(Ids.next(), listOf(v), color, width.coerceAtLeast(0.5f), alpha = alpha, origin = Origin(ids))
                        }
                    }
                    "FreeText" -> {
                        val text = d.getString(COSName.CONTENTS)?.replace("\r\n", "\n")?.replace('\r', '\n')
                        if (text.isNullOrBlank() || rect == null) foreign(page, d, e.type, rectOf(rect ?: return@runCatching null), ids)
                        else {
                            val (size, c) = parseDa(d.getString(COSName.DA))
                            val b = rectOf(rect)
                            val pad = 2f + width
                            TextNote(Ids.next(), Pt(b.l + pad / pw, b.t + pad / ph), text, size, c ?: 0xFF000000.toInt(), origin = Origin(ids))
                        }
                    }
                    "Text" -> rect?.let { r ->
                        val b = rectOf(r)
                        val (rootAudio, rootMs) = voice[d]?.second ?: (null to 0)
                        val vIds = listOfNotNull(voice[d]?.first?.i)
                        val rs = replies[d].orEmpty().sortedBy { timeOf(it.d) }
                        val replyList = rs.map { re ->
                            val v = voice[re.d]?.second
                            Reply(Ids.next(), re.d.getString(COSName.T) ?: "", re.d.getString(COSName.CONTENTS) ?: "", timeOf(re.d), v?.first, v?.second ?: 0)
                        }
                        val allIds = ids + vIds + rs.flatMap { re -> listOf(re.i) + popupOf(re.d) + listOfNotNull(voice[re.d]?.first?.i) }
                        Comment(
                            Ids.next(), Pt(b.l, b.t), colorOf(d.getDictionaryObject(COSName.C)) ?: COMMENT_COLOR,
                            d.getString(COSName.T) ?: "", d.getString(COSName.CONTENTS) ?: "", timeOf(d),
                            replyList, rootAudio, rootMs, Origin(allIds),
                        )
                    }
                    else -> rect?.let { foreign(page, d, e.type, rectOf(it), ids) }
                }
            }.getOrNull()
            if (mark != null) out += mark
        }
        return out
    }

    private fun deref(b: COSBase?): COSBase? = if (b is com.tom_roush.pdfbox.cos.COSObject) b.getObject() else b

    private fun nums(a: COSArray): List<Float> = (0 until a.size()).mapNotNull { (a.getObject(it) as? COSNumber)?.floatValue() }

    private fun pts(a: COSArray): List<Pair<Float, Float>> = nums(a).chunked(2).filter { it.size == 2 }.map { it[0] to it[1] }

    private fun inset(r: PDRectangle, by: Float) = PDRectangle(
        r.lowerLeftX + by, r.lowerLeftY + by, max(0.1f, r.width - 2 * by), max(0.1f, r.height - 2 * by),
    )

    /** An annotation colour (gray, RGB or CMYK) as ARGB, or null when there is none. */
    internal fun colorOf(b: COSBase?): Int? {
        val a = deref(b) as? COSArray ?: return null
        val v = nums(a)
        val (r, g, bl) = when (v.size) {
            1 -> Triple(v[0], v[0], v[0])
            3 -> Triple(v[0], v[1], v[2])
            4 -> Triple((1 - v[0]) * (1 - v[3]), (1 - v[1]) * (1 - v[3]), (1 - v[2]) * (1 - v[3]))
            else -> return null
        }
        fun c(x: Float) = (x.coerceIn(0f, 1f) * 255 + 0.5f).toInt()
        return (0xFF shl 24) or (c(r) shl 16) or (c(g) shl 8) or c(bl)
    }

    private fun borderWidth(d: COSDictionary): Float {
        (d.getDictionaryObject(COSName.BS) as? COSDictionary)?.let { bs ->
            if (bs.containsKey(COSName.W)) return bs.getFloat(COSName.W)
        }
        (d.getDictionaryObject(COSName.BORDER) as? COSArray)?.let { a -> nums(a).getOrNull(2)?.let { return it } }
        return 1f
    }

    /** Text size and colour from a default-appearance string such as "/Helv 12 Tf 0 0 1 rg". */
    internal fun parseDa(da: String?): Pair<Float, Int?> {
        if (da == null) return 12f to null
        val size = Regex("""([\d.]+)\s+Tf""").find(da)?.groupValues?.get(1)?.toFloatOrNull()?.takeIf { it > 0 } ?: 12f
        val rg = Regex("""([\d.]+)\s+([\d.]+)\s+([\d.]+)\s+rg""").find(da)?.groupValues
        val g = Regex("""(?:^|\s)([\d.]+)\s+g(?:\s|$)""").find(da)?.groupValues
        val color = when {
            rg != null -> colorOf(COSArray().apply { for (k in 1..3) add(com.tom_roush.pdfbox.cos.COSFloat(rg[k].toFloat())) })
            g != null -> colorOf(COSArray().apply { add(com.tom_roush.pdfbox.cos.COSFloat(g[1].toFloat())) })
            else -> null
        }
        return size to color
    }

    private fun timeOf(d: COSDictionary): Long =
        (runCatching { d.getDate(COSName.M) }.getOrNull() ?: runCatching { d.getDate(COSName.CREATION_DATE) }.getOrNull())?.timeInMillis ?: 0L

    /** Copies an embedded voice clip into [dir]; its path and length. */
    private fun saveVoice(d: COSDictionary, dir: File): Pair<String, Int>? = runCatching {
        val fs = d.getDictionaryObject(FS) as? COSDictionary ?: return null
        val ef = fs.getDictionaryObject(COSName.EF) as? COSDictionary ?: return null
        val s = (ef.getDictionaryObject(COSName.F) ?: ef.getDictionaryObject(COSName.UF)) as? COSStream ?: return null
        val out = File(dir.apply { mkdirs() }, "voice-${Ids.next()}.m4a")
        s.createInputStream().use { i -> out.outputStream().use { i.copyTo(it) } }
        out.absolutePath to d.getInt(VOICE_MS, 0)
    }.getOrNull()

    /** A picture of an annotation's own appearance, as the page shows it, for kinds MockOpen has no mark for. */
    private fun foreign(page: PDPage, d: COSDictionary, type: String, rect: NRect, ids: List<Int>): Foreign? {
        val r = (d.getDictionaryObject(COSName.RECT) as? COSArray)?.let { PDRectangle(it) } ?: return null
        if (r.width < 0.5f || r.height < 0.5f) return null
        val bmp = PDDocument().use { tmp ->
            val tp = PDPage(r)
            tp.rotation = page.rotation
            tp.cosObject.setItem(COSName.ANNOTS, COSArray().apply { add(d) })
            tmp.addPage(tp)
            val scale = min(2f, 900f / max(r.width, r.height))
            PDFRenderer(tmp).renderImage(0, scale, ImageType.ARGB)
        }
        if (blank(bmp)) { bmp.recycle(); return null }
        return Foreign(Ids.next(), rect, bmp, type, Origin(ids))
    }

    private fun blank(b: Bitmap): Boolean {
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        return px.none { (it ushr 24) > 8 }
    }

    // ---------- writing ----------

    const val COMMENT_COLOR = 0xFFFFD54F.toInt()

    /**
     * Writes [c] onto [page] as a comment with its replies and voice clips, linked the way PDF apps thread
     * them. [map] takes mark space to the page's user space.
     */
    fun writeComment(doc: PDDocument, page: PDPage, c: Comment, pw: Float, ph: Float, map: (Float, Float) -> FloatArray): List<PDAnnotation> {
        val a = map(c.at.x, c.at.y)
        val b = map(c.at.x + Comment.ICON / pw, c.at.y + Comment.ICON / ph)
        val rect = PDRectangle(min(a[0], b[0]), min(a[1], b[1]), Comment.ICON, Comment.ICON)
        val out = ArrayList<PDAnnotation>()
        fun note(author: String, text: String, time: Long) = PDAnnotationText().apply {
            rectangle = rect
            contents = text
            titlePopup = author
            subject = "Comment"
            name = PDAnnotationText.NAME_COMMENT
            val cal = Calendar.getInstance().apply { timeInMillis = if (time > 0) time else System.currentTimeMillis() }
            creationDate = cal
            setModifiedDate(cal)
            color = PDColor(floatArrayOf(((c.color shr 16) and 255) / 255f, ((c.color shr 8) and 255) / 255f, (c.color and 255) / 255f), PDDeviceRGB.INSTANCE)
            isPrinted = true
            isNoZoom = true
            isNoRotate = true
            setPage(page)
        }
        val root = note(c.author, c.text, c.time)
        out += root
        c.audio?.let { voiceClip(doc, page, root, it, c.audioMs, rect)?.let { v -> out += v } }
        for (r in c.replies) {
            val reply = note(r.author, r.text, r.time).apply { inReplyTo = root; replyType = "R" }
            out += reply
            r.audio?.let { voiceClip(doc, page, reply, it, r.audioMs, rect)?.let { v -> out += v } }
        }
        for (x in out) runCatching { x.constructAppearances(doc) }
        return out
    }

    /** A voice clip as an attached audio file, grouped with the comment or reply it belongs to. */
    private fun voiceClip(doc: PDDocument, page: PDPage, owner: PDAnnotation, path: String, ms: Int, icon: PDRectangle): PDAnnotation? {
        val f = File(path)
        if (!f.exists()) return null
        val ef = f.inputStream().use { PDEmbeddedFile(doc, it) }.apply { subtype = "audio/mp4"; size = f.length().toInt() }
        val spec = PDComplexFileSpecification().apply { file = "voice-comment.m4a"; fileUnicode = "voice-comment.m4a"; embeddedFile = ef; embeddedFileUnicode = ef }
        return PDAnnotationFileAttachment().apply {
            rectangle = PDRectangle(icon.lowerLeftX, icon.lowerLeftY - icon.height, icon.width, icon.height)
            file = spec
            setAttachmentName(PDAnnotationFileAttachment.ATTACHMENT_NAME_PAPERCLIP)
            contents = "Voice comment (${clock(ms)})"
            inReplyTo = owner
            replyType = "Group"
            isPrinted = false
            setPage(page)
            cosObject.setBoolean(VOICE, true)
            cosObject.setInt(VOICE_MS, ms)
        }
    }

    fun clock(ms: Int): String { val s = (ms + 500) / 1000; return "%d:%02d".format(s / 60, s % 60) }

    /**
     * Sets [np]'s annotations for saving: the source page's annotations, without those read as marks that have
     * since been edited or deleted (all but the indices in [keep] of [taken]), plus [added].
     */
    fun setAnnots(np: PDPage, src: PDPage, taken: Set<Int>, keep: Set<Int>, added: List<PDAnnotation>) {
        val arr = src.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray
        if (arr == null && added.isEmpty()) return
        val na = COSArray()
        if (arr != null) for (i in 0 until arr.size()) {
            if (i in taken && i !in keep) continue
            na.add(arr.get(i))
            // Point the annotation at the page it is now on, not the source's page (which would drag that
            // page's whole file into the saved copy).
            (arr.getObject(i) as? COSDictionary)?.setItem(COSName.P, np.cosObject)
        }
        for (a in added) na.add(a.cosObject)
        np.cosObject.setItem(COSName.ANNOTS, na)
    }
}

package app.folio

// THROWAWAY: spike harness for docs/SPIKE.md, branches spike/a-b-d and spike/c-e-f only. Never merged.
// adb shell am start -n app.folio/.SpikeActivity --es spike A|B|C|D|E|F
// Inputs in files/spike/in, results in files/spike/out (pull with run-as).

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.util.Log
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.graphics.blend.BlendMode
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotation
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationSquareCircle
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDBorderStyleDictionary
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import kotlin.math.abs

class SpikeActivity : Activity() {
    private lateinit var inDir: File
    private lateinit var outDir: File
    private val log = StringBuilder()

    private fun out(s: String) { log.append(s).append('\n'); Log.i("FolioSpike", s) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PdfOps.init(this)
        inDir = File(filesDir, "spike/in")
        outDir = File(filesDir, "spike/out").apply { mkdirs() }
        val which = intent.getStringExtra("spike") ?: "D"
        Thread {
            val r = runCatching {
                val more = SpikeCEF(this, inDir, outDir, ::out)
                when (which) { "A" -> spikeA(); "B" -> spikeB(); "D" -> spikeD(); "C" -> more.spikeC(); "E" -> more.spikeE(); "F" -> more.spikeF() }
            }
            r.exceptionOrNull()?.let { out("ERROR ${it.stackTraceToString()}") }
            File(outDir, "spike_$which.txt").writeText(log.toString())
            out("DONE $which")
            runOnUiThread { finish() }
        }.start()
    }

    // ---------------------------------------------------------------- rendering helpers

    private fun renderer(f: File) = PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY))

    private fun render(r: PdfRenderer, i: Int, widthPx: Int, mode: Int): Bitmap = r.openPage(i).use { p ->
        val h = Math.max(1, Math.round(widthPx.toFloat() * p.height / p.width))
        Bitmap.createBitmap(widthPx, h, Bitmap.Config.ARGB_8888).also {
            it.eraseColor(Color.WHITE)
            p.render(it, null, null, mode)
        }
    }

    private fun save(b: Bitmap, name: String) = File(outDir, name).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }

    private fun norm(d: Int) = ((d % 360) + 360) % 360

    // ---------------------------------------------------------------- D: page size vs dictionaries

    private fun spikeD() {
        val f = File(inDir, "spike_d.pdf")
        val r = renderer(f)
        val doc = PDDocument.load(f)
        out("page\tpdfium_w\tpdfium_h\traw_rotate\tpdfbox_rotation\tmedia\tpdfbox_crop\texpected_w\texpected_h\tsize_match")
        for (i in 0 until r.pageCount) {
            val (pw, ph) = r.openPage(i).use { it.width to it.height }
            val page = doc.getPage(i)
            val raw = page.cosObject.getInt(COSName.ROTATE, 0)
            val media = page.mediaBox
            val rawCrop = page.cosObject.getDictionaryObject(COSName.CROP_BOX) as? COSArray
            // Spec: the visible area is the CropBox clipped to the MediaBox (MediaBox when there is no CropBox).
            val eff = if (rawCrop == null) media else {
                val c = PDRectangle(rawCrop)
                PDRectangle(
                    maxOf(c.lowerLeftX, media.lowerLeftX), maxOf(c.lowerLeftY, media.lowerLeftY),
                    0f, 0f,
                ).also {
                    it.upperRightX = minOf(c.upperRightX, media.upperRightX)
                    it.upperRightY = minOf(c.upperRightY, media.upperRightY)
                }
            }
            val n = norm(raw)
            val ew = if (n % 180 == 0) eff.width else eff.height
            val eh = if (n % 180 == 0) eff.height else eff.width
            val match = abs(ew - pw) < 1f && abs(eh - ph) < 1f
            out("${i + 1}\t$pw\t$ph\t$raw\t${page.rotation}\t${rect(media)}\t${rect(page.cropBox)}\t${ew.toInt()}\t${eh.toInt()}\t$match")
            save(render(r, i, 600, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY), "d-p${i + 1}.png")
        }
        doc.close(); r.close()
    }

    private fun rect(r: PDRectangle) = "[%g %g %g %g]".format(r.lowerLeftX, r.lowerLeftY, r.upperRightX, r.upperRightY)

    // ---------------------------------------------------------------- B: which annotations PdfRenderer draws

    private fun spikeB() {
        val f = File(inDir, "spike_b.pdf")
        val r = renderer(f)
        out("page\tmode\tmagenta_px_in_rect\treference_square_drawn")
        for (i in 0 until r.pageCount) {
            for ((mode, name) in listOf(
                PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY to "display",
                PdfRenderer.Page.RENDER_MODE_FOR_PRINT to "print",
            )) {
                val b = render(r, i, 612, mode) // 1 px per point
                countAndLog(b, i, name)
            }
            // Android 15+: RenderParams can ask for highlight and text annotations explicitly
            if (android.os.Build.VERSION.SDK_INT >= 35) {
                val b = r.openPage(i).use { p ->
                    Bitmap.createBitmap(612, 792, Bitmap.Config.ARGB_8888).also {
                        it.eraseColor(Color.WHITE)
                        p.render(it, null, null, android.graphics.pdf.RenderParams.Builder(PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            .setRenderFlags(android.graphics.pdf.RenderParams.FLAG_RENDER_HIGHLIGHT_ANNOTATIONS or android.graphics.pdf.RenderParams.FLAG_RENDER_TEXT_ANNOTATIONS)
                            .build())
                    }
                }
                countAndLog(b, i, "params")
            }
        }
        controlPdfbox(f)
        r.close()
    }

    private fun countAndLog(b: Bitmap, i: Int, name: String) {
                run {
                var magenta = 0
                for (y in 292 until 492) for (x in 200 until 400) {
                    val c = b.getPixel(x, y)
                    if (Color.red(c) > 180 && Color.green(c) < 110 && Color.blue(c) > 180) magenta++
                }
                val ref = b.getPixel(40, 752).let { Color.red(it) < 60 && Color.green(it) < 60 }
                out("${i + 1}\t$name\t$magenta\t$ref")
                if (i < 10 || i % 12 == 0) save(Bitmap.createScaledBitmap(b, 306, 396, true), "b-p${i + 1}-$name.png")
                }
    }

    private fun controlPdfbox(f: File) {
        val pdoc = PDDocument.load(f)
        val prender = com.tom_roush.pdfbox.rendering.PDFRenderer(pdoc)
        // control: pdfbox's own renderer, which draws annotation appearances, at 1 px per point
        for (i in 0 until pdoc.numberOfPages) {
            val b = prender.renderImage(i, 1f)
            var magenta = 0
            for (y in 292 until 492) for (x in 200 until 400) {
                val c = b.getPixel(x, y)
                if (Color.red(c) > 180 && Color.green(c) < 110 && Color.blue(c) > 180) magenta++
            }
            out("${i + 1}\tpdfbox\t$magenta\ttrue")
        }
        pdoc.close()
    }

    // ---------------------------------------------------------------- A: marks as annotations with appearance streams

    private val marks: List<Annot> = listOf(
        Ink(1, listOf(listOf(Pt(0.1f, 0.15f), Pt(0.85f, 0.15f)), listOf(Pt(0.1f, 0.85f), Pt(0.45f, 0.65f))), 0xFF2962FF.toInt(), 3f),
        Ink(2, listOf(listOf(Pt(0.25f, 0.72f), Pt(0.7f, 0.72f))), 0xFFFFD600.toInt(), 14f, highlighter = true),
        Box(3, NRect(0.55f, 0.3f, 0.85f, 0.45f), 0xFFE53935.toInt(), 3f, filled = false),
        Box(4, NRect(0.6f, 0.5f, 0.9f, 0.6f), 0xFFFFFFFF.toInt(), 0f, filled = true),
        TextNote(5, Pt(0.5f, 0.8f), "Café Ωmega 123\nsecond line", 20f, 0xFF000000.toInt()),
        Ink(6, listOf(listOf(Pt(0.15f, 0.95f), Pt(0.22f, 0.9f), Pt(0.3f, 0.95f), Pt(0.4f, 0.9f))), 0xFF000000.toInt(), 2.5f),
    )

    private fun spikeA() {
        for (fx in listOf("plain", "rotate90")) {
            val src = File(inDir, "$fx.pdf")
            // 1. today's behaviour: burned into the page content
            val source = PdfSource(1, src, fx)
            val ref = source.refs().first().copy(annots = marks)
            val burned = File(outDir, "a-$fx-burned.pdf")
            PdfOps.export(mapOf(1 to source), listOf(ref), burned)
            source.close()
            // 2. pdfbox's own appearance handlers, 3. Folio-drawn appearance streams
            for (kind in listOf("builtin", "custom", "customnoca")) {
                val doc = PDDocument.load(src)
                val page = doc.getPage(0)
                val res = runCatching { addAnnotations(doc, page, kind) }
                out("A $fx $kind write: ${res.exceptionOrNull()?.let { "FAILED ${it.javaClass.simpleName}: ${it.message}" } ?: "ok"}")
                val o = File(outDir, "a-$fx-$kind.pdf")
                doc.save(o); doc.close()
                readBack(o, "$fx $kind")
            }
            for (kind in listOf("burned", "builtin", "custom", "customnoca")) {
                PDDocument.load(File(outDir, "a-$fx-$kind.pdf")).use { d ->
                    save(com.tom_roush.pdfbox.rendering.PDFRenderer(d).renderImage(0, 1.5f), "a-$fx-$kind-pdfbox.png")
                }
                val r = renderer(File(outDir, "a-$fx-$kind.pdf"))
                save(render(r, 0, 900, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY), "a-$fx-$kind-display.png")
                save(render(r, 0, 900, PdfRenderer.Page.RENDER_MODE_FOR_PRINT), "a-$fx-$kind-print.png")
                r.close()
            }
        }
    }

    private fun rgb(c: Int) = floatArrayOf(((c shr 16) and 0xFF) / 255f, ((c shr 8) and 0xFF) / 255f, (c and 0xFF) / 255f)
    private fun pdColor(c: Int) = PDColor(rgb(c), PDDeviceRGB.INSTANCE)

    /** Mark space -> PDF user space, copied from PdfOps.drawAnnots. */
    private class Frame(box: PDRectangle, val rot: Int) {
        val x0 = box.lowerLeftX; val y0 = box.lowerLeftY; val w = box.width; val h = box.height
        val dispW = if (rot % 180 == 0) w else h
        val dispH = if (rot % 180 == 0) h else w
        fun map(u: Float, v: Float): FloatArray = when (rot) {
            90 -> floatArrayOf(x0 + v * w, y0 + u * h)
            180 -> floatArrayOf(x0 + (1 - u) * w, y0 + v * h)
            270 -> floatArrayOf(x0 + (1 - v) * w, y0 + (1 - u) * h)
            else -> floatArrayOf(x0 + u * w, y0 + (1 - v) * h)
        }
    }

    private fun userRect(fr: Frame, a: Annot, pad: Float): PDRectangle {
        val b = when (a) {
            is TextNote -> a.bounds(fr.dispW, fr.dispH)
            else -> a.bounds(fr.dispW, fr.dispH)
        }
        val p = fr.map(b.l, b.t); val q = fr.map(b.r, b.b)
        return PDRectangle(minOf(p[0], q[0]) - pad, minOf(p[1], q[1]) - pad, abs(p[0] - q[0]) + 2 * pad, abs(p[1] - q[1]) + 2 * pad)
    }

    private fun addAnnotations(doc: PDDocument, page: PDPage, kind: String) {
        val fr = Frame(page.cropBox, norm(page.rotation))
        val font: PDFont = PDType0Font.load(doc, File("/system/fonts/Roboto-Regular.ttf"))
        val list = page.annotations
        for (a in marks) {
            val pad = when (a) { is Ink -> a.width; is Box -> a.width + 1f; else -> 2f }
            val rect = userRect(fr, a, pad)
            val ann: PDAnnotation = when (a) {
                is Ink -> PDAnnotationMarkup().also {
                    it.cosObject.setName(COSName.SUBTYPE, PDAnnotationMarkup.SUB_TYPE_INK)
                    it.setInkList(a.strokes.map { s -> s.flatMap { p -> fr.map(p.x, p.y).toList() }.toFloatArray() }.toTypedArray())
                    it.setBorderStyle(PDBorderStyleDictionary().apply { width = a.width })
                    if (a.highlighter && kind != "customnoca") it.setConstantOpacity(0.4f)
                }
                is Box -> PDAnnotationSquareCircle(PDAnnotationSquareCircle.SUB_TYPE_SQUARE).also {
                    it.setBorderStyle(PDBorderStyleDictionary().apply { width = a.width })
                    if (a.filled) it.setInteriorColor(pdColor(a.color))
                }
                is TextNote -> PDAnnotationMarkup().also {
                    it.cosObject.setName(COSName.SUBTYPE, PDAnnotationMarkup.SUB_TYPE_FREETEXT)
                    val c = rgb(a.color)
                    it.setDefaultAppearance("/Helv ${a.size} Tf ${c[0]} ${c[1]} ${c[2]} rg")
                    it.contents = a.text
                    it.setBorderStyle(PDBorderStyleDictionary().apply { width = 0f })
                }
            }
            ann.rectangle = rect
            ann.color = pdColor(a.color)
            ann.isPrinted = true
            ann.cosObject.setString(COSName.NM, "folio-${a.id}")
            if (kind == "builtin") {
                (ann as? PDAnnotationMarkup)?.constructAppearances(doc)
                (ann as? PDAnnotationSquareCircle)?.constructAppearances(doc)
            } else {
                val ap = PDAppearanceStream(doc)
                ap.bBox = PDRectangle(rect.lowerLeftX, rect.lowerLeftY, rect.width, rect.height)
                ap.resources = PDResources()
                PDPageContentStream(doc, ap).use { cs -> drawMark(cs, fr, a, font) }
                ann.appearance = PDAppearanceDictionary().apply { setNormalAppearance(ap) }
            }
            list.add(ann)
        }
        page.annotations = list
    }

    /** The same drawing as PdfOps.drawAnnots, into an appearance stream whose BBox equals its Rect (identity mapping). */
    private fun drawMark(cs: PDPageContentStream, fr: Frame, a: Annot, font: PDFont) {
        val c = rgb(a.color)
        when (a) {
            is Ink -> {
                if (a.highlighter) cs.setGraphicsStateParameters(PDExtendedGraphicsState().apply {
                    strokingAlphaConstant = 0.4f; blendMode = BlendMode.MULTIPLY
                })
                cs.setStrokingColor(c[0], c[1], c[2]); cs.setLineWidth(a.width); cs.setLineCapStyle(1); cs.setLineJoinStyle(1)
                for (s in a.strokes) {
                    val p0 = fr.map(s[0].x, s[0].y); cs.moveTo(p0[0], p0[1])
                    for (i in 1 until s.size) { val q = fr.map(s[i].x, s[i].y); cs.lineTo(q[0], q[1]) }
                    cs.stroke()
                }
            }
            is Box -> {
                val p = fr.map(a.rect.l, a.rect.t); val q = fr.map(a.rect.r, a.rect.b)
                val rx = minOf(p[0], q[0]); val ry = minOf(p[1], q[1]); val rw = abs(p[0] - q[0]); val rh = abs(p[1] - q[1])
                if (a.filled) { cs.setNonStrokingColor(c[0], c[1], c[2]); cs.addRect(rx, ry, rw, rh); cs.fill() }
                else { cs.setStrokingColor(c[0], c[1], c[2]); cs.setLineWidth(a.width); cs.addRect(rx, ry, rw, rh); cs.stroke() }
            }
            is TextNote -> {
                cs.setNonStrokingColor(c[0], c[1], c[2])
                a.lines.forEachIndexed { i, line ->
                    val (ox, oy) = a.turn(0f, a.size * (TextMeasure.BASELINE + TextMeasure.LINE * i))
                    val p = fr.map(a.at.x + ox / fr.dispW, a.at.y + oy / fr.dispH)
                    cs.beginText(); cs.setFont(font, a.size)
                    cs.setTextMatrix(Matrix.getRotateInstance(Math.toRadians((fr.rot + a.rot).toDouble()), p[0], p[1]))
                    cs.showText(line); cs.endText()
                }
            }
        }
    }

    private fun readBack(f: File, label: String) {
        val doc = PDDocument.load(f)
        for (ann in doc.getPage(0).annotations) {
            val d = ann.cosObject
            val ink = (ann as? PDAnnotationMarkup)?.takeIf { ann.subtype == "Ink" }?.inkList
            val ap = ann.normalAppearanceStream
            out(buildString {
                append("A readback $label: ${ann.subtype} nm=${d.getString(COSName.NM)} rect=${rect(ann.rectangle)}")
                append(" color=${ann.color?.components?.joinToString(",") { "%.2f".format(it) }}")
                append(" CA=${d.getFloat(COSName.CA, -1f)} flags=${ann.annotationFlags}")
                ink?.let { append(" ink=${it.size} strokes/${it.sumOf { s -> s.size / 2 }} pts") }
                ann.contents?.let { append(" contents=\"${it.replace("\n", "\\n")}\"") }
                append(" ap=${if (ap == null) "none" else "bbox ${rect(ap.bBox)}"}")
            })
        }
        doc.close()
    }
}

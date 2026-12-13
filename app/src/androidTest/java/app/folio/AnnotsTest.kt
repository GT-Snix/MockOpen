package app.folio

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationFileAttachment
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLine
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationRubberStamp
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationSquareCircle
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Other apps' annotations read as marks, kept or removed on save, and comments written and read back. */
@RunWith(AndroidJUnit4::class)
class AnnotsTest {
    companion object {
        private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
        private lateinit var dir: File

        @BeforeClass @JvmStatic fun setUp() {
            PdfOps.init(ctx)
            dir = File(ctx.cacheDir, "annots-test").apply { deleteRecursively(); mkdirs() }
        }
    }

    private class FileSource(override val id: Int, override val file: File) : PageSource {
        override val sizes = listOf(612f to 792f)
        override suspend fun render(index: Int, widthPx: Int): Bitmap? = null
        override fun close() {}
    }

    private fun rgb(r: Float, g: Float, b: Float) = PDColor(floatArrayOf(r, g, b), PDDeviceRGB.INSTANCE)

    /** One US Letter page with nine annotations, the way another app might have left them. */
    private fun annotated(): File {
        val f = File(dir, "annotated.pdf")
        PDDocument().use { doc ->
            val page = PDPage(PDRectangle.LETTER)
            doc.addPage(page)
            val list = page.annotations
            list += PDAnnotationMarkup().apply {
                cosObject.setName(COSName.SUBTYPE, "Ink")
                rectangle = PDRectangle(50f, 600f, 100f, 100f)
                cosObject.setItem(COSName.INKLIST, COSArray().apply { add(COSArray().apply { for (v in floatArrayOf(60f, 610f, 140f, 690f)) add(COSFloat(v)) }) })
                color = rgb(0f, 0f, 1f)
            }
            list += PDAnnotationTextMarkup(PDAnnotationTextMarkup.SUB_TYPE_HIGHLIGHT).apply {
                rectangle = PDRectangle(200f, 700f, 100f, 14f)
                quadPoints = floatArrayOf(200f, 714f, 300f, 714f, 200f, 700f, 300f, 700f)
                color = rgb(1f, 1f, 0f)
            }
            list += PDAnnotationSquareCircle(PDAnnotationSquareCircle.SUB_TYPE_SQUARE).apply {
                rectangle = PDRectangle(300f, 400f, 100f, 50f)
                color = rgb(1f, 0f, 0f)
            }
            list += PDAnnotationLine().apply {
                rectangle = PDRectangle(50f, 300f, 200f, 50f)
                line = floatArrayOf(60f, 320f, 240f, 330f)
                endPointEndingStyle = PDAnnotationLine.LE_OPEN_ARROW
                color = rgb(0f, 0.5f, 0f)
            }
            list += PDAnnotationMarkup().apply {
                cosObject.setName(COSName.SUBTYPE, "FreeText")
                rectangle = PDRectangle(300f, 200f, 200f, 40f)
                contents = "Typed elsewhere"
                cosObject.setString(COSName.DA, "/Helv 16 Tf 0 0 1 rg")
            }
            val note = PDAnnotationText().apply {
                rectangle = PDRectangle(500f, 500f, 20f, 20f)
                contents = "Please check this"
                titlePopup = "Asha"
            }
            list += note
            list += PDAnnotationText().apply {
                rectangle = PDRectangle(500f, 500f, 20f, 20f)
                contents = "Done"
                titlePopup = "Ravi"
                inReplyTo = note
            }
            list += PDAnnotationRubberStamp().apply {
                rectangle = PDRectangle(100f, 100f, 120f, 40f)
                val s = PDAppearanceStream(doc).apply { bBox = PDRectangle(120f, 40f) }
                PDPageContentStream(doc, s).use { cs -> cs.setNonStrokingColor(0.8f, 0f, 0f); cs.addRect(0f, 0f, 120f, 40f); cs.fill() }
                appearance = PDAppearanceDictionary().apply { setNormalAppearance(s) }
            }
            list += PDAnnotationLink().apply { rectangle = PDRectangle(10f, 10f, 50f, 20f) }
            doc.save(f)
        }
        return f
    }

    private fun subtypes(f: File): List<String> = PDDocument.load(f).use { d -> d.getPage(0).annotations.map { it.subtype } }

    @Test fun everyKindIsReadAsAMark() {
        val marks = PdfAnnots.read(annotated(), dir).getValue(0)
        val kinds = marks.map { it::class.simpleName }
        assertEquals(listOf("Ink", "TextMark", "Box", "Shape", "TextNote", "Comment", "Foreign"), kinds)
        val ink = marks[0] as Ink
        assertEquals(0xFF0000FF.toInt(), ink.color)
        // (60, 610) on a 792-point-high page is 182 points down from the top
        assertEquals(60f / 612f, ink.strokes[0][0].x, 1e-4f)
        assertEquals(182f / 792f, ink.strokes[0][0].y, 1e-4f)
        assertEquals(ShapeKind.Arrow, (marks[3] as Shape).kind)
        val t = marks[4] as TextNote
        assertEquals("Typed elsewhere", t.text); assertEquals(16f, t.size); assertEquals(0xFF0000FF.toInt(), t.color)
        val c = marks[5] as Comment
        assertEquals("Asha", c.author); assertEquals("Please check this", c.text)
        assertEquals(listOf("Ravi" to "Done"), c.replies.map { it.author to it.text })
        assertEquals(listOf(5, 6), c.origin!!.indices)
        val stamp = marks[6] as Foreign
        assertEquals("Stamp", stamp.kind)
        assertTrue(stamp.picture.getPixel(stamp.picture.width / 2, stamp.picture.height / 2).let { (it shr 16 and 255) > 150 && (it and 255) < 60 })
    }

    @Test fun unchangedMarksStayAsTheFilesOwnAnnotations() {
        val src = annotated()
        val marks = PdfAnnots.read(src, dir).getValue(0)
        val out = File(dir, "kept.pdf")
        PdfOps.export(mapOf(1 to FileSource(1, src)), listOf(PageRef(1, 1, 0, 612f, 792f, annots = marks)), out, imported = mapOf((1 to 0) to marks))
        assertEquals(subtypes(src), subtypes(out))
        // nothing was drawn into the page: its content is as it was (empty)
        PDDocument.load(out).use { d -> assertTrue(d.getPage(0).contents == null || d.getPage(0).contents.readBytes().isEmpty()) }
    }

    @Test fun deletedAndEditedMarksLeaveTheFile() {
        val src = annotated()
        val marks = PdfAnnots.read(src, dir).getValue(0)
        val moved = marks.map { if (it is Box) it.offset(0.05f, 0f) else it }.filterNot { it is Ink }
        val out = File(dir, "edited.pdf")
        PdfOps.export(mapOf(1 to FileSource(1, src)), listOf(PageRef(1, 1, 0, 612f, 792f, annots = moved)), out, imported = mapOf((1 to 0) to marks))
        assertEquals(listOf("Highlight", "Line", "FreeText", "Text", "Text", "Stamp", "Link"), subtypes(out))
        // the moved box is drawn into the page instead
        val bmp = Pictures.render(out, 0, 792)
        val y = (792f - 450f + 25f).toInt()
        fun red(x: Int) = bmp.getPixel(x, y).let { (it shr 16 and 255) - (it and 255) > 50 }
        // its left edge is now at 300 + 0.05 of the page width; nothing is left where it was
        assertTrue((326..336).any { red(it) })
        assertTrue((296..304).none { red(it) })
    }

    @Test fun commentsWithAnswersAndVoiceRoundTrip() {
        val blank = File(dir, "blank.pdf"); PdfOps.blankPdf(blank, 612f, 792f)
        val clip = File(dir, "clip.m4a").apply { writeBytes(ByteArray(3000) { (it % 251).toByte() }) }
        val reply = File(dir, "reply.m4a").apply { writeBytes(ByteArray(1200) { (it % 13).toByte() }) }
        val c = Comment(
            1, Pt(0.5f, 0.25f), 0xFF64B5F6.toInt(), "Me", "Is this right?", 1_700_000_000_000L,
            listOf(Reply(2, "You", "Yes", 1_700_000_100_000L, reply.absolutePath, 2500)), clip.absolutePath, 4200,
        )
        val out = File(dir, "commented.pdf")
        PdfOps.export(mapOf(1 to FileSource(1, blank)), listOf(PageRef(1, 1, 0, 612f, 792f, annots = listOf(c))), out)
        assertEquals(listOf("Text", "FileAttachment", "Text", "FileAttachment"), subtypes(out))
        val back = PdfAnnots.read(out, dir).getValue(0).single() as Comment
        assertEquals("Me", back.author); assertEquals("Is this right?", back.text); assertEquals(0xFF64B5F6.toInt(), back.color)
        assertEquals(0.5f, back.at.x, 1e-3f); assertEquals(0.25f, back.at.y, 1e-3f)
        assertEquals(4200, back.audioMs)
        assertTrue(File(back.audio!!).readBytes().contentEquals(clip.readBytes()))
        val r = back.replies.single()
        assertEquals("You" to "Yes", r.author to r.text)
        assertEquals(2500, r.audioMs)
        assertTrue(File(r.audio!!).readBytes().contentEquals(reply.readBytes()))
        assertEquals(1_700_000_000_000L / 1000, back.time / 1000)
    }

    /** A page with form fields can be cropped; its fields and the values typed into them carry on. */
    @Test fun aFormPageCropsAndKeepsItsFields() = runBlocking {
        val form = File(dir, "form.pdf")
        InstrumentationRegistry.getInstrumentation().context.assets.open("form.pdf").use { i -> form.outputStream().use { i.copyTo(it) } }
        val cache = BitmapCache()
        val d = Document.open(PageSources { id, f, name -> PdfSource(id, f, name, cache) }, File(dir, "src"), "form.pdf", null, false) { f -> form.copyTo(f, true) }
        try {
            d.readForms(PdfExtras::readForm)
            val p = d.pages[0]
            val first = d.fieldsOn(p).first { it.spec.kind == FieldKind.Text }
            d.setField(first.ref, "Typed before cropping")
            val keep = NRect(0f, 0f, 1f, 0.8f)
            assertEquals(1, d.crop(mapOf(p.key to keep)))
            d.readForms(PdfExtras::readForm)
            val q = d.pages[0]
            assertEquals(p.h * 0.8f, q.h, 1f)
            val after = d.fieldsOn(q).firstOrNull { it.spec.name == first.spec.name }
            assertNotNull(after)
            assertEquals("Typed before cropping", after!!.value)
            // the field moved with the page: it is lower down, by the same points
            assertEquals(first.widget.rect.t * p.h, after.widget.rect.t * q.h, 1f)
            val out = File(dir, "form-cropped.pdf")
            d.writeTo(out)
            PDDocument.load(out).use { doc ->
                assertEquals(p.h * 0.8f, doc.getPage(0).cropBox.height, 1f)
                assertEquals("Typed before cropping", doc.documentCatalog.acroForm.getField(first.spec.name).valueAsString)
            }
            d.undo()
            assertEquals(p.h, d.pages[0].h, 0.01f)
        } finally { d.close() }
    }
}

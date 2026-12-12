package app.folio

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.random.Random

/**
 * v0.4 with real files on a device: forms (`form.pdf` from tools/fixtures/forms.py), passwords (copies of it
 * protected by macOS PDFKit with tools/fixtures/encrypt.swift), compression and file info.
 */
@RunWith(AndroidJUnit4::class)
class V04Test {
    companion object {
        private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
        private lateinit var dir: File

        @BeforeClass @JvmStatic fun setUp() {
            PdfOps.init(ctx)
            dir = File(ctx.cacheDir, "v04").apply { deleteRecursively(); mkdirs() }
        }

        private fun asset(name: String): File {
            val f = File(dir, name)
            InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { i -> f.outputStream().use { i.copyTo(it) } }
            return f
        }
    }

    private class FileSource(override val id: Int, override val file: File, pages: Int) : PageSource {
        override val sizes = List(pages) { 612f to 792f }
        override suspend fun render(index: Int, widthPx: Int): Bitmap? = null
        override fun close() {}
    }

    private fun out(name: String) = File(dir, name).also { it.delete() }

    /** Exports [src] (one page) with [opts], the way Document.writeTo does. */
    private fun export(src: File, opts: SaveOptions, to: File): File {
        PdfOps.export(mapOf(1 to FileSource(1, src, 1)), listOf(PageRef(1, 1, 0, 612f, 792f)), to, opts)
        return to
    }

    private val filled = mapOf("name" to "Zoe Smith", "agree" to "Yes", "size" to "large", "colour" to "Green")

    // ---------------------------------------------------------------- forms

    @Test fun readsEveryKindOfField() {
        val fields = PdfExtras.readForm(asset("form.pdf")).associateBy { it.name }
        assertEquals(setOf("name", "agree", "size", "colour"), fields.keys)
        assertEquals(FieldKind.Text, fields.getValue("name").kind)
        assertEquals(FieldKind.Check, fields.getValue("agree").kind)
        assertEquals("Off", fields.getValue("agree").value)
        assertEquals(listOf("Yes"), fields.getValue("agree").widgets.map { it.onValue })
        assertEquals(listOf("small", "large"), fields.getValue("size").widgets.map { it.onValue })
        assertEquals(listOf("Red", "Green", "Blue"), fields.getValue("colour").options)
        // /Rect [150 600 400 624] on a 612 x 792 page, in fractions of the page from the top left
        val r = fields.getValue("name").widgets.single().rect
        val want = NRect(150f / 612, (792f - 624) / 792, 400f / 612, (792f - 600) / 792)
        for ((a, b) in listOf(r.l to want.l, r.t to want.t, r.r to want.r, r.b to want.b)) assertEquals(b, a, 1e-4f)
    }

    @Test fun savedValuesReadBackAndTheFormStaysFillable() {
        val saved = export(asset("form.pdf"), SaveOptions(values = mapOf(1 to filled)), out("filled.pdf"))
        val back = PdfExtras.readForm(saved).associate { it.name to it.value }
        assertEquals(filled, back)
    }

    @Test fun aValueTheFontCantHoldFailsWithAReadableMessage() {
        try {
            export(asset("form.pdf"), SaveOptions(values = mapOf(1 to mapOf("name" to "Zoë Ωmega"))), out("greek.pdf"))
            fail("expected an IOException")
        } catch (e: IOException) {
            assertTrue(e.message, e.message!!.contains("Latin"))
        }
    }

    @Test fun flattenDrawsTheValuesAndLeavesNoFields() {
        val saved = export(asset("form.pdf"), SaveOptions(values = mapOf(1 to filled), flatten = true), out("flat.pdf"))
        assertTrue(PdfExtras.readForm(saved).isEmpty())
        val text = PdfOps.extractText(saved).single().text
        assertTrue(text, text.contains("Zoe Smith"))
    }

    // ---------------------------------------------------------------- passwords

    @Test fun aSetPasswordIsNeededToOpenTheSavedFile() {
        val saved = export(asset("form.pdf"), SaveOptions(password = "correct horse"), out("locked.pdf"))
        try {
            PDDocument.load(saved).close(); fail("opened without the password")
        } catch (e: InvalidPasswordException) { /* expected */ }
        PDDocument.load(saved, "correct horse").use { d ->
            assertTrue(d.isEncrypted)
            assertEquals(256, d.encryption.length)
        }
        assertRendererRefuses(saved)
    }

    @Test fun anotherProgramsPasswordFileOpensOnlyWithItsPassword() {
        val f = asset("pdfkit-user.pdf")
        assertRendererRefuses(f)
        try {
            PdfExtras.decrypt(f, "wrong"); fail("a wrong password unlocked it")
        } catch (e: InvalidPasswordException) { /* expected */ }
        PdfExtras.decrypt(f, "open sesame")
        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use { assertEquals(1, it.pageCount) } }
    }

    @Test fun anOwnerOnlyPasswordNeedsNoPrompt() {
        val f = asset("pdfkit-owner-only.pdf")
        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use { assertEquals(1, it.pageCount) } }
    }

    private fun assertRendererRefuses(f: File) {
        try {
            ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).close() }
            fail("PdfRenderer opened a protected file without its password")
        } catch (e: SecurityException) { /* this is what Document turns into Locked */ }
    }

    // ---------------------------------------------------------------- compression

    /** A page holding one 2000 x 1500 photo-like picture saved at high quality. */
    private fun photoPdf(name: String): File {
        val f = out(name)
        val rnd = Random(7)
        val bmp = Bitmap.createBitmap(2000, 1500, Bitmap.Config.ARGB_8888).apply { setHasAlpha(false) }
        for (y in 0 until 1500 step 4) for (x in 0 until 2000 step 4) {
            val c = Color.rgb((x / 8 + rnd.nextInt(40)) % 256, (y / 6 + rnd.nextInt(40)) % 256, rnd.nextInt(256))
            for (dy in 0 until 4) for (dx in 0 until 4) bmp.setPixel(x + dx, y + dy, c)
        }
        PDDocument().use { d ->
            val page = PDPage(PDRectangle.A4); d.addPage(page)
            val img = JPEGFactory.createFromImage(d, bmp, 0.95f)
            PDPageContentStream(d, page).use { it.drawImage(img, 20f, 200f, 555f, 416f) }
            d.save(f)
        }
        bmp.recycle()
        return f
    }

    @Test fun compressingMakesPicturesSmallerAndKeepsThePages() {
        val src = photoPdf("photo.pdf")
        val o = out("photo-small.pdf")
        val r = PdfExtras.compress(src, o, PdfExtras.LEVELS[1], gray = false, password = null)
        assertEquals(1, r.pictures)
        assertTrue("${r.bytes} should be under half of ${src.length()}", r.bytes < src.length() / 2)
        PDDocument.load(o).use { assertEquals(1, it.numberOfPages) }
    }

    @Test fun greyAndPasswordWorkTogether() {
        val src = photoPdf("photo2.pdf")
        val o = out("photo-grey.pdf")
        val r = PdfExtras.compress(src, o, PdfExtras.LEVELS[2], gray = true, password = "pw")
        assertTrue(r.bytes < src.length())
        PDDocument.load(o, "pw").use { assertTrue(it.isEncrypted) }
    }

    @Test fun aFileWithoutPicturesIsLeftAsItIs() {
        val r = PdfExtras.compress(asset("form.pdf"), out("form-small.pdf"), PdfExtras.LEVELS[3], gray = true, password = null)
        assertEquals(0, r.pictures)
    }

    // ---------------------------------------------------------------- file info

    @Test fun pageSizesHaveTheirNames() {
        assertEquals("A4, 210 × 297 mm", PdfExtras.pageSize(595.276, 841.89))
        assertEquals("Letter, 216 × 279 mm", PdfExtras.pageSize(612.0, 792.0))
        assertEquals("A4 landscape, 297 × 210 mm", PdfExtras.pageSize(841.89, 595.276))
        assertEquals("100 × 50 mm", PdfExtras.pageSize(283.46, 141.73))
    }

    @Test fun infoListsPagesAndVersion() {
        val rows = PdfExtras.info(asset("form.pdf")).toMap()
        assertEquals("1", rows["Pages"])
        assertTrue(rows.getValue("Page size").startsWith("Letter"))
        assertFalse(rows.getValue("PDF version").isBlank())
        assertTrue(abs(rows.getValue("PDF version").toFloat() - 1.7f) < 1f)
    }
}

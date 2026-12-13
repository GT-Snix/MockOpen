package app.folio

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Digital IDs made and imported, files signed with them, and the signatures checked again. */
@RunWith(AndroidJUnit4::class)
class DigitalSignTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var dir: File
    private val made = ArrayList<DigitalIds.Id>()

    @Before fun setUp() {
        PdfOps.init(ctx)
        dir = File(ctx.cacheDir, "digital-sign").apply { deleteRecursively(); mkdirs() }
    }

    @After fun tearDown() { made.forEach { runCatching { DigitalIds.delete(it) } } }

    private fun pdf(name: String, rotation: Int = 0): File {
        val f = File(dir, name)
        PDDocument().use { d -> repeat(2) { d.addPage(PDPage(PDRectangle.A4).apply { this.rotation = rotation }) }; d.save(f) }
        return f
    }

    private fun font() = TextFont.Sans.style(false, false).file

    @Test fun aMadeIdSignsAndTheSignatureChecksOut() {
        val id = DigitalIds.create("Zoë Ωmega, Jr.", "zoe@example.com").also { made += it }
        assertEquals("Zoë Ωmega, Jr.", id.name)
        assertTrue(id.selfMade)
        val src = pdf("plain.pdf")
        val out = File(dir, "signed.pdf")
        PdfSign.sign(src, out, id.key, id.chain, PdfSign.Place(1, NRect(0.5f, 0.8f, 0.9f, 0.88f)), "I approve", font())

        // what was there stays byte for byte: the signature is added after it
        val before = src.readBytes()
        assertTrue(out.readBytes().copyOf(before.size).contentEquals(before))

        val found = PdfSign.read(out) { DigitalIds.identity(it) }
        assertEquals(1, found.size)
        val f = found[0]
        assertEquals(PdfSign.Status.Good, f.status)
        assertTrue(f.wholeFile)
        assertEquals(PdfSign.Identity.Own, f.identity)
        assertEquals("Zoë Ωmega, Jr.", f.signer)
        assertEquals("I approve", f.reason)
        assertEquals(1, f.page)
        assertFalse(f.expired)

        // someone else's phone: no own IDs, so a self-made ID vouches only for itself
        assertEquals(PdfSign.Identity.SelfMade, PdfSign.read(out) { certs ->
            if (certs.first().issuerX500Principal == certs.first().subjectX500Principal) PdfSign.Identity.SelfMade else PdfSign.Identity.Unknown
        }[0].identity)

        // the box shows on page 2, where it was put
        PDDocument.load(out).use { d ->
            val w = d.signatureFields.single().widgets.single()
            assertTrue(d.getPage(1).annotations.any { it.cosObject == w.cosObject })
            assertEquals(0.5f * 595.27563f, w.rectangle.lowerLeftX, 1f)
            assertTrue(w.appearance.normalAppearance.appearanceStream.contentStream.toByteArray().isNotEmpty())
        }

        // one changed byte in the signed part breaks it
        val bytes = out.readBytes()
        // (in the binary comment on the file's second line, so the file still reads; the big gap the
        // signature sits in isn't signed, so a byte from the middle could land there)
        val at = bytes.indexOfFirst { it.toInt() and 0x80 != 0 }
        assertTrue(at in 8..20)
        bytes[at] = (bytes[at] + 1).toByte()
        val tampered = File(dir, "tampered.pdf").apply { writeBytes(bytes) }
        assertEquals(PdfSign.Status.Broken, PdfSign.read(tampered) { DigitalIds.identity(it) }.single().status)

        // a later update leaves the signature good but no longer covering the whole file
        val later = File(dir, "later.pdf")
        PDDocument.load(out).use { d ->
            d.documentInformation.title = "Changed after"
            d.documentInformation.cosObject.isNeedToBeUpdated = true
            later.outputStream().use { d.saveIncremental(it) }
        }
        val after = PdfSign.read(later) { DigitalIds.identity(it) }.single()
        assertEquals(PdfSign.Status.Good, after.status)
        assertFalse(after.wholeFile)
    }

    @Test fun anImportedIdSigns() {
        val p12 = InstrumentationRegistry.getInstrumentation().context.assets.open("test-id.p12").use { it.readBytes() }
        try { DigitalIds.import(p12, "wrong".toCharArray()); throw AssertionError("a wrong password opened it") } catch (_: DigitalIds.WrongPassword) {}
        val id = DigitalIds.import(p12, "test1234".toCharArray()).also { made += it }
        assertEquals("Test Signer", id.name)
        val out = File(dir, "imported.pdf")
        PdfSign.sign(pdf("b.pdf", rotation = 90), out, id.key, id.chain, PdfSign.Place(0, NRect(0.1f, 0.1f, 0.6f, 0.2f)), null, font())
        val f = PdfSign.read(out) { DigitalIds.identity(it) }.single()
        assertEquals(PdfSign.Status.Good, f.status)
        assertEquals(PdfSign.Identity.Own, f.identity)
        // on a page turned a quarter, the box is turned with it: tall in the file, wide as shown
        PDDocument.load(out).use { d ->
            val r = d.signatureFields.single().widgets.single().rectangle
            assertTrue("rect $r", r.height > r.width)
        }
    }
}

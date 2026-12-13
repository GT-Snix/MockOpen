package app.folio

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.PDSignature
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.SignatureOptions
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDSignatureField
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

/**
 * Digital signatures in PDFs: signing a file with a digital ID (as an incremental update, so what was
 * there stays byte for byte), and checking the signatures a file already has.
 */
object PdfSign {
    /** Where the signature's box goes: page index and place in mark space. */
    data class Place(val page: Int, val rect: NRect)

    /** Room kept in the file for the signature (bytes; twice that in hex). Enough for a chain of four certificates. */
    private const val ROOM = 24_000

    class TooBig : Exception("The digital ID's certificates are too big to fit")

    /**
     * Writes [src] signed with [key] and [chain] to [out]. With a [place] the signature shows as a box with the
     * signer's name and the time ([fontFile] is used for the box's text); without one it is invisible.
     */
    fun sign(
        src: File, out: File, key: java.security.PrivateKey, chain: List<X509Certificate>,
        place: Place?, reason: String?, fontFile: File?, nowMs: Long = System.currentTimeMillis(),
    ) {
        val name = Cms.nameOf(chain.first())
        PDDocument.load(src, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
            val sig = PDSignature().apply {
                setFilter(PDSignature.FILTER_ADOBE_PPKLITE)
                setSubFilter(PDSignature.SUBFILTER_ADBE_PKCS7_DETACHED)
                this.name = name
                if (!reason.isNullOrBlank()) this.reason = reason.trim()
                signDate = cal
            }
            val opts = SignatureOptions()
            try {
                opts.preferredSignatureSize = ROOM
                if (place != null) {
                    opts.setVisualSignature(template(doc, place, lines(name, reason, nowMs), fontFile).inputStream())
                    opts.page = place.page
                }
                doc.addSignature(sig, opts)
                FileOutputStream(out).use { os ->
                    val ext = doc.saveIncrementalForExternalSigning(os)
                    val cms = Cms.sign(ext.content.readBytes(), key, chain, nowMs)
                    if (cms.size > ROOM) throw TooBig()
                    ext.setSignature(cms)
                }
            } finally { opts.close() }
        }
    }

    fun lines(name: String, reason: String?, ms: Long): List<String> = listOfNotNull(
        "Digitally signed by $name",
        "Date: " + SimpleDateFormat("yyyy-MM-dd HH:mm Z", Locale.US).format(ms),
        reason?.trim()?.takeIf { it.isNotEmpty() }?.let { "Reason: $it" },
    )

    /**
     * A one-page PDF holding only the signature field and its look, the way pdfbox takes a visible signature:
     * the field is copied onto the real page. The look is drawn upright as the page is shown.
     */
    private fun template(doc: PDDocument, place: Place, lines: List<String>, fontFile: File?): ByteArray {
        val page = doc.getPage(place.page)
        val cb = page.cropBox
        val rot = PageFrame.normalize(page.rotation)
        val frame = PageFrame.forUserBox(cb.width.toDouble(), cb.height.toDouble(), rot)
        val origin = XY(cb.lowerLeftX.toDouble(), cb.lowerLeftY.toDouble())
        val a = frame.markToUser(place.rect.l.toDouble(), place.rect.t.toDouble(), origin)
        val b = frame.markToUser(place.rect.r.toDouble(), place.rect.b.toDouble(), origin)
        val rect = PDRectangle(min(a.x, b.x).toFloat(), min(a.y, b.y).toFloat(), abs(a.x - b.x).toFloat(), abs(a.y - b.y).toFloat())
        // The box's size as seen: a quarter turn swaps width and height.
        val turned = rot == 90 || rot == 270
        val w = if (turned) rect.height else rect.width
        val h = if (turned) rect.width else rect.height
        PDDocument().use { t ->
            val tp = PDPage(page.mediaBox).apply { cropBox = page.cropBox; rotation = page.rotation }
            t.addPage(tp)
            val form = PDAcroForm(t)
            t.documentCatalog.acroForm = form
            val field = PDSignatureField(form)
            val widget = field.widgets[0]
            widget.rectangle = rect
            widget.page = tp
            widget.isPrinted = true
            form.fields.add(field)
            tp.annotations.add(widget)
            val look = PDAppearanceStream(t).apply {
                bBox = PDRectangle(w, h)
                resources = PDResources()
                if (rot != 0) {
                    val r = Math.toRadians(rot.toDouble())
                    val m = listOf(Math.cos(r), Math.sin(r), -Math.sin(r), Math.cos(r), 0.0, 0.0)
                    cosObject.setItem(COSName.MATRIX, COSArray().apply { m.forEach { add(COSFloat(Math.round(it).toFloat())) } })
                }
            }
            val font: PDFont = fontFile?.takeIf { it.exists() }?.let { runCatching { PDType0Font.load(t, it) }.getOrNull() } ?: PDType1Font.HELVETICA
            fun fit(s: String) = s.map { c -> if (runCatching { font.encode(c.toString()) }.isSuccess) c else '?' }.joinToString("")
            val text = lines.map(::fit)
            PDPageContentStream(t, look).use { cs ->
                // a light frame with a blue bar on the left, like a stamp
                cs.setNonStrokingColor(0.93f, 0.95f, 1f)
                cs.addRect(0f, 0f, w, h); cs.fill()
                cs.setNonStrokingColor(0.16f, 0.32f, 0.75f)
                cs.addRect(0f, 0f, min(4f, w / 20), h); cs.fill()
                cs.setStrokingColor(0.16f, 0.32f, 0.75f)
                cs.setLineWidth(0.8f)
                cs.addRect(0.4f, 0.4f, w - 0.8f, h - 0.8f); cs.stroke()
                val pad = min(6f, h / 8)
                val left = min(4f, w / 20) + pad
                val widest = text.maxOf { font.getStringWidth(it) / 1000f }.coerceAtLeast(1f)
                val size = min((h - 2 * pad) / (text.size * 1.25f), (w - left - pad) / widest).coerceAtLeast(2f)
                var y = h - pad - size
                text.forEachIndexed { i, s ->
                    cs.beginText()
                    cs.setFont(font, if (i == 0) size else size * 0.92f)
                    cs.setNonStrokingColor(if (i == 0) 0.08f else 0.25f, if (i == 0) 0.1f else 0.27f, if (i == 0) 0.2f else 0.32f)
                    cs.newLineAtOffset(left, y)
                    cs.showText(s)
                    cs.endText()
                    y -= size * 1.25f
                }
            }
            widget.appearance = PDAppearanceDictionary().apply { setNormalAppearance(look) }
            return ByteArrayOutputStream().also { t.save(it) }.toByteArray()
        }
    }

    // ---------- checking ----------

    enum class Status { Good, Broken, Unknown }
    enum class Identity { Own, Trusted, SelfMade, Unknown }

    data class Found(
        val signer: String,
        val timeMs: Long?,
        val reason: String?,
        val status: Status,
        /** The signature covers the whole file: nothing was added after it. */
        val wholeFile: Boolean,
        val identity: Identity,
        val issuer: String?,
        /** The ID was out of date (or not yet valid) when it signed. */
        val expired: Boolean,
        val problem: String?,
        /** The page its box is on, if it shows. */
        val page: Int?,
    )

    /**
     * Whether [file] may hold a signature. A signature's dictionary is always written as plain text (its
     * /Contents is filled in at a byte offset, which a compressed stream can't have), so a file without the
     * bytes "/ByteRange" has none, and isn't loaded at all.
     */
    fun maySigned(file: File): Boolean {
        val key = "/ByteRange".toByteArray(Charsets.US_ASCII)
        val buf = ByteArray(1 shl 16)
        var matched = 0
        file.inputStream().use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) return false
                for (i in 0 until n) {
                    val b = buf[i]
                    matched = if (b == key[matched]) matched + 1 else if (b == key[0]) 1 else 0
                    if (matched == key.size) return true
                }
            }
        }
    }

    /** The signatures in [file], checked. [identity] says who vouches for a signer's certificates. */
    fun read(file: File, identity: (List<X509Certificate>) -> Identity): List<Found> {
        if (!maySigned(file)) return emptyList()
        val out = ArrayList<Found>()
        PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            val sigs = doc.signatureDictionaries
            if (sigs.isEmpty()) return emptyList()
            // The page a signature's box is on. Its /P link is optional (pdfbox doesn't write one), so the
            // pages' own annotation lists are what count.
            val widgetPage = HashMap<com.tom_roush.pdfbox.cos.COSBase, Int>()
            doc.pages.forEachIndexed { i, pg -> runCatching { pg.annotations }.getOrNull()?.forEach { widgetPage[it.cosObject] = i } }
            val pageOf = HashMap<com.tom_roush.pdfbox.cos.COSDictionary, Int>()
            for (f in doc.signatureFields) {
                val s = f.signature ?: continue
                val w = f.widgets.firstOrNull() ?: continue
                pageOf[s.cosObject] = widgetPage[w.cosObject] ?: w.page?.let { doc.pages.indexOf(it) }?.takeIf { it >= 0 } ?: continue
            }
            val len = file.length()
            RandomAccessFile(file, "r").use { raf ->
                for (s in sigs) out += check(s, raf, len, identity, pageOf[s.cosObject])
            }
        }
        return out.sortedBy { it.timeMs ?: Long.MAX_VALUE }
    }

    private fun check(s: PDSignature, raf: RandomAccessFile, len: Long, identity: (List<X509Certificate>) -> Identity, page: Int?): Found {
        val time = s.signDate?.timeInMillis
        fun unknown(why: String, signer: String = s.name ?: "Someone") =
            Found(signer, time, s.reason, Status.Unknown, false, Identity.Unknown, null, false, why, page)
        val sub = s.subFilter
        if (sub == "ETSI.RFC3161") return unknown("it's a time stamp, which MockOpen doesn't check", s.name ?: "A time stamp")
        if (sub != PDSignature.SUBFILTER_ADBE_PKCS7_DETACHED.name && sub != PDSignature.SUBFILTER_ETSI_CADES_DETACHED.name)
            return unknown("it's an older kind of signature ($sub) that MockOpen doesn't check")
        val br = s.byteRange
        if (br.size != 4 || br[0] != 0 || br[1] < 0 || br[2] < br[1] || br[3] < 0 || br[2].toLong() + br[3] > len)
            return unknown("the signed part of the file isn't laid out as it should be")
        // The gap the signature fills must be exactly its own <hex> string, and nothing else.
        fun at(p: Long): Int { raf.seek(p); return raf.read() }
        if (at(br[1].toLong()) != '<'.code || at(br[2].toLong() - 1) != '>'.code)
            return unknown("the signed part of the file isn't laid out as it should be")
        val cms = s.contents ?: return unknown("the signature is empty")
        val buf = ByteArray(65_536)
        val c = Cms.verify(cms) { sink ->
            for ((start, n) in listOf(br[0].toLong() to br[1].toLong(), br[2].toLong() to br[3].toLong())) {
                raf.seek(start)
                var left = n
                while (left > 0) {
                    val k = raf.read(buf, 0, min(buf.size.toLong(), left).toInt())
                    if (k <= 0) break
                    sink(buf, 0, k); left -= k
                }
            }
        }
        val signer = c.signer
        val who = signer?.let { Cms.nameOf(it) } ?: s.name ?: "Someone"
        val whenMs = c.timeMs ?: time
        if (c.problem != null) return unknown(c.problem, who).copy(timeMs = whenMs)
        val expired = signer != null && whenMs != null && runCatching { signer.checkValidity(java.util.Date(whenMs)) }.isFailure
        return Found(
            signer = who, timeMs = whenMs, reason = s.reason,
            status = if (c.intact) Status.Good else Status.Broken,
            wholeFile = br[2].toLong() + br[3] == len,
            identity = if (c.certs.isEmpty()) Identity.Unknown else identity(c.certs),
            issuer = signer?.let { Cms.nameOf(it, issuer = true) },
            expired = expired, problem = null, page = page,
        )
    }
}

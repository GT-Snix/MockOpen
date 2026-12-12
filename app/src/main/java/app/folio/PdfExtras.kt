package app.folio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDButton
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDCheckBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDChoice
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDNonTerminalField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDRadioButton
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTerminalField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import java.io.File
import java.io.IOException
import java.text.DateFormat
import kotlin.math.max
import kotlin.math.roundToInt

/** Forms, passwords, compression and file info: the v0.4 work done with pdfbox. */
object PdfExtras {
    private fun load(f: File, password: String = ""): PDDocument =
        PDDocument.load(f, password, MemoryUsageSetting.setupMixed(64L shl 20))

    // ---------------------------------------------------------------- passwords

    /**
     * Removes the password from [file] in place, using [password]. Throws pdfbox's InvalidPasswordException
     * if it is wrong. The decrypted copy stays in MockOpen's private cache, like every opened file.
     */
    fun decrypt(file: File, password: String) {
        val tmp = File(file.path + ".plain")
        try {
            load(file, password).use { d ->
                d.isAllSecurityToBeRemoved = true
                d.save(tmp)
            }
            if (!tmp.renameTo(file)) throw IOException("Couldn't unlock the file")
        } finally {
            tmp.delete()
        }
    }

    /** AES-256, the same password to open and to change; MockOpen sets no other restrictions. */
    fun protect(doc: PDDocument, password: String) {
        val policy = StandardProtectionPolicy(password, password, AccessPermission())
        policy.encryptionKeyLength = 256
        doc.protect(policy)
    }

    // ---------------------------------------------------------------- forms

    /** Every field of [file] that MockOpen can fill: text, check boxes, radio buttons and lists. */
    fun readForm(file: File): List<FormField> = load(file).use { doc ->
        val form = doc.documentCatalog.acroForm ?: return emptyList()
        // Widgets are found through each page's annotations: their own /P entry is often missing.
        val widgetPage = HashMap<COSDictionary, Int>()
        doc.pages.forEachIndexed { i, p ->
            runCatching { p.annotations }.getOrNull()?.forEach { a -> if (a is PDAnnotationWidget) widgetPage[a.cosObject] = i }
        }
        val out = ArrayList<FormField>()
        for (f in form.fieldTree) {
            if (f !is PDTerminalField) continue
            val kind = when (f) {
                is PDTextField -> FieldKind.Text
                is PDCheckBox -> FieldKind.Check
                is PDRadioButton -> FieldKind.Radio
                is PDChoice -> FieldKind.Choice
                else -> continue // push buttons and signature fields
            }
            val exports = (f as? PDButton)?.exportValues.orEmpty()
            val widgets = f.widgets.mapIndexedNotNull { wi, w ->
                if (w.isHidden || w.isNoView) return@mapIndexedNotNull null
                val i = widgetPage[w.cosObject] ?: return@mapIndexedNotNull null
                val r = w.rectangle ?: return@mapIndexedNotNull null
                val page = doc.getPage(i)
                val cb = page.cropBox
                val frame = PageFrame.forUserBox(cb.width.toDouble(), cb.height.toDouble(), page.rotation)
                val origin = XY(cb.lowerLeftX.toDouble(), cb.lowerLeftY.toDouble())
                val a = frame.userToMark(r.lowerLeftX.toDouble(), r.lowerLeftY.toDouble(), origin)
                val b = frame.userToMark(r.upperRightX.toDouble(), r.upperRightY.toDouble(), origin)
                val on = if (f is PDButton) exports.getOrNull(wi) ?: onState(w) else null
                if (f is PDButton && on == null) return@mapIndexedNotNull null
                Widget(i, NRect.of(Pt(a.x.toFloat(), a.y.toFloat()), Pt(b.x.toFloat(), b.y.toFloat())), on)
            }
            if (widgets.isEmpty()) continue
            out += FormField(
                name = f.fullyQualifiedName,
                label = f.partialName ?: f.fullyQualifiedName,
                kind = kind,
                value = when (f) {
                    is PDChoice -> f.value.firstOrNull().orEmpty()
                    is PDButton -> f.value
                    else -> f.valueAsString.orEmpty()
                },
                options = (f as? PDChoice)?.options.orEmpty(),
                optionLabels = (f as? PDChoice)?.optionsDisplayValues.orEmpty(),
                multiline = (f as? PDTextField)?.isMultiline == true,
                readOnly = f.isReadOnly,
                maxLen = (f as? PDTextField)?.maxLen ?: -1,
                widgets = widgets,
            )
        }
        out
    }

    /** The name of a check box or radio widget's "on" appearance. */
    private fun onState(w: PDAnnotationWidget): String? =
        w.appearance?.normalAppearance?.takeIf { it.isSubDictionary }?.subDictionary?.keys
            ?.map { it.name }?.firstOrNull { it != "Off" }

    /** Writes [values] into the form of [doc]. A value a field can't hold fails with a readable message. */
    fun fill(doc: PDDocument, values: Map<String, String>) {
        val form = doc.documentCatalog.acroForm ?: return
        for ((name, v) in values) {
            val f = form.getField(name) ?: continue
            try {
                when (f) {
                    is PDChoice -> f.setValue(v)
                    is PDTerminalField -> f.setValue(v)
                }
            } catch (e: Exception) {
                val label = f.partialName ?: name
                throw IOException(
                    if (f is PDTextField) "The field \"$label\" can't hold \"$v\". Its font only has Latin letters."
                    else "The field \"$label\" can't be set to \"$v\".",
                )
            }
        }
    }

    /**
     * Gives [out] a form holding the fields of [sources] whose widgets are on its pages, so a saved copy stays
     * fillable (importing pages alone keeps the widgets but loses the form they belong to).
     */
    fun carryForms(out: PDDocument, sources: Collection<PDDocument>) {
        val onPages = HashSet<COSBase>()
        for (p in out.pages) runCatching { p.annotations }.getOrNull()?.forEach {
            if (it is PDAnnotationWidget) {
                onPages += it.cosObject
                // /P still names the page in the source file; flatten() finds a widget's page through it
                it.page = p
            }
        }
        if (onPages.isEmpty()) return
        val fields = ArrayList<PDField>()
        var template: PDAcroForm? = null
        for (src in sources) {
            val form = src.documentCatalog.acroForm ?: continue
            for (f in form.fields) {
                if (widgetsOf(f).any { it.cosObject in onPages }) { fields += f; if (template == null) template = form }
            }
        }
        val t = template ?: return
        val form = PDAcroForm(out)
        form.defaultResources = t.defaultResources
        t.defaultAppearance?.let { form.defaultAppearance = it }
        form.needAppearances = t.needAppearances
        form.fields = fields
        out.documentCatalog.acroForm = form
    }

    private fun widgetsOf(f: PDField): List<PDAnnotationWidget> = when (f) {
        is PDTerminalField -> f.widgets
        is PDNonTerminalField -> f.children.flatMap { widgetsOf(it) }
        else -> emptyList()
    }

    // ---------------------------------------------------------------- compression

    /** How hard [compress] works: JPEG [quality] 0..1 and the longest side, in pixels, a picture keeps. */
    data class Level(val label: String, val quality: Float, val maxSide: Int)

    val LEVELS = listOf(
        Level("Light", 0.80f, 2400),
        Level("Medium", 0.62f, 1700),
        Level("Strong", 0.45f, 1200),
        Level("Smallest", 0.30f, 850),
    )

    class Shrunk(val bytes: Long, val pictures: Int)

    /**
     * Re-encodes the pictures in [input] as smaller JPEGs (optionally grey) and writes [out], encrypted with
     * [password] if given. Pictures with transparency, masks or under 64 x 64 pixels are left alone, as is
     * any picture that doesn't get smaller. Text and drawings are not touched.
     */
    fun compress(input: File, out: File, level: Level, gray: Boolean, password: String?): Shrunk {
        var n = 0
        load(input).use { doc ->
            val done = HashMap<COSBase, PDImageXObject?>()
            val seen = HashSet<COSBase>()
            fun walk(res: PDResources?, depth: Int) {
                if (res == null || depth > 6) return
                for (name in res.xObjectNames.toList()) {
                    val x = runCatching { res.getXObject(name) }.getOrNull() ?: continue
                    when (x) {
                        is PDImageXObject -> {
                            val key = x.cosObject
                            val repl = done.getOrPut(key) { shrink(doc, x, level, gray) }
                            if (repl != null) { res.put(name, repl); if (seen.add(key)) n++ }
                        }
                        is PDFormXObject -> if (seen.add(x.cosObject)) walk(x.resources, depth + 1)
                    }
                }
            }
            for (p in doc.pages) walk(p.resources, 0)
            if (password != null) protect(doc, password)
            doc.save(out)
        }
        return Shrunk(out.length(), n)
    }

    private fun shrink(doc: PDDocument, x: PDImageXObject, level: Level, gray: Boolean): PDImageXObject? {
        val d = x.cosObject
        if (x.isStencil || d.containsKey(COSName.SMASK) || d.containsKey(COSName.MASK)) return null
        if (x.width * x.height < 64 * 64) return null
        val src: Bitmap = runCatching { x.image }.getOrNull() ?: return null
        val big = max(src.width, src.height)
        val f = if (big > level.maxSide) level.maxSide.toFloat() / big else 1f
        val w = (src.width * f).roundToInt().coerceAtLeast(1)
        val h = (src.height * f).roundToInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(bmp).apply {
            drawColor(android.graphics.Color.WHITE)
            val p = Paint(Paint.FILTER_BITMAP_FLAG)
            if (gray) p.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
            drawBitmap(src, null, android.graphics.Rect(0, 0, w, h), p)
        }
        if (src !== bmp) src.recycle()
        bmp.setHasAlpha(false) // otherwise pdfbox adds a transparency mask to the JPEG
        val j = try { JPEGFactory.createFromImage(doc, bmp, level.quality) } finally { bmp.recycle() }
        return j.takeIf { it.cosObject.length < d.length }
    }

    // ---------------------------------------------------------------- file info

    /** The file's own details, label to value, for the File info sheet. */
    fun info(file: File): List<Pair<String, String>> = load(file).use { doc ->
        val i = doc.documentInformation
        val df = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        val first = doc.getPage(0)
        val cb = first.cropBox
        val shown = PageFrame.forUserBox(cb.width.toDouble(), cb.height.toDouble(), first.rotation)
        listOfNotNull(
            i.title?.takeIf { it.isNotBlank() }?.let { "Title" to it },
            i.author?.takeIf { it.isNotBlank() }?.let { "Author" to it },
            i.subject?.takeIf { it.isNotBlank() }?.let { "Subject" to it },
            "Pages" to doc.numberOfPages.toString(),
            "Page size" to pageSize(shown.width, shown.height),
            "PDF version" to doc.version.toString(),
            i.creator?.takeIf { it.isNotBlank() }?.let { "Made with" to it },
            i.producer?.takeIf { it.isNotBlank() }?.let { "PDF made by" to it },
            i.creationDate?.let { "Created" to df.format(it.time) },
            i.modificationDate?.let { "Modified" to df.format(it.time) },
        )
    }

    /** "A4, 210 × 297 mm" or "612 × 792 pt (8.5 × 11 in)". */
    fun pageSize(wPt: Double, hPt: Double): String {
        fun mm(pt: Double) = (pt / 72 * 25.4).roundToInt()
        val named = mapOf("A3" to (297 to 420), "A4" to (210 to 297), "A5" to (148 to 210), "Letter" to (216 to 279), "Legal" to (216 to 356))
        val w = mm(wPt); val h = mm(hPt)
        for ((n, s) in named) {
            val (a, b) = s
            val fits = (kotlin.math.abs(w - a) <= 2 && kotlin.math.abs(h - b) <= 2) || (kotlin.math.abs(w - b) <= 2 && kotlin.math.abs(h - a) <= 2)
            if (fits) return "$n${if (w > h) " landscape" else ""}, $w × $h mm"
        }
        return "$w × $h mm"
    }
}

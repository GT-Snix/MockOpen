package app.folio

// THROWAWAY: spikes C, E, F for docs/SPIKE.md, branch spike/c-e-f only. Never merged.

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.ImageDecoder
import android.graphics.RectF
import android.graphics.pdf.LoadParams
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDCheckBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDComboBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDRadioButton
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import io.github.lucf15.tiffrenderer.TiffRenderer
import io.github.lucf15.tiffrenderer.open
import io.github.lucf15.tiffrenderer.renderBitmap
import kotlinx.coroutines.runBlocking
import mil.nga.tiff.TiffReader
import mil.nga.tiff.util.TiffConstants
import java.io.File
import kotlin.math.abs
import kotlin.math.max

class SpikeCEF(private val ctx: Context, private val inDir: File, private val outDir: File, private val out: (String) -> Unit) {

    private fun save(b: Bitmap, name: String) = File(outDir, name).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }

    // ---------------------------------------------------------------- C: text APIs versus pdfbox

    fun spikeC() {
        out("C sdk=${Build.VERSION.SDK_INT}")
        if (Build.VERSION.SDK_INT < 35) { out("C skipped: getTextContents/searchText need API 35"); return }
        val queries = listOf("quick brown fox", "lazy dog", "Top left is red")
        out("file\tpage\tw\th\ttext_equal\tquery\tmatches_pdfbox\tmatches_android\tdx_left\tdx_right\tdy_top\tdy_bottom\tdcx\tdcy")
        for (name in listOf("plain.pdf", "rotate90.pdf", "cropbox.pdf", "spike_d.pdf")) {
            val f = File(inDir, name)
            val texts = PdfOps.extractText(f)
            val r = PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY))
            for (i in 0 until r.pageCount) {
                r.openPage(i).use { p ->
                    val w = p.width.toFloat(); val h = p.height.toFloat()
                    val android = p.textContents.joinToString("\n") { it.text }
                    val pb = texts[i].text
                    val eq = squash(android) == squash(pb)
                    if (!eq || (name == "plain.pdf" && i == 0)) {
                        out("C text ${name} p${i + 1} pdfbox=${pb.take(200).replace("\n", "\\n")}")
                        out("C text ${name} p${i + 1} android=${android.take(200).replace("\n", "\\n")}")
                    }
                    if (name == "plain.pdf" && i == 0) {
                        for (c in p.textContents.take(4)) out("C content \"${c.text.take(40).replace("\n", "\\n")}\" bounds=${c.bounds.take(3).joinToString { b -> "[%.1f %.1f %.1f %.1f]".format(b.left, b.top, b.right, b.bottom) }}")
                    }
                    for (q in queries) {
                        val pbm = texts[i].find(q)
                        val am = p.searchText(q)
                        val pr = pbm.firstOrNull()?.let { union(it.map { n -> RectF(n.l * w, n.t * h, n.r * w, n.b * h) }) }
                        val ar = am.firstOrNull()?.let { union(it.bounds) }
                        val d = if (pr != null && ar != null) "%.2f\t%.2f\t%.2f\t%.2f\t%.2f\t%.2f".format(
                            ar.left - pr.left, ar.right - pr.right, ar.top - pr.top, ar.bottom - pr.bottom,
                            ar.centerX() - pr.centerX(), ar.centerY() - pr.centerY()) else "-\t-\t-\t-\t-\t-"
                        out("$name\t${i + 1}\t${w.toInt()}\t${h.toInt()}\t$eq\t$q\t${pbm.size}\t${am.size}\t$d")
                        if (q == queries[0] && name == "spike_d.pdf" && i < 4 && pr != null && ar != null) {
                            val bm = Bitmap.createBitmap(w.toInt(), h.toInt(), Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE) }
                            p.render(bm, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val cv = Canvas(bm)
                            val paint = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 1.5f }
                            paint.color = Color.RED; cv.drawRect(RectF(pr.left - 0.5f, pr.top, pr.right + 0.5f, pr.bottom), paint)
                            paint.color = Color.BLUE; cv.drawRect(ar, paint)
                            save(bm, "c-overlay-p${i + 1}.png")
                        }
                        if (q == queries[0]) {
                            out("C box $name p${i + 1} pdfbox=${pr?.let { b -> "%.1f %.1f %.1f %.1f".format(b.left, b.top, b.right, b.bottom) }} android=${ar?.let { b -> "%.1f %.1f %.1f %.1f".format(b.left, b.top, b.right, b.bottom) }} contents=${p.textContents.size} bounds_per_content=${p.textContents.map { it.bounds.size }}")
                        }
                    }
                }
            }
            r.close()
        }
    }

    private fun squash(s: String) = s.replace(Regex("\\s+"), " ").trim()
    private fun union(rs: List<RectF>): RectF = RectF(rs[0]).also { u -> rs.drop(1).forEach { u.union(it) } }

    // ---------------------------------------------------------------- E: TIFF decoders

    fun spikeE() {
        val dir = File(inDir, "tiff")
        val refs = listOf("rgb-none", "gray-none", "bw-none", "palette-lzw").associateWith { BitmapFactory.decodeFile(File(dir, "ref-$it.png").path)!! }
        fun refFor(n: String, page: Int): Bitmap = when {
            n.startsWith("multipage") -> refs[listOf("rgb-none", "gray-none", "bw-none")[page]]!!
            n.startsWith("gray") -> refs["gray-none"]!!
            n.startsWith("bw") -> refs["bw-none"]!!
            n.startsWith("palette") -> refs["palette-lzw"]!!
            else -> refs["rgb-none"]!!
        }
        out("file\tdecoder\tresult\tpages\tsize\tdiff_pct\tmean_abs\tms")
        for (f in dir.listFiles()!!.filter { it.name.endsWith(".tif") }.sortedBy { it.name }) {
            val n = f.name.removeSuffix(".tif")
            // 1. the platform, which Folio uses for images today
            val plat = runCatching { ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, _, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE } }
            out("$n\tplatform\t${plat.fold({ "decoded ${it.width}x${it.height}" }, { "FAIL ${it.javaClass.simpleName}" })}\t-\t-\t-\t-\t-")
            // 2. tiff-java (pure Java, MIT)
            run {
                val t0 = System.nanoTime()
                val res = runCatching {
                    val img = TiffReader.readTiff(f)
                    val dirs = img.fileDirectories
                    dirs.indices.map { k -> nga(dirs[k]) }
                }
                val ms = (System.nanoTime() - t0) / 1_000_000
                res.fold({ pages ->
                    pages.forEachIndexed { k, b ->
                        val (pct, mean) = compare(b, refFor(n, k))
                        out("$n${if (pages.size > 1) "#${k + 1}" else ""}\ttiff-java\tok\t${pages.size}\t${b.width}x${b.height}\t%.3f\t%.2f\t$ms".format(pct, mean))
                        if (n == "rgb-lzw" || n == "bw-g4" || n == "palette-lzw") save(b, "e-$n-tiffjava.png")
                    }
                }, { out("$n\ttiff-java\tFAIL ${it.javaClass.simpleName}: ${it.message?.take(80)}\t-\t-\t-\t-\t$ms") })
            }
            // 3. TiffRenderer (libtiff + IJG libjpeg + libwebp, Apache-2.0)
            run {
                val t0 = System.nanoTime()
                val res = runCatching {
                    runBlocking {
                        val count = TiffRenderer.open(f).let { r -> try { r.pageCount() } finally { r.close() } }
                        (0 until count).map { k -> TiffRenderer.renderBitmap(ctx, Uri.fromFile(f), k, 10_000, 10_000) }
                    }
                }
                val ms = (System.nanoTime() - t0) / 1_000_000
                res.fold({ pages ->
                    pages.forEachIndexed { k, b ->
                        val (pct, mean) = compare(b, refFor(n, k))
                        out("$n${if (pages.size > 1) "#${k + 1}" else ""}\ttiffrenderer\tok\t${pages.size}\t${b.width}x${b.height}\t%.3f\t%.2f\t$ms".format(pct, mean))
                        if (n == "rgb-jpeg" || n == "bw-g4" || n == "palette-lzw") save(b, "e-$n-tiffrenderer.png")
                    }
                }, { out("$n\ttiffrenderer\tFAIL ${it.javaClass.simpleName}: ${it.message?.take(80)}\t-\t-\t-\t-\t$ms") })
            }
        }
    }

    /** tiff-java gives raw samples; turning them into colours is the caller's job. */
    private fun nga(d: mil.nga.tiff.FileDirectory): Bitmap {
        val ras = d.readRasters()
        val w = ras.width; val h = ras.height
        val photo = d.photometricInterpretation
        val bits = d.bitsPerSample[0]
        val maxv = (1 shl bits) - 1
        val cmap = d.colorMap
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val s = ras.getPixel(x, y)
            fun v(k: Int) = s[k].toInt() and 0xFFFF
            px[y * w + x] = when (photo) {
                TiffConstants.PHOTOMETRIC_INTERPRETATION_RGB -> Color.rgb(v(0) * 255 / maxv, v(1) * 255 / maxv, v(2) * 255 / maxv)
                TiffConstants.PHOTOMETRIC_INTERPRETATION_BLACK_IS_ZERO -> (v(0) * 255 / maxv).let { Color.rgb(it, it, it) }
                TiffConstants.PHOTOMETRIC_INTERPRETATION_WHITE_IS_ZERO -> (255 - v(0) * 255 / maxv).let { Color.rgb(it, it, it) }
                TiffConstants.PHOTOMETRIC_INTERPRETATION_PALETTE -> {
                    val i = v(0); val n = 1 shl bits
                    Color.rgb(cmap[i] shr 8, cmap[n + i] shr 8, cmap[2 * n + i] shr 8)
                }
                else -> error("photometric $photo not handled")
            }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    /** Share of pixels where any channel differs by more than 24, and mean absolute channel difference. */
    private fun compare(a: Bitmap, b: Bitmap): Pair<Double, Double> {
        if (a.width != b.width || a.height != b.height) return 100.0 to 255.0
        var bad = 0; var sum = 0L
        val pa = IntArray(a.width * a.height).also { a.getPixels(it, 0, a.width, 0, 0, a.width, a.height) }
        val pb = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        for (i in pa.indices) {
            val dr = abs(Color.red(pa[i]) - Color.red(pb[i])); val dg = abs(Color.green(pa[i]) - Color.green(pb[i])); val db = abs(Color.blue(pa[i]) - Color.blue(pb[i]))
            if (max(dr, max(dg, db)) > 24) bad++
            sum += dr + dg + db
        }
        return 100.0 * bad / pa.size to sum.toDouble() / (3 * pa.size)
    }

    // ---------------------------------------------------------------- F: forms and passwords

    fun spikeF() {
        val form = File(inDir, "form.pdf")
        // 1. read the form
        PDDocument.load(form).use { doc ->
            val af = doc.documentCatalog.acroForm
            out("F fields: " + af.fieldTree.joinToString { "${it.fullyQualifiedName}=${it.javaClass.simpleName}(${it.valueAsString})" })
        }
        // 2. fill it
        for ((label, name) in listOf("ascii" to "Zoe Smith", "unicode" to "Zoë Ωmega")) {
            val o = File(outDir, "f-filled-$label.pdf")
            val res = runCatching {
                PDDocument.load(form).use { doc ->
                    val af = doc.documentCatalog.acroForm
                    (af.getField("name") as PDTextField).value = name
                    (af.getField("agree") as PDCheckBox).check()
                    (af.getField("size") as PDRadioButton).value = "large"
                    (af.getField("colour") as PDComboBox).setValue("Green")
                    doc.save(o)
                }
            }
            out("F fill $label (\"$name\"): ${res.exceptionOrNull()?.let { "FAILED ${it.javaClass.simpleName}: ${it.message?.take(120)}" } ?: "ok"}")
            if (res.isSuccess) readForm(o, null, "F readback $label")
        }
        // 3. flatten
        runCatching {
            PDDocument.load(File(outDir, "f-filled-ascii.pdf")).use { doc ->
                doc.documentCatalog.acroForm.flatten(); doc.save(File(outDir, "f-flat.pdf"))
            }
            PDDocument.load(File(outDir, "f-flat.pdf")).use { d -> out("F flatten: ok, fields left=${d.documentCatalog.acroForm?.fields?.size ?: 0}, widgets left=${d.getPage(0).annotations.size}") }
        }.onFailure { out("F flatten: FAILED ${it.javaClass.simpleName}: ${it.message}") }
        // 4. how PdfRenderer shows the filled form (it draws no annotations; widgets are annotations)
        for (n in listOf("form.pdf" to inDir, "f-filled-ascii.pdf" to outDir, "f-flat.pdf" to outDir)) {
            val f = File(n.second, n.first)
            val r = PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY))
            val b = r.openPage(0).use { p ->
                Bitmap.createBitmap(612, 792, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE); p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
            }
            val dark = darkIn(b, 150, 792 - 624, 400, 792 - 600)
            val box = darkIn(b, 150, 792 - 624, 152, 792 - 600)
            out("F PdfRenderer display ${n.first}: dark px in name field=$dark, field border drawn=${box > 0}")
            save(b, "f-render-${n.first.removeSuffix(".pdf")}.png")
            if (Build.VERSION.SDK_INT >= 35) {
                val infos = runCatching { r.openPage(0).use { p -> p.formWidgetInfos.joinToString { "${it.widgetType}:${it.textValue}" } } }
                out("F PdfRenderer formWidgetInfos ${n.first}: ${infos.getOrElse { "FAILED ${it.javaClass.simpleName}" }}")
            }
            r.close()
        }
        // 5. encrypt with pdfbox: AES-256 and AES-128
        for ((label, bits) in listOf("aes256" to 256, "aes128" to 128)) {
            val o = File(outDir, "f-$label.pdf")
            val res = runCatching {
                PDDocument.load(File(outDir, "f-filled-ascii.pdf")).use { doc ->
                    val pol = StandardProtectionPolicy("owner pw", "open sesame", AccessPermission())
                    pol.encryptionKeyLength = bits
                    pol.isPreferAES = true
                    doc.protect(pol)
                    doc.save(o)
                }
            }
            out("F encrypt $label: ${res.exceptionOrNull()?.let { "FAILED ${it.javaClass.simpleName}: ${it.message}" } ?: "ok"}")
            if (res.isSuccess) {
                out("F encrypt $label dict: ${encryptDict(o)}")
                openTests(o, "open sesame", "F $label")
            }
        }
        // 6. open files encrypted by another program (macOS PDFKit: RC4 128-bit)
        openTests(File(inDir, "pdfkit-user.pdf"), "open sesame", "F pdfkit-user")
        openTests(File(inDir, "pdfkit-owner-only.pdf"), "", "F pdfkit-owner-only")
        // 7. remove the password from a file we can open
        runCatching {
            PDDocument.load(File(inDir, "pdfkit-user.pdf"), "open sesame").use { d -> d.isAllSecurityToBeRemoved = true; d.save(File(outDir, "f-decrypted.pdf")) }
            PDDocument.load(File(outDir, "f-decrypted.pdf")).use { d -> out("F remove password: ok, encrypted after=${d.isEncrypted}") }
        }.onFailure { out("F remove password: FAILED ${it.javaClass.simpleName}: ${it.message}") }
    }

    private fun readForm(f: File, pw: String?, label: String) {
        runCatching {
            (if (pw == null) PDDocument.load(f) else PDDocument.load(f, pw)).use { d ->
                val af = d.documentCatalog.acroForm
                out("$label: " + af.fieldTree.joinToString { "${it.fullyQualifiedName}=${it.valueAsString}" })
            }
        }.onFailure { out("$label: FAILED ${it.javaClass.simpleName}: ${it.message}") }
    }

    private fun encryptDict(f: File): String = PDDocument.load(f, "open sesame").use { d ->
        val e = d.encryption
        val cf = (e.cosObject.getDictionaryObject(COSName.getPDFName("CF")) as? COSDictionary)
            ?.let { c -> (c.getDictionaryObject(COSName.getPDFName("StdCF")) as? COSDictionary)?.getNameAsString(COSName.getPDFName("CFM")) }
        "V=${e.version} R=${e.revision} Length=${e.length} CFM=${cf ?: "-"}"
    }

    private fun openTests(f: File, pw: String, label: String) {
        fun t(what: String, block: () -> String) = out("$label $what: " + runCatching(block).getOrElse { "${it.javaClass.simpleName}${if (it is InvalidPasswordException) "" else ": " + it.message?.take(80)}" })
        t("pdfbox no password") { PDDocument.load(f).use { d -> "opened, encrypted=${d.isEncrypted}, pages=${d.numberOfPages}" } }
        t("pdfbox wrong password") { PDDocument.load(f, "wrong").use { d -> "opened, encrypted=${d.isEncrypted}" } }
        t("pdfbox right password") {
            PDDocument.load(f, pw).use { d ->
                val af = d.documentCatalog.acroForm
                "opened, pages=${d.numberOfPages}, owner=${d.currentAccessPermission.isOwnerPermission}, fields=" +
                    (af?.fieldTree?.joinToString { "${it.fullyQualifiedName}=${it.valueAsString}" } ?: "none")
            }
        }
        t("PdfRenderer no password") { PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)).use { "opened, pages=${it.pageCount}" } }
        if (Build.VERSION.SDK_INT >= 35) t("PdfRenderer LoadParams password") {
            PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY), LoadParams.Builder().setPassword(pw).build()).use { r ->
                val dark = r.openPage(0).use { p -> Bitmap.createBitmap(612, 792, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE); p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) } }
                    .let { darkIn(it, 55, 70, 250, 100) }
                "opened, pages=${r.pageCount}, title text drawn=${dark > 0}"
            }
        }
    }

    private fun darkIn(b: Bitmap, l: Int, t: Int, r: Int, bt: Int): Int {
        var n = 0
        for (y in t until bt) for (x in l until r) { val c = b.getPixel(x, y); if (Color.red(c) < 100 && Color.green(c) < 100 && Color.blue(c) < 100) n++ }
        return n
    }
}

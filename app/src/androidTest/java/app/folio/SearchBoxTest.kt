package app.folio

import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * MockOpen's search boxes (pdfbox, [PdfOps.extractText]) against Android's own `PdfRenderer.Page.searchText`
 * on the same page, in points of the page as shown. Fixture: `spike_d.pdf` from spike D (pages 1 to 6
 * have built-in rotation 0, 90, 180, 270, -90 and 450 with no CropBox; pages 7 to 12 the same with a
 * CropBox inset from the MediaBox). Needs Android 15 (API 35) for `searchText`.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 35)
class SearchBoxTest {
    companion object {
        // Android rounds its boxes out to whole points, and MockOpen's box height is its own rule (0.7 x font
        // size above the baseline, 0.2 below), so letters below the line ("y", "g") stick out by up to 2.04 pt
        // on unrotated pages. The rotation bug was 3 to 11 pt.
        private const val TOLERANCE_PT = 2.5f
        private val QUERIES = listOf("quick brown fox", "lazy dog", "Top left is red")
        private lateinit var file: File
        private lateinit var texts: List<PageText>

        @BeforeClass @JvmStatic fun load() {
            val inst = InstrumentationRegistry.getInstrumentation()
            PdfOps.init(inst.targetContext)
            file = File(inst.targetContext.cacheDir, "spike_d.pdf")
            inst.context.assets.open("spike_d.pdf").use { i -> file.outputStream().use { i.copyTo(it) } }
            texts = PdfOps.extractText(file)
        }

        private fun union(rs: List<RectF>) = RectF(rs[0]).also { u -> rs.drop(1).forEach { u.union(it) } }
    }

    private fun check(page: Int, builtIn: Int) {
        PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { r ->
            r.openPage(page - 1).use { p ->
                val w = p.width.toFloat(); val h = p.height.toFloat()
                for (q in QUERIES) {
                    val ours = texts[page - 1].find(q)
                    val android = p.searchText(q)
                    assertEquals("p$page ($builtIn) '$q' matches", android.size, ours.size)
                    assertTrue("p$page ($builtIn) '$q' found", ours.isNotEmpty())
                    for ((m, a) in ours.zip(android)) {
                        val o = union(m.map { RectF(it.l * w, it.t * h, it.r * w, it.b * h) })
                        val e = union(a.bounds)
                        val what = "p$page (built-in $builtIn) '$q': ours $o, Android's $e"
                        assertEquals("$what left", e.left, o.left, TOLERANCE_PT)
                        assertEquals("$what top", e.top, o.top, TOLERANCE_PT)
                        assertEquals("$what right", e.right, o.right, TOLERANCE_PT)
                        assertEquals("$what bottom", e.bottom, o.bottom, TOLERANCE_PT)
                    }
                }
            }
        }
    }

    @Test fun builtIn0() = check(1, 0)
    @Test fun builtIn90() = check(2, 90)
    @Test fun builtIn180() = check(3, 180)
    @Test fun builtIn270() = check(4, 270)
    @Test fun builtInMinus90() = check(5, -90)
    @Test fun builtIn450() = check(6, 450)

    @Test fun croppedBuiltIn0() = check(7, 0)
    @Test fun croppedBuiltIn90() = check(8, 90)
    @Test fun croppedBuiltIn180() = check(9, 180)
    @Test fun croppedBuiltIn270() = check(10, 270)
}

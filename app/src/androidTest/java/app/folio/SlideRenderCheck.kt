package app.folio

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Not a pass/fail test: draws every slide of the decks pushed to the app's external files folder
 * (.pptx files in slides-check) as PNGs next to them, and writes results.tsv with each deck's slide count,
 * time and any error, so damaged or unusual files can be looked at. Skipped when no decks were pushed.
 */
@RunWith(AndroidJUnit4::class)
class SlideRenderCheck {
    @Test fun drawEverything() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(ctx.getExternalFilesDir(null), "slides-check")
        val decks = root.listFiles()?.filter { it.name.endsWith(".pptx") }.orEmpty().sortedBy { it.name }
        assumeTrue("no decks pushed", decks.isNotEmpty())
        val out = File(root, "out").apply { deleteRecursively(); mkdirs() }
        val lines = StringBuilder()
        for (f in decks) {
            val t0 = System.nanoTime()
            val result = try {
                val deck = PptxReader.read(DocxPackage(f))
                val r = SlideRender(deck)
                deck.slides.forEachIndexed { i, s ->
                    val bmp = r.bitmap(s, 800)
                    File(out, "${f.nameWithoutExtension}-${i + 1}.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
                    bmp.recycle()
                }
                r.pdf(File(out, "${f.nameWithoutExtension}.pdf"))
                "ok\t${deck.slides.size}"
            } catch (e: Throwable) {
                "error\t${e.javaClass.simpleName}: ${e.message?.take(120)}"
            }
            lines.append("${f.name}\t$result\t${(System.nanoTime() - t0) / 1_000_000} ms\n")
        }
        File(root, "results.tsv").writeText(lines.toString())
    }
}

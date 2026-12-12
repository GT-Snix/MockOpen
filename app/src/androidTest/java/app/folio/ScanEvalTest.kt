package app.folio

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Not a pass/fail test: runs corner detection over photo sets pushed to the app's external files folder
 * (a folder per set under scan-eval, JPEG photos inside) and writes results.tsv plus straightened, filtered pages next to them, for
 * tools/scan/eval.sh to score and draw. Skipped when no photos were pushed.
 */
@RunWith(AndroidJUnit4::class)
class ScanEvalTest {
    @Test fun detectEverything() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(ctx.getExternalFilesDir(null), "scan-eval")
        val sets = root.listFiles()?.filter { it.isDirectory }.orEmpty()
        assumeTrue("no photos pushed", sets.isNotEmpty())
        for (set in sets) {
            val out = File(set, "out").apply { mkdirs() }
            val lines = StringBuilder()
            for (f in set.listFiles().orEmpty().filter { it.name.endsWith(".jpg") }.sortedBy { it.name }) {
                val photo = ScanEngine.load(f, 1600) ?: continue
                val t0 = System.nanoTime()
                val c = ScanEngine.detect(photo)
                val ms = (System.nanoTime() - t0) / 1e6
                val found = !c.contentEquals(ScanEngine.FULL)
                val px = (0 until 8).joinToString("\t") { i -> "%.1f".format(if (i % 2 == 0) c[i] * photo.width else c[i] * photo.height) }
                lines.append("${f.name.removeSuffix(".jpg")}\t$ms\t$ms\t${if (found) px else "none"}\t${photo.width}x${photo.height}\n")
                val flat = ScanEngine.warp(photo, c, 1000)
                for (filter in listOf(ScanFilter.Auto, ScanFilter.BlackWhite)) {
                    val img = ScanEngine.filter(flat, filter, shadows = true)
                    File(out, "${f.name.removeSuffix(".jpg")}-${filter.name}.jpg").outputStream().use { img.compress(Bitmap.CompressFormat.JPEG, 80, it) }
                    img.recycle()
                }
                flat.recycle(); photo.recycle()
            }
            File(set, "results.tsv").writeText(lines.toString())
        }
    }
}

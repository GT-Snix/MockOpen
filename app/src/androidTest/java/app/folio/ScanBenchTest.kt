package app.folio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Spike G benchmark: the same measurement as tools/spike/scan_harness.cpp, on the device. For each photo in
 * androidTest assets scan/<set>/, ms per 640x480 grey frame and per full photo (median of 10) and the corners
 * found. Writes results-<set>.tsv to the app's external files dir; score with tools/spike/scan_eval.py.
 */
@RunWith(AndroidJUnit4::class)
class ScanBenchTest {
    @Test fun bench() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val out = inst.targetContext.getExternalFilesDir("spikeg")!!.apply { mkdirs() }
        File(out, "device.txt").writeText("${Build.MANUFACTURER} ${Build.MODEL} API ${Build.VERSION.SDK_INT} ${Build.SUPPORTED_ABIS.first()}\n")
        val assets = inst.context.assets
        for (set in assets.list("scan").orEmpty()) {
            val lines = StringBuilder()
            for (f in assets.list("scan/$set").orEmpty().filter { it.endsWith(".jpg") }.sorted()) {
                val bmp = assets.open("scan/$set/$f").use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }) }!!
                val r = ScanNative.bench(bmp, 10)
                lines.append(f.removeSuffix(".jpg")).append('\t').append("%.2f\t%.2f".format(r[0], r[1]))
                if (r[2].isNaN()) lines.append("\tnone") else (2 until 10).forEach { lines.append('\t').append("%.1f".format(r[it])) }
                lines.append('\n')
            }
            File(out, "results-$set.tsv").writeText(lines.toString())
        }
    }
}

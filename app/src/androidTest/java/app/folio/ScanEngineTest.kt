package app.folio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** The scanner's picture work on a drawn photo: a tilted page with text lines on a dark desk. */
@RunWith(AndroidJUnit4::class)
class ScanEngineTest {
    private val truth = floatArrayOf(0.22f, 0.14f, 0.80f, 0.19f, 0.76f, 0.86f, 0.17f, 0.82f)

    private fun photo(shadow: Boolean = false): Bitmap {
        val w = 900; val h = 1200
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(92, 64, 44))
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(246, 245, 240) }
        val page = Path().apply { moveTo(truth[0] * w, truth[1] * h); for (i in 1..3) lineTo(truth[2 * i] * w, truth[2 * i + 1] * h); close() }
        c.drawPath(page, p)
        c.save(); c.clipPath(page)
        p.color = Color.rgb(40, 40, 40)
        for (i in 0 until 22) c.drawRect(0.25f * w, (0.22f + i * 0.026f) * h, 0.72f * w, (0.22f + i * 0.026f) * h + 7, p)
        if (shadow) { p.color = Color.argb(110, 0, 0, 0); c.drawRect(0.5f * w, 0f, w.toFloat(), h.toFloat(), p) }
        c.restore()
        return bmp
    }

    @Test fun findsATiltedPageOnADarkDesk() {
        val c = ScanEngine.detect(photo())
        for (i in 0 until 8) assertEquals("coordinate $i", truth[i], c[i], 0.02f)
    }

    @Test fun findsItUnderAShadowToo() {
        val c = ScanEngine.detect(photo(shadow = true))
        for (i in 0 until 8) assertEquals("coordinate $i", truth[i], c[i], 0.03f)
    }

    @Test fun aBlankDeskGivesTheWholePhoto() {
        val bmp = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(92, 64, 44)) }
        assertArrayEquals(ScanEngine.FULL, ScanEngine.detect(bmp), 0f)
    }

    @Test fun straighteningKeepsThePagesShape() {
        val flat = ScanEngine.warp(photo(), truth, 1000)
        val ratio = flat.height.toFloat() / flat.width
        assertTrue("height/width $ratio", ratio in 1.48f..1.58f) // the drawn page: sides 817 and 533 px
        assertEquals("never enlarged past the photo", 817f, flat.height.toFloat(), 2f)
        // the corners are paper, not desk
        val corner = flat.getPixel(8, 8)
        assertTrue(Color.red(corner) > 200)
    }

    @Test fun turningFourTimesComesBack() {
        var c = truth.copyOf(); repeat(4) { c = ScanEngine.turn(c) }
        assertArrayEquals(truth, c, 0f)
        val turned = ScanEngine.warp(photo(), ScanEngine.turn(truth), 1000)
        assertTrue(turned.width > turned.height)
    }

    @Test fun blackAndWhiteIsOnlyBlackAndWhiteAndKeepsTheText() {
        val out = ScanEngine.filter(ScanEngine.warp(photo(), truth, 800), ScanFilter.BlackWhite, shadows = true)
        val px = IntArray(out.width * out.height); out.getPixels(px, 0, out.width, 0, 0, out.width, out.height)
        assertTrue(px.all { it == Color.BLACK || it == Color.WHITE })
        val dark = px.count { it == Color.BLACK } / px.size.toFloat()
        assertTrue("black share $dark", dark in 0.05f..0.4f)
    }

    @Test fun shadowRemovalEvensOutThePaper() {
        val flat = ScanEngine.warp(photo(shadow = true), truth, 800)
        fun paperGap(b: Bitmap): Int {
            // paper between text lines, left half (lit) against right half (shadowed), in the bottom margin
            val y = (b.height * 0.93f).toInt()
            return abs(Color.red(b.getPixel((b.width * 0.2f).toInt(), y)) - Color.red(b.getPixel((b.width * 0.8f).toInt(), y)))
        }
        val before = paperGap(flat)
        val after = paperGap(ScanEngine.filter(flat, ScanFilter.Original, shadows = true))
        assertTrue("before $before, after $after", before > 60 && after < 20)
    }
}

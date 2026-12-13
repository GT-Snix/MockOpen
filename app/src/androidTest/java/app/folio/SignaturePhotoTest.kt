package app.folio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A signature from a photo: shadowed paper, blue pen, a speck of dust. */
@RunWith(AndroidJUnit4::class)
class SignaturePhotoTest {
    private fun pen() = Path().apply { moveTo(300f, 500f); cubicTo(400f, 200f, 550f, 650f, 650f, 350f); cubicTo(700f, 250f, 800f, 550f, 900f, 420f) }

    private fun photo(): Bitmap {
        val b = Bitmap.createBitmap(1200, 800, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        // paper that falls from white to a grey shadow on the right
        c.drawRect(0f, 0f, 1200f, 800f, Paint().apply { shader = LinearGradient(0f, 0f, 1200f, 0f, 0xFFF4F1EA.toInt(), 0xFF8E8B85.toInt(), Shader.TileMode.CLAMP) })
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1A2A80.toInt(); style = Paint.Style.STROKE; strokeWidth = 9f; strokeCap = Paint.Cap.ROUND }
        c.drawPath(pen(), stroke)
        c.drawCircle(1100f, 100f, 1.5f, Paint().apply { color = 0xFF202020.toInt() }) // dust
        return b
    }

    @Test fun theInkIsFramedAndTraced() {
        val p = photo()
        val px = IntArray(p.width * p.height); p.getPixels(px, 0, p.width, 0, 0, p.width, p.height)
        ScanEngine.removeShadows(px, p.width, p.height)
        p.setPixels(px, 0, p.width, 0, 0, p.width, p.height)

        val frame = SignaturePhoto.frame(p)
        // around the pen, which runs from x 295 to 905, and not out to the dust at 1100
        assertTrue("frame $frame", frame.l < 295f / 1200 && frame.r > 905f / 1200 && frame.r < 1050f / 1200)
        val (m, w, h) = SignaturePhoto.mask(p, frame, SignaturePhoto.Ink.Normal)
        val sig = Trace.signature(m, w, h)!!
        assertTrue(sig.fill)
        // the pen's own box: the curve's bounds plus the pen's width
        val alone = Bitmap.createBitmap(1200, 800, Bitmap.Config.ARGB_8888).also { b ->
            Canvas(b).apply { drawColor(-1); drawPath(pen(), Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 9f; strokeCap = Paint.Cap.ROUND; color = 0xFF000000.toInt() }) }
        }
        val ink = BooleanArray(1200 * 800) { (alone.getPixel(it % 1200, it / 1200) and 255) < 128 }
        val bb = Trace.bounds(ink, 1200, 800)!!
        assertEquals((bb[3] - bb[1]).toFloat() / (bb[2] - bb[0]), sig.aspect, 0.03f)
        // one stroke: an outline with no holes, smooth (not a pixel staircase)
        assertEquals(1, sig.strokes.size)
        assertTrue(sig.strokes[0].size in 40..2000)
    }
}

package app.folio

import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Typeface

/** A name typed in one of the phone's own fonts, turned into letter outlines so the PDF needs no font. */
enum class SignatureFont(val label: String, val typeface: Typeface) {
    Script("Script", Typeface.create("cursive", Typeface.NORMAL)),
    Classic("Classic", Typeface.create("serif", Typeface.ITALIC)),
    Plain("Plain", Typeface.create("sans-serif-medium", Typeface.NORMAL)),
}

object TypedSignature {
    private const val SIZE = 200f
    /** Distance between outline points, in the 200-point text: fine enough for curves, small enough to store. */
    private const val STEP = 2.5f

    /** The outlines of [name] in [font], normalised to their own box; null for a blank name. */
    fun make(name: String, font: SignatureFont): EditorVM.Signature? {
        val text = name.trim()
        if (text.isEmpty()) return null
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font.typeface; textSize = SIZE }
        val path = Path()
        paint.getTextPath(text, 0, text.length, 0f, 0f, path)
        val box = RectF()
        @Suppress("DEPRECATION") path.computeBounds(box, true)
        if (box.width() < 1f || box.height() < 1f) return null
        val contours = ArrayList<List<Pt>>()
        val pm = PathMeasure(path, false)
        val xy = FloatArray(2)
        do {
            val len = pm.length
            if (len < STEP) continue
            val n = (len / STEP).toInt().coerceAtLeast(3)
            contours += (0 until n).map { i ->
                pm.getPosTan(len * i / n, xy, null)
                Pt((xy[0] - box.left) / box.width(), (xy[1] - box.top) / box.height())
            }
        } while (pm.nextContour())
        if (contours.isEmpty()) return null
        return EditorVM.Signature(contours, box.height() / box.width(), fill = true)
    }
}

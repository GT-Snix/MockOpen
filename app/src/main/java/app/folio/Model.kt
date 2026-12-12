package app.folio

import android.graphics.Paint
import android.graphics.Typeface
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.hypot

/**
 * Coordinates for everything drawn on a page are normalised (0..1) against the page
 * as the PDF itself displays it, before any rotation the user adds in MockOpen.
 * Sizes (line widths, font sizes) are in PDF points.
 */
data class Pt(val x: Float, val y: Float)

data class NRect(val l: Float, val t: Float, val r: Float, val b: Float) {
    fun contains(p: Pt, pad: Float = 0f) =
        p.x >= l - pad && p.x <= r + pad && p.y >= t - pad && p.y <= b + pad

    fun union(o: NRect) = NRect(minOf(l, o.l), minOf(t, o.t), maxOf(r, o.r), maxOf(b, o.b))

    companion object {
        fun of(a: Pt, b: Pt) = NRect(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y))
    }
}

object Ids {
    private val n = AtomicLong(System.currentTimeMillis() * 1000)
    fun next() = n.incrementAndGet()
}

/** Text layout shared by the screen and the PDF writer so both put glyphs in the same place. */
object TextMeasure {
    const val BASELINE = 0.93f
    const val LINE = 1.2f
    val typeface: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = TextMeasure.typeface
        textSize = 100f
    }

    @Synchronized
    fun width(s: String, size: Float) = paint.measureText(s) * size / 100f
}

sealed interface Annot {
    val id: Long
    val color: Int
    fun bounds(pw: Float, ph: Float): NRect
    fun offset(dx: Float, dy: Float): Annot
}

data class Ink(
    override val id: Long,
    val strokes: List<List<Pt>>,
    override val color: Int,
    val width: Float,
    val highlighter: Boolean = false,
    /** The strokes are closed outlines to fill (even-odd), not lines: a typed signature's letters. */
    val fill: Boolean = false,
) : Annot {
    override fun bounds(pw: Float, ph: Float): NRect {
        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE
        var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
        for (s in strokes) for (p in s) {
            l = minOf(l, p.x); t = minOf(t, p.y); r = maxOf(r, p.x); b = maxOf(b, p.y)
        }
        val px = width / 2 / pw
        val py = width / 2 / ph
        return NRect(l - px, t - py, r + px, b + py)
    }

    override fun offset(dx: Float, dy: Float) =
        copy(strokes = strokes.map { s -> s.map { Pt(it.x + dx, it.y + dy) } })

    /** True if [p] lies within [tolPt] points of any stroke. */
    fun near(p: Pt, pw: Float, ph: Float, tolPt: Float): Boolean {
        val tol = tolPt + width / 2
        for (s in strokes) {
            if (s.size == 1) {
                if (hypot((s[0].x - p.x) * pw, (s[0].y - p.y) * ph) <= tol) return true
                continue
            }
            for (i in 1 until s.size) {
                if (segDist(p, s[i - 1], s[i], pw, ph) <= tol) return true
            }
        }
        return false
    }

    private fun segDist(p: Pt, a: Pt, b: Pt, pw: Float, ph: Float): Float {
        val ax = a.x * pw; val ay = a.y * ph
        val bx = b.x * pw; val by = b.y * ph
        val px = p.x * pw; val py = p.y * ph
        val dx = bx - ax; val dy = by - ay
        val len = dx * dx + dy * dy
        val t = if (len == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / len).coerceIn(0f, 1f)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }
}

data class TextNote(
    override val id: Long,
    val at: Pt,
    val text: String,
    val size: Float,
    override val color: Int,
    /** MockOpen rotation of the page when the text was placed; the text is turned back so it reads upright. */
    val rot: Int = 0,
) : Annot {
    val lines: List<String> get() = text.split('\n')

    /** Turns an offset in points (x right, y down) so it runs along the text, which stays upright. */
    fun turn(x: Float, y: Float): Pair<Float, Float> =
        PageFrame.upright(x.toDouble(), y.toDouble(), rot).let { it.x.toFloat() to it.y.toFloat() }

    override fun bounds(pw: Float, ph: Float): NRect {
        val w = lines.maxOf { TextMeasure.width(it, size) }.coerceAtLeast(size)
        val h = size * (TextMeasure.LINE * (lines.size - 1) + 1.2f)
        val (ax, ay) = turn(w, h)
        return NRect.of(at, Pt(at.x + ax / pw, at.y + ay / ph))
    }

    override fun offset(dx: Float, dy: Float) = copy(at = Pt(at.x + dx, at.y + dy))
}

data class Box(
    override val id: Long,
    val rect: NRect,
    override val color: Int,
    val width: Float,
    val filled: Boolean,
) : Annot {
    override fun bounds(pw: Float, ph: Float) = rect
    override fun offset(dx: Float, dy: Float) =
        copy(rect = NRect(rect.l + dx, rect.t + dy, rect.r + dx, rect.b + dy))
}

/**
 * One page of the document being edited. It points at a page of a source file;
 * [w] and [h] are that page's displayed size in points, [rot] is extra rotation added in MockOpen.
 */
data class PageRef(
    val key: Long,
    val sourceId: Int,
    val index: Int,
    val w: Float,
    val h: Float,
    val rot: Int = 0,
    val annots: List<Annot> = emptyList(),
)

data class Hit(val pageKey: Long, val rects: List<NRect>)

/** "1 page", "2 pages": [word] plus an s unless [n] is 1. */
fun plural(n: Int, word: String) = "$n $word${if (n == 1) "" else "s"}"

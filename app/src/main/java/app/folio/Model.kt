package app.folio

import android.graphics.Paint
import java.io.File
import android.graphics.Typeface
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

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

/** Where MockOpen's own font files are: Roboto in four styles, copied out of the app on start. */
object FontFiles {
    @Volatile var dir: File? = null; private set

    fun init(ctx: android.content.Context) {
        if (dir != null) return
        val d = File(ctx.filesDir, "fonts").apply { mkdirs() }
        runCatching {
            for (name in ctx.assets.list("fonts").orEmpty()) {
                val out = File(d, name)
                val len = ctx.assets.openFd("fonts/$name").use { it.length }
                if (out.length() != len) ctx.assets.open("fonts/$name").use { i -> out.outputStream().use { i.copyTo(it) } }
            }
        }.onFailure {
            // Assets are compressed when openFd can't be used: copy them every time instead.
            for (name in ctx.assets.list("fonts").orEmpty())
                ctx.assets.open("fonts/$name").use { i -> File(d, name).outputStream().use { i.copyTo(it) } }
        }
        dir = d
    }
}

/**
 * The file and look for one style of a [TextFont]: when the phone has no bold or italic file for it, the
 * regular letters are thickened ([fakeBold]) or leaned ([fakeItalic]) instead, on screen and in the PDF.
 */
class FontStyle(val file: File?, val typeface: Typeface, val fakeBold: Boolean, val fakeItalic: Boolean)

/**
 * A font for text added to a page. The screen and the PDF both load the same file, so lines break and line
 * up the same in both. Sans is MockOpen's own Roboto; Serif and Mono are the phone's fonts.
 */
enum class TextFont(val label: String, private val family: String) {
    Sans("Sans", "sans-serif"),
    Serif("Serif", "serif"),
    Mono("Mono", "monospace");

    /** The file for exactly this style, or null if there is none. */
    private fun exact(bold: Boolean, italic: Boolean): File? {
        val style = when { bold && italic -> "BoldItalic"; bold -> "Bold"; italic -> "Italic"; else -> "Regular" }
        val names = when (this) {
            Sans -> listOfNotNull(FontFiles.dir?.let { File(it, "mo-sans-${style.lowercase()}.ttf") }) +
                if (style == "Regular") listOf(File("/system/fonts/Roboto-Regular.ttf"), File("/system/fonts/DroidSans.ttf"))
                else if (style == "Bold") listOf(File("/system/fonts/DroidSans-Bold.ttf")) else emptyList()
            Serif -> listOf(File("/system/fonts/NotoSerif-$style.ttf"), File("/system/fonts/DroidSerif-$style.ttf"))
            Mono -> if (style == "Regular") listOf(File("/system/fonts/DroidSansMono.ttf"), File("/system/fonts/CutiveMono.ttf")) else emptyList()
        }
        return names.firstOrNull { it.exists() }
    }

    private val styles = HashMap<Int, FontStyle>()

    fun style(bold: Boolean, italic: Boolean): FontStyle = synchronized(styles) {
        styles.getOrPut((if (bold) 1 else 0) + (if (italic) 2 else 0)) {
            val (file, fb, fi) = exact(bold, italic)?.let { Triple(it, false, false) }
                ?: (if (bold && italic) exact(true, false)?.let { Triple(it, false, true) } ?: exact(false, true)?.let { Triple(it, true, false) } else null)
                ?: Triple(exact(false, false), bold, italic)
            val tf = file?.let { runCatching { Typeface.createFromFile(it) }.getOrNull() } ?: Typeface.create(family, Typeface.NORMAL)
            FontStyle(file, tf, fb, fi)
        }
    }

    val typeface: Typeface get() = style(false, false).typeface
}

enum class TextAlign { Left, Center, Right }

/** Text layout shared by the screen and the PDF writer so both put glyphs in the same place. */
object TextMeasure {
    const val BASELINE = 0.93f
    const val LINE = 1.2f
    /** How far italic text leans: x moves this much per unit of height. */
    const val SLANT = 0.2f
    val typeface: Typeface get() = TextFont.Sans.typeface
    private val paints = HashMap<FontStyle, Paint>()

    @Synchronized
    fun width(s: String, size: Float, font: TextFont = TextFont.Sans, bold: Boolean = false, italic: Boolean = false): Float {
        val st = font.style(bold, italic)
        val p = paints.getOrPut(st) { Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = st.typeface; isFakeBoldText = st.fakeBold; textSize = 100f } }
        return p.measureText(s) * size / 100f
    }
}

/**
 * The annotations of a source page a mark was read from: their places in the page's /Annots array (the
 * annotation itself, and its popup, replies and attached voice clips). Saving keeps those annotations in the
 * file as they were while the mark is unchanged, and takes them out once it is edited or deleted.
 */
data class Origin(val indices: List<Int>)

sealed interface Annot {
    val id: Long
    val color: Int
    val origin: Origin?
    fun bounds(pw: Float, ph: Float): NRect
    fun offset(dx: Float, dy: Float): Annot
    /** The same mark with every point moved by [f]; sizes in points stay. Used when a page is cropped. */
    fun mapPts(f: (Pt) -> Pt): Annot
}

private fun NRect.mapPts(f: (Pt) -> Pt) = NRect.of(f(Pt(l, t)), f(Pt(r, b)))

data class Ink(
    override val id: Long,
    val strokes: List<List<Pt>>,
    override val color: Int,
    val width: Float,
    val highlighter: Boolean = false,
    /** The strokes are closed outlines to fill (even-odd), not lines: a typed signature's letters. */
    val fill: Boolean = false,
    /** 1 is solid; less lets the page show through. The highlighter has its own fixed see-through look. */
    val alpha: Float = 1f,
    /** Where the mark was read from in the file, null for a mark made in MockOpen. */
    override val origin: Origin? = null,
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

    override fun mapPts(f: (Pt) -> Pt) = copy(strokes = strokes.map { s -> s.map(f) })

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
    val font: TextFont = TextFont.Sans,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val align: TextAlign = TextAlign.Left,
    /** Where the mark was read from in the file, null for a mark made in MockOpen. */
    override val origin: Origin? = null,
) : Annot {
    val lines: List<String> get() = text.split('\n')

    /** The widest line, in points: the box the lines are aligned in. */
    val width: Float get() = lines.maxOf { TextMeasure.width(it, size, font, bold, italic) }.coerceAtLeast(size)
    val style: FontStyle get() = font.style(bold, italic)

    /** How far line [i] starts from the box's left edge, in points along the text. */
    fun lineStart(i: Int): Float {
        val free = width - TextMeasure.width(lines[i], size, font, bold, italic)
        return when (align) { TextAlign.Left -> 0f; TextAlign.Center -> free / 2; TextAlign.Right -> free }
    }

    /** Turns an offset in points (x right, y down) so it runs along the text, which stays upright. */
    fun turn(x: Float, y: Float): Pair<Float, Float> =
        PageFrame.upright(x.toDouble(), y.toDouble(), rot).let { it.x.toFloat() to it.y.toFloat() }

    override fun bounds(pw: Float, ph: Float): NRect {
        val w = width + if (italic) size * TextMeasure.SLANT * 0.6f else 0f
        val h = size * (TextMeasure.LINE * (lines.size - 1) + 1.2f)
        val (ax, ay) = turn(w, h)
        return NRect.of(at, Pt(at.x + ax / pw, at.y + ay / ph))
    }

    override fun offset(dx: Float, dy: Float) = copy(at = Pt(at.x + dx, at.y + dy))
    override fun mapPts(f: (Pt) -> Pt) = copy(at = f(at))
}

data class Box(
    override val id: Long,
    val rect: NRect,
    override val color: Int,
    val width: Float,
    val filled: Boolean,
    val alpha: Float = 1f,
    /** Where the mark was read from in the file, null for a mark made in MockOpen. */
    override val origin: Origin? = null,
) : Annot {
    override fun bounds(pw: Float, ph: Float) = rect
    override fun offset(dx: Float, dy: Float) =
        copy(rect = NRect(rect.l + dx, rect.t + dy, rect.r + dx, rect.b + dy))
    override fun mapPts(f: (Pt) -> Pt) = copy(rect = rect.mapPts(f))
}

/** How a [TextMark] marks its text. */
enum class MarkupKind(val label: String) { Highlight("Highlight"), Underline("Underline"), Strike("Strike out") }

/** Words of the PDF's own text marked by dragging across them: one rectangle per line. */
data class TextMark(
    override val id: Long,
    val kind: MarkupKind,
    val rects: List<NRect>,
    override val color: Int,
    /** Where the mark was read from in the file, null for a mark made in MockOpen. */
    override val origin: Origin? = null,
) : Annot {
    override fun bounds(pw: Float, ph: Float): NRect = rects.reduce { a, b -> a.union(b) }
    override fun offset(dx: Float, dy: Float) = copy(rects = rects.map { NRect(it.l + dx, it.t + dy, it.r + dx, it.b + dy) })
    override fun mapPts(f: (Pt) -> Pt) = copy(rects = rects.map { it.mapPts(f) })

    /**
     * Where an underline or strike-out line runs across [r] (in mark space, down from the top) and how thick it
     * is in points. A text box reaches a little below the baseline, so the underline sits just above its bottom.
     */
    fun lineAt(r: NRect, ph: Float): Pair<Float, Float> {
        val h = r.b - r.t
        val y = if (kind == MarkupKind.Underline) r.b - h * 0.1f else r.t + h * 0.55f
        return y to (h * ph * 0.07f).coerceIn(0.6f, 2.5f)
    }
}

/** What a [Shape] is. The first five are drawn shapes; the rest are quick marks for filling in paper forms. */
enum class ShapeKind(val label: String) {
    Line("Line"), Arrow("Arrow"), Oval("Oval"), Cloud("Cloud"), Polygon("Polygon"),
    Tick("Tick"), Cross("Cross"), Dot("Dot"), RoundBox("Box");

    /** Placed with one tap at a set size, rather than dragged. */
    val byTap: Boolean get() = this == Tick || this == Cross || this == Dot

    /** Two points that are the ends of a line, rather than corners of a box. */
    val isLine: Boolean get() = this == Line || this == Arrow

    companion object {
        val SHAPES = listOf(Line, Arrow, Oval, Cloud, Polygon)
        val MARKS = listOf(Tick, Cross, Dot, RoundBox)
    }
}

/**
 * A line, arrow, oval, cloud, polygon or form mark. [pts] are a line's two ends, a box's two corners, or a
 * polygon's corners. [rot] is the page's MockOpen rotation when it was placed, so a tick stays upright.
 */
data class Shape(
    override val id: Long,
    val kind: ShapeKind,
    val pts: List<Pt>,
    override val color: Int,
    val width: Float,
    val alpha: Float = 1f,
    val rot: Int = 0,
    /** Where the mark was read from in the file, null for a mark made in MockOpen. */
    override val origin: Origin? = null,
) : Annot {
    override fun bounds(pw: Float, ph: Float): NRect {
        val extra = width / 2 + when (kind) {
            ShapeKind.Arrow -> ShapeGeometry.headLength(width)
            ShapeKind.Cloud -> ShapeGeometry.bumpRadius(this, pw, ph)
            else -> 0f
        }
        var r = NRect(pts.minOf { it.x }, pts.minOf { it.y }, pts.maxOf { it.x }, pts.maxOf { it.y })
        r = NRect(r.l - extra / pw, r.t - extra / ph, r.r + extra / pw, r.b + extra / ph)
        return r
    }

    override fun offset(dx: Float, dy: Float) = copy(pts = pts.map { Pt(it.x + dx, it.y + dy) })
    override fun mapPts(f: (Pt) -> Pt) = copy(pts = pts.map(f))
}

/** One answer in a comment's thread. [audio] is a voice clip in the document's working folder. */
data class Reply(
    val id: Long,
    val author: String,
    val text: String,
    val time: Long,
    val audio: String? = null,
    val audioMs: Int = 0,
)

/**
 * A sticky-note comment: an icon on the page at [at] (its top-left corner), with a thread of [replies]. It is
 * saved as a real PDF comment, not drawn into the page, so other PDF apps list it and can answer it.
 */
data class Comment(
    override val id: Long,
    val at: Pt,
    override val color: Int,
    val author: String,
    val text: String,
    val time: Long,
    val replies: List<Reply> = emptyList(),
    val audio: String? = null,
    val audioMs: Int = 0,
    /** Where the mark was read from in the file, null for a mark made in MockOpen. */
    override val origin: Origin? = null,
) : Annot {
    override fun bounds(pw: Float, ph: Float) = NRect(at.x, at.y, at.x + ICON / pw, at.y + ICON / ph)
    override fun offset(dx: Float, dy: Float) = copy(at = Pt(at.x + dx, at.y + dy))
    override fun mapPts(f: (Pt) -> Pt) = copy(at = f(at))

    /** Everything said in the thread, for counting and listing. */
    val count: Int get() = 1 + replies.size

    companion object {
        /** The icon's size on the page, in points. */
        const val ICON = 20f
    }
}

/**
 * An annotation from another app that MockOpen has no mark for (a stamp, say). It is shown as a picture of
 * its own appearance, made when the file was read, and kept in the file as it is unless deleted or moved.
 */
data class Foreign(
    override val id: Long,
    val rect: NRect,
    val picture: android.graphics.Bitmap,
    val kind: String,
    override val origin: Origin? = null,
) : Annot {
    override val color: Int get() = 0xFF000000.toInt()
    override fun bounds(pw: Float, ph: Float) = rect
    override fun offset(dx: Float, dy: Float) = copy(rect = NRect(rect.l + dx, rect.t + dy, rect.r + dx, rect.b + dy))
    override fun mapPts(f: (Pt) -> Pt) = copy(rect = rect.mapPts(f))
}

/** One piece of a drawn shape, in mark space: a line through [pts], closed or open, stroked or filled. */
data class Poly(val pts: List<Pt>, val closed: Boolean, val fill: Boolean)

/**
 * A [Shape] as lines and filled outlines, shared by the screen and the PDF writer so both draw the same thing.
 * Worked out in points, so circles stay round on any page.
 */
object ShapeGeometry {
    fun headLength(width: Float) = maxOf(7f, width * 4.5f)

    fun bumpRadius(s: Shape, pw: Float, ph: Float): Float {
        val w = abs(s.pts[1].x - s.pts[0].x) * pw
        val h = abs(s.pts[1].y - s.pts[0].y) * ph
        return (minOf(w, h) / 7f).coerceIn(3f, 12f)
    }

    fun polys(s: Shape, pw: Float, ph: Float): List<Poly> {
        fun n(x: Float, y: Float) = Pt(x / pw, y / ph)
        val p = s.pts.map { Pt(it.x * pw, it.y * ph) }
        if (p.isEmpty()) return emptyList()
        if (s.kind == ShapeKind.Polygon) return listOf(Poly(s.pts, closed = true, fill = false))
        if (p.size < 2) return emptyList()
        val a = p[0]; val b = p[1]
        val l = minOf(a.x, b.x); val t = minOf(a.y, b.y); val r = maxOf(a.x, b.x); val bt = maxOf(a.y, b.y)
        val cx = (l + r) / 2; val cy = (t + bt) / 2; val w = r - l; val h = bt - t
        // A point at (u, v) of the box, 0..1 each way, turned so the mark reads upright on a rotated page.
        fun inBox(u: Float, v: Float): Pt {
            val d = PageFrame.upright(((u - 0.5f) * w).toDouble(), ((v - 0.5f) * h).toDouble(), s.rot)
            return n(cx + d.x.toFloat(), cy + d.y.toFloat())
        }
        fun ellipse(rx: Float, ry: Float, steps: Int = 72) = (0 until steps).map { i ->
            val ang = 2 * PI * i / steps
            n(cx + rx * cos(ang).toFloat(), cy + ry * sin(ang).toFloat())
        }
        return when (s.kind) {
            ShapeKind.Line -> listOf(Poly(listOf(n(a.x, a.y), n(b.x, b.y)), false, false))
            ShapeKind.Arrow -> {
                val len = hypot(b.x - a.x, b.y - a.y)
                if (len < 0.01f) return emptyList()
                val ux = (b.x - a.x) / len; val uy = (b.y - a.y) / len
                val hl = minOf(headLength(s.width), len * 0.6f)
                val hw = hl * 0.45f
                val base = Pt(b.x - ux * hl, b.y - uy * hl)
                // The shaft stops inside the head, so a see-through arrow doesn't show a darker overlap.
                val end = Pt(b.x - ux * hl * 0.7f, b.y - uy * hl * 0.7f)
                listOf(
                    Poly(listOf(n(a.x, a.y), n(end.x, end.y)), false, false),
                    Poly(listOf(n(b.x, b.y), n(base.x - uy * hw, base.y + ux * hw), n(base.x + uy * hw, base.y - ux * hw)), true, true),
                )
            }
            ShapeKind.Oval -> listOf(Poly(ellipse(w / 2, h / 2), true, false))
            ShapeKind.Cloud -> listOf(Poly(cloud(s, cx, cy, w, h, pw, ph), true, false))
            ShapeKind.Tick -> listOf(Poly(listOf(inBox(0.12f, 0.55f), inBox(0.4f, 0.82f), inBox(0.9f, 0.18f)), false, false))
            ShapeKind.Cross -> listOf(
                Poly(listOf(inBox(0.18f, 0.18f), inBox(0.82f, 0.82f)), false, false),
                Poly(listOf(inBox(0.82f, 0.18f), inBox(0.18f, 0.82f)), false, false),
            )
            ShapeKind.Dot -> listOf(Poly(ellipse(w * 0.3f, h * 0.3f, 32), true, true))
            ShapeKind.RoundBox -> {
                val rad = minOf(minOf(w, h) * 0.25f, 10f)
                val out = ArrayList<Pt>()
                fun corner(ccx: Float, ccy: Float, from: Double) {
                    for (i in 0..8) { val ang = from + PI / 2 * i / 8; out += n(ccx + rad * cos(ang).toFloat(), ccy + rad * sin(ang).toFloat()) }
                }
                corner(r - rad, t + rad, -PI / 2); corner(r - rad, bt - rad, 0.0); corner(l + rad, bt - rad, PI / 2); corner(l + rad, t + rad, PI)
                listOf(Poly(out, true, false))
            }
            ShapeKind.Polygon -> emptyList()
        }
    }

    /** Half-circle bumps standing on an ellipse inside the box, like a speech cloud. */
    private fun cloud(s: Shape, cx: Float, cy: Float, w: Float, h: Float, pw: Float, ph: Float): List<Pt> {
        val br = bumpRadius(s, pw, ph)
        val rx = (w / 2 - br * 0.6f).coerceAtLeast(br); val ry = (h / 2 - br * 0.6f).coerceAtLeast(br)
        val perimeter = (PI * (3 * (rx + ry) - sqrt((3 * rx + ry) * (rx + 3 * ry).toDouble()))).toFloat()
        val count = (perimeter / (br * 1.8f)).toInt().coerceIn(6, 60)
        val base = (0 until count).map { i -> val ang = 2 * PI * i / count; Pt(cx + rx * cos(ang).toFloat(), cy + ry * sin(ang).toFloat()) }
        val out = ArrayList<Pt>()
        for (i in 0 until count) {
            val p0 = base[i]; val p1 = base[(i + 1) % count]
            val mx = (p0.x + p1.x) / 2; val my = (p0.y + p1.y) / 2
            val rad = hypot(p1.x - p0.x, p1.y - p0.y) / 2
            val a0 = atan2((p0.y - my).toDouble(), (p0.x - mx).toDouble())
            // Go round the side facing away from the middle.
            val outward = atan2((my - cy).toDouble(), (mx - cx).toDouble())
            val viaPlus = cos(a0 + PI / 2 - outward) > 0
            val sweep = if (viaPlus) PI else -PI
            for (k in 0..10) {
                val ang = a0 + sweep * k / 10
                out += Pt((mx + rad * cos(ang).toFloat()) / pw, (my + rad * sin(ang).toFloat()) / ph)
            }
        }
        return out
    }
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

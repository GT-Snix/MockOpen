package app.folio

import kotlin.math.hypot

// THE RULE: this file is the only place in MockOpen that does rotation maths.
//
// Three spaces (see GLOSSARY.md):
//   Mark space      The page as displayed with its built-in rotation and without its applied rotation.
//                   Marks are stored here as fractions of the page (0..1, origin top left, y down);
//                   sizes (line widths, font sizes) are in points.
//   Screen space    The page as shown on the phone, with both rotations, in pixels, origin top left.
//   PDF user space  The page as the file describes it: unrotated, in points, y up, measured from the
//                   corner of its visible area (the CropBox clipped to the MediaBox).
//
// Only this file converts between them. No other file adds, normalises or applies rotations, or swaps
// width and height because of one. Plain Kotlin: no Android or pdfbox types (a test enforces it).

/** A point or a size in one of the spaces above. */
data class XY(val x: Double, val y: Double)

/**
 * One page's geometry. [width] and [height] are its size in mark space, in points. The viewer passes
 * PdfRenderer's whole-point size; code that has pdfbox open passes the exact CropBox size (see
 * [forUserBox]). Conversions into PDF user space must use a frame built from the exact size.
 * Rotations are in degrees, clockwise, multiples of 90; any such value is accepted and normalised.
 */
class PageFrame(val width: Double, val height: Double, builtIn: Int = 0, applied: Int = 0) {
    val builtIn: Int = normalize(builtIn)
    val applied: Int = normalize(applied)

    /** The page's size in points as the user sees it, with the applied rotation. */
    val shownWidth: Double get() = if (quarter(applied)) height else width
    val shownHeight: Double get() = if (quarter(applied)) width else height

    /** Screen height of the page when it is [screenWidth] pixels wide on screen. */
    fun screenHeight(screenWidth: Double): Double = screenWidth * shownHeight / shownWidth

    /** Pixels per point at [screenWidth]: multiply a mark's size in points by this to draw it. */
    fun pixelsPerPoint(screenWidth: Double): Double = screenWidth / shownWidth

    /** Screen pixel ([x], [y]) on a page [screenWidth] pixels wide, to a mark-space fraction. */
    fun screenToMark(x: Double, y: Double, screenWidth: Double): XY {
        val sh = screenHeight(screenWidth)
        val mw = width * pixelsPerPoint(screenWidth)
        val mh = height * pixelsPerPoint(screenWidth)
        // about the centre, turn back by the applied rotation
        val (rx, ry) = turn(x - screenWidth / 2, y - sh / 2, -applied)
        return XY((rx + mw / 2) / mw, (ry + mh / 2) / mh)
    }

    /** Mark-space fraction to a screen pixel on a page [screenWidth] pixels wide. */
    fun markToScreen(u: Double, v: Double, screenWidth: Double): XY {
        val sh = screenHeight(screenWidth)
        val mw = width * pixelsPerPoint(screenWidth)
        val mh = height * pixelsPerPoint(screenWidth)
        val (x, y) = turn(u * mw - mw / 2, v * mh - mh / 2, applied)
        return XY(x + screenWidth / 2, y + sh / 2)
    }

    /** The PDF user-space box's size (unrotated), in points. */
    private val boxWidth: Double get() = if (quarter(builtIn)) height else width
    private val boxHeight: Double get() = if (quarter(builtIn)) width else height

    /**
     * Mark-space fraction to PDF user space. [origin] is the lower-left corner of the page's visible
     * area (the CropBox clipped to the MediaBox), which need not be (0, 0). Ignores the applied rotation.
     */
    fun markToUser(u: Double, v: Double, origin: XY = XY(0.0, 0.0)): XY {
        val w = boxWidth; val h = boxHeight
        return when (builtIn) {
            90 -> XY(origin.x + v * w, origin.y + u * h)
            180 -> XY(origin.x + (1 - u) * w, origin.y + v * h)
            270 -> XY(origin.x + (1 - v) * w, origin.y + (1 - u) * h)
            else -> XY(origin.x + u * w, origin.y + (1 - v) * h)
        }
    }

    /** PDF user space to a mark-space fraction; the inverse of [markToUser]. */
    fun userToMark(x: Double, y: Double, origin: XY = XY(0.0, 0.0)): XY {
        val a = (x - origin.x) / boxWidth
        val b = (y - origin.y) / boxHeight
        return when (builtIn) {
            90 -> XY(b, a)
            180 -> XY(1 - a, b)
            270 -> XY(1 - b, 1 - a)
            else -> XY(a, 1 - b)
        }
    }

    /**
     * A run of glyphs, from PDF user space to the mark-space rectangle that holds it. The baseline runs
     * from [start] to [end]; [up] points from the baseline towards the tops of the glyphs (any length).
     * The box reaches [ascent] points above the baseline and [descent] below it. Works whatever way the
     * text runs on the page. Returns the top-left and bottom-right corners as fractions.
     */
    fun userTextBoxToMark(start: XY, end: XY, up: XY, ascent: Double, descent: Double, origin: XY = XY(0.0, 0.0)): Pair<XY, XY> {
        val len = hypot(up.x, up.y)
        val ux = if (len > 0) up.x / len else 0.0
        val uy = if (len > 0) up.y / len else 1.0
        val corners = listOf(start, end).flatMap { p ->
            listOf(XY(p.x + ux * ascent, p.y + uy * ascent), XY(p.x - ux * descent, p.y - uy * descent))
        }.map { userToMark(it.x, it.y, origin) }
        return XY(corners.minOf { it.x }, corners.minOf { it.y }) to XY(corners.maxOf { it.x }, corners.maxOf { it.y })
    }

    /** Angle (degrees, counter-clockwise as PDF text matrices use) for a text mark placed at applied rotation [noteRot]. */
    fun userTextAngle(noteRot: Int): Int = normalize(builtIn + noteRot)

    /** This frame with [delta] degrees more applied rotation. */
    fun turnedBy(delta: Int) = PageFrame(width, height, builtIn, applied + delta)

    companion object {
        /** Any multiple of 90 (including -90 or 450) to 0, 90, 180 or 270. */
        fun normalize(deg: Int): Int = ((deg % 360) + 360) % 360

        /** Rotation [a] followed by rotation [b], normalised: a page's applied rotation after another turn,
         *  or the rotation to save (built-in followed by applied). */
        fun combine(a: Int, b: Int): Int = normalize(a + b)

        /** True for 90 and 270 after normalising: width and height trade places. */
        fun quarter(deg: Int): Boolean = normalize(deg) % 180 != 0

        /**
         * A frame from a PDF user-space box ([boxWidth] x [boxHeight], unrotated, exact) and the page's
         * built-in rotation: mark space is that box turned by the built-in rotation.
         */
        fun forUserBox(boxWidth: Double, boxHeight: Double, builtIn: Int, applied: Int = 0): PageFrame =
            if (quarter(builtIn)) PageFrame(boxHeight, boxWidth, builtIn, applied)
            else PageFrame(boxWidth, boxHeight, builtIn, applied)

        /**
         * Keeps text upright: turns an offset ([x] right, [y] down, in points) by -[rot], where [rot] is
         * the applied rotation the page had when the text was placed (TextNote.rot).
         */
        fun upright(x: Double, y: Double, rot: Int): XY = turn(x, y, -rot).let { XY(it.first, it.second) }

        /** Turns (x, y) clockwise by [deg] on screen (y down). */
        private fun turn(x: Double, y: Double, deg: Int): Pair<Double, Double> = when (normalize(deg)) {
            90 -> -y to x
            180 -> -x to -y
            270 -> y to -x
            else -> x to y
        }
    }
}

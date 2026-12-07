package app.folio

import kotlin.math.hypot

/**
 * Spike G: the rules of the "drag the corners" mode. Corners are 8 floats (TL, TR, BR, BL as x, y) in photo
 * pixels. There are 8 handles: 0..3 are the corners, 4..7 the midpoints of the sides TL-TR, TR-BR, BR-BL
 * and BL-TL; a midpoint handle moves its whole side. Corners stay inside the photo, and a drag that would
 * make the outline cross over itself (not convex) is refused. Plain Kotlin, unit-tested.
 */
object CornerDrag {
    /** Where the 8 handles are: 16 floats. */
    fun handles(c: FloatArray) = FloatArray(16) { i ->
        val h = i / 2; val axis = i % 2
        if (h < 4) c[2 * h + axis] else c[2 * (h - 4) + axis] / 2 + c[2 * ((h - 3) % 4) + axis] / 2
    }

    /** The handle nearest to ([x], [y]) within [radius], or -1. */
    fun nearest(c: FloatArray, x: Float, y: Float, radius: Float): Int {
        val hs = handles(c)
        var best = -1; var bd = radius
        for (h in 0 until 8) {
            val d = hypot(hs[2 * h] - x, hs[2 * h + 1] - y)
            if (d <= bd) { bd = d; best = h }
        }
        return best
    }

    /** [c] with [handle] moved by ([dx], [dy]), kept inside a [w] x [h] photo; [c] itself if the result isn't convex. */
    fun drag(c: FloatArray, handle: Int, dx: Float, dy: Float, w: Int, h: Int): FloatArray {
        val out = c.copyOf()
        val moved = if (handle < 4) listOf(handle) else listOf(handle - 4, (handle - 3) % 4)
        for (k in moved) {
            out[2 * k] = (out[2 * k] + dx).coerceIn(0f, w.toFloat())
            out[2 * k + 1] = (out[2 * k + 1] + dy).coerceIn(0f, h.toFloat())
        }
        return if (convex(out)) out else c
    }

    /** Start corners when nothing was found: the photo inset by 10% on each side. */
    fun default(w: Int, h: Int): FloatArray {
        val x0 = w * 0.1f; val y0 = h * 0.1f; val x1 = w * 0.9f; val y1 = h * 0.9f
        return floatArrayOf(x0, y0, x1, y0, x1, y1, x0, y1)
    }

    /** True if the four corners, in order, make a convex shape with some area. */
    fun convex(c: FloatArray): Boolean {
        var sign = 0
        for (i in 0 until 4) {
            val ax = c[2 * ((i + 1) % 4)] - c[2 * i]; val ay = c[2 * ((i + 1) % 4) + 1] - c[2 * i + 1]
            val bx = c[2 * ((i + 2) % 4)] - c[2 * ((i + 1) % 4)]; val by = c[2 * ((i + 2) % 4) + 1] - c[2 * ((i + 1) % 4) + 1]
            val cross = ax * by - ay * bx
            if (cross == 0f) return false
            val s = if (cross > 0) 1 else -1
            if (sign == 0) sign = s else if (s != sign) return false
        }
        return true
    }
}

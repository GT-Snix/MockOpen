package app.folio

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Spike G: decides when to take the picture. Corners are smoothed over the last [window] frames (the
 * detected outline jitters by a few pixels, and so does a hand-held phone), and the page counts as still
 * when every smoothed corner has moved less than [tolerance] of the frame width since the previous frame.
 * Fires after [frames] still frames in a row. A frame with no page, or a big move, starts the count again.
 * After firing it waits for the page to be lost or to move before it can fire again. Plain Kotlin, unit-tested.
 */
class AutoCapture(private val tolerance: Float = 0.015f, private val frames: Int = 10, private val window: Int = 5) {
    private val recent = ArrayDeque<FloatArray>()
    private var last: FloatArray? = null
    private var still = 0
    private var fired = false

    /** Still frames in a row, at most [frames] (for "Hold still n/10" feedback). */
    val progress: Int get() = min(still, frames)

    /** The smoothed corners (what to draw), or null if there is no page. */
    val corners: FloatArray? get() = last

    /** Feed one frame's corners (or null) and the frame width. True on the frame the picture should be taken. */
    fun update(corners: FloatArray?, frameWidth: Int): Boolean {
        if (corners == null) { recent.clear(); last = null; still = 0; fired = false; return false }
        recent.addLast(corners)
        if (recent.size > window) recent.removeFirst()
        val smooth = FloatArray(8) { i -> recent.sumOf { it[i].toDouble() }.toFloat() / recent.size }
        val prev = last
        last = smooth
        if (prev == null) { still = 0; return false }
        var move = 0f
        for (i in 0 until 8) move = max(move, abs(smooth[i] - prev[i]))
        if (move >= tolerance * frameWidth) { still = 0; fired = false; return false }
        still++
        if (still >= frames && !fired) { fired = true; return true }
        return false
    }

    fun reset() { recent.clear(); last = null; still = 0; fired = false }
}

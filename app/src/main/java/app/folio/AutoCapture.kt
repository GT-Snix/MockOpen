package app.folio

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Spike G: decides when to take the picture. Corners are smoothed over the last [window] frames (the
 * detected outline jitters by a few pixels, and so does a hand-held phone), and the page counts as still
 * when every smoothed corner has moved less than [tolerance] of the frame width since the previous frame.
 * Fires after [frames] still frames in a row.
 *
 * A hand-held phone jolts now and then, and a jolt can blur one frame so the page isn't found. Such a
 * "shaky" frame (a move under [bigMove] times the tolerance, or no page) only pauses the count; it starts
 * again after [graceFrames] shaky frames in a row, or at once on a big move (the phone went to another page).
 * After firing it waits for the page to be lost or to move before it can fire again. Plain Kotlin, unit-tested.
 */
class AutoCapture(
    private val tolerance: Float = 0.015f,
    private val frames: Int = 10,
    private val window: Int = 5,
    private val graceFrames: Int = 2,
    private val bigMove: Float = 4f,
) {
    private val recent = ArrayDeque<FloatArray>()
    private var last: FloatArray? = null
    private var still = 0
    private var shaky = 0
    private var fired = false

    /** Still frames counted, at most [frames] (for "Hold still n/10" feedback). */
    val progress: Int get() = min(still, frames)

    /** The smoothed corners (what to draw), or null if there is no page. */
    val corners: FloatArray? get() = last

    /** Feed one frame's corners (or null) and the frame width. True on the frame the picture should be taken. */
    fun update(corners: FloatArray?, frameWidth: Int): Boolean {
        if (corners == null) {
            if (last != null && ++shaky <= graceFrames) return false  // a blurred frame: hold the count
            reset(); return false
        }
        recent.addLast(corners)
        if (recent.size > window) recent.removeFirst()
        val smooth = FloatArray(8) { i -> recent.sumOf { it[i].toDouble() }.toFloat() / recent.size }
        val prev = last
        last = smooth
        if (prev == null) { still = 0; shaky = 0; return false }
        var move = 0f
        for (i in 0 until 8) move = max(move, abs(smooth[i] - prev[i]))
        if (move >= tolerance * frameWidth) {
            fired = false
            if (move < bigMove * tolerance * frameWidth && ++shaky <= graceFrames) return false  // a jolt: hold
            still = 0; shaky = 0; return false
        }
        shaky = 0
        still++
        if (still >= frames && !fired) { fired = true; return true }
        return false
    }

    fun reset() { recent.clear(); last = null; still = 0; shaky = 0; fired = false }
}

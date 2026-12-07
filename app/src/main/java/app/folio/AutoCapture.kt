package app.folio

import kotlin.math.abs
import kotlin.math.max

/**
 * Spike G: decides when to take the picture. Fires once the page's four corners have each moved less
 * than [tolerance] of the frame width from one frame to the next for [frames] frames in a row. A frame
 * with no page, or one big move, starts the count again. After firing it waits for the page to be lost
 * or to move before it can fire again. Plain Kotlin, unit-tested.
 */
class AutoCapture(private val tolerance: Float = 0.015f, private val frames: Int = 10) {
    private var last: FloatArray? = null
    private var still = 0
    private var fired = false

    /** Frames in a row the page has held still (for "Hold still" feedback). */
    val progress: Int get() = still

    /** Feed one frame's corners (or null) and the frame width. True on the frame the picture should be taken. */
    fun update(corners: FloatArray?, frameWidth: Int): Boolean {
        val prev = last
        last = corners
        if (corners == null) { still = 0; fired = false; return false }
        if (prev == null) { still = 0; return false }
        var move = 0f
        for (i in 0 until 8) move = max(move, abs(corners[i] - prev[i]))
        if (move >= tolerance * frameWidth) { still = 0; fired = false; return false }
        still++
        if (still >= frames && !fired) { fired = true; return true }
        return false
    }

    fun reset() { last = null; still = 0; fired = false }
}

package app.folio

// The viewer's zoom arithmetic, shared by pinch and double-tap. Plain Kotlin so it is unit-tested.

object Zoom {
    const val MIN = 1f
    const val MAX = 5f
    private const val DOUBLE_TAP = 2.5f

    /** Zoom after a pinch that scaled by [factor], kept within [MIN]..[MAX]. */
    fun pinch(current: Float, factor: Float): Float = (current * factor).coerceIn(MIN, MAX)

    /** Zoom after a double-tap: back to fit when zoomed in, otherwise in to 2.5x. */
    fun doubleTap(current: Float): Float = if (current > 1.2f) MIN else DOUBLE_TAP

    /** How to scroll so the content under the focal point stays put: an absolute x, and a y to scroll by. */
    data class Scroll(val x: Int, val yBy: Float)

    /**
     * Going from [current] to [next] zoom with the focal point at ([anchorX], [anchorY]) in the viewport,
     * the horizontal scroll at [scrollX] and the first visible item scrolled by [firstItemOffset].
     */
    fun keepUnder(current: Float, next: Float, anchorX: Float, anchorY: Float, scrollX: Int, firstItemOffset: Int): Scroll {
        val ratio = next / current
        return Scroll(((scrollX + anchorX) * ratio - anchorX).toInt(), (firstItemOffset + anchorY) * (ratio - 1))
    }
}

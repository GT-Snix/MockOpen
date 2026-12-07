package app.folio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoCaptureTest {
    private val w = 480
    private fun quad(dx: Float = 0f) = floatArrayOf(100f + dx, 100f, 380f, 110f, 370f, 520f, 90f, 500f)

    /** Feeds [n] frames; returns the 1-based frame numbers on which it fired. */
    private fun feed(a: AutoCapture, frames: List<FloatArray?>) = frames.mapIndexedNotNull { i, q -> if (a.update(q, w)) i + 1 else null }

    @Test fun firesAfterTenStillFramesFollowingTheFirstSighting() {
        // frame 1 is the first sighting; frames 2..11 are ten still frames
        assertEquals(listOf(11), feed(AutoCapture(), List(15) { quad() }))
    }

    @Test fun smallJitterUnderOnePointFivePercentStillCounts() {
        val j = 0.0149f * w
        assertEquals(listOf(11), feed(AutoCapture(), List(12) { quad(if (it % 2 == 0) 0f else j) }))
    }

    @Test fun aMoveOfOnePointFivePercentStartsTheCountAgain() {
        val frames = List(6) { quad() } + listOf(quad(0.0151f * w)) + List(10) { quad(0.0151f * w) }
        // the move on frame 7 resets; frames 8..17 are the next ten still frames
        assertEquals(listOf(17), feed(AutoCapture(), frames))
    }

    @Test fun losingThePageStartsTheCountAgain() {
        val frames = List(8) { quad() } + listOf(null) + List(11) { quad() }
        assertEquals(listOf(20), feed(AutoCapture(), frames))
    }

    @Test fun firesOnceUntilThePageMovesOrIsLost() {
        val a = AutoCapture()
        assertEquals(listOf(11), feed(a, List(40) { quad() }))
        assertFalse(a.update(null, w))
        assertEquals(listOf(11), feed(a, List(12) { quad() }))
    }

    @Test fun progressCountsStillFrames() {
        val a = AutoCapture()
        repeat(4) { a.update(quad(), w) }
        assertEquals(3, a.progress)
        assertTrue(a.update(quad(), w).not())
    }
}

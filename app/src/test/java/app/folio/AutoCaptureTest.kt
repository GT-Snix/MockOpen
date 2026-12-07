package app.folio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoCaptureTest {
    private val w = 480
    private fun quad(dx: Float = 0f, dy: Float = 0f) = floatArrayOf(100f + dx, 100f + dy, 380f + dx, 110f + dy, 370f + dx, 520f + dy, 90f + dx, 500f + dy)

    /** Feeds the frames; returns the 1-based frame numbers on which it fired. */
    private fun feed(a: AutoCapture, frames: List<FloatArray?>) = frames.mapIndexedNotNull { i, q -> if (a.update(q, w)) i + 1 else null }

    @Test fun firesAfterTenStillFramesFollowingTheFirstSighting() {
        // frame 1 is the first sighting; frames 2..11 are ten still frames
        assertEquals(listOf(11), feed(AutoCapture(), List(15) { quad() }))
    }

    @Test fun handShakeOfTwoPercentEveryFrameStillCounts() {
        // raw corners jump 2% of the width back and forth every frame: frame to frame that is over the 1.5%
        // tolerance, but the smoothed corners barely move, so the count runs (it never did before smoothing)
        val j = 0.02f * w
        assertEquals(listOf(11), feed(AutoCapture(), List(14) { quad(if (it % 2 == 0) 0f else j, if (it % 3 == 0) j else 0f) }))
    }

    @Test fun aBigMoveStartsTheCountAgain() {
        val frames = List(6) { quad() } + List(20) { quad(0.15f * w) }
        // the jump on frame 7 moves the smoothed corners 3% a frame on frames 7..11 (each resets the count);
        // they settle from frame 12, so frames 12..21 are the ten still frames
        assertEquals(listOf(21), feed(AutoCapture(), frames))
    }

    @Test fun aSteadyPanIsNotStill() {
        // the phone sweeps across the page at 2% of the width per frame: never fires
        assertEquals(emptyList<Int>(), feed(AutoCapture(), List(30) { quad(it * 0.02f * w) }))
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

    @Test fun progressStopsAtTenWhileThePictureIsTaken() {
        val a = AutoCapture()
        repeat(4) { a.update(quad(), w) }
        assertEquals(3, a.progress)
        repeat(20) { a.update(quad(), w) }
        assertEquals(10, a.progress)  // not "23/10"
    }

    @Test fun smoothedCornersAreTheAverageOfTheLastFive() {
        val a = AutoCapture()
        listOf(0f, 10f, 20f, 30f, 40f, 50f).forEach { a.update(quad(it), w) }
        assertEquals(100f + 30f, a.corners!![0], 1e-3f)  // mean of 10..50
    }
}

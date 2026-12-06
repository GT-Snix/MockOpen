package app.folio

import app.folio.RecentCopies.Copy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentCopiesTest {

    // ---------------------------------------------------------------- copy or not

    /** A stand-in for takePersistableUriPermission that answers [result] and counts its calls. */
    private class FakePermission(private val result: Boolean) {
        var calls = 0
        fun keep(): Boolean { calls++; return result }
    }

    @Test fun pickerFileWhosePermissionCannotBeKeptIsCopied() {
        val p = FakePermission(false)
        assertTrue(RecentCopies.needsCopy(OpenFrom.Picker, p::keep))
        assertEquals(1, p.calls)
    }

    @Test fun pickerFileWhosePermissionIsKeptIsNotCopied() {
        val p = FakePermission(true)
        assertFalse(RecentCopies.needsCopy(OpenFrom.Picker, p::keep))
        assertEquals(1, p.calls)
    }

    @Test fun fileFromAnotherAppIsAlwaysCopiedWithoutAskingForPermission() {
        val p = FakePermission(true)
        assertTrue(RecentCopies.needsCopy(OpenFrom.OtherApp, p::keep))
        assertEquals(0, p.calls)
    }

    @Test fun recentEntryIsNeverCopiedAgain() {
        val p = FakePermission(false)
        assertFalse(RecentCopies.needsCopy(OpenFrom.Recent, p::keep))
        assertEquals(0, p.calls)
    }

    // ---------------------------------------------------------------- eviction

    private fun copies(n: Int, bytes: Long = 1_000) = (1..n).map { Copy("/c/$it.pdf", time = it.toLong(), bytes = bytes) }

    @Test fun underBothLimitsNothingIsEvicted() {
        assertEquals(emptySet<String>(), RecentCopies.toEvict(copies(20), openPath = null))
    }

    @Test fun overTheCountTheOldestGo() {
        assertEquals(setOf("/c/1.pdf", "/c/2.pdf"), RecentCopies.toEvict(copies(22), openPath = null))
    }

    @Test fun overTheSizeTheOldestGoUntilUnderIt() {
        val mb = 1L shl 20
        // 13 files of 42 MB = 546 MB; dropping the oldest leaves 504 MB, the next 462 MB
        assertEquals(setOf("/c/1.pdf", "/c/2.pdf"), RecentCopies.toEvict(copies(13, 42 * mb), openPath = null))
    }

    @Test fun theOpenFileIsNeverEvictedEvenWhenOldest() {
        val out = RecentCopies.toEvict(copies(22), openPath = "/c/1.pdf")
        assertFalse("/c/1.pdf" in out)
        assertEquals(setOf("/c/2.pdf", "/c/3.pdf"), out)
    }

    @Test fun theOpenFileIsKeptEvenIfThatLeavesTheSizeLimitExceeded() {
        val big = listOf(Copy("/c/open.pdf", time = 1, bytes = 600L shl 20), Copy("/c/other.pdf", time = 2, bytes = 1_000))
        assertEquals(setOf("/c/other.pdf"), RecentCopies.toEvict(big, openPath = "/c/open.pdf"))
    }

    @Test fun orderFollowsLastOpenedTimeNotListOrder() {
        val list = listOf(Copy("/c/new.pdf", 30, 1), Copy("/c/old.pdf", 10, 1), Copy("/c/mid.pdf", 20, 1))
        assertEquals(setOf("/c/old.pdf"), RecentCopies.toEvict(list, openPath = null, maxCount = 2))
    }
}

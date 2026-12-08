package app.folio

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class SafeSaveTest {
    private val original = "%PDF-1.7 the original, eight pages".toByteArray()
    private val saved = "%PDF-1.7 the saved file, with the new marks on page three".toByteArray()

    /** The file behind a content URI. [failAfter] bytes into a write, the write throws (a full disk, a lost grant). */
    private class FakeFile(var bytes: ByteArray, private val failAfter: Int? = null, private val shortBy: Int = 0) {
        var backup: ByteArray? = null
        val log = ArrayList<String>()

        suspend fun backup() { log += "backup"; backup = bytes.copyOf() }

        suspend fun write(from: ByteArray) {
            log += "write"
            bytes = ByteArray(0) // "wt": the original is truncated first
            val n = failAfter ?: from.size
            bytes = from.copyOf(minOf(n, from.size))
            if (failAfter != null) throw IOException("No space left on device")
        }

        suspend fun readBack(): Long { log += "read back"; return bytes.size.toLong() - shortBy }

        suspend fun restore() { log += "restore"; bytes = backup!!.copyOf() }

        fun save(new: ByteArray, tempBytes: Long = new.size.toLong()) = runBlocking {
            SafeSave.replace(tempBytes, ::backup, { write(new) }, ::readBack, ::restore)
        }
    }

    @Test fun aCompleteWriteReplacesTheOriginal() {
        val f = FakeFile(original)
        assertTrue(f.save(saved))
        assertArrayEquals(saved, f.bytes)
        assertEquals(listOf("backup", "write", "read back"), f.log)
    }

    @Test fun aWriteThatFailsHalfwayLeavesTheOriginalUntouchedAndAsksForSaveAs() {
        val f = FakeFile(original, failAfter = saved.size / 2)
        assertFalse(f.save(saved))
        assertArrayEquals(original, f.bytes)
        assertEquals(listOf("backup", "write", "restore"), f.log)
    }

    @Test fun aWriteThatReadsBackShortIsUndone() {
        val f = FakeFile(original, shortBy = 1)
        assertFalse(f.save(saved))
        assertArrayEquals(original, f.bytes)
        assertEquals(listOf("backup", "write", "read back", "restore"), f.log)
    }

    @Test fun anEmptySavedFileNeverTouchesTheOriginal() {
        val f = FakeFile(original)
        assertFalse(f.save(saved, tempBytes = 0))
        assertArrayEquals(original, f.bytes)
        assertTrue(f.log.isEmpty())
    }

    @Test fun ifTheOriginalCannotBeBackedUpItIsNotWritten() = runBlocking {
        val f = FakeFile(original)
        val ok = SafeSave.replace(saved.size.toLong(), { throw IOException("no room for a backup") }, { f.write(saved) }, f::readBack, f::restore)
        assertFalse(ok)
        assertArrayEquals(original, f.bytes)
        assertTrue(f.log.isEmpty())
    }
}

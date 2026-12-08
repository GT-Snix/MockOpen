package app.folio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    // ---------------------------------------------------------------- one copy per file

    private val wa = "content://com.whatsapp.provider.media/item/42"
    private val entries = listOf(
        "content://media/external_primary/file/7" to "content://other/1",
        "content://media/external_primary/file/9" to wa,
        "content://com.android.providers.downloads.documents/document/3" to null,
    )

    @Test fun openingTheSameFileAgainReusesItsCopy() {
        assertEquals("content://media/external_primary/file/9", RecentCopies.existingCopy(wa, entries) { true })
    }

    @Test fun aCopyThatWasDeletedIsNotReused() {
        assertNull(RecentCopies.existingCopy(wa, entries) { it != "content://media/external_primary/file/9" })
    }

    @Test fun aNewFileGetsNoExistingCopy() {
        assertNull(RecentCopies.existingCopy("content://com.whatsapp.provider.media/item/43", entries) { true })
    }

    // ---------------------------------------------------------------- names

    @Test fun copyKeepsTheDocumentsName() {
        assertEquals("Payslip November.pdf", FolioNames.copyName("Payslip November.pdf"))
        assertEquals("Payslip.pdf", FolioNames.copyName("Payslip.PDF"))
        assertEquals("Payslip.pdf", FolioNames.copyName("Payslip"))
    }

    @Test fun pathCharactersAreReplaced() {
        assertEquals("a_b_c.pdf", FolioNames.copyName("a/b\\c.pdf"))
        assertEquals("what_.pdf", FolioNames.copyName("what?.pdf"))
    }

    @Test fun emptyOrDotNamesGetADefault() {
        assertEquals("Document.pdf", FolioNames.copyName(""))
        assertEquals("Document.pdf", FolioNames.copyName(".pdf"))
        assertEquals("Document.pdf", FolioNames.copyName("  ..  "))
    }

    @Test fun longNamesAreCut() {
        val n = FolioNames.copyName("x".repeat(300) + ".pdf")
        assertEquals(120, n.length)
        assertTrue(n.endsWith(".pdf"))
    }

    @Test fun takenNamesGetANumber() {
        assertEquals("A.pdf", FolioNames.unique("A.pdf", emptySet()))
        assertEquals("A (1).pdf", FolioNames.unique("A.pdf", setOf("A.pdf")))
        assertEquals("A (3).pdf", FolioNames.unique("A.pdf", setOf("A.pdf", "A (1).pdf", "A (2).pdf")))
    }

    // ---------------------------------------------------------------- folders, before and after the rename

    @Test fun newCopiesGoToTheMockOpenFolder() {
        assertEquals("Documents/MockOpen/", FolioNames.RELATIVE_PATH)
        assertEquals("Documents/MockOpen", FolioNames.folderOf(FolioNames.RELATIVE_PATH))
    }

    @Test fun copiesMadeBeforeTheRenameStillCount() {
        assertEquals("Documents/Folio", FolioNames.folderOf("Documents/Folio/"))
    }

    @Test fun otherFoldersAreNotCopies() {
        assertNull(FolioNames.folderOf("Download/"))
        assertNull(FolioNames.folderOf("Documents/"))
        assertNull(FolioNames.folderOf("Documents/MockOpen/sub/"))
        assertNull(FolioNames.folderOf(null))
    }

    // ---------------------------------------------------------------- moving a private copy

    /** Records what moveCopy did: the new file's size as it reads back is [readBack]. */
    private class FakeMove(private val readBack: Long?, private val fail: Boolean = false) {
        val log = ArrayList<String>()
        suspend fun copy(): String { log += "copy"; if (fail) throw java.io.IOException("disk full"); return "content://new/1" }
        fun sizeOf(uri: String): Long? { log += "size $uri"; return readBack }
        fun discard(uri: String) { log += "discard $uri" }
        fun deleteOriginal() { log += "delete original" }
        fun run(bytes: Long) = kotlinx.coroutines.runBlocking { RecentCopies.moveCopy(bytes, ::copy, ::sizeOf, ::discard, ::deleteOriginal) }
    }

    @Test fun originalIsDeletedOnlyAfterTheNewCopyReadsBackWithTheSameSize() {
        val m = FakeMove(readBack = 5000)
        assertEquals("content://new/1", m.run(5000))
        assertEquals(listOf("copy", "size content://new/1", "delete original"), m.log)
    }

    @Test fun shortCopyIsDiscardedAndTheOriginalKept() {
        val m = FakeMove(readBack = 4096)
        assertNull(m.run(5000))
        assertEquals(listOf("copy", "size content://new/1", "discard content://new/1"), m.log)
    }

    @Test fun unreadableCopyIsDiscardedAndTheOriginalKept() {
        val m = FakeMove(readBack = null)
        assertNull(m.run(5000))
        assertFalse("delete original" in m.log)
        assertTrue("discard content://new/1" in m.log)
    }

    @Test fun failedCopyKeepsTheOriginalAndChecksNothing() {
        val m = FakeMove(readBack = 5000, fail = true)
        assertNull(m.run(5000))
        assertEquals(listOf("copy"), m.log)
    }
}

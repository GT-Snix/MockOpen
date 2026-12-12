package app.folio

import android.graphics.Bitmap
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class DocumentTest {
    @get:Rule val tmp = TemporaryFolder()

    /** A source with [pages] A4 pages that counts its close calls. */
    private class FakeSource(override val id: Int, override val file: File, pages: Int) : PageSource {
        var closes = 0
        override val sizes = List(pages) { 595f to 842f }
        override suspend fun render(index: Int, widthPx: Int): Bitmap? = null
        override fun close() { closes++ }
    }

    /** Opens fake sources; the page count is the number written into the file. */
    private class FakeSources : PageSources {
        val opened = ArrayList<FakeSource>()
        override fun open(id: Int, file: File, name: String): PageSource {
            if (file.readText() == "locked") throw SecurityException("Password required")
            val n = file.readText().toIntOrNull() ?: throw IllegalArgumentException("not a PDF")
            return FakeSource(id, file, n).also { opened += it }
        }
    }

    private val fakes = FakeSources()
    private fun dir() = tmp.root.resolve("src")

    private fun open(pages: Int, title: String = "A.pdf") = runBlocking {
        Document.open(fakes, dir(), title, null, unsaved = false) { it.writeText("$pages") }
    }

    // ---------------------------------------------------------------- closing

    @Test fun closeReleasesEverySourceOnceEvenWhenCalledTwice() {
        val d = open(3)
        runBlocking { d.insert(1, "more") { it.writeText("2") } }
        d.close()
        d.close()
        assertEquals(listOf(1, 1), fakes.opened.map { it.closes })
        assertTrue("its files are deleted", dir().listFiles().orEmpty().isEmpty())
        assertNull(d.source(fakes.opened[0].id))
    }

    @Test fun openingAnotherFileClosesTheFirst() {
        val slot = DocumentSlot()
        val a = open(2); slot.put(a)
        val b = open(4, "B.pdf"); slot.put(b)
        assertEquals(1, fakes.opened[0].closes)
        assertEquals(0, fakes.opened[1].closes)
        assertSame(b, slot.doc)
    }

    @Test fun closingTheEditorClosesTheDocumentAndASecondCloseDoesNothing() {
        val slot = DocumentSlot()
        slot.put(open(2))
        slot.clear()
        slot.clear()
        assertEquals(1, fakes.opened[0].closes)
        assertNull(slot.doc)
    }

    @Test fun aLostFileClosesWhatWasOpenedForItAndLeavesTheOpenDocumentAlone() {
        val slot = DocumentSlot()
        val a = open(2); slot.put(a)
        try {
            runBlocking {
                Document.open(fakes, dir(), "Lost.pdf", null, unsaved = false) { f ->
                    f.writeText("half")
                    throw IOException("MockOpen wasn't allowed to read that file.")
                }
            }
            fail("a lost file must not open")
        } catch (e: IOException) {
        }
        assertSame(a, slot.doc)
        assertEquals(0, fakes.opened[0].closes)
        assertEquals("only the open document's file is left", listOf("${fakes.opened[0].id}.pdf"), dir().list()!!.toList())
    }

    @Test fun aFileWithNoPagesIsClosedAndRemoved() {
        try { open(0); fail() } catch (e: IOException) { assertEquals("That PDF has no pages.", e.message) }
        assertEquals(1, fakes.opened.single().closes)
        assertTrue(dir().listFiles().orEmpty().isEmpty())
    }

    @Test fun aFileThatIsNotAPdfSaysSo() {
        try {
            runBlocking { Document.open(fakes, dir(), "x", null, unsaved = false) { it.writeText("hello") } }
            fail()
        } catch (e: IOException) {
            assertEquals("That file isn't a PDF MockOpen can read.", e.message)
        }
        assertTrue(dir().listFiles().orEmpty().isEmpty())
    }

    // ---------------------------------------------------------------- editing and history

    @Test fun editsAreUndoneAndRedone() {
        val d = open(3)
        val first = d.pages
        assertFalse(d.dirty)
        d.rotate(setOf(first[0].key), 90)
        assertTrue(d.dirty)
        assertEquals(90, d.pages[0].rot)
        assertTrue(d.canUndo)
        d.undo()
        assertEquals(first, d.pages)
        assertTrue(d.canRedo)
        d.redo()
        assertEquals(90, d.pages[0].rot)
    }

    @Test fun theLastPageCannotBeDeleted() {
        val d = open(2)
        assertFalse(d.deletePages(d.pages.map { it.key }.toSet()))
        assertEquals(2, d.pages.size)
        assertFalse(d.canUndo)
        assertTrue(d.deletePages(setOf(d.pages[0].key)))
        assertEquals(1, d.pages.size)
    }

    @Test fun pagesMoveAndDuplicate() {
        val d = open(3)
        val (p0, p1, p2) = d.pages
        d.move(setOf(p2.key), -1)
        assertEquals(listOf(p0.key, p2.key, p1.key), d.pages.map { it.key })
        d.duplicate(setOf(p0.key))
        assertEquals(4, d.pages.size)
        assertEquals(p0.index, d.pages[1].index)
    }

    @Test fun insertedPagesGoWhereAsked() {
        val d = open(2)
        val n = runBlocking { d.insert(1, "more") { it.writeText("3") } }
        assertEquals(3, n)
        assertEquals(listOf(0, 0, 1, 2, 1), d.pages.map { it.index })
        assertTrue(d.dirty)
    }

    @Test fun saveAsMovesTheDocumentAndClearsDirty() {
        val d = open(2)
        d.rotate(setOf(d.pages[0].key), 90)
        d.saved(newName = "B.pdf")
        assertFalse(d.dirty)
        assertEquals("B.pdf", d.name)
    }

    // ---------------------------------------------------------------- v0.4: password and forms

    @Test fun aFileThatNeedsAPasswordIsLockedAndLeavesNothingBehind() {
        try {
            runBlocking { Document.open(fakes, dir(), "L.pdf", null, unsaved = false) { it.writeText("locked") } }
            fail("expected Locked")
        } catch (e: Document.Locked) {
            assertFalse(e.wrong)
        }
        assertTrue(dir().listFiles().orEmpty().isEmpty())
    }

    @Test fun thePasswordItOpenedWithIsKeptAndChangingItIsAnEdit() {
        val d = runBlocking { Document.open(fakes, dir(), "P.pdf", null, unsaved = false, password = "pw") { it.writeText("1") } }
        assertEquals("pw", d.password)
        assertFalse(d.dirty)
        d.changePassword("pw")
        assertFalse("the same password changes nothing", d.dirty)
        d.changePassword(null)
        assertNull(d.password)
        assertTrue(d.dirty)
    }

    private fun field(name: String, kind: FieldKind, value: String, index: Int = 0, vararg on: String?) = FormField(
        name, name, kind, value,
        widgets = if (on.isEmpty()) listOf(Widget(index, NRect(0.1f, 0.1f, 0.5f, 0.2f))) else on.map { Widget(index, NRect(0.1f, 0.3f, 0.2f, 0.4f), it) },
    )

    private fun withForm(): Document {
        val d = open(2)
        runBlocking {
            d.readForms { listOf(field("name", FieldKind.Text, "Ann"), field("size", FieldKind.Radio, "Off", 1, "small", "large")) }
        }
        return d
    }

    @Test fun formValuesAreUndoneAndRedoneWithTheMarks() {
        val d = withForm()
        val id = d.pages[0].sourceId
        val name = FieldRef(id, "name")
        assertTrue(d.hasForm)
        assertFalse(d.dirty)
        d.setField(name, "Ann")
        assertFalse("setting the value it already has changes nothing", d.canUndo)
        d.setField(name, "Bea")
        d.rotate(setOf(d.pages[0].key), 90)
        assertEquals("Bea", d.valueOf(name))
        d.undo()
        assertEquals("Bea", d.valueOf(name))
        d.undo()
        assertEquals("Ann", d.valueOf(name))
        d.redo()
        assertEquals("Bea", d.valueOf(name))
        assertTrue(d.dirty)
    }

    @Test fun fieldsShowOnTheirOwnPageWithTheUsersValue() {
        val d = withForm()
        val id = d.pages[0].sourceId
        assertEquals(listOf("name"), d.fieldsOn(d.pages[0]).map { it.spec.name })
        val radio = d.fieldsOn(d.pages[1])
        assertEquals(listOf("small", "large"), radio.map { it.widget.onValue })
        assertFalse(radio.any { it.on || it.changed })
        d.setField(FieldRef(id, "size"), "large")
        val after = d.fieldsOn(d.pages[1])
        assertEquals(listOf(false, true), after.map { it.on })
        assertTrue(after.all { it.changed })
    }

    @Test fun insertedSourcesGetTheirFieldsReadToo() {
        val d = withForm()
        runBlocking {
            d.insert(2, "more") { it.writeText("1") }
            d.readForms { listOf(field("x", FieldKind.Check, "Off", 0, "Yes")) }
        }
        assertEquals(listOf("x"), d.fieldsOn(d.pages[2]).map { it.spec.name })
        assertEquals(listOf("name"), d.fieldsOn(d.pages[0]).map { it.spec.name })
    }

    @Test fun flattenIsAChangeToSave() {
        val d = withForm()
        d.changeFlatten(true)
        assertTrue(d.flatten)
        assertTrue(d.dirty)
    }
}

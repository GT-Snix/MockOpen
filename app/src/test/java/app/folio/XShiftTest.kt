package app.folio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Inserting and deleting rows and columns in Excel workbooks. */
class XShiftTest {
    private fun rows(at: Int, n: Int) = XShift.Op(0, true, at, n)
    private fun cols(at: Int, n: Int) = XShift.Op(0, false, at, n)
    private fun f(src: String, op: XShift.Op, own: Boolean = true) = XShift.formula(src, own, "Budget", op)

    @Test fun referencesMoveLikeExcels() {
        assertEquals("SUM(B2:B5)+B6", f("SUM(B2:B4)+B5", rows(2, 1)))        // a row inserted inside the range widens it
        assertEquals("SUM(B2:B4)+B6", f("SUM(B2:B4)+B5", rows(4, 1)))        // ... but not one inserted just below it
        assertEquals("SUM(B2:B3)+B4", f("SUM(B2:B4)+B5", rows(1, -1)))       // deleting row 2 shrinks it
        assertEquals("SUM(#REF!)+B2", f("SUM(B2:B4)+B5", rows(1, -3)))       // all of it gone
        assertEquals("\$A\$2*A2", f("\$A\$1*A1", rows(0, 1)))                  // fixed references move too
        assertEquals("\"A1\"&A2", f("\"A1\"&A1", rows(0, 1)))                // text in quotes doesn't
        assertEquals("LOG10(A2)+Tax_2024+Table1[A1]", f("LOG10(A1)+Tax_2024+Table1[A1]", rows(0, 1)))
        assertEquals("SUM(A1:D1)+A:A+1:1", f("SUM(A1:C1)+A:A+1:1", cols(1, 1)))
        assertEquals("SUM(A2:C2)+A:A+2:2", f("SUM(A1:C1)+A:A+1:1", rows(0, 1)))
        assertEquals("#REF!+A1", f("B1+A1", cols(1, -1)))
        assertEquals("Budget!B3*2", f("Budget!B2*2", rows(0, 1), own = false))
        assertEquals("Other!B2*2+B2", f("Other!B2*2+B2", rows(0, 1), own = false))
        assertEquals("'Budget'!C1", f("'Budget'!B1", cols(0, 1), own = false))
    }

    private val ns = "xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\""
    private val rel = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

    /** Budget: values, a shared formula and a total, with a merge, link, highlight, picture, comment, table and chart; Summary reads its total. */
    private fun book(): File {
        val f = File.createTempFile("shape", ".xlsx")
        val parts = linkedMapOf(
            "[Content_Types].xml" to """<?xml version="1.0"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="xml" ContentType="application/xml"/></Types>""",
            "_rels/.rels" to """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="$rel/officeDocument" Target="xl/workbook.xml"/></Relationships>""",
            "xl/workbook.xml" to """<?xml version="1.0"?><workbook $ns><sheets><sheet name="Budget" sheetId="1" r:id="rId1"/><sheet name="Summary" sheetId="2" r:id="rId2"/></sheets><definedNames><definedName name="Total">Budget!${'$'}B${'$'}5</definedName></definedNames></workbook>""",
            "xl/_rels/workbook.xml.rels" to """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="$rel/worksheet" Target="worksheets/sheet1.xml"/><Relationship Id="rId2" Type="$rel/worksheet" Target="worksheets/sheet2.xml"/></Relationships>""",
            "xl/worksheets/sheet1.xml" to """<?xml version="1.0"?><worksheet $ns><dimension ref="A1:F7"/><cols><col min="1" max="1" width="20" customWidth="1"/><col min="3" max="3" width="9" customWidth="1"/></cols><sheetData>""" +
                """<row r="1"><c r="A1" t="inlineStr"><is><t>Item</t></is></c><c r="B1" t="inlineStr"><is><t>Cost</t></is></c><c r="E1" t="inlineStr"><is><t>K</t></is></c><c r="F1" t="inlineStr"><is><t>V</t></is></c></row>""" +
                """<row r="2"><c r="A2" t="inlineStr"><is><t>Rent</t></is></c><c r="B2"><v>12000</v></c><c r="C2"><f t="shared" ref="C2:C3" si="0">B2*0.1</f><v>1200</v></c></row>""" +
                """<row r="3" ht="30" customHeight="1"><c r="A3" t="inlineStr"><is><t>Food</t></is></c><c r="B3"><v>8500</v></c><c r="C3"><f t="shared" si="0"/><v>850</v></c></row>""" +
                """<row r="5"><c r="A5" t="inlineStr"><is><t>Total</t></is></c><c r="B5"><f>SUM(B2:B4)</f><v>20500</v></c></row>""" +
                """<row r="7"><c r="A7" t="inlineStr"><is><t>Notes</t></is></c></row>""" +
                """</sheetData><mergeCells count="1"><mergeCell ref="A7:B7"/></mergeCells>""" +
                """<conditionalFormatting sqref="B2:B5"><cfRule type="expression" priority="1"><formula>B2&gt;10000</formula></cfRule></conditionalFormatting>""" +
                """<hyperlinks><hyperlink ref="A5" r:id="rId9"/></hyperlinks><drawing r:id="rId1"/><legacyDrawing r:id="rId3"/><tableParts count="1"><tablePart r:id="rId4"/></tableParts></worksheet>""",
            "xl/worksheets/_rels/sheet1.xml.rels" to """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="$rel/drawing" Target="../drawings/drawing1.xml"/><Relationship Id="rId2" Type="$rel/comments" Target="../comments1.xml"/><Relationship Id="rId3" Type="$rel/vmlDrawing" Target="../drawings/vmlDrawing1.vml"/><Relationship Id="rId4" Type="$rel/table" Target="../tables/table1.xml"/><Relationship Id="rId9" Type="$rel/hyperlink" Target="https://example.com" TargetMode="External"/></Relationships>""",
            "xl/drawings/drawing1.xml" to """<?xml version="1.0"?><xdr:wsDr xmlns:xdr="http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing"><xdr:twoCellAnchor><xdr:from><xdr:col>3</xdr:col><xdr:colOff>0</xdr:colOff><xdr:row>4</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:from><xdr:to><xdr:col>5</xdr:col><xdr:colOff>0</xdr:colOff><xdr:row>8</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:to></xdr:twoCellAnchor></xdr:wsDr>""",
            "xl/comments1.xml" to """<?xml version="1.0"?><comments $ns><authors><author>a</author></authors><commentList><comment ref="B3" authorId="0"><text><t>check</t></text></comment></commentList></comments>""",
            "xl/drawings/vmlDrawing1.vml" to """<xml xmlns:v="urn:schemas-microsoft-com:vml" xmlns:x="urn:schemas-microsoft-com:office:excel"><v:shape id="s1"><x:ClientData ObjectType="Note"><x:Anchor>2, 15, 1, 10, 4, 15, 5, 4</x:Anchor><x:Row>2</x:Row><x:Column>1</x:Column></x:ClientData></v:shape></xml>""",
            "xl/tables/table1.xml" to """<?xml version="1.0"?><table $ns id="1" name="T" displayName="T" ref="E1:F3"><autoFilter ref="E1:F3"/><tableColumns count="2"><tableColumn id="1" name="K"/><tableColumn id="2" name="V"/></tableColumns></table>""",
            "xl/charts/chart1.xml" to """<?xml version="1.0"?><c:chartSpace xmlns:c="http://schemas.openxmlformats.org/drawingml/2006/chart"><c:chart><c:plotArea><c:barChart><c:ser><c:val><c:numRef><c:f>Budget!${'$'}B${'$'}2:${'$'}B${'$'}3</c:f></c:numRef></c:val></c:ser></c:barChart></c:plotArea></c:chart></c:chartSpace>""",
            "xl/worksheets/sheet2.xml" to """<?xml version="1.0"?><worksheet $ns><sheetData><row r="1"><c r="A1"><f>Budget!B5*2</f><v>41000</v></c></row></sheetData></worksheet>""",
        )
        ZipOutputStream(f.outputStream()).use { z -> for ((k, v) in parts) { z.putNextEntry(ZipEntry(k)); z.write(v.toByteArray()); z.closeEntry() } }
        return f
    }

    private fun open(f: File) = SheetDoc(XlsxReader.read(DocxPackage(f)), null, f.name)
    private fun save(d: SheetDoc) = File.createTempFile("out", ".xlsx").also { d.write(it) }
    /** Whether [xml] has a <[tag]> with all of [attrs] (name to value), in any order. */
    private fun has(xml: String, tag: String, vararg attrs: Pair<String, String>) =
        Regex("<$tag\\b[^>]*>").findAll(xml).any { m -> attrs.all { (k, v) -> m.value.contains(" $k=\"$v\"") } }
    private fun part(f: File, name: String) = ZipFile(f).use { z -> String(z.getInputStream(z.getEntry(name)).readBytes()) }

    @Test fun insertedRowMovesEverythingBelowIt() {
        val d = open(book())
        assertNull(d.shape(rows = true, at = 2, n = 1)) // above row 3
        assertEquals("Food", d.shown(3, 0))
        assertEquals("=SUM(B2:B5)", d.raw(5, 1))
        assertEquals("20,500".replace(",", ""), d.shown(5, 1))
        assertEquals("=B4*0.1", d.raw(3, 2))
        assertEquals("", d.shown(2, 0))
        assertEquals("41000", d.shown(0, 0, sheetIndex = 1))
        assertEquals("=Budget!B6*2", d.book.sheets[1].cells[Addr.key(0, 0)]!!.formula.let { "=$it" })
        assertTrue(d.dirty)

        val out = save(d)
        val again = open(out)
        assertEquals("Food", again.shown(3, 0))
        assertEquals("=SUM(B2:B5)", again.raw(5, 1))
        assertEquals("=B4*0.1", again.raw(3, 2))
        assertEquals("=B2*0.1", again.raw(1, 2))
        assertEquals("850", again.shown(3, 2))
        assertEquals("Notes", again.shown(7, 0))
        assertEquals("=Budget!B6*2", "=" + again.book.sheets[1].cells[Addr.key(0, 0)]!!.formula)
        val s1 = part(out, "xl/worksheets/sheet1.xml")
        assertTrue(s1, has(s1, "row", "r" to "4", "ht" to "30"))            // the row's height went with it
        assertTrue(s1.contains("<mergeCell ref=\"A8:B8\"/>"))
        assertTrue(has(s1, "hyperlink", "ref" to "A6"))
        assertTrue(s1.contains("sqref=\"B2:B6\""))
        assertFalse(s1.contains("<dimension"))
        assertTrue(part(out, "xl/workbook.xml").contains("Budget!\$B\$6"))
        val drawing = part(out, "xl/drawings/drawing1.xml")
        assertTrue(drawing, drawing.contains("<xdr:row>5</xdr:row>") && drawing.contains("<xdr:row>9</xdr:row>"))
        assertTrue(part(out, "xl/comments1.xml").contains("ref=\"B4\""))
        val vml = part(out, "xl/drawings/vmlDrawing1.vml")
        assertTrue(vml, vml.contains("<x:Row>3</x:Row>") && vml.contains("<x:Anchor>2, 15, 1, 10, 4, 15, 6, 4</x:Anchor>"))
        assertTrue(part(out, "xl/tables/table1.xml").contains("ref=\"E1:F4\""))
        assertTrue(part(out, "xl/charts/chart1.xml").contains("Budget!\$B\$2:\$B\$4"))
    }

    @Test fun deletedRowTakesItsCellsAndBreaksWhatPointedAtThem() {
        val d = open(book())
        assertNull(d.shape(rows = true, at = 1, n = -1)) // row 2, Rent
        assertEquals("Food", d.shown(1, 0))
        assertEquals("=SUM(B2:B3)", d.raw(3, 1))
        assertEquals("8500", d.shown(3, 1))
        assertEquals("17000", d.shown(0, 0, sheetIndex = 1))
        val again = open(save(d))
        assertEquals("=B2*0.1", again.raw(1, 2))
        assertEquals("850", again.shown(1, 2))
        assertEquals("17000", again.shown(0, 0, sheetIndex = 1))

        val e = open(book())
        assertNull(e.shape(rows = false, at = 1, n = -1)) // column B
        assertEquals("=#REF!*0.1", e.raw(1, 1))                         // C2 moved into B, and read the deleted B2
        assertEquals("#REF!", e.shown(1, 1))
        assertEquals("=#REF!*2", "=" + e.book.sheets[1].cells[Addr.key(0, 0)]!!.formula) // the total in B5 went too
        val out = save(e)
        val s1 = part(out, "xl/worksheets/sheet1.xml")
        assertTrue(s1, has(s1, "col", "min" to "2", "max" to "2", "width" to "9"))  // C's width moved to B
        assertFalse(s1.contains("mergeCell "))                              // A7:B7 became one cell
        assertTrue(part(out, "xl/tables/table1.xml").contains("ref=\"D1:E3\""))
        assertEquals(9f, open(out).sheet.widths[1])
    }

    @Test fun tablesAndUndo() {
        val d = open(book())
        assertNotNull(d.shape(rows = false, at = 5, n = 1))  // inside the table
        assertNotNull(d.shape(rows = true, at = 0, n = -1))  // the table's header row
        assertNull(d.shape(rows = false, at = 4, n = 1))     // just left of it: the table moves
        assertNotNull(d.shape(rows = false, at = 6, n = 1))  // now inside it
        d.undo()
        assertEquals(0, d.ops.size)
        assertEquals("V", d.shown(0, 5))
        d.set(1, 1, "100")
        d.undo(); d.undo()
        assertNull(d.shape(rows = true, at = 2, n = 2))
        d.undo()
        assertFalse(d.canUndo)
        assertEquals("=SUM(B2:B4)", d.raw(4, 1))
        d.redo()
        assertEquals("=SUM(B2:B6)", d.raw(6, 1))
        d.undo()
        val again = open(save(d))
        assertEquals("=SUM(B2:B4)", again.raw(4, 1))
        assertEquals("Notes", again.shown(6, 0))
    }
}

/** Writes shifted workbooks to build/shape-check for outside tools to open. */
class XShiftExport {
    @Test fun writeSamples() {
        val dir = File("build/shape-check").apply { mkdirs() }
        val t = XShiftTest()
        val m = XShiftTest::class.java.getDeclaredMethod("book").apply { isAccessible = true }
        fun open() = SheetDoc(XlsxReader.read(DocxPackage(m.invoke(t) as File)), null, "b.xlsx")
        open().apply { shape(true, 2, 1); write(File(dir, "row-inserted.xlsx")) }
        open().apply { shape(false, 1, -1); write(File(dir, "col-deleted.xlsx")) }
        open().apply { shape(false, 4, 2); shape(true, 1, -1); set(0, 0, "Thing"); write(File(dir, "mixed.xlsx")) }
    }
}

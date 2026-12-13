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

class FormulaTest {
    private class Grid(val cells: Map<String, CellValue>) : Formula.Context {
        override fun cell(sheet: String?, r: Int, c: Int) = cells[(sheet?.let { "$it!" } ?: "") + Addr.name(r, c)] ?: CellValue.Empty
        override fun size(sheet: String?) = 10 to 5
    }
    private val g = Grid(mapOf(
        "A1" to CellValue.Num(2.0), "A2" to CellValue.Num(3.0), "A3" to CellValue.Text("x"), "B1" to CellValue.Text("apple"),
        "B2" to CellValue.Text("pear"), "B3" to CellValue.Text("apple"), "C1" to CellValue.Num(10.0), "C2" to CellValue.Num(20.0), "C3" to CellValue.Num(30.0),
        "Other!A1" to CellValue.Num(100.0),
    ))
    private fun ev(f: String) = Formula.eval(Formula.parse(f), g)
    private fun n(f: String) = (ev(f) as CellValue.Num).v

    @Test fun arithmeticAndPrecedence() {
        assertEquals(14.0, n("2+3*4"), 0.0); assertEquals(20.0, n("(2+3)*4"), 0.0); assertEquals(-4.0, n("-2^2+0*1-0"), 0.0).let { }
        assertEquals(0.5, n("50%"), 0.0); assertEquals(8.0, n("2^3"), 0.0)
        assertEquals(CellValue.Err("#DIV/0!"), ev("1/0"))
        assertEquals(CellValue.Text("2 apples"), ev("A1&\" apples\""))
    }

    @Test fun functions() {
        assertEquals(5.0, n("SUM(A1:A3)"), 0.0)
        assertEquals(2.5, n("AVERAGE(A1:A3)"), 0.0)
        assertEquals(2.0, n("COUNT(A1:A3)"), 0.0)
        assertEquals(3.0, n("COUNTA(A1:A3)"), 0.0)
        assertEquals(40.0, n("SUMIF(B1:B3,\"apple\",C1:C3)"), 0.0)
        assertEquals(2.0, n("COUNTIF(C1:C3,\">15\")"), 0.0)
        assertEquals(CellValue.Text("big"), ev("IF(C3>25,\"big\",\"small\")"))
        assertEquals(3.14, n("ROUND(3.14159,2)"), 0.0)
        assertEquals(20.0, n("VLOOKUP(\"pear\",B1:C3,2,FALSE)"), 0.0)
        assertEquals(100.0, n("Other!A1"), 0.0)
        assertEquals(CellValue.Text("none"), ev("IFERROR(1/0,\"none\")"))
        assertEquals(CellValue.Bool(true), ev("AND(A1>1,OR(A2=0,A2=3))"))
    }

    @Test(expected = Formula.Unsupported::class) fun unknownFunctionIsUnsupported() { ev("XIRR(A1:A3)") }
    @Test(expected = Formula.Mistake::class) fun mistakesAreFound() { Formula.parse("SUM(A1") }

    @Test fun sharedFormulasShift() {
        assertEquals("B3*C3+\$D\$1+Sheet2!E3", Formula.shift("B2*C2+\$D\$1+Sheet2!E2", 1, 0))
        assertEquals("SUM(C2:C5)", Formula.shift("SUM(B2:B5)", 0, 1))
    }

    @Test fun numberFormats() {
        assertEquals("1,234.50", NumFormat.number(1234.5, "#,##0.00"))
        assertEquals("12,000", NumFormat.number(12000.0, "#,##0"))
        assertEquals("15%", NumFormat.number(0.15, "0%"))
        assertEquals("$1,234.00", NumFormat.number(1234.0, "\"$\"#,##0.00"))
        assertEquals("(1,234)", NumFormat.number(-1234.0, "#,##0 ;(#,##0)").trim())
        assertEquals("3/14/2026", NumFormat.number(46095.0, "m/d/yyyy"))
        assertEquals("14-Mar-26", NumFormat.number(46095.0, "d-mmm-yy"))
        assertEquals("1.5", NumFormat.number(1.5, "General"))
        assertEquals("0.333333333", NumFormat.number(1.0 / 3, "General"))
    }
}

class XlsxTest {
    private val ns = "xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\""

    private fun book(): File {
        val f = File.createTempFile("book", ".xlsx")
        val parts = linkedMapOf(
            "[Content_Types].xml" to """<?xml version="1.0"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/calcChain.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.calcChain+xml"/></Types>""",
            "_rels/.rels" to """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>""",
            "xl/workbook.xml" to """<?xml version="1.0"?><workbook $ns><sheets><sheet name="Budget" sheetId="1" r:id="rId1"/><sheet name="Summary" sheetId="2" r:id="rId2"/></sheets></workbook>""",
            "xl/_rels/workbook.xml.rels" to """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="/xl/worksheets/sheet2.xml"/><Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/sharedStrings" Target="sharedStrings.xml"/><Relationship Id="rId4" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/><Relationship Id="rId5" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/calcChain" Target="calcChain.xml"/></Relationships>""",
            "xl/sharedStrings.xml" to """<?xml version="1.0"?><sst $ns><si><t>Item</t></si><si><t>Oct</t></si><si><r><t>Mark</t></r><r><t>eting</t></r></si><si><t>Operations</t></si><si><t>Total</t></si></sst>""",
            "xl/styles.xml" to """<?xml version="1.0"?><styleSheet $ns><fonts><font/><font><b/></font></fonts><fills><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FFE7E9EE"/></patternFill></fill></fills><cellXfs><xf numFmtId="0" fontId="0" fillId="0"/><xf numFmtId="3" fontId="0" fillId="0"/><xf numFmtId="0" fontId="1" fillId="2"/></cellXfs></styleSheet>""",
            "xl/worksheets/sheet1.xml" to """<?xml version="1.0"?><worksheet $ns><cols><col min="1" max="1" width="20" customWidth="1"/></cols><sheetData>""" +
                """<row r="1"><c r="A1" t="s" s="2"><v>0</v></c><c r="B1" t="s" s="2"><v>1</v></c><c r="C1" t="inlineStr"><is><t>Tax</t></is></c></row>""" +
                """<row r="2"><c r="A2" t="s"><v>2</v></c><c r="B2" s="1"><v>12000</v></c><c r="C2"><f t="shared" ref="C2:C3" si="0">B2*0.1</f><v>1200</v></c></row>""" +
                """<row r="3"><c r="A3" t="s"><v>3</v></c><c r="B3" s="1"><v>8500</v></c><c r="C3"><f t="shared" si="0"/><v>850</v></c></row>""" +
                """<row r="5"><c r="A5" t="s"><v>4</v></c><c r="B5" s="1"><f>SUM(B2:B4)</f><v>20500</v></c><c r="C5"><f>XIRR(B2:B3)</f><v>42</v></c></row>""" +
                """</sheetData></worksheet>""",
            "xl/worksheets/sheet2.xml" to """<?xml version="1.0"?><worksheet $ns><sheetData><row r="1"><c r="A1"><f>Budget!B5*2</f><v>41000</v></c></row></sheetData></worksheet>""",
            "xl/calcChain.xml" to """<?xml version="1.0"?><calcChain $ns><c r="C2" i="1"/></calcChain>""",
        )
        ZipOutputStream(f.outputStream()).use { z -> for ((k, v) in parts) { z.putNextEntry(ZipEntry(k)); z.write(v.toByteArray()); z.closeEntry() } }
        return f
    }

    private fun open(f: File) = SheetDoc(XlsxReader.read(DocxPackage(f)), null, f.name)
    private fun save(d: SheetDoc) = File.createTempFile("out", ".xlsx").also { d.write(it) }

    @Test fun readsValuesFormatsAndSharedFormulas() {
        val d = open(book())
        assertEquals(listOf("Budget", "Summary"), d.book.sheets.map { it.name })
        assertEquals("Marketing", d.shown(1, 0))
        assertEquals("12,000", d.shown(1, 1))
        assertEquals("=B3*0.1", d.raw(2, 2))
        assertEquals("Tax", d.shown(0, 2))
        assertTrue(d.style(d.sheet.cells[Addr.key(0, 0)]!!.style).bold)
        assertEquals("E7E9EE", d.style(2).fill)
        assertEquals(5, d.sheet.rows)
        assertEquals(20f, d.sheet.widths[0])
    }

    @Test fun editingRecalculatesDependentsAcrossSheets() {
        val d = open(book())
        assertNull(d.set(1, 1, "15,000"))
        assertEquals("15,000", d.shown(1, 1))
        assertEquals("1500", d.shown(1, 2))          // C2 = B2*0.1
        assertEquals("23,500", d.shown(4, 1))        // B5 = SUM
        assertEquals("47000", d.shown(0, 0, sheetIndex = 1)) // Summary!A1 = Budget!B5*2
        assertEquals("42", d.shown(4, 2))            // XIRR: MockOpen keeps Excel's value
        assertEquals("850", d.shown(2, 2))           // C3 doesn't depend on B2
        d.undo()
        assertEquals("1200", d.shown(1, 2))
        d.redo()
        assertTrue(d.dirty)
    }

    @Test fun savedFileKeepsUntouchedCellsAndUpdatesResults() {
        val d = open(book())
        d.set(1, 1, "15000")
        d.set(5, 0, "Note")
        d.set(5, 1, "=B5/2")
        val out = save(d)
        val again = open(out)
        assertEquals("15,000", again.shown(1, 1))
        assertEquals("1500", again.shown(1, 2))
        assertEquals("23,500", again.shown(4, 1))
        assertEquals("Note", again.shown(5, 0))
        assertEquals("=B5/2", again.raw(5, 1))
        assertEquals("11750", again.shown(5, 1))
        assertEquals("47000", again.shown(0, 0, sheetIndex = 1))
        assertEquals("=B3*0.1", again.raw(2, 2))
        ZipFile(out).use { z ->
            assertNull(z.getEntry("xl/calcChain.xml"))
            assertFalse(String(z.getInputStream(z.getEntry("xl/_rels/workbook.xml.rels")).readBytes()).contains("calcChain"))
            assertTrue(String(z.getInputStream(z.getEntry("xl/workbook.xml")).readBytes()).contains("fullCalcOnLoad=\"1\""))
            val s1 = String(z.getInputStream(z.getEntry("xl/worksheets/sheet1.xml")).readBytes())
            assertTrue(s1, s1.indexOf("r=\"A6\"") < s1.indexOf("r=\"B6\"") && s1.indexOf("<row r=\"5\"") < s1.indexOf("<row r=\"6\""))
            assertTrue(s1.contains("<cols>"))
        }
    }

    @Test fun editingASharedFormulaMasterKeepsTheOthers() {
        val d = open(book())
        d.set(1, 2, "=B2*0.2")
        val again = open(save(d))
        assertEquals("=B2*0.2", again.raw(1, 2))
        assertEquals("=B3*0.1", again.raw(2, 2))
        assertEquals("2400", again.shown(1, 2))
    }

    @Test fun sortMovesOwnRowFormulasAndStopsAtTotals() {
        val d = open(book())
        d.sort(1, true, true) // rows 2-3; row 4 is empty, so the total in row 5 stays
        assertEquals(listOf("Operations", "Marketing"), (1..2).map { d.shown(it, 0) })
        assertEquals("=B2*0.1", d.raw(1, 2))
        assertEquals("850", d.shown(1, 2))
        assertEquals("1200", d.shown(2, 2))
        assertEquals("Total", d.shown(4, 0))
        val again = open(save(d))
        assertEquals("=B3*0.1", again.raw(2, 2))
        assertEquals("1200", again.shown(2, 2))
        assertEquals("Operations", again.shown(1, 0))
        val blank = File.createTempFile("blank", ".xlsx").apply { writeBytes(XlsxReader.blank()) }
        val b = open(blank)
        b.set(0, 0, "Name"); b.set(0, 1, "Cost"); b.set(1, 0, "b"); b.set(1, 1, "5"); b.set(2, 0, "a"); b.set(2, 1, "1")
        assertTrue(b.hasHeader)
        b.sort(1, true, true)
        assertEquals(listOf("Name", "a", "b"), (0..2).map { b.shown(it, 0) })
        assertEquals("a", open(save(b)).shown(1, 0))
    }

    @Test fun formulasWithoutSavedResultsAreWorkedOut() {
        val f = book()
        val out = File.createTempFile("nores", ".xlsx")
        ZipFile(f).use { z -> ZipOutputStream(out.outputStream()).use { o ->
            for (e in z.entries()) {
                var bytes = z.getInputStream(e).readBytes()
                if (e.name == "xl/worksheets/sheet1.xml") bytes = String(bytes).replace("<f>SUM(B2:B4)</f><v>20500</v>", "<f>SUM(B2:B4)</f>").toByteArray()
                o.putNextEntry(ZipEntry(e.name)); o.write(bytes); o.closeEntry()
            }
        } }
        val d = open(out)
        assertEquals("20,500", d.shown(4, 1))
        assertFalse(d.dirty)
    }

    @Test fun longChainsAreQuickAndDontOverflow() {
        val n = 10_000
        val rows = StringBuilder()
        for (r in 1..n) rows.append("<row r=\"$r\"><c r=\"A$r\"><v>1</v></c><c r=\"B$r\"><f>${if (r == 1) "A1" else "B${r - 1}+A$r"}</f></c><c r=\"C$r\"><f>SUM(A$r:B$r)</f></c></row>")
        rows.append("<row r=\"${n + 1}\"><c r=\"A${n + 1}\"><f>SUM(B:B)</f></c></row>")
        val f = File.createTempFile("big", ".xlsx")
        val parts = mapOf(
            "_rels/.rels" to """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>""",
            "xl/workbook.xml" to """<?xml version="1.0"?><workbook $ns><sheets><sheet name="S" sheetId="1" r:id="rId1"/></sheets></workbook>""",
            "xl/_rels/workbook.xml.rels" to """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""",
            "xl/worksheets/sheet1.xml" to """<?xml version="1.0"?><worksheet $ns><sheetData>$rows</sheetData></worksheet>""",
        )
        ZipOutputStream(f.outputStream()).use { z -> for ((k, v) in parts) { z.putNextEntry(ZipEntry(k)); z.write(v.toByteArray()); z.closeEntry() } }
        val t0 = System.nanoTime()
        val t = Thread(null, {
            val d = open(f)
            assertEquals("$n", d.shown(n - 1, 1))
            assertEquals("${n.toLong() * (n + 1) / 2}", d.shown(n, 0))
            d.set(0, 0, "2")
            assertEquals("${n + 1}", d.shown(n - 1, 1))
            assertEquals("${n + 2}", d.shown(n - 1, 2))
            d.set(5, 0, "3")
            assertEquals("${n + 3}", d.shown(n - 1, 1))
        }, "small stack", 256 * 1024)
        var failure: Throwable? = null
        t.setUncaughtExceptionHandler { _, e -> failure = e }
        t.start(); t.join()
        failure?.let { throw it }
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("took $ms ms", ms < 8000)
    }

    @Test fun addedSheetIsSavedAndReadBack() {
        val d = open(book())
        d.addSheet()
        assertEquals("Sheet3", d.sheet.name)
        d.set(0, 0, "=Budget!B2+1")
        assertEquals("12001", d.shown(0, 0))
        d.current = 0; d.set(1, 1, "100")
        val out = save(d)
        val again = open(out)
        assertEquals(listOf("Budget", "Summary", "Sheet3"), again.book.sheets.map { it.name })
        assertEquals("101", again.shown(0, 0, sheetIndex = 2))
        assertEquals("Budget!B2+1", again.book.sheets[2].cells[Addr.key(0, 0)]!!.formula)
        ZipFile(out).use { z ->
            val types = String(z.getInputStream(z.getEntry("[Content_Types].xml")).readBytes())
            assertTrue(types, types.contains("/xl/worksheets/sheet3.xml"))
            val rels = String(z.getInputStream(z.getEntry("xl/_rels/workbook.xml.rels")).readBytes())
            assertTrue(rels, rels.contains("Id=\"rId6\"") && rels.contains("worksheets/sheet3.xml"))
        }
        // Saving twice gives the same workbook.
        val second = File.createTempFile("out2", ".xlsx").also { d.write(it) }
        assertEquals(3, open(second).book.sheets.size)
    }

    @Test fun badFormulaIsRefused() {
        val d = open(book())
        assertNotNull(d.set(0, 4, "=SUM(A1"))
        assertFalse(d.dirty)
    }
}

class SaveAsOtherKindsTest {
    @Test fun csvRowsBecomeAWorkbook() {
        val rows = listOf(
            listOf("Name", "Postcode", "Amount", "Note"),
            listOf("Asha", "007", "1250.5", "=1+2"),
            listOf("Ravi & Co <ltd>", "560001", "-3", "tab\there"),
        )
        val f = java.io.File.createTempFile("csv", ".xlsx").apply { writeBytes(XlsxReader.fromRows(rows, "Data: 2026")) }
        val d = SheetDoc(XlsxReader.read(DocxPackage(f)), null, f.name)
        assertEquals("Data_ 2026", d.sheet.name)
        assertEquals("Asha", d.shown(1, 0))
        // a postcode with a leading zero stays text; plain numbers are numbers
        assertEquals("007", d.shown(1, 1))
        assertEquals(CellValue.Num(1250.5), d.sheet.cells[Addr.key(1, 2)]!!.value)
        assertEquals(CellValue.Num(560001.0), d.sheet.cells[Addr.key(2, 1)]!!.value)
        // nothing is taken for a formula
        assertEquals(null, d.sheet.cells[Addr.key(1, 3)]!!.formula)
        assertEquals("=1+2", d.shown(1, 3))
        assertEquals("Ravi & Co <ltd>", d.shown(2, 0))
        // and back to CSV, as shown
        assertEquals("Name,Postcode,Amount,Note\nAsha,007,1250.5,=1+2\nRavi & Co <ltd>,560001,-3,tab\there\n", Csv.write(d.shownRows(), ','))
    }

    @Test fun markdownBecomesAWebPage() {
        val html = Markdown.html("# Notes\n\nSome **bold** & <tags>.\n\n- one\n  - inner\n- two\n\n3. three\n\n```kt\nval x = 1 < 2\n```\n", "Notes")
        assertTrue(html, "<h1>Notes</h1>" in html)
        assertTrue(html, "<p>Some <strong>bold</strong> &amp; &lt;tags&gt;.</p>" in html)
        assertTrue(html, "<ul><li>one<ul><li>inner</li></ul>\n</li>\n<li>two</li></ul>" in html)
        assertTrue(html, "<ol start=\"3\"><li>three</li></ol>" in html)
        assertTrue(html, "<pre><code class=\"language-kt\">val x = 1 &lt; 2</code></pre>" in html)
    }
}

package app.folio

import androidx.compose.ui.text.TextRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class DocxTest {
    private val w = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:w14=\"http://schemas.microsoft.com/office/word/2010/wordml\""

    private fun docx(body: String, numbering: Boolean = true): File {
        val f = File.createTempFile("doc", ".docx")
        val parts = linkedMapOf(
            "[Content_Types].xml" to """<?xml version="1.0"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="xml" ContentType="application/xml"/></Types>""",
            "_rels/.rels" to """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>""",
            "word/_rels/document.xml.rels" to """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>""" +
                (if (numbering) """<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/numbering" Target="numbering.xml"/>""" else "") +
                """<Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink" Target="http://x.y" TargetMode="External"/></Relationships>""",
            "word/styles.xml" to """<?xml version="1.0"?><w:styles $w><w:docDefaults><w:rPrDefault><w:rPr><w:sz w:val="22"/></w:rPr></w:rPrDefault></w:docDefaults><w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/></w:style><w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/><w:rPr><w:b/><w:sz w:val="32"/></w:rPr></w:style></w:styles>""",
            "word/document.xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><w:document $w><w:body>$body<w:sectPr><w:pgSz w:w="12240" w:h="15840"/></w:sectPr></w:body></w:document>""",
        )
        if (numbering) parts["word/numbering.xml"] = """<?xml version="1.0"?><w:numbering $w><w:abstractNum w:abstractNumId="0"><w:lvl w:ilvl="0"><w:start w:val="1"/><w:numFmt w:val="decimal"/><w:lvlText w:val="%1."/></w:lvl></w:abstractNum><w:num w:numId="1"><w:abstractNumId w:val="0"/></w:num></w:numbering>"""
        ZipOutputStream(f.outputStream()).use { z -> for ((k, v) in parts) { z.putNextEntry(ZipEntry(k)); z.write(v.toByteArray()); z.closeEntry() } }
        return f
    }

    private fun open(f: File) = DocxDoc(DocxReader.read(DocxPackage(f)), null, f.name)

    private fun save(d: DocxDoc): File {
        val out = File.createTempFile("out", ".docx")
        d.content.pkg.write(out, d.bytes())
        return out
    }

    private fun docXml(f: File) = ZipFile(f).use { z -> String(z.getInputStream(z.getEntry("word/document.xml")).readBytes()) }

    private val sample = """
        <w:p w14:paraId="1A"><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Employment Contract</w:t></w:r></w:p>
        <w:p><w:bookmarkStart w:id="0" w:name="a"/><w:r><w:rPr><w:b/></w:rPr><w:t xml:space="preserve">Bold </w:t></w:r><w:r><w:t>plain</w:t></w:r><w:bookmarkEnd w:id="0"/><w:hyperlink r:id="rId3"><w:r><w:t>link</w:t></w:r></w:hyperlink></w:p>
        <w:p><w:pPr><w:numPr><w:ilvl w:val="0"/><w:numId w:val="1"/></w:numPr></w:pPr><w:r><w:t>one</w:t></w:r></w:p>
        <w:p><w:pPr><w:numPr><w:ilvl w:val="0"/><w:numId w:val="1"/></w:numPr></w:pPr><w:r><w:t>two</w:t></w:r></w:p>
        <w:tbl><w:tblGrid><w:gridCol w:w="2000"/><w:gridCol w:w="3000"/></w:tblGrid><w:tr><w:tc><w:tcPr><w:shd w:fill="EEEEEE"/></w:tcPr><w:p><w:r><w:t>Role</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>Salary</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
    """.trimIndent().replace("\n", "")

    @Test fun readsHeadingsRunsListsAndTables() {
        val d = open(docx(sample))
        val b = d.blocks
        val h = b[0] as Para
        assertEquals("Employment Contract", h.text)
        assertEquals(1, d.styles.level(h.style.styleId))
        val p = b[1] as Para
        assertEquals("${Marks.HIDDEN}Bold plain${Marks.HIDDEN}link", p.text)
        assertEquals(true, d.formats[p.fmt[1]].b)
        assertEquals(null, d.formats[p.fmt[6]].b)
        assertTrue(d.formats[p.fmt.last()].link >= 0)
        val marks = listMarkers(b, d.numbering)
        assertEquals("1.", marks[b[2].id]); assertEquals("2.", marks[b[3].id])
        val t = b[4] as Table
        assertEquals("Role", (t.rows[0][0].blocks[0] as Para).text)
        assertEquals("EEEEEE", t.rows[0][0].fill)
        assertEquals(612f, d.content.page.w)
    }

    @Test fun savingWithoutChangesKeepsTheDocument() {
        val f = docx(sample)
        val d = open(f)
        val again = open(save(d))
        assertEquals(d.plainText(), again.plainText())
        assertTrue(docXml(save(d)).contains("w14:paraId=\"1A\""))
    }

    @Test fun typingSplittingAndBoldSurviveASave() {
        val d = open(docx(sample))
        val p = d.blocks[1] as Para
        d.activate(p.id, p.text.indexOf("plain") + 5)
        val v = d.editing
        d.typed(d.active!!, v.copy(text = v.text.substring(0, v.selection.start) + " text" + v.text.substring(v.selection.start), selection = TextRange(v.selection.start + 5)))
        assertEquals("${Marks.HIDDEN}Bold plain text${Marks.HIDDEN}link", d.para(p.id)!!.text)
        // Enter in the middle of a heading: the second half isn't a heading.
        val h = d.blocks[0] as Para
        d.activate(h.id, 10)
        val hv = d.editing
        d.typed(d.active!!, hv.copy(text = hv.text.substring(0, 11) + "\n" + hv.text.substring(11), selection = TextRange(12)))
        val second = d.blocks[1] as Para
        assertEquals("Employment", (d.blocks[0] as Para).text)
        assertEquals(" Contract", second.text)
        assertNull(second.style.styleId)
        // Bold "Contract".
        d.typed(d.active!!, d.editing.copy(selection = TextRange(2, 10)))
        d.toggle(DocxDoc.Mark.Bold)
        assertTrue(d.isOn(DocxDoc.Mark.Bold))

        val again = open(save(d))
        val texts = again.blocks.filterIsInstance<Para>().map { it.text }
        assertEquals("Employment", texts[0])
        assertEquals(" Contract", texts[1])
        assertEquals("${Marks.HIDDEN}Bold plain text${Marks.HIDDEN}link", texts[2])
        val c = again.blocks[1] as Para
        assertEquals(true, again.formats[c.fmt[3]].b)
        assertTrue(again.formats[(again.blocks[2] as Para).fmt.last()].link >= 0)
        val xml = docXml(save(d))
        assertEquals("the section break stays once", 1, Regex("<w:sectPr").findAll(xml).count())
        assertEquals("bookmarks are kept", 1, Regex("<w:bookmarkStart").findAll(xml).count())
    }

    @Test fun aLateUpdateFromTheSplitParagraphIsIgnored() {
        val d = open(docx(sample))
        val p = d.blocks[2] as Para
        d.activate(p.id, 3)
        val before = d.editing
        d.typed(p.id, before.copy(text = before.text + "\n", selection = TextRange(before.text.length + 1)))
        val count = d.blocks.size
        d.typed(p.id, before.copy(text = before.text + "x")) // the old field, after the split
        assertEquals(count, d.blocks.size)
        assertEquals("one", (d.blocks[2] as Para).text)
        assertEquals("", (d.blocks[3] as Para).text)
    }

    @Test fun backspaceAtStartJoinsAndLeavesALists() {
        val d = open(docx(sample))
        val two = d.blocks[3] as Para
        d.activate(two.id, 0)
        d.typed(d.active!!, d.editing.copy(text = d.editing.text.drop(1), selection = TextRange(0)))
        assertNull("first Backspace leaves the list", d.para(two.id)!!.style.numId)
        d.typed(d.active!!, d.editing.copy(text = d.editing.text.drop(1), selection = TextRange(0)))
        assertEquals("onetwo", (d.blocks[2] as Para).text)
        assertNull(d.para(two.id))
        d.undo(); d.undo()
        assertEquals("two", (d.blocks[3] as Para).text)
        assertFalse(d.dirty)
    }

    @Test fun headingAndListsAddDefinitionsTheDocumentLacks() {
        val d = open(docx("<w:p><w:r><w:t>Hi</w:t></w:r></w:p>", numbering = false))
        d.activate(d.blocks[0].id, 0)
        d.setHeading(2)
        d.setList(bullet = true)
        val out = save(d)
        val again = open(out)
        val p = again.blocks[0] as Para
        assertEquals(2, again.styles.level(p.style.styleId))
        assertTrue(again.numbering.bullet(p.style.numId))
        ZipFile(out).use { z ->
            assertNotNull(z.getEntry("word/numbering.xml"))
            assertTrue(String(z.getInputStream(z.getEntry("[Content_Types].xml")).readBytes()).contains("numbering+xml"))
        }
    }

    @Test fun cellEditsAreSavedInPlace() {
        val d = open(docx(sample))
        val cell = ((d.blocks[4] as Table).rows[0][1].blocks[0] as Para)
        d.activate(cell.id, 6)
        d.typed(d.active!!, d.editing.copy(text = d.editing.text + "!", selection = TextRange(d.editing.text.length + 1)))
        val again = open(save(d))
        val t = again.blocks.filterIsInstance<Table>().single()
        assertEquals("Salary!", (t.rows[0][1].blocks[0] as Para).text)
        assertEquals("EEEEEE", t.rows[0][0].fill)
    }

    @Test fun blankTemplateOpens() {
        val f = File.createTempFile("blank", ".docx").apply { writeBytes(DocxPackage.blank()) }
        val d = open(f)
        assertEquals(1, d.blocks.filterIsInstance<Para>().size)
        assertTrue(d.styles.idByName("heading 1") != null)
    }

    @Test fun numbersAndLetters() {
        val n = Numbering(mutableMapOf(1 to 0), mutableMapOf(0 to mapOf(0 to Numbering.Level("upperRoman", "%1)", 3))))
        val ps = (1..2).map { Para(it, "x", listOf(0), PStyle(numId = 1), null) }
        val m = listMarkers(ps, n)
        assertEquals("III)", m[1]); assertEquals("IV)", m[2])
    }
    // ---------- saving as other kinds of file ----------

    @Test fun savesAsTextMarkdownAndHtml() {
        val d = open(docx(sample))
        val m = DocxExport.model(d)
        val txt = DocxExport.text(m)
        assertEquals("Employment Contract\nBold plainlink\n1. one\n2. two\nRole\tSalary\n", txt)
        val md = DocxExport.markdown(m)
        assertTrue(md, md.startsWith("# Employment Contract\n\n**Bold** plain[link](http://x.y)\n\n1. one\n2. two\n\n| Role | Salary |\n| --- | --- |\n"))
        val html = DocxExport.html(m, "Contract")
        assertTrue(html, "<h1><strong>Employment Contract</strong></h1>" in html)
        assertTrue(html, "<strong>Bold </strong>plain<a href=\"http://x.y\">link</a>" in html)
        assertTrue(html, "<ol><li>one</li>\n<li>two</li></ol>" in html)
        assertTrue(html, "<td style=\"background:#EEEEEE\"><p>Role</p></td>" in html)
    }

    @Test fun savesAsRtfAndOdt() {
        val d = open(docx(sample))
        val m = DocxExport.model(d)
        val rtf = DocxExport.rtf(m)
        assertTrue(rtf.startsWith("{\\rtf1"))
        assertTrue(rtf, "{\\b\\fs22 Bold }" in rtf)
        assertTrue(rtf, "\\cell" in rtf && "\\row" in rtf)
        assertEquals(rtf.count { it == '{' }, rtf.count { it == '}' })
        val odt = DocxExport.odt(m)
        val z = java.util.zip.ZipInputStream(odt.inputStream())
        val first = z.nextEntry!!
        assertEquals("mimetype", first.name)
        assertEquals(java.util.zip.ZipEntry.STORED, first.method)
        val parts = HashMap<String, String>()
        parts[first.name] = String(z.readBytes())
        while (true) { val e = z.nextEntry ?: break; parts[e.name] = String(z.readBytes()) }
        assertEquals("application/vnd.oasis.opendocument.text", parts["mimetype"])
        val content = parts["content.xml"]!!
        // well-formed XML
        javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(content.byteInputStream())
        javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(parts["styles.xml"]!!.byteInputStream())
        assertTrue(content, "<text:h text:style-name=\"Heading_20_1\" text:outline-level=\"1\">" in content)
        assertTrue(content, "<text:list text:style-name=\"LNum\">" in content)
        assertTrue(content, "<table:table-cell table:style-name=\"C1\"" in content)
        File("build/export-check").apply { mkdirs() }.let { dir ->
            File(dir, "sample.odt").writeBytes(odt); File(dir, "sample.rtf").writeText(rtf)
            File(dir, "sample.html").writeText(DocxExport.html(m, "Contract"))
            val real = open(File(javaClass.classLoader!!.getResource("Mac_Report.docx")!!.toURI()))
            val rm = DocxExport.model(real)
            File(dir, "report.odt").writeBytes(DocxExport.odt(rm)); File(dir, "report.rtf").writeText(DocxExport.rtf(rm))
            File(dir, "report.html").writeText(DocxExport.html(rm, "Report")); File(dir, "report.md").writeText(DocxExport.markdown(rm))
            File(dir, "report.txt").writeText(DocxExport.text(rm))
        }
    }

}

class OldAndOtherWordFilesTest {
    private fun res(name: String) = File(javaClass.classLoader!!.getResource(name)!!.toURI())

    @Test fun oldDocTextIsRead() {
        val t = OldDoc.text(res("Old_Report.doc").readBytes())
        assertTrue(t, t.contains("Old Report"))
        assertTrue(t, t.contains("First paragraph with café and — dash."))
        assertTrue(t, t.contains("Role\tSalary\nEngineer\t110,000\n"))
        assertTrue(t, t.contains("The end."))
    }

    @Test(expected = OldDoc.NotDoc::class) fun notADoc() { OldDoc.text(ByteArray(600)) }

    @Test fun fieldCodesAreHidden() {
        assertEquals("Page 3 of 9\n", OldDoc.clean("Page \u0013 PAGE \u00143\u0015 of \u0013NUMPAGES\u00149\u0015\r"))
    }

    @Test fun macTextEditDocxRoundTrips() {
        val f = res("Mac_Report.docx")
        val d = DocxDoc(DocxReader.read(DocxPackage(f)), null, f.name)
        val text = d.plainText()
        assertTrue(text, text.contains("Old Report") && text.contains("Salary") && text.contains("The end."))
        val out = File.createTempFile("out", ".docx")
        d.content.pkg.write(out, d.bytes())
        assertEquals(text, DocxDoc(DocxReader.read(DocxPackage(out)), null, "x").plainText())
    }

}

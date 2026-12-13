package app.folio

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.IdentityHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory

/*
 * Word (.docx) files: read into blocks MockOpen can show and edit, and written back so that whatever it
 * didn't change stays exactly as it was. A .docx is a zip of XML parts; the text is in word/document.xml.
 *
 * MockOpen reads the parts with namespace prefixes as written ("w:p"), which is how Word, Google Docs,
 * LibreOffice and every common library write them. Each paragraph becomes text plus one format per
 * character. Things inside a paragraph MockOpen doesn't edit (pictures, bookmarks, field codes) become
 * single marker characters that carry the original XML, so they survive edits around them.
 */

/** Marker characters inside a paragraph's text. */
object Marks {
    /** A picture or other object shown in the text. */
    const val OBJECT = '\uFFFC'
    /** Something kept but not shown: a bookmark, a field code, a tracked deletion. */
    const val HIDDEN = '\u2060'
    /** A line break inside the paragraph (Shift+Enter in Word). */
    const val LINE = '\u2028'
}

/**
 * How a stretch of characters looks. b/i/u/strike are what the run itself says (null: the paragraph style
 * decides). size (half-points), color and highlight are shown but not edited. [base] is the run's original
 * properties, written back with the flags applied; [link] and [obj] index the document's links and objects.
 */
data class RunFormat(
    val b: Boolean? = null, val i: Boolean? = null, val u: Boolean? = null, val strike: Boolean? = null,
    val size: Int? = null, val color: String? = null, val highlight: String? = null,
    val base: Int = -1, val link: Int = -1, val obj: Int = -1,
)

/** Every format used in one document, each stored once; characters hold indexes into it. Only grows. */
class FormatTable {
    private val list = ArrayList<RunFormat>()
    private val index = HashMap<RunFormat, Int>()
    fun intern(f: RunFormat): Int = index.getOrPut(f) { list.add(f); list.size - 1 }
    operator fun get(i: Int): RunFormat = list[i]
}

sealed interface Block { val id: Int }

/** A paragraph's own settings: its style, its list (numId and level) and alignment (Word's jc). */
data class PStyle(val styleId: String? = null, val numId: Int? = null, val ilvl: Int = 0, val jc: String? = null)

/** A paragraph: [fmt] has one format index per character of [text]. [src] is the paragraph it came from. */
data class Para(override val id: Int, val text: String, val fmt: List<Int>, val style: PStyle, val src: Element?) : Block {
    init { require(text.length == fmt.size) { "text and formats differ in length" } }
}

/** One table cell. [merged] is the lower part of a vertically merged cell (shown empty). */
data class Cell(val blocks: List<Block>, val span: Int, val merged: Boolean, val fill: String?)

/** A table: rows of cells; [grid] holds the column widths in twips. [cellSrc] are the original cells, row by row. */
data class Table(override val id: Int, val rows: List<List<Cell>>, val grid: List<Int>, val src: Element, val cellSrc: List<List<Element>>) : Block

/** Anything else in the body (the section settings, content controls): kept as is, [text] shown greyed if any. */
data class Raw(override val id: Int, val src: Element, val text: String) : Block

/** A picture or other object inside a paragraph, or something hidden. [xml] is written back as it is. */
class DocObj(val xml: Element, val visible: Boolean, val image: String?, val wPt: Float, val hPt: Float)

data class StyleDef(
    val id: String, val name: String, val basedOn: String?, val b: Boolean?, val i: Boolean?,
    val size: Int?, val color: String?, val jc: String?,
)

/** The paragraph styles, enough to show headings and know which style is which. */
class DocStyles(val byId: MutableMap<String, StyleDef>, val defaultPara: String?, val defaultSize: Int) {
    data class Look(val b: Boolean, val i: Boolean, val size: Int, val color: String?, val jc: String?)

    fun look(id: String?): Look {
        var b: Boolean? = null; var i: Boolean? = null; var size: Int? = null; var color: String? = null; var jc: String? = null
        var cur = id ?: defaultPara
        var hops = 0
        while (cur != null && hops++ < 12) {
            val s = byId[cur] ?: break
            if (b == null) b = s.b; if (i == null) i = s.i; if (size == null) size = s.size
            if (color == null) color = s.color; if (jc == null) jc = s.jc
            cur = s.basedOn
        }
        return Look(b ?: false, i ?: false, size ?: defaultSize, color, jc)
    }

    /** -1 for Title, 1 to 9 for Heading n, 0 otherwise. */
    fun level(id: String?): Int {
        val n = byId[id ?: return 0]?.name?.lowercase() ?: return 0
        return when {
            n == "title" -> -1
            n.startsWith("heading ") -> n.removePrefix("heading ").toIntOrNull() ?: 0
            else -> 0
        }
    }

    fun idByName(name: String): String? = byId.values.firstOrNull { it.name.equals(name, true) }?.id
}

/** List definitions: numId to its levels' number formats ("bullet", "decimal"...) and texts ("%1."). */
class Numbering(val nums: MutableMap<Int, Int>, val abstracts: MutableMap<Int, Map<Int, Level>>) {
    data class Level(val fmt: String, val text: String, val start: Int)
    fun level(numId: Int, ilvl: Int): Level? = nums[numId]?.let { abstracts[it] }?.let { it[ilvl] ?: it[0] }
    fun bullet(numId: Int?): Boolean = numId != null && level(numId, 0)?.fmt == "bullet"
}

/** Page size and margins in points, from the last section. */
data class PageSetup(val w: Float = 595f, val h: Float = 842f, val top: Float = 72f, val bottom: Float = 72f, val left: Float = 72f, val right: Float = 72f)

// ---------------------------------------------------------------- XML helpers

internal fun Element.kids(): List<Element> {
    val out = ArrayList<Element>()
    val n = childNodes
    for (k in 0 until n.length) (n.item(k) as? Element)?.let(out::add)
    return out
}
internal fun Element.kid(name: String): Element? = kids().firstOrNull { it.tagName == name }
internal fun Element.att(name: String = "w:val"): String? = getAttribute(name).ifEmpty { null }
internal fun Element.find(name: String): Element? {
    if (tagName == name) return this
    for (k in kids()) k.find(name)?.let { return it }
    return null
}
private fun onOff(e: Element?): Boolean? = e?.let { when (it.getAttribute("w:val")) { "", "true", "1", "on" -> true; else -> false } }

object Xml {
    private val factory = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = false
        isExpandEntityReferences = false
        runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
    }

    fun parse(bytes: ByteArray): org.w3c.dom.Document = synchronized(factory) { factory.newDocumentBuilder() }.parse(bytes.inputStream())

    fun esc(s: String, attr: Boolean, sb: StringBuilder) {
        for (c in s) when {
            c == '&' -> sb.append("&amp;")
            c == '<' -> sb.append("&lt;")
            c == '>' -> sb.append("&gt;")
            c == '"' && attr -> sb.append("&quot;")
            c == '\n' && attr -> sb.append("&#10;")
            c < ' ' && c != '\n' && c != '\t' && c != '\r' -> {}
            c == '\uFFFE' || c == '\uFFFF' -> {}
            else -> sb.append(c)
        }
    }

    fun startTag(e: Element, sb: StringBuilder, skip: (String) -> Boolean = { false }) {
        sb.append('<').append(e.tagName)
        val a = e.attributes
        for (k in 0 until a.length) {
            val n = a.item(k)
            if (skip(n.nodeName)) continue
            sb.append(' ').append(n.nodeName).append("=\""); esc(n.nodeValue, true, sb); sb.append('"')
        }
    }

    /** Writes [n] as XML. [over] can write an element its own way (return true when it did). */
    fun write(n: Node, sb: StringBuilder, over: ((Element, StringBuilder) -> Boolean)? = null) {
        when (n.nodeType) {
            Node.ELEMENT_NODE -> {
                val e = n as Element
                if (over != null && over(e, sb)) return
                startTag(e, sb)
                val kids = e.childNodes
                if (kids.length == 0) { sb.append("/>"); return }
                sb.append('>')
                for (k in 0 until kids.length) write(kids.item(k), sb, over)
                sb.append("</").append(e.tagName).append('>')
            }
            Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> esc(n.nodeValue, false, sb)
        }
    }

    fun string(n: Node): String = StringBuilder().also { write(n, it) }.toString()
}

// ---------------------------------------------------------------- the package

/** The zip itself. MockOpen keeps a private copy of the opened file and reads parts from it. */
class DocxPackage(val file: File) {
    fun read(path: String): ByteArray? = ZipFile(file).use { z ->
        val e = z.getEntry(path) ?: return null
        if (e.size > 60_000_000) throw IOException("This Word file has a part too big to open")
        z.getInputStream(e).use { it.readBytes() }
    }

    /** The paths of every part. */
    fun names(): List<String> = ZipFile(file).use { z -> z.entries().toList().map { it.name } }

    /** Writes a copy to [out] with [replace]d parts (new ones are added at the end). Other parts are copied unchanged. */
    fun write(out: File, replace: Map<String, ByteArray>, remove: Set<String> = emptySet()) {
        ZipFile(file).use { z ->
            ZipOutputStream(out.outputStream().buffered()).use { zo ->
                val seen = HashSet<String>()
                for (e in z.entries()) {
                    if (!seen.add(e.name) || e.name in remove) continue
                    zo.putNextEntry(ZipEntry(e.name))
                    val r = replace[e.name]
                    if (r != null) zo.write(r) else z.getInputStream(e).use { it.copyTo(zo) }
                    zo.closeEntry()
                }
                for ((k, v) in replace) if (k !in seen) { zo.putNextEntry(ZipEntry(k)); zo.write(v); zo.closeEntry() }
            }
        }
    }

    companion object {
        /** An empty A4 document with Normal, Title and Heading 1 to 3, for Create, then "Word document". */
        fun blank(): ByteArray = build("<w:p/>")

        /**
         * A new document holding [body] (paragraph XML using the w: and r: prefixes), with Normal, Title and
         * Heading 1 to 3, a page of [pageW] by [pageH] twips with [margin] twips around it, and the pictures in
         * [media] (file name to bytes) as word/media/name, related as "rIdM" plus their index, from 1.
         */
        fun build(body: String, pageW: Int = 11906, pageH: Int = 16838, margin: Int = 1440, media: List<Pair<String, ByteArray>> = emptyList()): ByteArray {
            val w = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\""
            val r = "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\""
            val parts = linkedMapOf(
                "[Content_Types].xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Default Extension="png" ContentType="image/png"/><Default Extension="jpeg" ContentType="image/jpeg"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/><Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/></Types>""",
                "_rels/.rels" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>""",
                "word/_rels/document.xml.rels" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>${media.mapIndexed { i, m -> """<Relationship Id="rIdM${i + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/${m.first}"/>""" }.joinToString("")}</Relationships>""",
                "word/document.xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><w:document $w $r xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture"><w:body>$body<w:sectPr><w:pgSz w:w="$pageW" w:h="$pageH"${if (pageW > pageH) " w:orient=\"landscape\"" else ""}/><w:pgMar w:top="$margin" w:right="$margin" w:bottom="$margin" w:left="$margin" w:header="708" w:footer="708" w:gutter="0"/></w:sectPr></w:body></w:document>""",
                "word/styles.xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><w:styles $w><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii="Calibri" w:hAnsi="Calibri" w:eastAsia="Calibri" w:cs="Calibri"/><w:sz w:val="22"/><w:szCs w:val="22"/><w:lang w:val="en-US"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr><w:spacing w:after="160" w:line="259" w:lineRule="auto"/></w:pPr></w:pPrDefault></w:docDefaults><w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/><w:qFormat/></w:style>${DocxWriter.styleXml("Title")}${DocxWriter.styleXml("Heading1")}${DocxWriter.styleXml("Heading2")}${DocxWriter.styleXml("Heading3")}</w:styles>""",
            )
            val bytes = ByteArrayOutputStream()
            ZipOutputStream(bytes).use { zo ->
                for ((k, v) in parts) { zo.putNextEntry(ZipEntry(k)); zo.write(v.toByteArray()); zo.closeEntry() }
                for ((name, data) in media) { zo.putNextEntry(ZipEntry("word/media/$name")); zo.write(data); zo.closeEntry() }
            }
            return bytes.toByteArray()
        }
    }
}

/** Everything read from one .docx. The DOM and the blocks' elements are never changed; writing builds new text. */
class DocxContent(
    val pkg: DocxPackage,
    val mainPath: String,
    val dom: org.w3c.dom.Document,
    val body: Element,
    val blocks: List<Block>,
    val formats: FormatTable,
    val objs: List<DocObj>,
    val links: List<Element>,
    val rprs: List<Element>,
    val styles: DocStyles,
    val numbering: Numbering,
    val page: PageSetup,
    val maxId: Int,
    /** Every block as it was read, to tell changed ones from unchanged ones. */
    val originals: Set<Block>,
    /** The paragraph id that owns each original paragraph element (a split paragraph's other parts don't). */
    val owner: IdentityHashMap<Element, Int>,
    val hasStyles: Boolean,
    val hasNumbering: Boolean,
) {
    val dir: String = mainPath.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
    val relsPath: String = "${dir}_rels/${mainPath.substringAfterLast('/')}.rels"
}

object DocxReader {
    class NotWord(msg: String) : IOException(msg)

    private fun rels(bytes: ByteArray?): List<Triple<String, String, String>> {
        bytes ?: return emptyList()
        return Xml.parse(bytes).documentElement.kids().filter { it.tagName == "Relationship" }
            .map { Triple(it.getAttribute("Id"), it.getAttribute("Type"), it.getAttribute("Target")) }
    }

    /** [target] relative to the folder [dir] ("word/"), as a zip path. */
    internal fun resolve(dir: String, target: String): String {
        if (target.startsWith("/")) return target.drop(1)
        val parts = ArrayList(dir.split('/').filter { it.isNotEmpty() })
        for (p in target.split('/')) when (p) { ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1); ".", "" -> {}; else -> parts += p }
        return parts.joinToString("/")
    }

    fun read(pkg: DocxPackage): DocxContent {
        val root = rels(pkg.read("_rels/.rels"))
        val main = root.firstOrNull { it.second.endsWith("/officeDocument") }?.third?.let { resolve("", it) } ?: "word/document.xml"
        val xml = pkg.read(main) ?: throw NotWord("This isn't a Word document MockOpen can read")
        val dom = try { Xml.parse(xml) } catch (e: Exception) { throw NotWord("This Word file is damaged") }
        val body = dom.documentElement.kid("w:body") ?: throw NotWord("This Word file is written in a way MockOpen can't read yet")
        val dir = main.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        val docRels = rels(pkg.read("${dir}_rels/${main.substringAfterLast('/')}.rels"))
        val relTarget = docRels.associate { it.first to resolve(dir, it.third) }
        fun part(type: String) = docRels.firstOrNull { it.second.endsWith("/$type") }?.let { resolve(dir, it.third) }
        val stylesXml = part("styles")?.let { pkg.read(it) }
        val numberingXml = part("numbering")?.let { pkg.read(it) }
        return Parser(pkg, main, dom, body, relTarget, readStyles(stylesXml), readNumbering(numberingXml), stylesXml != null, numberingXml != null).run()
    }

    fun readStyles(bytes: ByteArray?): DocStyles {
        val map = LinkedHashMap<String, StyleDef>()
        var def: String? = null
        var size = 20
        if (bytes != null) runCatching {
            val root = Xml.parse(bytes).documentElement
            root.kid("w:docDefaults")?.kid("w:rPrDefault")?.kid("w:rPr")?.kid("w:sz")?.att()?.toIntOrNull()?.let { size = it }
            for (s in root.kids()) {
                if (s.tagName != "w:style" || s.getAttribute("w:type") != "paragraph") continue
                val id = s.getAttribute("w:styleId")
                if (s.getAttribute("w:default") == "1") def = id
                val rpr = s.kid("w:rPr")
                map[id] = StyleDef(
                    id, s.kid("w:name")?.att() ?: id, s.kid("w:basedOn")?.att(),
                    onOff(rpr?.kid("w:b")), onOff(rpr?.kid("w:i")), rpr?.kid("w:sz")?.att()?.toIntOrNull(),
                    rpr?.kid("w:color")?.att()?.takeIf { it != "auto" }, s.kid("w:pPr")?.kid("w:jc")?.att(),
                )
            }
        }
        return DocStyles(map, def, size)
    }

    fun readNumbering(bytes: ByteArray?): Numbering {
        val nums = HashMap<Int, Int>()
        val abs = HashMap<Int, Map<Int, Numbering.Level>>()
        if (bytes != null) runCatching {
            val root = Xml.parse(bytes).documentElement
            for (e in root.kids()) when (e.tagName) {
                "w:abstractNum" -> abs[e.getAttribute("w:abstractNumId").toIntOrNull() ?: continue] = e.kids().filter { it.tagName == "w:lvl" }.associate { l ->
                    (l.getAttribute("w:ilvl").toIntOrNull() ?: 0) to Numbering.Level(
                        l.kid("w:numFmt")?.att() ?: "decimal", l.kid("w:lvlText")?.att() ?: "", l.kid("w:start")?.att()?.toIntOrNull() ?: 1,
                    )
                }
                "w:num" -> nums[e.getAttribute("w:numId").toIntOrNull() ?: continue] = e.kid("w:abstractNumId")?.att()?.toIntOrNull() ?: continue
            }
        }
        return Numbering(nums, abs)
    }

    private class Parser(
        val pkg: DocxPackage, val main: String, val dom: org.w3c.dom.Document, val body: Element, val rels: Map<String, String>,
        val styles: DocStyles, val numbering: Numbering, val hasStyles: Boolean, val hasNumbering: Boolean,
    ) {
        val formats = FormatTable()
        val objs = ArrayList<DocObj>()
        val links = ArrayList<Element>()
        val rprs = ArrayList<Element>()
        val rprIndex = HashMap<String, Int>()
        val originals: MutableSet<Block> = java.util.Collections.newSetFromMap(IdentityHashMap())
        val owner = IdentityHashMap<Element, Int>()
        var id = 0

        fun run(): DocxContent {
            val blocks = blocks(body)
            val sect = body.kids().lastOrNull { it.tagName == "w:sectPr" }
            val page = sect?.let { s ->
                val sz = s.kid("w:pgSz"); val m = s.kid("w:pgMar")
                fun tw(e: Element?, a: String, d: Float) = e?.getAttribute(a)?.toFloatOrNull()?.div(20f) ?: d
                PageSetup(tw(sz, "w:w", 595f), tw(sz, "w:h", 842f), tw(m, "w:top", 72f), tw(m, "w:bottom", 72f), tw(m, "w:left", 72f), tw(m, "w:right", 72f))
            } ?: PageSetup()
            return DocxContent(pkg, main, dom, body, blocks, formats, objs, links, rprs, styles, numbering, page, id, originals, owner, hasStyles, hasNumbering)
        }

        fun blocks(parent: Element): List<Block> = parent.kids().mapNotNull { e ->
            when (e.tagName) {
                "w:p" -> para(e)
                "w:tbl" -> table(e)
                "w:tcPr", "w:trPr" -> null
                else -> Raw(++id, e, if (e.tagName == "w:sdt") e.textContent.trim() else "")
            }?.also { originals += it }
        }

        fun table(t: Element): Table {
            val grid = t.kid("w:tblGrid")?.kids()?.filter { it.tagName == "w:gridCol" }?.map { it.getAttribute("w:w").toIntOrNull() ?: 0 }.orEmpty()
            val rows = ArrayList<List<Cell>>()
            val srcs = ArrayList<List<Element>>()
            for (tr in t.kids().filter { it.tagName == "w:tr" }) {
                val tcs = tr.kids().filter { it.tagName == "w:tc" }
                srcs += tcs
                rows += tcs.map { tc ->
                    val pr = tc.kid("w:tcPr")
                    val vm = pr?.kid("w:vMerge")
                    Cell(
                        blocks(tc), pr?.kid("w:gridSpan")?.att()?.toIntOrNull() ?: 1,
                        vm != null && vm.getAttribute("w:val").let { it == "" || it == "continue" },
                        pr?.kid("w:shd")?.getAttribute("w:fill")?.takeIf { it.isNotEmpty() && it != "auto" },
                    )
                }
            }
            return Table(++id, rows, grid, t, srcs)
        }

        fun para(p: Element): Para {
            val ppr = p.kid("w:pPr")
            val num = ppr?.kid("w:numPr")
            val style = PStyle(
                ppr?.kid("w:pStyle")?.att(), num?.kid("w:numId")?.att()?.toIntOrNull()?.takeIf { it != 0 },
                num?.kid("w:ilvl")?.att()?.toIntOrNull() ?: 0, ppr?.kid("w:jc")?.att(),
            )
            val text = StringBuilder()
            val fmt = ArrayList<Int>()
            walk(p, -1, text, fmt)
            val para = Para(++id, text.toString(), fmt, style, p)
            owner[p] = para.id
            return para
        }

        fun hidden(xml: Element, link: Int, text: StringBuilder, fmt: MutableList<Int>, base: RunFormat = RunFormat()) {
            objs += DocObj(xml, false, null, 0f, 0f)
            text.append(Marks.HIDDEN); fmt += formats.intern(base.copy(link = link, obj = objs.size - 1))
        }

        fun walk(parent: Element, link: Int, text: StringBuilder, fmt: MutableList<Int>) {
            for (c in parent.kids()) when (c.tagName) {
                "w:pPr", "w:proofErr" -> {}
                "w:r" -> run(c, link, text, fmt)
                "w:hyperlink" -> {
                    links += c.cloneNode(false) as Element
                    walk(c, links.size - 1, text, fmt)
                }
                "w:ins", "w:smartTag", "w:customXml", "w:dir", "w:bdo" -> walk(c, link, text, fmt)
                "w:sdt" -> c.kid("w:sdtContent")?.let { walk(it, link, text, fmt) }
                else -> hidden(c, link, text, fmt)
            }
        }

        fun run(r: Element, link: Int, text: StringBuilder, fmt: MutableList<Int>) {
            val rpr = r.kid("w:rPr")
            val base = rpr?.let { e -> rprIndex.getOrPut(Xml.string(e)) { rprs += e; rprs.size - 1 } } ?: -1
            val u = rpr?.kid("w:u")
            val f = RunFormat(
                onOff(rpr?.kid("w:b")), onOff(rpr?.kid("w:i")), u?.let { it.getAttribute("w:val") != "none" }, onOff(rpr?.kid("w:strike")),
                rpr?.kid("w:sz")?.att()?.toIntOrNull(), rpr?.kid("w:color")?.att()?.takeIf { it != "auto" }, rpr?.kid("w:highlight")?.att(),
                base, link,
            )
            val plain = formats.intern(f)
            fun ch(c: Char) { text.append(c); fmt += plain }
            for (c in r.kids()) when (c.tagName) {
                "w:rPr", "w:lastRenderedPageBreak" -> {}
                "w:t" -> c.textContent.forEach { ch(if (it == '\n' || it == '\r') ' ' else it) }
                "w:tab", "w:ptab" -> ch('\t')
                "w:br" -> if (c.getAttribute("w:type").let { it == "" || it == "textWrapping" }) ch(Marks.LINE) else hidden(single(r, c), link, text, fmt, f)
                "w:cr" -> ch(Marks.LINE)
                "w:noBreakHyphen" -> ch('\u2011')
                "w:softHyphen" -> ch('\u00AD')
                "w:drawing", "w:pict", "w:object" -> {
                    val (img, w, h) = picture(c)
                    objs += DocObj(single(r, c), true, img, w, h)
                    text.append(Marks.OBJECT); fmt += formats.intern(f.copy(obj = objs.size - 1))
                }
                else -> hidden(single(r, c), link, text, fmt, f)
            }
        }

        /** A copy of run [r] holding only its properties and [child]. */
        fun single(r: Element, child: Element): Element {
            val copy = r.cloneNode(false) as Element
            r.kid("w:rPr")?.let { copy.appendChild(it.cloneNode(true)) }
            copy.appendChild(child.cloneNode(true))
            return copy
        }

        /** The picture's zip path and size in points, if [e] holds one. */
        fun picture(e: Element): Triple<String?, Float, Float> {
            val blip = e.find("a:blip")?.getAttribute("r:embed")?.ifEmpty { null } ?: e.find("v:imagedata")?.getAttribute("r:id")?.ifEmpty { null }
            val ext = e.find("wp:extent")
            var w = ext?.getAttribute("cx")?.toFloatOrNull()?.div(12700f) ?: 0f
            var h = ext?.getAttribute("cy")?.toFloatOrNull()?.div(12700f) ?: 0f
            if (ext == null) e.find("v:shape")?.getAttribute("style")?.let { st ->
                fun pt(k: String) = Regex("$k:\\s*([0-9.]+)pt").find(st)?.groupValues?.get(1)?.toFloatOrNull()
                w = pt("width") ?: 0f; h = pt("height") ?: 0f
            }
            return Triple(blip?.let { rels[it] }, w, h)
        }
    }
}

// ---------------------------------------------------------------- writing

/** Lists MockOpen added to a document (for the list buttons), written into numbering.xml on save. */
data class AddedNum(val numId: Int, val abstractId: Int, val bullet: Boolean)

class DocxWriter(private val c: DocxContent, private val addedStyles: Set<String>, private val addedNums: List<AddedNum>) {

    /** The changed parts of the package for [blocks]. */
    fun parts(blocks: List<Block>): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        out[c.mainPath] = document(blocks).toByteArray()
        var ct: String? = null
        var rels: String? = null
        fun addPart(name: String, relType: String, contentType: String) {
            ct = (ct ?: String(c.pkg.read("[Content_Types].xml") ?: ByteArray(0))).replace(
                "</Types>", "<Override PartName=\"/${c.dir}$name\" ContentType=\"$contentType\"/></Types>",
            )
            rels = (rels ?: String(c.pkg.read(c.relsPath) ?: "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"></Relationships>".toByteArray()))
                .replace("</Relationships>", "<Relationship Id=\"rIdMockOpen${name.substringBefore('.')}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/$relType\" Target=\"$name\"/></Relationships>")
        }
        if (addedStyles.isNotEmpty()) {
            val extra = addedStyles.joinToString("") { styleXml(it) }
            if (c.hasStyles) {
                val path = stylesPath()!!
                out[path] = appendToRoot(c.pkg.read(path)!!, extra, before = null).toByteArray()
            } else {
                out["${c.dir}styles.xml"] = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">$extra</w:styles>".toByteArray()
                addPart("styles.xml", "styles", "application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml")
            }
        }
        if (addedNums.isNotEmpty()) {
            val abstracts = addedNums.joinToString("") { abstractXml(it) }
            val nums = addedNums.joinToString("") { "<w:num w:numId=\"${it.numId}\"><w:abstractNumId w:val=\"${it.abstractId}\"/></w:num>" }
            if (c.hasNumbering) {
                val path = numberingPath()!!
                out[path] = appendToRoot(c.pkg.read(path)!!, nums, before = "w:num" to abstracts).toByteArray()
            } else {
                out["${c.dir}numbering.xml"] = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><w:numbering xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">$abstracts$nums</w:numbering>".toByteArray()
                addPart("numbering.xml", "numbering", "application/vnd.openxmlformats-officedocument.wordprocessingml.numbering+xml")
            }
        }
        ct?.let { out["[Content_Types].xml"] = it.toByteArray() }
        rels?.let { out[c.relsPath] = it.toByteArray() }
        return out
    }

    private fun relPath(type: String): String? = c.pkg.read(c.relsPath)?.let { b ->
        Xml.parse(b).documentElement.kids().firstOrNull { it.getAttribute("Type").endsWith("/$type") }?.let { DocxReader.resolve(c.dir, it.getAttribute("Target")) }
    }
    private fun stylesPath() = relPath("styles")
    private fun numberingPath() = relPath("numbering")

    /** The part's XML with [extra] added at the end of its root, and [before] (tag to text) put before the first such child. */
    private fun appendToRoot(bytes: ByteArray, extra: String, before: Pair<String, String>?): String {
        val root = Xml.parse(bytes).documentElement
        val sb = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\r\n")
        Xml.startTag(root, sb); sb.append('>')
        var placed = before == null
        val kids = root.childNodes
        for (k in 0 until kids.length) {
            val n = kids.item(k)
            if (!placed && n is Element && n.tagName == before!!.first) { sb.append(before.second); placed = true }
            Xml.write(n, sb)
        }
        if (!placed) sb.append(before!!.second)
        sb.append(extra).append("</").append(root.tagName).append('>')
        return sb.toString()
    }

    fun document(blocks: List<Block>): String {
        val sb = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\r\n")
        val root = c.dom.documentElement
        Xml.startTag(root, sb); sb.append('>')
        val kids = root.childNodes
        for (k in 0 until kids.length) {
            val n = kids.item(k)
            if (n === c.body) {
                Xml.startTag(c.body, sb); sb.append('>')
                blocks.forEach { block(it, sb) }
                sb.append("</w:body>")
            } else Xml.write(n, sb)
        }
        sb.append("</").append(root.tagName).append('>')
        return sb.toString()
    }

    private fun block(b: Block, sb: StringBuilder) {
        when {
            b in c.originals -> Xml.write(srcOf(b), sb)
            b is Para -> para(b, sb)
            b is Table -> table(b, sb)
            b is Raw -> Xml.write(b.src, sb)
        }
    }

    private fun srcOf(b: Block): Element = when (b) { is Para -> b.src!!; is Table -> b.src; is Raw -> b.src }

    private fun table(t: Table, sb: StringBuilder) {
        val cells = IdentityHashMap<Element, Cell>()
        t.cellSrc.forEachIndexed { r, row -> row.forEachIndexed { k, e -> t.rows.getOrNull(r)?.getOrNull(k)?.let { cells[e] = it } } }
        Xml.write(t.src, sb) { e, out ->
            val cell = cells[e] ?: return@write false
            Xml.startTag(e, out); out.append('>')
            e.kid("w:tcPr")?.let { Xml.write(it, out) }
            cell.blocks.forEach { block(it, out) }
            if (cell.blocks.lastOrNull() !is Para) out.append("<w:p/>")
            out.append("</w:tc>")
            true
        }
    }

    private fun para(p: Para, sb: StringBuilder) {
        val src = p.src
        sb.append("<w:p")
        src?.attributes?.let { a -> for (k in 0 until a.length) {
            val n = a.item(k); if (n.nodeName.startsWith("w14:")) continue
            sb.append(' ').append(n.nodeName).append("=\""); Xml.esc(n.nodeValue, true, sb); sb.append('"')
        } }
        sb.append('>')
        val ppr = (src?.kid("w:pPr")?.cloneNode(true) as Element?) ?: c.dom.createElement("w:pPr")
        if (src == null || c.owner[src] != p.id) ppr.kids().filter { it.tagName == "w:sectPr" }.forEach { ppr.removeChild(it) }
        set(ppr, "w:pStyle", PPR, p.style.styleId?.let { v -> { el("w:pStyle", "w:val" to v) } })
        set(ppr, "w:numPr", PPR, p.style.numId?.let { n -> { el("w:numPr").apply { appendChild(el("w:ilvl", "w:val" to "${p.style.ilvl}")); appendChild(el("w:numId", "w:val" to "$n")) } } })
        if (p.style.numId == null && src?.kid("w:pPr")?.kid("w:numPr") != null) {
            // The style may still put it in a list; numId 0 says "no list".
            set(ppr, "w:numPr", PPR) { el("w:numPr").apply { appendChild(el("w:numId", "w:val" to "0")) } }
        }
        set(ppr, "w:jc", PPR, p.style.jc?.let { v -> { el("w:jc", "w:val" to v) } })
        if (ppr.hasChildNodes()) Xml.write(ppr, sb)
        runs(p, sb)
        sb.append("</w:p>")
    }

    private fun runs(p: Para, sb: StringBuilder) {
        val n = p.text.length
        var openLink = -1
        var i = 0
        while (i < n) {
            val f = p.fmt[i]
            val rf = c.formats[f]
            if (rf.link != openLink) {
                if (openLink >= 0) sb.append("</w:hyperlink>")
                if (rf.link >= 0) { Xml.startTag(c.links[rf.link], sb); sb.append('>') }
                openLink = rf.link
            }
            if (rf.obj >= 0) { Xml.write(c.objs[rf.obj].xml, sb); i++; continue }
            var j = i + 1
            while (j < n && p.fmt[j] == f) j++
            run(p.text.substring(i, j), rf, sb)
            i = j
        }
        if (openLink >= 0) sb.append("</w:hyperlink>")
    }

    private fun run(text: String, f: RunFormat, sb: StringBuilder) {
        sb.append("<w:r>")
        val base = if (f.base >= 0) c.rprs[f.base] else null
        val rpr = (base?.cloneNode(true) as Element?) ?: c.dom.createElement("w:rPr")
        flag(rpr, "w:b", f.b, base); flag(rpr, "w:i", f.i, base); flag(rpr, "w:strike", f.strike, base)
        val baseU = base?.kid("w:u")?.let { it.getAttribute("w:val") != "none" }
        if (f.u != baseU) set(rpr, "w:u", RPR, f.u?.let { on -> { el("w:u", "w:val" to if (on) "single" else "none") } })
        if (rpr.hasChildNodes()) Xml.write(rpr, sb)
        val t = StringBuilder()
        fun flush() {
            if (t.isEmpty()) return
            sb.append("<w:t xml:space=\"preserve\">"); Xml.esc(t.toString(), false, sb); sb.append("</w:t>"); t.clear()
        }
        for (ch in text) when (ch) {
            '\t' -> { flush(); sb.append("<w:tab/>") }
            Marks.LINE -> { flush(); sb.append("<w:br/>") }
            '\u2011' -> { flush(); sb.append("<w:noBreakHyphen/>") }
            '\u00AD' -> { flush(); sb.append("<w:softHyphen/>") }
            Marks.HIDDEN, Marks.OBJECT -> {}
            else -> t.append(ch)
        }
        flush()
        sb.append("</w:r>")
    }

    private fun flag(rpr: Element, name: String, v: Boolean?, base: Element?) {
        if (v == onOff(base?.kid(name))) return
        set(rpr, name, RPR, v?.let { on -> { if (on) el(name) else el(name, "w:val" to "0") } })
    }

    private fun el(name: String, vararg attrs: Pair<String, String>): Element =
        c.dom.createElement(name).apply { attrs.forEach { (k, v) -> setAttribute(k, v) } }

    /** Replaces [parent]'s [name] children with [make]'s element (or none), placed in schema [order]. */
    private fun set(parent: Element, name: String, order: List<String>, make: (() -> Element)?) {
        parent.kids().filter { it.tagName == name }.forEach { parent.removeChild(it) }
        val e = make?.invoke() ?: return
        val at = order.indexOf(name)
        val before = parent.kids().firstOrNull { order.indexOf(it.tagName) > at }
        if (before != null) parent.insertBefore(e, before) else parent.appendChild(e)
    }

    companion object {
        private val PPR = listOf(
            "w:pStyle", "w:keepNext", "w:keepLines", "w:pageBreakBefore", "w:framePr", "w:widowControl", "w:numPr",
            "w:suppressLineNumbers", "w:pBdr", "w:shd", "w:tabs", "w:suppressAutoHyphens", "w:kinsoku", "w:wordWrap",
            "w:overflowPunct", "w:topLinePunct", "w:autoSpaceDE", "w:autoSpaceDN", "w:bidi", "w:adjustRightInd",
            "w:snapToGrid", "w:spacing", "w:ind", "w:contextualSpacing", "w:mirrorIndents", "w:suppressOverlap", "w:jc",
            "w:textDirection", "w:textAlignment", "w:textboxTightWrap", "w:outlineLvl", "w:divId", "w:cnfStyle", "w:rPr",
            "w:sectPr", "w:pPrChange",
        )
        private val RPR = listOf(
            "w:rStyle", "w:rFonts", "w:b", "w:bCs", "w:i", "w:iCs", "w:caps", "w:smallCaps", "w:strike", "w:dstrike",
            "w:outline", "w:shadow", "w:emboss", "w:imprint", "w:noProof", "w:snapToGrid", "w:vanish", "w:webHidden",
            "w:color", "w:spacing", "w:w", "w:kern", "w:position", "w:sz", "w:szCs", "w:highlight", "w:u", "w:effect",
            "w:bdr", "w:shd", "w:fitText", "w:vertAlign", "w:rtl", "w:cs", "w:em", "w:lang", "w:eastAsianLayout",
            "w:specVanish", "w:oMath",
        )

        /** Built-in definitions for the styles the Heading menu can add: Title, Heading1 to Heading3. */
        val ADDABLE = mapOf(
            "Title" to StyleDef("Title", "Title", null, null, null, 56, null, null),
            "Heading1" to StyleDef("Heading1", "heading 1", null, true, null, 32, "2F5496", null),
            "Heading2" to StyleDef("Heading2", "heading 2", null, true, null, 26, "2F5496", null),
            "Heading3" to StyleDef("Heading3", "heading 3", null, true, null, 24, "1F3763", null),
        )

        fun styleXml(id: String, name: String = ADDABLE[id.removePrefix("MockOpen")]?.name ?: id): String {
            val d = ADDABLE[id.removePrefix("MockOpen")] ?: return ""
            val lvl = d.name.removePrefix("heading ").toIntOrNull()
            return "<w:style w:type=\"paragraph\" w:styleId=\"$id\"><w:name w:val=\"$name\"/><w:next w:val=\"Normal\"/><w:qFormat/>" +
                "<w:pPr><w:keepNext/><w:spacing w:before=\"${if (lvl == null) 0 else 240}\" w:after=\"${if (lvl == null) 120 else 60}\"/>" +
                (if (lvl != null) "<w:outlineLvl w:val=\"${lvl - 1}\"/>" else "") + "</w:pPr><w:rPr>" +
                (if (d.b == true) "<w:b/>" else "") + (d.color?.let { "<w:color w:val=\"$it\"/>" } ?: "") +
                "<w:sz w:val=\"${d.size}\"/><w:szCs w:val=\"${d.size}\"/></w:rPr></w:style>"
        }

        fun abstractXml(n: AddedNum): String = buildString {
            append("<w:abstractNum w:abstractNumId=\"${n.abstractId}\"><w:multiLevelType w:val=\"hybridMultilevel\"/>")
            for (k in 0..2) {
                val text = if (n.bullet) listOf("•", "◦", "▪")[k] else "%${k + 1}."
                val fmt = if (n.bullet) "bullet" else listOf("decimal", "lowerLetter", "lowerRoman")[k]
                append("<w:lvl w:ilvl=\"$k\"><w:start w:val=\"1\"/><w:numFmt w:val=\"$fmt\"/><w:lvlText w:val=\"$text\"/><w:lvlJc w:val=\"left\"/>")
                append("<w:pPr><w:ind w:left=\"${720 * (k + 1)}\" w:hanging=\"360\"/></w:pPr></w:lvl>")
            }
            append("</w:abstractNum>")
        }
    }
}

/** List markers ("•", "1.", "a)") for every list paragraph in [blocks], counting as Word does. */
fun listMarkers(blocks: List<Block>, numbering: Numbering): Map<Int, String> {
    val out = HashMap<Int, String>()
    fun walk(list: List<Block>) {
        val counters = HashMap<Int, IntArray>()
        for (b in list) when (b) {
            is Para -> {
                val n = b.style.numId ?: continue
                val lvl = numbering.level(n, b.style.ilvl) ?: continue
                val c = counters.getOrPut(n) { IntArray(9) }
                val k = b.style.ilvl.coerceIn(0, 8)
                c[k] = if (c[k] == 0) lvl.start else c[k] + 1
                for (d in k + 1 until 9) c[d] = 0
                out[b.id] = if (lvl.fmt == "bullet") {
                    val t = lvl.text.firstOrNull()
                    if (t == null || t in '\uF000'..'\uF0FF' || t == 'o' || t == '§' || t == '·') listOf("•", "◦", "▪")[k % 3] else t.toString()
                } else {
                    var s = lvl.text.ifEmpty { "%${k + 1}." }
                    for (d in 0..k) {
                        val dl = numbering.level(n, d) ?: lvl
                        s = s.replace("%${d + 1}", number(if (c[d] == 0) dl.start else c[d], dl.fmt))
                    }
                    s
                }
            }
            is Table -> b.rows.forEach { r -> r.forEach { walk(it.blocks) } }
            is Raw -> {}
        }
    }
    walk(blocks)
    return out
}

private fun number(n: Int, fmt: String): String = when (fmt) {
    "lowerLetter" -> letters(n).lowercase()
    "upperLetter" -> letters(n)
    "lowerRoman" -> roman(n).lowercase()
    "upperRoman" -> roman(n)
    "none" -> ""
    else -> n.toString()
}
private fun letters(n: Int): String { val c = ('A' + (n - 1).mod(26)); return c.toString().repeat((n - 1) / 26 + 1) }
private fun roman(n: Int): String {
    var x = n; val sb = StringBuilder()
    for ((v, s) in listOf(1000 to "M", 900 to "CM", 500 to "D", 400 to "CD", 100 to "C", 90 to "XC", 50 to "L", 40 to "XL", 10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I")) while (x >= v) { sb.append(s); x -= v }
    return sb.toString()
}

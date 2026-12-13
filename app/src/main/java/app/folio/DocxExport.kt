package app.folio

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * A Word document saved as another kind of file: web page, Markdown, plain text, RTF or OpenDocument. The
 * document is first read into a small model of what each of them can say (headings, lists, runs of
 * bold, italic, underline, strike, colour and links, tables, pictures), then written out.
 */
object DocxExport {
    class Run(
        val text: String, val b: Boolean, val i: Boolean, val u: Boolean, val s: Boolean,
        /** RRGGBB, or null for the default. */
        val color: String?, val highlight: String?, val sizePt: Float, val href: String?,
    )
    class Pic(val name: String, val bytes: ByteArray, val mime: String, val wPt: Float, val hPt: Float)
    class ListInfo(val ordered: Boolean, val level: Int, val marker: String)
    sealed interface B
    /** [heading]: 0 for body text, -1 for Title, 1 to 9 for Heading n. */
    class P(val heading: Int, val list: ListInfo?, val align: String?, val runs: List<Run>, val pics: List<Pic>, val sizePt: Float) : B {
        val text get() = runs.joinToString("") { it.text }
    }
    class T(val rows: List<List<C>>) : B
    class C(val blocks: List<B>, val span: Int, val merged: Boolean, val fill: String?)

    // ---------- reading ----------

    fun model(d: DocxDoc): List<B> {
        val c = d.content
        val markers = listMarkers(d.blocks, d.numbering)
        val rels = rels(c)
        val pics = HashMap<String, Pic?>()
        fun pic(obj: DocObj): Pic? {
            val path = obj.image ?: return null
            return pics.getOrPut(path) {
                val ext = path.substringAfterLast('.', "").lowercase()
                val mime = when (ext) { "png" -> "image/png"; "jpg", "jpeg" -> "image/jpeg"; "gif" -> "image/gif"; "bmp" -> "image/bmp"; else -> null }
                val bytes = runCatching { c.pkg.read(path) }.getOrNull()
                if (mime == null || bytes == null) null else Pic(path.substringAfterLast('/'), bytes, mime, obj.wPt, obj.hPt)
            }
        }
        fun para(p: Para): P {
            val look = d.styles.look(p.style.styleId)
            val runs = ArrayList<Run>()
            val ps = ArrayList<Pic>()
            var i = 0
            while (i < p.text.length) {
                var j = i + 1
                while (j < p.text.length && p.fmt[j] == p.fmt[i]) j++
                val f = d.formats[p.fmt[i]]
                val sb = StringBuilder()
                for (k in i until j) when (val ch = p.text[k]) {
                    Marks.OBJECT -> c.objs.getOrNull(f.obj)?.let { o -> pic(o)?.let { ps += it } }
                    Marks.HIDDEN -> {}
                    else -> sb.append(ch)
                }
                if (sb.isNotEmpty()) {
                    val href = c.links.getOrNull(f.link)?.let { l ->
                        l.att("r:id")?.let { rels[it] } ?: l.att("w:anchor")?.let { "#$it" }
                    }
                    runs += Run(
                        sb.toString(), f.b ?: look.b, f.i ?: look.i, f.u == true, f.strike == true,
                        (f.color ?: look.color)?.takeIf { it.length == 6 && it.uppercase() != "000000" && it != "auto" },
                        f.highlight?.takeIf { it != "none" }, (f.size ?: look.size) / 2f, href,
                    )
                }
                i = j
            }
            val list = p.style.numId?.takeIf { markers.containsKey(p.id) }?.let { n ->
                ListInfo(!d.numbering.bullet(n), p.style.ilvl, markers[p.id] ?: "")
            }
            return P(d.styles.level(p.style.styleId), list, p.style.jc ?: look.jc, runs, ps, look.size / 2f)
        }
        fun block(b: Block): B? = when (b) {
            is Para -> para(b)
            is Table -> T(b.rows.map { row -> row.map { cell -> C(cell.blocks.mapNotNull(::block), cell.span, cell.merged, cell.fill) } })
            is Raw -> b.text.takeIf { it.isNotBlank() }?.let { P(0, null, null, listOf(Run(it, false, false, false, false, null, null, 11f, null)), emptyList(), 11f) }
        }
        return d.blocks.mapNotNull(::block)
    }

    private fun rels(c: DocxContent): Map<String, String> {
        val xml = runCatching { c.pkg.read(c.relsPath)?.toString(Charsets.UTF_8) }.getOrNull() ?: return emptyMap()
        val out = HashMap<String, String>()
        for (m in Regex("<Relationship\\b[^>]*>").findAll(xml)) {
            val tag = m.value
            val id = Regex("\\bId=\"([^\"]*)\"").find(tag)?.groupValues?.get(1) ?: continue
            val target = Regex("\\bTarget=\"([^\"]*)\"").find(tag)?.groupValues?.get(1) ?: continue
            if ("hyperlink" in tag) out[id] = unescape(target)
        }
        return out
    }

    private fun unescape(s: String) = s.replace("&quot;", "\"").replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    // ---------- plain text ----------

    fun text(m: List<B>): String = buildString {
        fun block(b: B, indent: String) {
            when (b) {
                is P -> {
                    append(indent)
                    b.list?.let { append("  ".repeat(it.level)).append(it.marker.ifEmpty { if (it.ordered) "1." else "-" }).append(' ') }
                    append(b.text.replace(Marks.LINE, '\n')).append('\n')
                }
                is T -> {
                    for (row in b.rows) append(indent).append(row.joinToString("\t") { c -> if (c.merged) "" else cellText(c) }).append('\n')
                    append('\n')
                }
            }
        }
        m.forEach { block(it, "") }
    }.trimEnd() + "\n"

    private fun cellText(c: C): String = c.blocks.joinToString(" ") { b -> if (b is P) b.text.replace(Marks.LINE, ' ') else "" }.trim()

    // ---------- Markdown ----------

    fun markdown(m: List<B>): String = buildString {
        var prevList = false
        for (b in m) {
            when (b) {
                is P -> {
                    val inList = b.list != null
                    if (!inList && prevList) append('\n')
                    when {
                        b.heading != 0 && b.list == null -> append("#".repeat(b.heading.coerceIn(1, 6))).append(' ').append(mdRuns(b.runs, plainHeading = true)).append("\n\n")
                        inList -> {
                            val l = b.list!!
                            val num = Regex("^\\d+").find(l.marker)?.value ?: "1"
                            append("    ".repeat(l.level)).append(if (l.ordered) "$num. " else "- ").append(mdRuns(b.runs)).append('\n')
                        }
                        b.text.isBlank() -> {}
                        else -> append(mdRuns(b.runs)).append("\n\n")
                    }
                    prevList = inList
                }
                is T -> {
                    if (prevList) append('\n')
                    prevList = false
                    val cols = b.rows.maxOfOrNull { r -> r.sumOf { it.span } } ?: 0
                    if (cols == 0) continue
                    fun row(r: List<C>): String {
                        val cells = ArrayList<String>()
                        for (c in r) { cells += if (c.merged) "" else cellText(c).replace("|", "\\|"); repeat(c.span - 1) { cells += "" } }
                        while (cells.size < cols) cells += ""
                        return "| " + cells.joinToString(" | ") + " |"
                    }
                    append(row(b.rows[0])).append('\n')
                    append("|" + " --- |".repeat(cols)).append('\n')
                    for (r in b.rows.drop(1)) append(row(r)).append('\n')
                    append('\n')
                }
            }
        }
    }.trimEnd() + "\n"

    private fun mdEscape(s: String) = s.replace("\\", "\\\\").replace("*", "\\*").replace("_", "\\_").replace("`", "\\`").replace("[", "\\[").replace("]", "\\]")

    private fun mdRuns(runs: List<Run>, plainHeading: Boolean = false): String = buildString {
        for (r in runs) {
            val lead = r.text.takeWhile { it == ' ' }; val trail = r.text.takeLastWhile { it == ' ' }
            val core = r.text.trim()
            if (core.isEmpty()) { append(r.text); continue }
            var t = mdEscape(core).replace(Marks.LINE.toString(), "  \n")
            if (!plainHeading) {
                if (r.s) t = "~~$t~~"
                if (r.i) t = "*$t*"
                if (r.b) t = "**$t**"
            }
            if (r.href != null) t = "[$t](${r.href.replace(")", "%29").replace(" ", "%20")})"
            append(lead).append(t).append(trail)
        }
    }

    // ---------- HTML ----------

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private val HIGHLIGHTS = mapOf(
        "yellow" to "FFFF00", "green" to "00FF00", "cyan" to "00FFFF", "magenta" to "FF00FF", "blue" to "0000FF", "red" to "FF0000",
        "darkBlue" to "000080", "darkCyan" to "008080", "darkGreen" to "008000", "darkMagenta" to "800080", "darkRed" to "800000",
        "darkYellow" to "808000", "darkGray" to "808080", "lightGray" to "C0C0C0", "black" to "000000", "white" to "FFFFFF",
    )

    fun html(m: List<B>, title: String): String = buildString {
        append("<!DOCTYPE html>\n<html>\n<head>\n<meta charset=\"utf-8\">\n<title>").append(esc(title)).append("</title>\n")
        append("<style>body{font-family:Calibri,Arial,sans-serif;max-width:46em;margin:2em auto;padding:0 1em;line-height:1.4}")
        append("table{border-collapse:collapse;margin:.6em 0}td{border:1px solid #9aa0a6;padding:4px 6px;vertical-align:top}img{max-width:100%}</style>\n</head>\n<body>\n")
        htmlBlocks(m, this)
        append("</body>\n</html>\n")
    }

    private fun htmlBlocks(m: List<B>, out: StringBuilder) {
        // open lists: (ordered, level)
        val open = ArrayList<Pair<Boolean, Int>>()
        fun closeTo(level: Int) {
            while (open.isNotEmpty() && open.last().second > level) { out.append("</li></").append(if (open.removeAt(open.lastIndex).first) "ol" else "ul").append(">\n") }
        }
        for (b in m) {
            if (b is P && b.list != null) {
                val l = b.list
                closeTo(l.level)
                val top = open.lastOrNull()
                if (top == null || top.second < l.level) {
                    out.append(if (l.ordered) "<ol>" else "<ul>"); open += l.ordered to l.level
                } else if (top.first != l.ordered) {
                    out.append("</li></").append(if (top.first) "ol" else "ul").append(">\n").append(if (l.ordered) "<ol>" else "<ul>")
                    open[open.lastIndex] = l.ordered to l.level
                } else out.append("</li>\n")
                out.append("<li>").append(htmlRuns(b.runs))
                b.pics.forEach { out.append(img(it)) }
                continue
            }
            closeTo(-1)
            when (b) {
                is P -> {
                    val tag = when (b.heading) { 0 -> "p"; -1 -> "h1"; else -> "h" + b.heading.coerceIn(1, 6) }
                    val style = when (b.align) { "center" -> " style=\"text-align:center\""; "right", "end" -> " style=\"text-align:right\""; "both" -> " style=\"text-align:justify\""; else -> "" }
                    b.pics.forEach { out.append("<p>").append(img(it)).append("</p>\n") }
                    if (b.runs.isNotEmpty() || b.pics.isEmpty()) out.append('<').append(tag).append(style).append('>').append(htmlRuns(b.runs).ifEmpty { "&nbsp;" }).append("</").append(tag).append(">\n")
                }
                is T -> {
                    out.append("<table>\n")
                    for (row in b.rows) {
                        out.append("<tr>")
                        for (c in row) {
                            out.append("<td")
                            if (c.span > 1) out.append(" colspan=\"").append(c.span).append('"')
                            c.fill?.takeIf { it.length == 6 }?.let { out.append(" style=\"background:#").append(it).append('"') }
                            out.append('>')
                            if (!c.merged) { val inner = StringBuilder(); htmlBlocks(c.blocks, inner); out.append(inner.toString().trim()) }
                            out.append("</td>")
                        }
                        out.append("</tr>\n")
                    }
                    out.append("</table>\n")
                }
            }
        }
        closeTo(-1)
    }

    private fun img(p: Pic): String {
        val w = if (p.wPt > 0) " width=\"${(p.wPt * 4 / 3).toInt()}\"" else ""
        return "<img src=\"data:${p.mime};base64,${Base64.getEncoder().encodeToString(p.bytes)}\"$w alt=\"\">"
    }

    private fun htmlRuns(runs: List<Run>): String = buildString {
        for (r in runs) {
            var t = esc(r.text).replace(Marks.LINE.toString(), "<br>")
            val css = buildList {
                r.color?.let { add("color:#$it") }
                r.highlight?.let { h -> (HIGHLIGHTS[h] ?: "FFFF00").let { add("background:#$it") } }
            }
            if (css.isNotEmpty()) t = "<span style=\"${css.joinToString(";")}\">$t</span>"
            if (r.s) t = "<s>$t</s>"
            if (r.u && r.href == null) t = "<u>$t</u>"
            if (r.i) t = "<em>$t</em>"
            if (r.b) t = "<strong>$t</strong>"
            if (r.href != null) t = "<a href=\"${esc(r.href)}\">$t</a>"
            append(t)
        }
    }

    // ---------- RTF ----------

    fun rtf(m: List<B>): String {
        val colors = LinkedHashMap<String, Int>()
        fun color(hex: String) = colors.getOrPut(hex.uppercase()) { colors.size + 1 }
        val body = StringBuilder()
        fun text(s: String) {
            for (ch in s) when {
                ch == '\\' || ch == '{' || ch == '}' -> body.append('\\').append(ch)
                ch == Marks.LINE -> body.append("\\line ")
                ch == '\t' -> body.append("\\tab ")
                ch.code in 32..126 -> body.append(ch)
                else -> body.append("\\u").append(ch.code.toShort().toInt()).append('?')
            }
        }
        fun runs(rs: List<Run>) {
            for (r in rs) {
                body.append('{')
                if (r.b) body.append("\\b")
                if (r.i) body.append("\\i")
                if (r.u || r.href != null) body.append("\\ul")
                if (r.s) body.append("\\strike")
                body.append("\\fs").append((r.sizePt * 2).toInt().coerceAtLeast(2))
                r.color?.let { body.append("\\cf").append(color(it)) }
                r.highlight?.let { h -> body.append("\\highlight").append(color(HIGHLIGHTS[h] ?: "FFFF00")) }
                body.append(' ')
                text(r.text)
                body.append('}')
            }
        }
        fun pict(p: Pic) {
            val blip = when (p.mime) { "image/png" -> "\\pngblip"; "image/jpeg" -> "\\jpegblip"; else -> return }
            body.append("{\\pict").append(blip)
            if (p.wPt > 0) body.append("\\picwgoal").append((p.wPt * 20).toInt()).append("\\pichgoal").append((p.hPt * 20).toInt())
            body.append('\n')
            p.bytes.forEachIndexed { i, x -> body.append("%02x".format(x.toInt() and 255)); if (i % 64 == 63) body.append('\n') }
            body.append("}")
        }
        fun para(p: P, inTable: Boolean) {
            body.append("\\pard\\plain")
            if (inTable) body.append("\\intbl")
            when (p.align) { "center" -> body.append("\\qc"); "right", "end" -> body.append("\\qr"); "both" -> body.append("\\qj") }
            if (p.heading != 0) body.append("\\outlinelevel").append((if (p.heading < 0) 0 else p.heading - 1).coerceIn(0, 8))
            body.append("\\sa120")
            p.list?.let { l ->
                val left = 360 * (l.level + 1)
                body.append("\\fi-360\\li").append(left).append(' ')
                text(l.marker.ifEmpty { if (l.ordered) "1." else "\u2022" }); body.append("\\tab")
            }
            body.append(' ')
            p.pics.forEach(::pict)
            runs(p.runs)
            if (!inTable) body.append("\\par\n")
        }
        fun table(t: T) {
            val cols = (t.rows.maxOfOrNull { r -> r.sumOf { it.span } } ?: 1).coerceAtLeast(1)
            val cw = 9000 / cols
            for (row in t.rows) {
                body.append("\\trowd\\trgaph108")
                var x = 0
                for (c in row) {
                    c.fill?.takeIf { it.length == 6 }?.let { body.append("\\clcbpat").append(color(it)) }
                    body.append("\\clbrdrt\\brdrs\\brdrw10\\clbrdrl\\brdrs\\brdrw10\\clbrdrb\\brdrs\\brdrw10\\clbrdrr\\brdrs\\brdrw10")
                    x += cw * c.span
                    body.append("\\cellx").append(x)
                }
                body.append('\n')
                for (c in row) {
                    val paras = if (c.merged) emptyList() else c.blocks.filterIsInstance<P>()
                    if (paras.isEmpty()) body.append("\\pard\\intbl ")
                    paras.forEachIndexed { i, p -> if (i > 0) body.append("\\par "); para(p, inTable = true) }
                    body.append("\\cell\n")
                }
                body.append("\\row\n")
            }
            body.append("\\pard\\par\n")
        }
        for (b in m) when (b) { is P -> para(b, false); is T -> table(b) }
        val head = StringBuilder("{\\rtf1\\ansi\\ansicpg1252\\deff0\\uc1{\\fonttbl{\\f0\\fswiss\\fcharset0 Calibri;}}\n{\\colortbl;")
        for (hex in colors.keys) head.append("\\red").append(hex.substring(0, 2).toInt(16)).append("\\green").append(hex.substring(2, 4).toInt(16)).append("\\blue").append(hex.substring(4, 6).toInt(16)).append(';')
        head.append("}\n\\viewkind4\\f0\n")
        return head.append(body).append("}\n").toString()
    }

    // ---------- OpenDocument (.odt) ----------

    fun odt(m: List<B>): ByteArray {
        val textStyles = LinkedHashMap<String, String>()   // properties -> name
        val paraStyles = LinkedHashMap<String, String>()
        val cellStyles = LinkedHashMap<String, String>()
        val pictures = LinkedHashMap<Pic, String>()
        fun x(s: String) = esc(s)
        fun textStyle(r: Run): String? {
            val p = buildString {
                if (r.b) append(" fo:font-weight=\"bold\" style:font-weight-asian=\"bold\" style:font-weight-complex=\"bold\"")
                if (r.i) append(" fo:font-style=\"italic\" style:font-style-asian=\"italic\" style:font-style-complex=\"italic\"")
                if (r.u || r.href != null) append(" style:text-underline-style=\"solid\" style:text-underline-width=\"auto\" style:text-underline-color=\"font-color\"")
                if (r.s) append(" style:text-line-through-style=\"solid\"")
                r.color?.let { append(" fo:color=\"#").append(it).append('"') }
                r.highlight?.let { h -> append(" fo:background-color=\"#").append(HIGHLIGHTS[h] ?: "FFFF00").append('"') }
                append(" fo:font-size=\"").append(r.sizePt).append("pt\"")
            }
            return textStyles.getOrPut(p) { "T${textStyles.size + 1}" }
        }
        fun paraStyle(p: P): String? {
            val align = when (p.align) { "center" -> "center"; "right", "end" -> "end"; "both" -> "justify"; else -> return null }
            return paraStyles.getOrPut(align) { "P${paraStyles.size + 1}" }
        }
        fun inline(s: String) = buildString {
            var spaces = 0
            fun flush() { if (spaces > 0) { append(' '); if (spaces > 1) append("<text:s text:c=\"${spaces - 1}\"/>"); spaces = 0 } }
            for (ch in s) when (ch) {
                ' ' -> spaces++
                '\t' -> { flush(); append("<text:tab/>") }
                Marks.LINE -> { flush(); append("<text:line-break/>") }
                else -> { flush(); append(x(ch.toString())) }
            }
            flush()
        }
        fun content(p: P) = buildString {
            for (pic in p.pics) {
                val name = pictures.getOrPut(pic) { "Pictures/${pictures.size + 1}_${pic.name.replace(Regex("[^A-Za-z0-9._-]"), "_")}" }
                val w = if (pic.wPt > 0) pic.wPt else 200f; val h = if (pic.hPt > 0) pic.hPt else 150f
                append("<draw:frame text:anchor-type=\"as-char\" svg:width=\"${w}pt\" svg:height=\"${h}pt\"><draw:image xlink:href=\"$name\" xlink:type=\"simple\" xlink:show=\"embed\" xlink:actuate=\"onLoad\"/></draw:frame>")
            }
            for (r in p.runs) {
                var t = "<text:span text:style-name=\"${textStyle(r)}\">${inline(r.text)}</text:span>"
                if (r.href != null) t = "<text:a xlink:type=\"simple\" xlink:href=\"${x(r.href)}\">$t</text:a>"
                append(t)
            }
        }
        fun para(p: P): String {
            val ps = paraStyle(p)
            return when {
                p.heading > 0 -> "<text:h text:style-name=\"${ps ?: "Heading_20_${p.heading.coerceIn(1, 6)}"}\" text:outline-level=\"${p.heading.coerceIn(1, 10)}\">${content(p)}</text:h>"
                p.heading < 0 -> "<text:p text:style-name=\"${ps ?: "Title"}\">${content(p)}</text:p>"
                else -> "<text:p text:style-name=\"${ps ?: "Standard"}\">${content(p)}</text:p>"
            }
        }
        fun blocks(list: List<B>): String = buildString {
            var i = 0
            while (i < list.size) {
                val b = list[i]
                if (b is P && b.list != null) {
                    // a run of list paragraphs, nested by level
                    var j = i
                    while (j < list.size && (list[j] as? P)?.list != null) j++
                    append(listXml(list.subList(i, j).map { it as P }, 0, ::para))
                    i = j; continue
                }
                when (b) {
                    is P -> append(para(b))
                    is T -> {
                        val cols = (b.rows.maxOfOrNull { r -> r.sumOf { it.span } } ?: 1).coerceAtLeast(1)
                        append("<table:table table:style-name=\"Tbl\"><table:table-column table:number-columns-repeated=\"$cols\"/>")
                        for (row in b.rows) {
                            append("<table:table-row>")
                            var used = 0
                            for (c in row) {
                                val cs = c.fill?.takeIf { it.length == 6 }?.let { f -> cellStyles.getOrPut(f) { "C${cellStyles.size + 1}" } } ?: "Cell"
                                append("<table:table-cell table:style-name=\"$cs\" office:value-type=\"string\"")
                                if (c.span > 1) append(" table:number-columns-spanned=\"${c.span}\"")
                                append('>')
                                val inner = if (c.merged) "" else blocks(c.blocks)
                                append(inner.ifEmpty { "<text:p/>" })
                                append("</table:table-cell>")
                                repeat(c.span - 1) { append("<table:covered-table-cell/>") }
                                used += c.span
                            }
                            repeat(cols - used) { append("<table:table-cell table:style-name=\"Cell\"><text:p/></table:table-cell>") }
                            append("</table:table-row>")
                        }
                        append("</table:table>")
                    }
                }
                i++
            }
        }
        val body = blocks(m)
        val ns = "xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\" xmlns:style=\"urn:oasis:names:tc:opendocument:xmlns:style:1.0\" " +
            "xmlns:text=\"urn:oasis:names:tc:opendocument:xmlns:text:1.0\" xmlns:table=\"urn:oasis:names:tc:opendocument:xmlns:table:1.0\" " +
            "xmlns:draw=\"urn:oasis:names:tc:opendocument:xmlns:drawing:1.0\" xmlns:fo=\"urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0\" " +
            "xmlns:xlink=\"http://www.w3.org/1999/xlink\" xmlns:svg=\"urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0\" office:version=\"1.2\""
        val auto = buildString {
            for ((p, n) in textStyles) append("<style:style style:name=\"$n\" style:family=\"text\"><style:text-properties$p/></style:style>")
            for ((a, n) in paraStyles) append("<style:style style:name=\"$n\" style:family=\"paragraph\" style:parent-style-name=\"Standard\"><style:paragraph-properties fo:text-align=\"$a\"/></style:style>")
            append("<style:style style:name=\"Tbl\" style:family=\"table\"><style:table-properties style:width=\"17cm\" table:align=\"margins\"/></style:style>")
            append("<style:style style:name=\"Cell\" style:family=\"table-cell\"><style:table-cell-properties fo:padding=\"0.1cm\" fo:border=\"0.5pt solid #9aa0a6\"/></style:style>")
            for ((f, n) in cellStyles) append("<style:style style:name=\"$n\" style:family=\"table-cell\"><style:table-cell-properties fo:padding=\"0.1cm\" fo:border=\"0.5pt solid #9aa0a6\" fo:background-color=\"#$f\"/></style:style>")
            append(listStyles())
        }
        val content = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<office:document-content $ns><office:automatic-styles>$auto</office:automatic-styles><office:body><office:text>$body</office:text></office:body></office:document-content>"
        val styles = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<office:document-styles $ns><office:styles>" +
            "<style:style style:name=\"Standard\" style:family=\"paragraph\"><style:paragraph-properties fo:margin-bottom=\"0.2cm\"/><style:text-properties fo:font-size=\"11pt\"/></style:style>" +
            "<style:style style:name=\"Title\" style:family=\"paragraph\" style:parent-style-name=\"Standard\"><style:text-properties fo:font-size=\"26pt\"/></style:style>" +
            (1..6).joinToString("") { n -> "<style:style style:name=\"Heading_20_$n\" style:display-name=\"Heading $n\" style:family=\"paragraph\" style:parent-style-name=\"Standard\" style:default-outline-level=\"$n\"><style:paragraph-properties fo:margin-top=\"0.4cm\"/><style:text-properties fo:font-size=\"${listOf(20, 16, 14, 13, 12, 11)[n - 1]}pt\" fo:font-weight=\"bold\"/></style:style>" } +
            "</office:styles></office:document-styles>"
        val manifest = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<manifest:manifest xmlns:manifest=\"urn:oasis:names:tc:opendocument:xmlns:manifest:1.0\" manifest:version=\"1.2\">" +
            "<manifest:file-entry manifest:full-path=\"/\" manifest:version=\"1.2\" manifest:media-type=\"application/vnd.oasis.opendocument.text\"/>" +
            "<manifest:file-entry manifest:full-path=\"content.xml\" manifest:media-type=\"text/xml\"/><manifest:file-entry manifest:full-path=\"styles.xml\" manifest:media-type=\"text/xml\"/>" +
            pictures.entries.joinToString("") { (p, n) -> "<manifest:file-entry manifest:full-path=\"$n\" manifest:media-type=\"${p.mime}\"/>" } +
            "</manifest:manifest>"
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            // The mimetype comes first and uncompressed, so other apps can tell the file's kind from its start.
            val mt = "application/vnd.oasis.opendocument.text".toByteArray()
            z.putNextEntry(ZipEntry("mimetype").apply { method = ZipEntry.STORED; size = mt.size.toLong(); compressedSize = mt.size.toLong(); crc = CRC32().apply { update(mt) }.value })
            z.write(mt); z.closeEntry()
            for ((name, data) in listOf("content.xml" to content.toByteArray(), "styles.xml" to styles.toByteArray(), "META-INF/manifest.xml" to manifest.toByteArray())) {
                z.putNextEntry(ZipEntry(name)); z.write(data); z.closeEntry()
            }
            for ((p, n) in pictures) { z.putNextEntry(ZipEntry(n)); z.write(p.bytes); z.closeEntry() }
        }
        return out.toByteArray()
    }

    /** List paragraphs (all with a list) as nested text:list elements, from [level] down. */
    private fun listXml(items: List<P>, level: Int, para: (P) -> String): String = buildString {
        if (items.isEmpty()) return@buildString
        val style = if (items.first().list!!.ordered) "LNum" else "LBul"
        append(if (level == 0) "<text:list text:style-name=\"$style\">" else "<text:list>")
        var i = 0
        while (i < items.size) {
            val p = items[i]
            if (p.list!!.level <= level) {
                append("<text:list-item>").append(para(p))
                var j = i + 1
                while (j < items.size && items[j].list!!.level > level) j++
                if (j > i + 1) append(listXml(items.subList(i + 1, j), level + 1, para))
                append("</text:list-item>")
                i = j
            } else {
                // deeper items with no parent at this level
                var j = i
                while (j < items.size && items[j].list!!.level > level) j++
                append("<text:list-item>").append(listXml(items.subList(i, j), level + 1, para)).append("</text:list-item>")
                i = j
            }
        }
        append("</text:list>")
    }

    private fun listStyles(): String = buildString {
        append("<text:list-style style:name=\"LBul\">")
        for (l in 1..10) append("<text:list-level-style-bullet text:level=\"$l\" text:bullet-char=\"${if (l % 2 == 1) "\u2022" else "\u25E6"}\"><style:list-level-properties text:list-level-position-and-space-mode=\"label-alignment\"><style:list-level-label-alignment text:label-followed-by=\"listtab\" fo:text-indent=\"-0.635cm\" fo:margin-left=\"${0.635 * l}cm\"/></style:list-level-properties></text:list-level-style-bullet>")
        append("</text:list-style><text:list-style style:name=\"LNum\">")
        for (l in 1..10) append("<text:list-level-style-number text:level=\"$l\" style:num-suffix=\".\" style:num-format=\"${if (l % 2 == 1) "1" else "a"}\"><style:list-level-properties text:list-level-position-and-space-mode=\"label-alignment\"><style:list-level-label-alignment text:label-followed-by=\"listtab\" fo:text-indent=\"-0.635cm\" fo:margin-left=\"${0.635 * l}cm\"/></style:list-level-properties></text:list-level-style-number>")
        append("</text:list-style>")
    }
}

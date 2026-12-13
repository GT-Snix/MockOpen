package app.folio

/**
 * Markdown, the common parts: headings, paragraphs, lists (with tasks), quotes, code blocks, tables,
 * rules, and inline bold, italic, strike, code and links. Plain Kotlin, so the JVM tests check it.
 */
object Markdown {
    sealed interface Block
    data class Heading(val level: Int, val text: String) : Block
    data class Para(val text: String) : Block
    data class Item(val text: String, val ordered: Int?, val task: Boolean?, val depth: Int) : Block
    data class Quote(val text: String) : Block
    data class Code(val text: String, val lang: String) : Block
    data class Table(val head: List<String>, val rows: List<List<String>>) : Block
    data object Rule : Block

    private val heading = Regex("^(#{1,6})\\s+(.*?)\\s*#*\\s*$")
    private val bullet = Regex("^(\\s*)([-*+])\\s+(\\[( |x|X)]\\s+)?(.*)$")
    private val number = Regex("^(\\s*)(\\d+)[.)]\\s+(.*)$")
    private val rule = Regex("^\\s*([-*_])(\\s*\\1){2,}\\s*$")
    private val tableSep = Regex("^\\s*\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?\\s*$")

    fun parse(src: String): List<Block> {
        val lines = src.replace("\r\n", "\n").split('\n')
        val out = ArrayList<Block>()
        var i = 0
        val para = StringBuilder()
        fun flush() { if (para.isNotBlank()) out += Para(para.toString().trim()); para.clear() }
        while (i < lines.size) {
            val l = lines[i]
            when {
                l.trimStart().startsWith("```") || l.trimStart().startsWith("~~~") -> {
                    flush()
                    val fence = l.trimStart().take(3); val lang = l.trimStart().drop(3).trim()
                    val code = ArrayList<String>(); i++
                    while (i < lines.size && !lines[i].trimStart().startsWith(fence)) { code += lines[i]; i++ }
                    out += Code(code.joinToString("\n"), lang)
                }
                l.isBlank() -> flush()
                heading.matches(l) -> { flush(); val m = heading.find(l)!!; out += Heading(m.groupValues[1].length, m.groupValues[2]) }
                rule.matches(l) -> { flush(); out += Rule }
                l.trimStart().startsWith(">") -> {
                    flush()
                    val q = ArrayList<String>()
                    while (i < lines.size && lines[i].trimStart().startsWith(">")) { q += lines[i].trimStart().removePrefix(">").trimStart(); i++ }
                    out += Quote(q.joinToString(" ")); continue
                }
                l.contains('|') && i + 1 < lines.size && tableSep.matches(lines[i + 1]) -> {
                    flush()
                    val head = cells(l); i += 2
                    val rows = ArrayList<List<String>>()
                    while (i < lines.size && lines[i].contains('|') && lines[i].isNotBlank()) { rows += cells(lines[i]); i++ }
                    out += Table(head, rows); continue
                }
                bullet.matches(l) -> {
                    flush(); val m = bullet.find(l)!!
                    val task = m.groupValues[4].takeIf { m.groupValues[3].isNotEmpty() }?.let { it.isNotBlank() }
                    out += Item(m.groupValues[5], null, task, m.groupValues[1].length / 2)
                }
                number.matches(l) -> { flush(); val m = number.find(l)!!; out += Item(m.groupValues[3], m.groupValues[2].toInt(), null, m.groupValues[1].length / 2) }
                else -> para.append(l.trim()).append(if (l.endsWith("  ")) "\n" else " ")
            }
            i++
        }
        flush()
        return out
    }

    private fun cells(l: String) = l.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }

    /** Inline pieces of a line, in order. */
    sealed interface Span
    data class Plain(val text: String) : Span
    data class Styled(val text: String, val bold: Boolean = false, val italic: Boolean = false, val strike: Boolean = false, val code: Boolean = false) : Span
    data class Link(val text: String, val url: String) : Span

    private val inline = Regex("`([^`]+)`|\\*\\*(.+?)\\*\\*|__(.+?)__|~~(.+?)~~|\\[([^]]+)]\\(([^)\\s]+)(?:\\s+\"[^\"]*\")?\\)|(?<![\\w*])\\*(?!\\s)(.+?)(?<!\\s)\\*(?!\\w)|(?<!\\w)_(?!\\s)(.+?)(?<!\\s)_(?!\\w)|(https?://[^\\s)]+)")

    fun spans(text: String): List<Span> {
        val out = ArrayList<Span>()
        var at = 0
        for (m in inline.findAll(text)) {
            if (m.range.first > at) out += Plain(text.substring(at, m.range.first))
            val g = m.groupValues
            out += when {
                g[1].isNotEmpty() -> Styled(g[1], code = true)
                g[2].isNotEmpty() -> Styled(g[2], bold = true)
                g[3].isNotEmpty() -> Styled(g[3], bold = true)
                g[4].isNotEmpty() -> Styled(g[4], strike = true)
                g[5].isNotEmpty() -> Link(g[5], g[6])
                g[7].isNotEmpty() -> Styled(g[7], italic = true)
                g[8].isNotEmpty() -> Styled(g[8], italic = true)
                else -> Link(g[9], g[9])
            }
            at = m.range.last + 1
        }
        if (at < text.length) out += Plain(text.substring(at))
        return out
    }

    /** The Markdown in [src] as a web page called [title]. */
    fun html(src: String, title: String): String = buildString {
        fun esc(t: String) = t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        fun inline(t: String) = spans(t).joinToString("") { s ->
            when (s) {
                is Plain -> esc(s.text).replace("\n", "<br>")
                is Link -> "<a href=\"${esc(s.url)}\">${esc(s.text)}</a>"
                is Styled -> {
                    var x = esc(s.text)
                    if (s.code) x = "<code>$x</code>"
                    if (s.strike) x = "<s>$x</s>"
                    if (s.italic) x = "<em>$x</em>"
                    if (s.bold) x = "<strong>$x</strong>"
                    x
                }
            }
        }
        append("<!DOCTYPE html>\n<html>\n<head>\n<meta charset=\"utf-8\">\n<title>").append(esc(title)).append("</title>\n")
        append("<style>body{font-family:-apple-system,Roboto,Arial,sans-serif;max-width:46em;margin:2em auto;padding:0 1em;line-height:1.5}")
        append("pre{background:#f4f4f4;padding:.8em;overflow:auto}code{background:#f4f4f4;padding:0 .2em}blockquote{border-left:3px solid #ccc;margin:0;padding-left:1em;color:#555}")
        append("table{border-collapse:collapse}th,td{border:1px solid #ccc;padding:4px 8px}</style>\n</head>\n<body>\n")
        val open = ArrayList<Pair<Boolean, Int>>() // (ordered, depth)
        fun closeTo(depth: Int) { while (open.isNotEmpty() && open.last().second > depth) append("</li></").append(if (open.removeAt(open.lastIndex).first) "ol" else "ul").append(">\n") }
        for (b in parse(src)) {
            if (b is Item) {
                closeTo(b.depth)
                val ordered = b.ordered != null
                val top = open.lastOrNull()
                fun start() = append(if (ordered) (if (b.ordered != 1) "<ol start=\"${b.ordered}\">" else "<ol>") else "<ul>")
                when {
                    top == null || top.second < b.depth -> { start(); open += ordered to b.depth }
                    top.first != ordered -> {
                        // a list of the other kind starts at the same depth
                        append("</li></").append(if (top.first) "ol" else "ul").append(">\n"); start()
                        open[open.lastIndex] = ordered to b.depth
                    }
                    else -> append("</li>\n")
                }
                append("<li>")
                b.task?.let { append("<input type=\"checkbox\" disabled").append(if (it) " checked" else "").append("> ") }
                append(inline(b.text))
                continue
            }
            closeTo(-1)
            when (b) {
                is Heading -> append("<h${b.level}>").append(inline(b.text)).append("</h${b.level}>\n")
                is Para -> append("<p>").append(inline(b.text)).append("</p>\n")
                is Quote -> append("<blockquote><p>").append(inline(b.text)).append("</p></blockquote>\n")
                is Code -> append("<pre><code").append(if (b.lang.isNotEmpty()) " class=\"language-${esc(b.lang)}\"" else "").append('>').append(esc(b.text)).append("</code></pre>\n")
                is Table -> {
                    append("<table>\n<tr>"); b.head.forEach { append("<th>").append(inline(it)).append("</th>") }; append("</tr>\n")
                    b.rows.forEach { r -> append("<tr>"); r.forEach { append("<td>").append(inline(it)).append("</td>") }; append("</tr>\n") }
                    append("</table>\n")
                }
                Rule -> append("<hr>\n")
                is Item -> {}
            }
        }
        closeTo(-1)
        append("</body>\n</html>\n")
    }
}

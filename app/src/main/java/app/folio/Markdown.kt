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
}

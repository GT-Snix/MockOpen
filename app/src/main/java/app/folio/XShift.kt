package app.folio

import org.w3c.dom.Element

/*
 * Inserting and deleting rows and columns in an Excel workbook. Everything that names a cell moves with it,
 * as Excel does it: formulas in every sheet, defined names, merged cells, column widths, hyperlinks,
 * conditional formats, data validation, filters, comments, pictures and charts, and tables' ranges.
 * A reference to a deleted cell becomes #REF!. The sheet in memory moves at once (SheetDoc); the saved
 * file's parts are shifted the same way when it is written (XlsxWriter).
 */
object XShift {
    /** [n] rows (or columns) inserted before index [at] when positive; -[n] of them deleted from [at] when negative. 0-based. */
    data class Op(val sheet: Int, val rows: Boolean, val at: Int, val n: Int)

    /** Where index [i] goes, or null when it is deleted. */
    fun map(i: Int, op: Op): Int? = when {
        i < op.at -> i
        op.n > 0 -> i + op.n
        i < op.at - op.n -> null
        else -> i + op.n
    }

    /** The span [a]..[b] afterwards: an insert inside it widens it, a delete shrinks it; null when all of it went. */
    fun span(a: Int, b: Int, op: Op): Pair<Int, Int>? {
        if (op.n > 0) return (if (a >= op.at) a + op.n else a) to (if (b >= op.at) b + op.n else b)
        val end = op.at - op.n
        val na = when { a < op.at -> a; a >= end -> a + op.n; else -> op.at }
        val nb = when { b < op.at -> b; b >= end -> b + op.n; else -> op.at - 1 }
        return if (na > nb) null else na to nb
    }

    private val end = Regex("^(\\$?)([A-Za-z]{0,3})(\\$?)([0-9]{0,7})$")

    /** A reference without its sheet ("B2", "\$A\$1:C9", "A:C", "3:5") afterwards; null when it was deleted. */
    fun ref(body: String, op: Op): String? {
        val ends = body.split(':')
        if (ends.size > 2) return body
        val ms = ends.map { end.find(it) ?: return body }
        val cols = ms.map { it.groupValues[2] }
        val rows = ms.map { it.groupValues[4] }
        if (ms.any { it.groupValues[2].isEmpty() && it.groupValues[4].isEmpty() }) return body
        val along = if (op.rows) rows else cols
        if (along.any { it.isEmpty() }) return body // whole columns don't move for a row change, and the other way round
        val idx = along.map { if (op.rows) it.toInt() - 1 else Addr.colIndex(it) }
        val a = idx[0]; val b = idx.getOrElse(1) { a }
        val (lo, hi) = span(minOf(a, b), maxOf(a, b), op) ?: return null
        val now = if (idx.size == 1) listOf(lo) else if (a <= b) listOf(lo, hi) else listOf(hi, lo)
        return ms.mapIndexed { i, m ->
            val (ca, col, ra, row) = m.destructured
            if (op.rows) "$ca$col$ra${now[i] + 1}" else "$ca${Csv.column(now[i])}$ra$row"
        }.joinToString(":")
    }

    /** A space-separated list of ranges afterwards, without the deleted ones; null when none is left. */
    fun sqref(list: String, op: Op): String? =
        list.split(' ').filter { it.isNotEmpty() }.mapNotNull { ref(it, op) }.joinToString(" ").ifEmpty { null }

    private val refRe = Regex("^((?:'(?:[^']|'')+'|[A-Za-z_][A-Za-z0-9_.]*)!)?(\\$?[A-Za-z]{1,3}\\$?[0-9]{1,7}(?::\\$?[A-Za-z]{1,3}\\$?[0-9]{1,7})?|\\$?[A-Za-z]{1,3}:\\$?[A-Za-z]{1,3}|\\$?[0-9]{1,7}:\\$?[0-9]{1,7})")
    private fun word(c: Char?) = c != null && (c.isLetterOrDigit() || c == '_' || c == '.')

    /**
     * Formula [src] (without "=") afterwards, for [op] on the sheet called [target]. [own] says whether the
     * formula lives on that sheet, so that references without a sheet name mean it. Text in quotes, names,
     * functions and table columns ("Table1[Price]") are left alone.
     */
    fun formula(src: String, own: Boolean, target: String, op: Op): String {
        val out = StringBuilder()
        var i = 0
        while (i < src.length) {
            val ch = src[i]
            when {
                ch == '"' -> {
                    var j = i + 1
                    while (j < src.length) { if (src[j] == '"') { if (src.getOrNull(j + 1) == '"') j += 2 else break } else j++ }
                    j = minOf(j + 1, src.length); out.append(src, i, j); i = j
                }
                ch == '[' -> {
                    var depth = 0; var j = i
                    while (j < src.length) { if (src[j] == '[') depth++ else if (src[j] == ']' && --depth == 0) break; j++ }
                    j = minOf(j + 1, src.length); out.append(src, i, j); i = j
                }
                ch == '#' -> { var j = i + 1; while (j < src.length && (src[j].isLetterOrDigit() || src[j] in "/!?")) j++; out.append(src, i, j); i = j }
                (ch.isLetterOrDigit() || ch == '$' || ch == '\'' || ch == '_') && !word(src.getOrNull(i - 1)) -> {
                    val m = refRe.find(src.substring(i))
                    val after = m?.let { src.getOrNull(i + it.value.length) }
                    if (m != null && !word(after) && after != '(' && after != '!') {
                        val sheet = m.groupValues[1]
                        val name = sheet.removeSuffix("!").let { if (it.startsWith("'")) it.substring(1, it.length - 1).replace("''", "'") else it }
                        val mine = if (sheet.isEmpty()) own else name.equals(target, true)
                        out.append(if (!mine) m.value else ref(m.groupValues[2], op)?.let { sheet + it } ?: "#REF!")
                        i += m.value.length
                    } else {
                        var j = i + 1
                        if (ch == '\'') { while (j < src.length && src[j] != '\'') j++; j = minOf(j + 1, src.length) }
                        else while (j < src.length && word(src[j])) j++
                        out.append(src, i, j); i = j
                    }
                }
                else -> { out.append(ch); i++ }
            }
        }
        return out.toString()
    }

    private fun local(e: Element) = e.tagName.substringAfter(':')

    private fun all(e: Element, out: MutableList<Element> = ArrayList()): List<Element> {
        for (k in e.kids()) { out += k; all(k, out) }
        return out
    }

    /** Shifts a worksheet's XML ([root] is its worksheet element) for [op] on it, called [name]. */
    fun sheet(root: Element, name: String, op: Op) {
        val kids = root.kids()
        kids.firstOrNull { local(it) == "dimension" }?.let { root.removeChild(it) } // optional; Excel works it out
        kids.firstOrNull { local(it) == "sheetViews" }?.kids()?.forEach { v -> v.kids().filter { local(it) == "selection" }.forEach { v.removeChild(it) } }
        kids.firstOrNull { local(it) == "sheetData" }?.let { data ->
            var r = -1
            for (row in data.kids().filter { local(it) == "row" }) {
                r = row.getAttribute("r").toIntOrNull()?.minus(1) ?: (r + 1)
                var c = -1
                val cells = row.kids().filter { local(it) == "c" }
                for (cell in cells) {
                    c = Addr.parse(cell.getAttribute("r"))?.second ?: (c + 1)
                    cell.setAttribute("r", Addr.name(r, c)) // every cell gets its address, so nothing relies on order
                }
                if (op.rows) {
                    val nr = map(r, op)
                    if (nr == null) { data.removeChild(row); continue }
                    row.setAttribute("r", "${nr + 1}")
                    for (cell in cells) cell.setAttribute("r", Addr.name(nr, Addr.parse(cell.getAttribute("r"))!!.second))
                } else {
                    row.setAttribute("r", "${r + 1}")
                    row.removeAttribute("spans")
                    for (cell in cells) {
                        val nc = map(Addr.parse(cell.getAttribute("r"))!!.second, op)
                        if (nc == null) row.removeChild(cell) else cell.setAttribute("r", Addr.name(r, nc))
                    }
                }
                for (cell in row.kids()) for (f in cell.kids().filter { local(it) == "f" }) {
                    f.getAttribute("ref").takeIf { it.isNotEmpty() }?.let { f.setAttribute("ref", ref(it, op) ?: it) }
                    if (f.textContent.isNotBlank()) f.textContent = formula(f.textContent, true, name, op)
                }
            }
        }
        if (!op.rows) kids.firstOrNull { local(it) == "cols" }?.let { cols ->
            for (col in cols.kids()) {
                val a = (col.getAttribute("min").toIntOrNull() ?: continue) - 1
                val b = (col.getAttribute("max").toIntOrNull() ?: continue) - 1
                val s = span(a, b, op)
                if (s == null) cols.removeChild(col) else { col.setAttribute("min", "${s.first + 1}"); col.setAttribute("max", "${s.second + 1}") }
            }
            if (cols.kids().isEmpty()) root.removeChild(cols)
        }
        // Everything else that names cells: merged cells, hyperlinks, conditional formats, validation, filters.
        for (part in root.kids().filter { local(it) !in setOf("sheetData", "cols", "sheetViews") }) {
            for (e in listOf(part) + all(part)) {
                if (e.parentNode == null) continue
                val gone = e.hasAttribute("ref") && ref(e.getAttribute("ref"), op).also { if (it != null) e.setAttribute("ref", it) } == null ||
                    e.hasAttribute("sqref") && sqref(e.getAttribute("sqref"), op).also { if (it != null) e.setAttribute("sqref", it) } == null
                if (gone) { e.parentNode.removeChild(e); continue }
                if (local(e) in setOf("formula", "formula1", "formula2") && e.textContent.isNotBlank()) e.textContent = formula(e.textContent, true, name, op)
                if (local(e) == "mergeCell" && e.getAttribute("ref").split(':').let { it.size == 2 && it[0].replace("$", "") == it[1].replace("$", "") }) e.parentNode.removeChild(e)
            }
        }
        for (list in root.kids().filter { local(it) in setOf("mergeCells", "hyperlinks", "dataValidations", "conditionalFormatting") }) {
            val n = list.kids().size
            if (n == 0 || local(list) == "conditionalFormatting" && list.kids().none { local(it) == "cfRule" }) root.removeChild(list)
            else if (list.hasAttribute("count")) list.setAttribute("count", "$n")
        }
    }

    /** A drawing's pictures and charts: their anchor corners move with their cells, onto the next row or column when theirs went. */
    fun drawing(root: Element, op: Op) {
        for (corner in all(root).filter { local(it) == "from" || local(it) == "to" }) {
            val e = corner.kids().firstOrNull { local(it) == if (op.rows) "row" else "col" } ?: continue
            val i = e.textContent.trim().toIntOrNull() ?: continue
            e.textContent = "${map(i, op) ?: op.at}"
        }
    }

    /** A sheet's comments: each moves with its cell, or goes with it. */
    fun comments(root: Element, op: Op) {
        for (c in all(root).filter { local(it) == "comment" }) {
            val r = ref(c.getAttribute("ref"), op)
            if (r == null) c.parentNode.removeChild(c) else c.setAttribute("ref", r)
        }
    }

    /** The old-style drawing that places comment boxes: each box follows its cell. */
    fun vml(xml: String, op: Op): String = Regex("<v:shape\\b[\\s\\S]*?</v:shape>").replace(xml) { m ->
        var s = m.value
        val tag = if (op.rows) "x:Row" else "x:Column"
        val at = Regex("<$tag>(\\d+)</$tag>").find(s)
        if (at != null) {
            val n = map(at.groupValues[1].toInt(), op) ?: return@replace ""
            s = s.replace(at.value, "<$tag>$n</$tag>")
        }
        Regex("<x:Anchor>([^<]*)</x:Anchor>").find(s)?.let { a ->
            val v = a.groupValues[1].split(',').map { it.trim() }.toMutableList()
            if (v.size == 8) {
                for (k in if (op.rows) listOf(2, 6) else listOf(0, 4)) v[k].toIntOrNull()?.let { v[k] = "${map(it, op) ?: op.at}" }
                s = s.replace(a.value, "<x:Anchor>${v.joinToString(", ")}</x:Anchor>")
            }
        }
        s
    }

    /** A table's range and its filter. */
    fun table(root: Element, op: Op) {
        for (e in listOf(root) + all(root)) if (e.hasAttribute("ref")) ref(e.getAttribute("ref"), op)?.let { e.setAttribute("ref", it) }
    }

    /** A chart's data ranges ("Sheet1!\$B\$2:\$B\$9"). */
    fun chart(root: Element, name: String, op: Op) {
        for (f in all(root).filter { local(it) == "f" }) f.textContent = formula(f.textContent, false, name, op)
    }
}

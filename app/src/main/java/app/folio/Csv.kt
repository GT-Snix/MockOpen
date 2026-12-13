package app.folio

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** CSV read and written as RFC 4180 says: quotes around cells holding the separator, quotes or line breaks. */
object Csv {
    /** The separator a file uses: tab for .tsv; otherwise whichever of , ; tab is most common in its first lines, outside quotes. */
    fun separator(text: String, name: String): Char {
        if (name.endsWith(".tsv", true)) return '\t'
        val sample = text.take(4000)
        var inQ = false
        val counts = mutableMapOf(',' to 0, ';' to 0, '\t' to 0)
        for (ch in sample) { if (ch == '"') inQ = !inQ else if (!inQ && ch in counts) counts[ch] = counts[ch]!! + 1 }
        return counts.maxBy { it.value }.takeIf { it.value > 0 }?.key ?: ','
    }

    fun parse(text: String, sep: Char): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var i = 0; var inQ = false
        while (i < text.length) {
            val ch = text[i]
            when {
                inQ && ch == '"' && text.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
                ch == '"' && (inQ || cell.isEmpty()) -> inQ = !inQ
                !inQ && ch == sep -> { row += cell.toString(); cell.clear() }
                !inQ && ch == '\n' -> { row += cell.toString(); cell.clear(); rows += row; row = ArrayList() }
                !inQ && ch == '\r' -> {}
                else -> cell.append(ch)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row += cell.toString(); rows += row }
        return rows
    }

    fun write(rows: List<List<String>>, sep: Char): String = rows.joinToString("\n") { r ->
        r.joinToString(sep.toString()) { c ->
            if (c.any { it == sep || it == '"' || it == '\n' || it == '\r' } || c != c.trim()) "\"" + c.replace("\"", "\"\"") + "\"" else c
        }
    } + if (rows.isNotEmpty()) "\n" else ""

    /** "A", "B" ... "Z", "AA" ... for column [i]. */
    fun column(i: Int): String { var n = i + 1; val sb = StringBuilder(); while (n > 0) { n--; sb.insert(0, 'A' + n % 26); n /= 26 }; return sb.toString() }

    fun number(s: String): Double? = s.trim().replace(",", "").removePrefix("$").removeSuffix("%").toDoubleOrNull()
}

/** An open CSV file as a grid of cells, with undo. Rows are padded to the same length when shown, not when saved. */
class GridDoc(uri: Uri?, name: String, rows: List<List<String>>, val sep: Char, val format: TextFormat) {
    var uri by mutableStateOf(uri)
    var name by mutableStateOf(name)
    var rows by mutableStateOf(rows); private set
    private var saved by mutableStateOf(rows)
    val dirty: Boolean get() = rows != saved
    private val undoStack = ArrayDeque<List<List<String>>>()
    private val redoStack = ArrayDeque<List<List<String>>>()
    var canUndo by mutableStateOf(false); private set
    var canRedo by mutableStateOf(false); private set
    val columns: Int get() = maxOf(1, rows.maxOfOrNull { it.size } ?: 1)

    fun cell(r: Int, c: Int) = rows.getOrNull(r)?.getOrNull(c) ?: ""

    private fun apply(new: List<List<String>>) {
        if (new == rows) return
        undoStack.addLast(rows); if (undoStack.size > 200) undoStack.removeFirst()
        redoStack.clear(); rows = new; canUndo = true; canRedo = false
    }
    fun undo() { undoStack.removeLastOrNull()?.let { redoStack.addLast(rows); rows = it; canUndo = undoStack.isNotEmpty(); canRedo = true } }
    fun redo() { redoStack.removeLastOrNull()?.let { undoStack.addLast(rows); rows = it; canRedo = redoStack.isNotEmpty(); canUndo = true } }

    fun set(r: Int, c: Int, v: String) {
        if (cell(r, c) == v) return
        val grid = rows.toMutableList()
        while (grid.size <= r) grid += emptyList<String>()
        grid[r] = grid[r].toMutableList().also { row -> while (row.size <= c) row += ""; row[c] = v }
        apply(grid)
    }
    fun insertRow(at: Int) = apply(rows.toMutableList().also { it.add(at.coerceIn(0, it.size), List(columns) { "" }) })
    fun deleteRow(r: Int) { if (r in rows.indices) apply(rows.filterIndexed { i, _ -> i != r }) }
    fun insertColumn(at: Int) = apply(rows.map { row -> row.toMutableList().also { while (it.size < at) it += ""; it.add(at.coerceAtMost(it.size), "") } })
    fun deleteColumn(c: Int) = apply(rows.map { row -> row.filterIndexed { i, _ -> i != c } })

    /** Sorts by column [c], numbers by value and text alphabetically, keeping a [header] row on top. */
    fun sort(c: Int, ascending: Boolean, header: Boolean) {
        val head = if (header) rows.take(1) else emptyList()
        val body = rows.drop(head.size)
        val cmp = Comparator<List<String>> { a, b ->
            val x = a.getOrElse(c) { "" }; val y = b.getOrElse(c) { "" }
            val nx = Csv.number(x); val ny = Csv.number(y)
            when {
                nx != null && ny != null -> nx.compareTo(ny)
                nx != null -> -1
                ny != null -> 1
                else -> x.compareTo(y, ignoreCase = true)
            }
        }
        apply(head + body.sortedWith(if (ascending) cmp else cmp.reversed()))
    }

    /** Whether the first row looks like column names: text above at least one number. */
    val hasHeader: Boolean get() = rows.size > 1 && rows[0].none { Csv.number(it) != null } && rows.drop(1).take(20).any { r -> r.any { Csv.number(it) != null } }

    fun text(): String = Csv.write(rows, sep)
    fun markSaved() { saved = rows }
}

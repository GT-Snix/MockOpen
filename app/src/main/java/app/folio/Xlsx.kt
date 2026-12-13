package app.folio

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.w3c.dom.Element
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.math.floor

/*
 * Excel (.xlsx) workbooks: sheets of cells read into memory, shown with their number formats, edited
 * cell by cell, and saved by changing only the cells that changed in each sheet's XML. Formulas are
 * worked out again (Formula.kt) only when something they depend on changed; otherwise the value Excel
 * saved is shown. Saved files also ask Excel to recalculate everything when it opens them.
 */

/** One cell: its value, its formula (without "="), and its style index in the workbook's cellXfs. */
data class XCell(val value: CellValue, val formula: String? = null, val style: Int = 0)

/** How a style looks: its number format, bold/italic, fill and text colour (RRGGBB), alignment. */
data class XStyle(val numFmt: String = "General", val bold: Boolean = false, val italic: Boolean = false, val fill: String? = null, val color: String? = null, val align: String? = null)

class XSheet(val name: String, val path: String, val cells: MutableMap<Long, XCell>, var widths: Map<Int, Float>, val hidden: Boolean) {
    var rows = 0; private set
    var cols = 0; private set
    fun measure() {
        var r = 0; var c = 0
        for ((k, v) in cells) if (v.value != CellValue.Empty || v.formula != null || v.style != 0) { r = maxOf(r, Addr.row(k) + 1); c = maxOf(c, Addr.col(k) + 1) }
        rows = r; cols = c
    }
}

class XlsxBook(val pkg: DocxPackage, val sheets: MutableList<XSheet>, val styles: List<XStyle>, val workbookPath: String)

object XlsxReader {
    private val BUILTIN = mapOf(
        0 to "General", 1 to "0", 2 to "0.00", 3 to "#,##0", 4 to "#,##0.00", 9 to "0%", 10 to "0.00%", 11 to "0.00E+00",
        12 to "# ?/?", 13 to "# ??/??", 14 to "m/d/yyyy", 15 to "d-mmm-yy", 16 to "d-mmm", 17 to "mmm-yy", 18 to "h:mm AM/PM",
        19 to "h:mm:ss AM/PM", 20 to "h:mm", 21 to "h:mm:ss", 22 to "m/d/yyyy h:mm", 37 to "#,##0 ;(#,##0)", 38 to "#,##0 ;(#,##0)",
        39 to "#,##0.00;(#,##0.00)", 40 to "#,##0.00;(#,##0.00)", 44 to "_(\$* #,##0.00_)", 45 to "mm:ss", 46 to "[h]:mm:ss",
        47 to "mm:ss.0", 48 to "##0.0E+0", 49 to "@",
    )

    private fun local(e: Element) = e.tagName.substringAfter(':')
    private fun Element.kidsL(name: String) = kids().filter { local(it) == name }
    private fun Element.kidL(name: String) = kids().firstOrNull { local(it) == name }

    private fun rels(pkg: DocxPackage, path: String): Map<String, String> {
        val dir = path.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        val bytes = pkg.read("${dir}_rels/${path.substringAfterLast('/')}.rels") ?: return emptyMap()
        return Xml.parse(bytes).documentElement.kids().associate { it.getAttribute("Id") to DocxReader.resolve(dir, it.getAttribute("Target")) }
    }

    fun read(pkg: DocxPackage): XlsxBook {
        val root = pkg.read("_rels/.rels")?.let { Xml.parse(it).documentElement.kids() }.orEmpty()
        val wbPath = root.firstOrNull { it.getAttribute("Type").endsWith("/officeDocument") }?.getAttribute("Target")?.let { DocxReader.resolve("", it) } ?: "xl/workbook.xml"
        val wb = pkg.read(wbPath)?.let { try { Xml.parse(it).documentElement } catch (e: Exception) { null } } ?: throw IOException("This isn't an Excel workbook MockOpen can read")
        val r = rels(pkg, wbPath)
        val relTypes = pkg.read("${wbPath.substringBeforeLast('/')}/_rels/${wbPath.substringAfterLast('/')}.rels")?.let { b ->
            Xml.parse(b).documentElement.kids().associate { it.getAttribute("Type").substringAfterLast('/') to DocxReader.resolve(wbPath.substringBeforeLast('/') + "/", it.getAttribute("Target")) }
        }.orEmpty()
        val shared = relTypes["sharedStrings"]?.let { pkg.read(it) }?.let { strings(it) }.orEmpty()
        val styles = relTypes["styles"]?.let { pkg.read(it) }?.let { styles(it) }.orEmpty()
        val sheets = wb.kidL("sheets")?.kidsL("sheet").orEmpty().mapNotNull { s ->
            val path = r[s.getAttribute("r:id")] ?: return@mapNotNull null
            val bytes = pkg.read(path) ?: return@mapNotNull null
            if (bytes.size > 40_000_000) throw IOException("A sheet in this workbook is too big for MockOpen")
            if (!path.contains("worksheets")) return@mapNotNull null // chart sheets
            sheet(s.getAttribute("name"), path, bytes, shared, s.getAttribute("state").let { it == "hidden" || it == "veryHidden" })
        }
        if (sheets.isEmpty()) throw IOException("This workbook has no sheets MockOpen can show")
        return XlsxBook(pkg, sheets.toMutableList(), styles.ifEmpty { listOf(XStyle()) }, wbPath)
    }

    private fun text(si: Element): String {
        val sb = StringBuilder()
        fun walk(e: Element) { for (k in e.kids()) when (local(k)) { "t" -> sb.append(k.textContent); "rPh" -> {}; else -> walk(k) } }
        walk(si)
        return sb.toString()
    }

    fun strings(bytes: ByteArray): List<String> = Xml.parse(bytes).documentElement.kidsL("si").map { text(it) }

    fun styles(bytes: ByteArray): List<XStyle> {
        val root = Xml.parse(bytes).documentElement
        val fmts = HashMap(BUILTIN)
        root.kidL("numFmts")?.kidsL("numFmt")?.forEach { fmts[it.getAttribute("numFmtId").toIntOrNull() ?: return@forEach] = it.getAttribute("formatCode") }
        fun rgb(e: Element?) = e?.getAttribute("rgb")?.takeIf { it.length >= 6 }?.takeLast(6)
        val fonts = root.kidL("fonts")?.kidsL("font").orEmpty().map { f ->
            Triple(f.kidL("b")?.let { it.getAttribute("val") != "0" } ?: false, f.kidL("i")?.let { it.getAttribute("val") != "0" } ?: false, rgb(f.kidL("color")))
        }
        val fills = root.kidL("fills")?.kidsL("fill").orEmpty().map { f -> f.kidL("patternFill")?.takeIf { it.getAttribute("patternType") == "solid" }?.kidL("fgColor")?.let { rgb(it) } }
        return root.kidL("cellXfs")?.kidsL("xf").orEmpty().map { x ->
            val font = fonts.getOrNull(x.getAttribute("fontId").toIntOrNull() ?: 0)
            XStyle(
                fmts[x.getAttribute("numFmtId").toIntOrNull() ?: 0] ?: "General", font?.first ?: false, font?.second ?: false,
                fills.getOrNull(x.getAttribute("fillId").toIntOrNull() ?: 0), font?.third?.takeIf { it != "000000" },
                x.kidL("alignment")?.getAttribute("horizontal")?.ifEmpty { null },
            )
        }
    }

    fun sheet(name: String, path: String, bytes: ByteArray, shared: List<String>, hidden: Boolean): XSheet {
        val root = Xml.parse(bytes).documentElement
        val cells = HashMap<Long, XCell>()
        val widths = HashMap<Int, Float>()
        root.kidL("cols")?.kidsL("col")?.forEach { c ->
            val w = c.getAttribute("width").toFloatOrNull() ?: return@forEach
            val hid = c.getAttribute("hidden") == "1"
            val a = (c.getAttribute("min").toIntOrNull() ?: 1) - 1; val b = minOf((c.getAttribute("max").toIntOrNull() ?: 1) - 1, a + 200)
            for (i in a..b) widths[i] = if (hid) 0f else w
        }
        val masters = HashMap<String, Triple<Int, Int, String>>()
        val pendingShared = ArrayList<Pair<Long, String>>()
        var rowIndex = -1
        for (row in root.kidL("sheetData")?.kidsL("row").orEmpty()) {
            rowIndex = row.getAttribute("r").toIntOrNull()?.minus(1) ?: (rowIndex + 1)
            var colIndex = -1
            for (c in row.kidsL("c")) {
                val pos = Addr.parse(c.getAttribute("r"))
                val r = pos?.first ?: rowIndex
                val col = pos?.second ?: (colIndex + 1)
                colIndex = col
                val t = c.getAttribute("t")
                val v = c.kidL("v")?.textContent
                val f = c.kidL("f")
                val value: CellValue = when (t) {
                    "s" -> v?.toIntOrNull()?.let { shared.getOrNull(it) }?.let { CellValue.Text(it) } ?: CellValue.Empty
                    "inlineStr" -> CellValue.Text(c.kidL("is")?.let { text(it) } ?: "")
                    "str" -> CellValue.Text(v ?: "")
                    "b" -> CellValue.Bool(v == "1")
                    "e" -> CellValue.Err(v ?: "#VALUE!")
                    "d" -> v?.let { CellValue.Text(it) } ?: CellValue.Empty
                    else -> v?.toDoubleOrNull()?.let { CellValue.Num(it) } ?: CellValue.Empty
                }
                val key = Addr.key(r, col)
                var formula = f?.textContent?.takeIf { it.isNotBlank() }
                if (f != null && f.getAttribute("t") == "shared") {
                    val si = f.getAttribute("si")
                    if (formula != null) masters[si] = Triple(r, col, formula)
                    else pendingShared += key to si
                }
                // A formula saved without its result (some tools do that) is worked out on opening.
                val noResult = f != null && v.isNullOrEmpty() && t != "inlineStr"
                cells[key] = XCell(if (noResult) CellValue.Err("#CALC") else value, formula, c.getAttribute("s").toIntOrNull() ?: 0)
            }
        }
        for ((key, si) in pendingShared) {
            val (mr, mc, mf) = masters[si] ?: continue
            cells[key] = cells.getValue(key).copy(formula = Formula.shift(mf, Addr.row(key) - mr, Addr.col(key) - mc))
        }
        return XSheet(name, path, cells, widths, hidden).also { it.measure() }
    }

    /** A new workbook with one empty sheet called Sheet1. */
    fun blank(): ByteArray = fromRows(emptyList())

    /** Plain numbers (not ones with leading zeros, like a postcode) are stored as numbers, the rest as text. */
    private val plainNumber = Regex("^-?(0|[1-9]\\d{0,14})(\\.\\d+)?$")

    /**
     * A new workbook with one sheet, [sheet], holding [rows] (a CSV's cells, say): numbers as numbers, and
     * everything else as text exactly as it was, so nothing is turned into a date or loses its zeros.
     */
    fun fromRows(rows: List<List<String>>, sheet: String = "Sheet1"): ByteArray {
        val data = StringBuilder()
        rows.forEachIndexed { r, row ->
            if (row.all { it.isEmpty() }) return@forEachIndexed
            data.append("<row r=\"").append(r + 1).append("\">")
            row.forEachIndexed { c, v ->
                if (v.isEmpty()) return@forEachIndexed
                val ref = Addr.name(r, c)
                if (plainNumber.matches(v)) data.append("<c r=\"").append(ref).append("\"><v>").append(v).append("</v></c>")
                else {
                    val clean = v.filter { it == '\t' || it == '\n' || it == '\r' || it >= ' ' }
                    data.append("<c r=\"").append(ref).append("\" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
                    Xml.esc(clean, false, data)
                    data.append("</t></is></c>")
                }
            }
            data.append("</row>")
        }
        val name = StringBuilder().also { Xml.esc(sheet.take(31).replace(Regex("[\\\\/?*\\[\\]:]"), "_").ifBlank { "Sheet1" }, true, it) }.toString()
        val parts = linkedMapOf(
            "[Content_Types].xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/><Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/></Types>""",
            "_rels/.rels" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>""",
            "xl/workbook.xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="$name" sheetId="1" r:id="rId1"/></sheets><calcPr calcId="191029" fullCalcOnLoad="1"/></workbook>""",
            "xl/_rels/workbook.xml.rels" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/></Relationships>""",
            "xl/worksheets/sheet1.xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>$data</sheetData></worksheet>""",
            "xl/styles.xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><fonts count="1"><font><sz val="11"/><name val="Calibri"/></font></fonts><fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills><borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders><cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs><cellXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/></cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>""",
        )
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> for ((k, v) in parts) { z.putNextEntry(ZipEntry(k)); z.write(v.toByteArray()); z.closeEntry() } }
        return out.toByteArray()
    }
}

/** Number formats as Excel shows them: General, decimals, thousands, %, currency text, and dates. */
object NumFormat {
    private val dateTokens = Regex("(?i)(yyyy|yy|mmmmm|mmmm|mmm|mm|m|dddd|ddd|dd|d|hh|h|ss|s|am/pm|a/p)")

    fun format(v: CellValue, fmt: String): String = when (v) {
        is CellValue.Num -> number(v.v, fmt)
        is CellValue.Text -> v.s
        is CellValue.Bool -> if (v.b) "TRUE" else "FALSE"
        is CellValue.Err -> v.code
        CellValue.Empty -> ""
    }

    private fun strip(sec: String) = sec.replace(Regex("\"[^\"]*\"|\\\\.|\\[[^]]*]"), "")

    fun isDate(fmt: String): Boolean {
        val s = strip(fmt.split(';')[0])
        return s.any { it in "dDyY" } || Regex("(?i)h|s").containsMatchIn(s) && !s.contains('0') && !s.contains('#')
    }

    fun number(d: Double, fmt: String): String {
        if (fmt.equals("General", true) || fmt.isBlank()) return Formula.general(d)
        if (fmt == "@") return Formula.general(d)
        val sections = splitSections(fmt)
        val sec = when {
            d < 0 && sections.size > 1 -> sections[1]
            d == 0.0 && sections.size > 2 -> sections[2]
            else -> sections[0]
        }
        val neg = d < 0 && sections.size == 1
        val x = if (sections.size > 1) abs(d) else d
        if (isDate(sec)) return date(d, sec)
        return (if (neg) "-" else "") + numeric(abs(x), sec)
    }

    private fun splitSections(fmt: String): List<String> {
        val out = ArrayList<String>(); val sb = StringBuilder(); var q = false
        for (c in fmt) { if (c == '"') q = !q; if (c == ';' && !q) { out += sb.toString(); sb.clear() } else sb.append(c) }
        out += sb.toString()
        return out
    }

    private fun numeric(x: Double, sec: String): String {
        // Pull out the digit pattern; everything else is literal text around it.
        val clean = sec.replace(Regex("\\[[^]]*]"), "").replace(Regex("_."), " ").replace(Regex("\\*."), "")
        val sb = StringBuilder(); var i = 0
        var pattern = ""
        var prefix = ""; var suffix = ""
        var inPattern = false; var done = false
        while (i < clean.length) {
            val c = clean[i]
            when {
                c == '"' -> { val j = clean.indexOf('"', i + 1).let { if (it < 0) clean.length else it }; sb.append(clean, i + 1, j); i = j + 1; continue }
                c == '\\' && i + 1 < clean.length -> { sb.append(clean[i + 1]); i += 2; continue }
                !done && (c in "0#?.," || (inPattern && c in "Ee+-" && pattern.isNotEmpty())) -> {
                    if (!inPattern) { prefix = sb.toString(); sb.clear(); inPattern = true }
                    pattern += c
                }
                else -> { if (inPattern) { done = true; inPattern = false }; sb.append(c) }
            }
            i++
        }
        if (pattern.isEmpty()) return sb.toString()
        suffix = sb.toString()
        var v = x
        if (suffix.contains('%') || prefix.contains('%')) v *= 100
        val trailingCommas = Regex(",+$").find(pattern)?.value?.length ?: 0
        repeat(trailingCommas) { v /= 1000 }
        val p = pattern.dropLast(trailingCommas)
        if (p.contains('E', true)) {
            val decimals = p.substringAfter('.', "").substringBefore('E').substringBefore('e').length
            return prefix + String.format(java.util.Locale.US, "%.${decimals}E", v).replace("E", "E+").replace("E+-", "E-") + suffix
        }
        val decPart = p.substringAfter('.', "")
        val decimals = decPart.count { it == '0' || it == '#' || it == '?' }
        val minDecimals = decPart.count { it == '0' }
        val grouping = p.substringBefore('.').contains(',')
        var s = java.math.BigDecimal(v).setScale(decimals, java.math.RoundingMode.HALF_UP).toPlainString()
        var (whole, frac) = if (s.contains('.')) s.substringBefore('.') to s.substringAfter('.') else s to ""
        while (frac.length > minDecimals && frac.endsWith('0')) frac = frac.dropLast(1)
        val intZeros = p.substringBefore('.').count { it == '0' }
        if (whole == "0" && intZeros == 0) whole = ""
        if (grouping) whole = whole.reversed().chunked(3).joinToString(",").reversed()
        s = whole + if (frac.isNotEmpty() || p.contains(".0")) ".$frac" else ""
        return prefix + s + suffix
    }

    private val months = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")
    private val days = listOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")

    /** Excel's day count (from 30 Dec 1899) as a date, in the format's own pattern. */
    fun date(serial: Double, sec: String): String {
        if (serial < 0) return Formula.general(serial)
        val dayNum = floor(serial).toLong()
        val secs = Math.round((serial - dayNum) * 86400).toInt()
        val date = java.time.LocalDate.of(1899, 12, 30).plusDays(dayNum)
        val h = secs / 3600; val mi = (secs / 60) % 60; val s = secs % 60
        val ampm = Regex("(?i)am/pm|a/p").containsMatchIn(sec)
        val tokens = dateTokens.findAll(sec.replace(Regex("\\[[^]]*]"), "")).toList()
        val src = sec.replace(Regex("\\[[^]]*]"), "")
        val sb = StringBuilder(); var at = 0
        tokens.forEachIndexed { idx, m ->
            sb.append(src.substring(at, m.range.first).replace("\"", "").replace("\\", ""))
            val t = m.value.lowercase()
            // "m" after an hour or before seconds is minutes.
            val prev = tokens.getOrNull(idx - 1)?.value?.lowercase()
            val next = tokens.getOrNull(idx + 1)?.value?.lowercase()
            val minute = (t == "m" || t == "mm") && (prev?.startsWith("h") == true || next?.startsWith("s") == true)
            sb.append(when {
                minute -> if (t == "mm") "%02d".format(mi) else "$mi"
                t == "yyyy" -> "${date.year}"
                t == "yy" -> "%02d".format(date.year % 100)
                t == "mmmmm" -> months[date.monthValue - 1].take(1)
                t == "mmmm" -> months[date.monthValue - 1]
                t == "mmm" -> months[date.monthValue - 1].take(3)
                t == "mm" -> "%02d".format(date.monthValue)
                t == "m" -> "${date.monthValue}"
                t == "dddd" -> days[date.dayOfWeek.value % 7]
                t == "ddd" -> days[date.dayOfWeek.value % 7].take(3)
                t == "dd" -> "%02d".format(date.dayOfMonth)
                t == "d" -> "${date.dayOfMonth}"
                t == "hh" -> "%02d".format(if (ampm) (h + 11) % 12 + 1 else h)
                t == "h" -> "${if (ampm) (h + 11) % 12 + 1 else h}"
                t == "ss" -> "%02d".format(s)
                t == "s" -> "$s"
                t == "am/pm" -> if (h < 12) "AM" else "PM"
                else -> if (h < 12) "A" else "P"
            })
            at = m.range.last + 1
        }
        sb.append(src.substring(at).replace("\"", "").replace("\\", ""))
        return sb.toString()
    }
}

/**
 * An open workbook being edited. Edits are kept as a list of changed cells per sheet (for saving and
 * undo); formulas that depend on a changed cell are worked out again into [computed].
 */
class SheetDoc(val book: XlsxBook, uri: Uri?, name: String) {
    var uri by mutableStateOf(uri)
    var name by mutableStateOf(name)
    /** Bumped on every change, for the screen. */
    var version by mutableIntStateOf(0); private set
    var current by mutableIntStateOf(book.sheets.indexOfFirst { !it.hidden }.coerceAtLeast(0))
    private var savedVersion by mutableIntStateOf(0)
    val dirty: Boolean get() = version != savedVersion
    val sheet: XSheet get() = book.sheets[current]

    private data class Change(val sheet: Int, val key: Long, val before: XCell?, val after: XCell?)
    /** What undo takes back: some cells, or a row or column change with how everything was before it. */
    private sealed interface Step
    private class Cells(val list: List<Change>) : Step
    private class Shape(val op: XShift.Op, val before: Snapshot) : Step
    private class Snapshot(
        val cells: List<Map<Long, XCell>>, val widths: List<Map<Int, Float>>, val edited: Map<Int, Set<Long>>,
        val computed: Map<Int, Map<Long, CellValue>>, val stale: Map<Int, Set<Long>>, val ops: Int,
    )
    private val undoStack = ArrayDeque<Step>()
    private val redoStack = ArrayDeque<Step>()
    /** Rows and columns inserted or deleted since opening, in order (what saving shifts the file's parts by). */
    val ops = ArrayList<XShift.Op>()
    var canUndo by mutableStateOf(false); private set
    var canRedo by mutableStateOf(false); private set

    /** Cells changed since opening, per sheet (what saving writes). */
    val edited = HashMap<Int, MutableSet<Long>>()
    /** Formula cells worked out again (sheet to key to value). Others show Excel's saved value. */
    val computed = HashMap<Int, HashMap<Long, CellValue>>()
    /** Formula cells that depend on something changed. */
    private val stale = HashMap<Int, MutableSet<Long>>()
    private val parsed = HashMap<String, Formula.Node?>()

    init {
        val missing = book.sheets.flatMapIndexed { si, sh -> sh.cells.filter { it.value.formula != null && it.value.value == CellValue.Err("#CALC") }.keys.map { si to it } }
        if (missing.isNotEmpty()) recalc(missing)
    }

    fun style(s: Int): XStyle = book.styles.getOrElse(s) { book.styles[0] }

    fun value(sheet: Int, key: Long): CellValue {
        computed[sheet]?.get(key)?.let { return it }
        return book.sheets[sheet].cells[key]?.value ?: CellValue.Empty
    }

    fun shown(r: Int, c: Int, sheetIndex: Int = current): String {
        val k = Addr.key(r, c)
        val cell = book.sheets[sheetIndex].cells[k] ?: return ""
        val v = value(sheetIndex, k)
        if (v == CellValue.Err("#CALC")) return "?"
        return NumFormat.format(v, style(cell.style).numFmt)
    }

    /** What the cell bar shows: "=formula" or the raw value. */
    fun raw(r: Int, c: Int): String {
        val cell = sheet.cells[Addr.key(r, c)] ?: return ""
        cell.formula?.let { return "=$it" }
        return when (val v = cell.value) {
            is CellValue.Num -> if (NumFormat.isDate(style(cell.style).numFmt)) NumFormat.format(v, style(cell.style).numFmt) else Formula.general(v.v)
            else -> NumFormat.format(v, "General")
        }
    }

    /** Typed text into a cell value: "=..." is a formula, then numbers, %, TRUE/FALSE, otherwise text. Throws [Formula.Mistake]. */
    fun parseInput(s: String, old: XCell?): XCell {
        val style = old?.style ?: 0
        if (s.isEmpty()) return XCell(CellValue.Empty, null, style)
        if (s.startsWith("=") && s.length > 1) {
            val f = s.drop(1)
            try { Formula.parse(f) } catch (e: Formula.Unsupported) { /* kept; Excel works it out */ }
            return XCell(CellValue.Err("#CALC"), f, style)
        }
        val t = s.trim()
        val fmt = style(style).numFmt
        if (NumFormat.isDate(fmt)) dateSerial(t)?.let { return XCell(CellValue.Num(it), null, style) }
        val plain = t.replace(",", "").removePrefix("$")
        plain.toDoubleOrNull()?.let { return XCell(CellValue.Num(it), null, style) }
        if (plain.endsWith("%")) plain.dropLast(1).toDoubleOrNull()?.let { return XCell(CellValue.Num(it / 100), null, style) }
        if (t.equals("TRUE", true) || t.equals("FALSE", true)) return XCell(CellValue.Bool(t.equals("TRUE", true)), null, style)
        return XCell(CellValue.Text(s), null, style)
    }

    private fun dateSerial(t: String): Double? {
        val formats = listOf("M/d/yyyy", "d/M/yyyy", "yyyy-MM-dd", "d MMM yyyy", "MMM d, yyyy", "d-MMM-yy")
        for (f in formats) runCatching {
            val d = java.time.LocalDate.parse(t, java.time.format.DateTimeFormatter.ofPattern(f, java.util.Locale.US))
            return java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.of(1899, 12, 30), d).toDouble()
        }
        return null
    }

    /** Sets cell (r, c) of the current sheet from typed text. Returns an error message, or null. */
    fun set(r: Int, c: Int, input: String): String? {
        val k = Addr.key(r, c)
        val old = sheet.cells[k]
        val new = try { parseInput(input, old) } catch (e: Formula.Mistake) { return "That formula has a mistake: ${e.message}" }
        if (new.value == old?.value && new.formula == old?.formula) return null
        apply(listOf(Change(current, k, old, new)))
        return null
    }

    private fun apply(changes: List<Change>, record: Boolean = true) {
        if (changes.any { it.before?.formula != it.after?.formula }) deps = null
        for (ch in changes) {
            val s = book.sheets[ch.sheet]
            if (ch.after == null) s.cells.remove(ch.key) else s.cells[ch.key] = ch.after
            edited.getOrPut(ch.sheet) { HashSet() } += ch.key
            computed[ch.sheet]?.remove(ch.key)
            s.measure()
        }
        if (record) { push(Cells(changes)); redoStack.clear() }
        recalc(changes.map { it.sheet to it.key })
        canUndo = undoStack.isNotEmpty(); canRedo = redoStack.isNotEmpty()
        version++
    }

    private fun push(step: Step) {
        undoStack.addLast(step)
        if (undoStack.size > 200) undoStack.removeFirst()
        // Each row or column change keeps a copy of the workbook's cells: only the last 20 can be undone.
        while (undoStack.count { it is Shape } > 20) undoStack.removeFirst()
    }

    fun undo() {
        when (val st = undoStack.removeLastOrNull() ?: return) {
            is Cells -> { redoStack.addLast(st); apply(st.list.reversed().map { it.copy(before = it.after, after = it.before) }, record = false) }
            is Shape -> { redoStack.addLast(st); restore(st.before); done() }
        }
    }

    fun redo() {
        when (val st = redoStack.removeLastOrNull() ?: return) {
            is Cells -> { undoStack.addLast(st); apply(st.list, record = false) }
            is Shape -> { val before = snapshot(); reshape(st.op); undoStack.addLast(Shape(st.op, before)); done() }
        }
    }

    private fun done() { canUndo = undoStack.isNotEmpty(); canRedo = redoStack.isNotEmpty(); version++ }

    // ---------------------------------------------------------------- rows and columns

    private fun snapshot() = Snapshot(
        book.sheets.map { HashMap(it.cells) }, book.sheets.map { it.widths },
        edited.mapValues { HashSet(it.value) }, computed.mapValues { HashMap(it.value) }, stale.mapValues { HashSet(it.value) }, ops.size,
    )

    private fun restore(s: Snapshot) {
        s.cells.forEachIndexed { i, c -> book.sheets.getOrNull(i)?.let { sh -> sh.cells.clear(); sh.cells.putAll(c); sh.widths = s.widths[i]; sh.measure() } }
        edited.clear(); s.edited.forEach { (k, v) -> edited[k] = HashSet(v) }
        computed.clear(); s.computed.forEach { (k, v) -> computed[k] = HashMap(v) }
        stale.clear(); s.stale.forEach { (k, v) -> stale[k] = HashSet(v) }
        while (ops.size > s.ops) ops.removeAt(ops.lastIndex)
        deps = null
    }

    /** Tables and pivot tables on sheet [si], as the file has them: (kind, range). */
    private val objects = HashMap<Int, List<Pair<String, String>>>()
    private fun objects(si: Int): List<Pair<String, String>> = objects.getOrPut(si) {
        val path = book.sheets[si].path
        val dir = path.substringBeforeLast('/') + "/"
        val rels = book.pkg.read("${dir}_rels/${path.substringAfterLast('/')}.rels") ?: return@getOrPut emptyList()
        Xml.parse(rels).documentElement.kids().mapNotNull { r ->
            val type = r.getAttribute("Type").substringAfterLast('/')
            if (type != "table" && type != "pivotTable") return@mapNotNull null
            val part = book.pkg.read(DocxReader.resolve(dir, r.getAttribute("Target"))) ?: return@mapNotNull null
            val root = Xml.parse(part).documentElement
            type to (if (type == "table") root.getAttribute("ref") else root.kids().firstOrNull { it.tagName.endsWith("location") }?.getAttribute("ref") ?: "")
        }
    }

    /** Why [op] can't be done, or null. */
    private fun blocked(op: XShift.Op): String? {
        val list = objects(op.sheet)
        if (list.any { it.first == "pivotTable" }) return "This sheet has a pivot table, so MockOpen can't add or remove its rows and columns"
        for ((_, original) in list) {
            // where the table is now, after the changes made since opening
            var ref: String? = original
            for (o in ops) if (o.sheet == op.sheet) ref = ref?.let { XShift.ref(it, o) }
            val parts = ref?.split(':')?.mapNotNull { Addr.parse(it.replace("$", "")) } ?: continue
            if (parts.size != 2) continue
            val (r1, c1) = parts[0]; val (_, c2) = parts[1]
            if (!op.rows) {
                val hits = if (op.n > 0) op.at in (c1 + 1)..c2 else op.at <= c2 && op.at - op.n - 1 >= c1
                if (hits) return "That column is part of a table, and MockOpen can't change a table's columns yet"
            } else if (op.n < 0 && r1 in op.at until op.at - op.n) return "That row is a table's header, so it can't be deleted"
        }
        return null
    }

    /**
     * Inserts [n] rows (or columns, when [rows] is false) before [at] in the current sheet, or deletes -[n] of
     * them from [at] on. Returns why it couldn't, or null.
     */
    fun shape(rows: Boolean, at: Int, n: Int): String? {
        val op = XShift.Op(current, rows, at, n)
        blocked(op)?.let { return it }
        val before = snapshot()
        reshape(op)
        push(Shape(op, before)); redoStack.clear()
        done()
        return null
    }

    private fun reshape(op: XShift.Op) {
        val target = book.sheets[op.sheet]
        fun move(k: Long): Long? {
            val r = Addr.row(k); val c = Addr.col(k)
            return if (op.rows) XShift.map(r, op)?.let { Addr.key(it, c) } else XShift.map(c, op)?.let { Addr.key(r, it) }
        }
        val moved = HashMap<Long, XCell>()
        for ((k, v) in target.cells) move(k)?.let { moved[it] = v }
        target.cells.clear(); target.cells.putAll(moved)
        edited[op.sheet]?.let { e -> edited[op.sheet] = e.mapNotNullTo(HashSet()) { move(it) } }
        stale[op.sheet]?.let { e -> stale[op.sheet] = e.mapNotNullTo(HashSet()) { move(it) } }
        computed[op.sheet]?.let { m -> computed[op.sheet] = HashMap<Long, CellValue>().also { out -> for ((k, v) in m) move(k)?.let { out[it] = v } } }
        if (!op.rows) target.widths = target.widths.entries.mapNotNull { (c, w) -> XShift.map(c, op)?.let { it to w } }.toMap()
        // Formulas everywhere: the ones whose references moved are worked out again. All of this sheet's are
        // written out in full when saving, as a shared formula's copies can't follow a change in between them.
        val changed = ArrayList<Pair<Int, Long>>()
        book.sheets.forEachIndexed { si, sh ->
            for ((k, cell) in sh.cells.entries.toList()) {
                val f = cell.formula ?: continue
                val nf = XShift.formula(f, si == op.sheet, target.name, op)
                if (nf != f) { sh.cells[k] = cell.copy(formula = nf); changed += si to k }
                if (nf != f || si == op.sheet) edited.getOrPut(si) { HashSet() } += k
            }
            sh.measure()
        }
        ops += op
        deps = null
        recalc(changed)
    }

    private fun node(f: String): Formula.Node? = parsed.getOrPut(f) { try { Formula.parse(f) } catch (e: Exception) { null } }

    private fun sheetIndex(name: String?, own: Int): Int = if (name == null) own else book.sheets.indexOfFirst { it.name.equals(name, true) }

    // Which formulas read which cells: single cells in a map, ranges in buckets of 64 rows per column,
    // and very wide or whole-row ranges in a short list that is always checked. Rebuilt when a formula changes.
    private class Deps {
        val single = HashMap<Pair<Int, Long>, MutableList<Pair<Int, Long>>>()
        val bands = HashMap<Triple<Int, Int, Int>, MutableList<Pair<Formula.RefN, Pair<Int, Long>>>>()
        val wide = ArrayList<Triple<Int, Formula.RefN, Pair<Int, Long>>>()
    }
    private var deps: Deps? = null

    private fun deps(): Deps = deps ?: Deps().also { d ->
        book.sheets.forEachIndexed { si, sh ->
            for ((fk, cell) in sh.cells) {
                val f = cell.formula ?: continue
                val refs = node(f)?.let { Formula.refs(it) } ?: continue
                val me = si to fk
                for (ref in refs) {
                    val ts = sheetIndex(ref.sheet, si)
                    if (ts < 0) continue
                    val rows = if (ref.r1 < 0) Int.MAX_VALUE else ref.r2 - ref.r1 + 1
                    val cols = if (ref.c1 < 0) Int.MAX_VALUE else ref.c2 - ref.c1 + 1
                    when {
                        rows == 1 && cols == 1 -> d.single.getOrPut(ts to Addr.key(ref.r1, ref.c1)) { ArrayList() } += me
                        cols > 64 || (ref.r1 >= 0 && rows.toLong() * cols > 200_000) -> d.wide += Triple(ts, ref, me)
                        else -> {
                            val b1 = if (ref.r1 < 0) -1 else ref.r1 / 64; val b2 = if (ref.r1 < 0) -1 else ref.r2 / 64
                            for (c in ref.c1..ref.c2) for (b in b1..b2) d.bands.getOrPut(Triple(ts, c, b)) { ArrayList() } += ref to me
                        }
                    }
                }
            }
        }
        deps = d
    }

    /** Formulas that read cell [k] of sheet [s]. */
    private fun dependents(s: Int, k: Long, out: (Pair<Int, Long>) -> Unit) {
        val d = deps()
        val r = Addr.row(k); val c = Addr.col(k)
        fun inside(ref: Formula.RefN) = (ref.r1 < 0 || r in ref.r1..ref.r2) && (ref.c1 < 0 || c in ref.c1..ref.c2)
        d.single[s to k]?.forEach(out)
        d.bands[Triple(s, c, r / 64)]?.forEach { (ref, me) -> if (inside(ref)) out(me) }
        d.bands[Triple(s, c, -1)]?.forEach { (ref, me) -> if (inside(ref)) out(me) }
        for ((ts, ref, me) in d.wide) if (ts == s && inside(ref)) out(me)
    }

    /** Marks every formula that depends on [changed] cells (directly or through other formulas) and works them out again. */
    private fun recalc(changed: List<Pair<Int, Long>>) {
        val queue = ArrayDeque(changed)
        val seen = HashSet(changed)
        val now = HashSet<Pair<Int, Long>>()
        // Formulas just typed in are stale themselves.
        for ((s, k) in changed) if (book.sheets[s].cells[k]?.formula != null) { stale.getOrPut(s) { HashSet() } += k; now += s to k }
        while (queue.isNotEmpty()) {
            val (s, k) = queue.removeFirst()
            dependents(s, k) { me -> if (seen.add(me)) { stale.getOrPut(me.first) { HashSet() } += me.second; now += me; queue.addLast(me) } }
        }
        // Inputs before the formulas that read them (Kahn's order), so working out never nests deeply.
        val waiting = HashMap<Pair<Int, Long>, Int>()
        for (n in now) dependents(n.first, n.second) { me -> if (me in now && me != n) waiting[me] = (waiting[me] ?: 0) + 1 }
        val order = ArrayList<Pair<Int, Long>>(now.size)
        val ready = ArrayDeque(now.filter { (waiting[it] ?: 0) == 0 })
        while (ready.isNotEmpty()) {
            val n = ready.removeFirst(); order += n
            dependents(n.first, n.second) { me -> if (me in now && me != n) { val w = waiting.getValue(me) - 1; waiting[me] = w; if (w == 0) ready.addLast(me) } }
        }
        val inOrder = order.toHashSet()
        val rest = now.filter { it !in inOrder } // in a loop: worked out with the loop check below
        val memo = HashMap<Pair<Int, Long>, CellValue>()
        val busy = HashSet<Pair<Int, Long>>()
        fun eval(si: Int, k: Long): CellValue {
            val id = si to k
            memo[id]?.let { return it }
            val cell = book.sheets[si].cells[k] ?: return CellValue.Empty
            val f = cell.formula
            if (f == null || stale[si]?.contains(k) != true) return cell.value
            // Worked out by an earlier change and not affected by this one.
            if (id !in now) return computed[si]?.get(k) ?: cell.value
            if (!busy.add(id)) return CellValue.Err("#CIRC!")
            val result = try {
                val n = node(f) ?: throw Formula.Unsupported("parse")
                Formula.eval(n, object : Formula.Context {
                    override fun cell(sheet: String?, r: Int, c: Int): CellValue {
                        val target = sheetIndex(sheet, si)
                        if (target < 0) return CellValue.Err("#REF!")
                        return eval(target, Addr.key(r, c))
                    }
                    override fun size(sheet: String?): Pair<Int, Int> = book.sheets.getOrNull(sheetIndex(sheet, si))?.let { it.rows to it.cols } ?: (0 to 0)
                })
            } catch (e: Formula.Unsupported) {
                null
            } catch (e: Exception) {
                CellValue.Err("#VALUE!")
            } finally { busy.remove(id) }
            val v = result ?: cell.value.takeIf { it != CellValue.Err("#CALC") } ?: CellValue.Err("#CALC")
            memo[id] = v
            if (result != null) computed.getOrPut(si) { HashMap() }[k] = result else computed[si]?.remove(k)
            return v
        }
        for ((si, k) in order) eval(si, k)
        for ((si, k) in rest) eval(si, k)
    }

    /**
     * Sorts rows of the current sheet by column [c]: from below the header down to the first empty row or
     * the first row with a formula that reads other rows (a total, say), which stays put. Formulas that
     * only use their own row move with it. Returns what to tell the user.
     */
    fun sort(c: Int, ascending: Boolean, header: Boolean): String {
        val s = sheet
        val first = if (header) 1 else 0
        fun blank(r: Int) = (0 until s.cols).none { col -> s.cells[Addr.key(r, col)]?.let { it.value != CellValue.Empty || it.formula != null } == true }
        fun ownRow(r: Int) = (0 until s.cols).all { col ->
            val f = s.cells[Addr.key(r, col)]?.formula ?: return@all true
            !f.contains('$') && node(f)?.let { n -> Formula.refs(n).all { it.sheet == null && it.r1 == r && it.r2 == r } } == true
        }
        var end = first
        while (end < s.rows && !blank(end) && ownRow(end)) end++
        if (end - first < 2) return "Nothing to sort: MockOpen sorts the rows below the header, down to the first empty row or total"
        val rows = (first until end).map { r -> r to (0 until s.cols).map { col -> s.cells[Addr.key(r, col)] } }
        val sign = if (ascending) 1 else -1
        val cmp = Comparator<Pair<Int, List<XCell?>>> { (ra, a), (rb, b) ->
            val x = a.getOrNull(c)?.let { value(current, Addr.key(ra, c)) } ?: CellValue.Empty
            val y = b.getOrNull(c)?.let { value(current, Addr.key(rb, c)) } ?: CellValue.Empty
            when {
                x == CellValue.Empty && y != CellValue.Empty -> 1
                y == CellValue.Empty && x != CellValue.Empty -> -1
                x is CellValue.Num && y is CellValue.Num -> x.v.compareTo(y.v) * sign
                x is CellValue.Num -> -sign
                y is CellValue.Num -> sign
                else -> NumFormat.format(x, "General").compareTo(NumFormat.format(y, "General"), true) * sign
            }
        }
        val sorted = rows.sortedWith(cmp)
        val changes = ArrayList<Change>()
        sorted.forEachIndexed { i, (from, row) ->
            val to = first + i
            row.forEachIndexed { col, cell ->
                val k = Addr.key(to, col)
                val moved = cell?.let { if (it.formula != null && from != to) it.copy(formula = Formula.shift(it.formula, to - from, 0)) else it }
                val old = s.cells[k]
                if (old != moved) changes += Change(current, k, old, moved)
            }
        }
        if (changes.isNotEmpty()) apply(changes)
        return "Sorted rows ${first + 1} to $end by column ${Csv.column(c)}"
    }

    /** Whether the first row looks like column names: text above numbers. */
    val hasHeader: Boolean get() {
        val s = sheet
        if (s.rows < 2) return false
        val first = (0 until s.cols).mapNotNull { s.cells[Addr.key(0, it)]?.value }
        return first.isNotEmpty() && first.none { it is CellValue.Num } && (1 until minOf(s.rows, 20)).any { r -> (0 until s.cols).any { s.cells[Addr.key(r, it)]?.value is CellValue.Num } }
    }

    data class Hit(val sheet: Int, val r: Int, val c: Int)

    fun search(q: String): List<Hit> {
        if (q.isEmpty()) return emptyList()
        val out = ArrayList<Hit>()
        book.sheets.forEachIndexed { si, s ->
            if (s.hidden) return@forEachIndexed
            for (k in s.cells.keys.sortedWith(compareBy({ Addr.row(it) }, { Addr.col(it) }))) {
                val cell = s.cells.getValue(k)
                val text = NumFormat.format(value(si, k), style(cell.style).numFmt)
                if (text.contains(q, true) || cell.formula?.contains(q, true) == true) out += Hit(si, Addr.row(k), Addr.col(k))
            }
        }
        return out
    }

    /** Sheets added since opening; saving creates their parts. */
    val added = ArrayList<XSheet>()

    /** Adds an empty sheet after the others and shows it. */
    fun addSheet() {
        var n = book.sheets.size + 1
        while (book.sheets.any { it.name.equals("Sheet$n", true) }) n++
        val dir = book.workbookPath.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" } + "worksheets/"
        var p = 1
        while (book.pkg.read("${dir}sheet$p.xml") != null || book.sheets.any { it.path == "${dir}sheet$p.xml" }) p++
        val sh = XSheet("Sheet$n", "${dir}sheet$p.xml", HashMap(), emptyMap(), false)
        book.sheets += sh; added += sh
        current = book.sheets.lastIndex
        deps = null
        version++
    }

    fun markSaved() { savedVersion = version }

    /** The current sheet as shown, for Export; hidden columns are left out. */
    fun shownRows(): List<List<String>> {
        val s = sheet
        val cols = (0 until s.cols).filter { s.widths[it] != 0f }
        return (0 until s.rows).map { r -> cols.map { c -> shown(r, c) } }
    }

    /** Writes the workbook with its changes to [out]. */
    fun write(out: java.io.File) {
        val w = XlsxWriter(this)
        book.pkg.write(out, w.parts(), w.removed())
    }
}

/** Writes a workbook's changed sheets: only edited cells and re-worked formula results change. */
class XlsxWriter(private val d: SheetDoc) {
    private fun local(e: Element) = e.tagName.substringAfter(':')

    fun parts(): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        val shaped = d.ops.map { it.sheet }.toSet()
        val touched = (d.edited.keys + d.computed.keys + d.added.map { d.book.sheets.indexOf(it) } + shaped).toSet()
        for (si in touched) {
            val sh = d.book.sheets[si]
            val keys = (d.edited[si].orEmpty() + d.computed[si]?.keys.orEmpty()).toSet()
            if (keys.isEmpty() && sh !in d.added && si !in shaped) continue
            out[sh.path] = sheet(sh, si, keys).toByteArray()
        }
        if (touched.isNotEmpty()) {
            d.book.pkg.read(d.book.workbookPath)?.let { out[d.book.workbookPath] = workbook(it).toByteArray() }
            // The calculation chain lists formula cells; Excel rebuilds it, and a stale one makes it "repair" the file.
            val rels = relsPath()
            var relXml = d.book.pkg.read(rels)?.let { String(it) }
            var types = d.book.pkg.read("[Content_Types].xml")?.let { String(it) }
            if (calcChain() != null) {
                relXml = relXml?.replace(Regex("<Relationship [^>]*calcChain[^>]*/>"), "")
                types = types?.replace(Regex("<Override [^>]*calcChain[^>]*/>"), "")
            }
            // New sheets: a relationship and a content type each.
            for ((i, sh) in d.added.withIndex()) {
                val target = sh.path.removePrefix(d.book.workbookPath.substringBeforeLast('/', "") + "/")
                relXml = relXml?.replace("</Relationships>", "<Relationship Id=\"${newRelId(i)}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"$target\"/></Relationships>")
                types = types?.replace("</Types>", "<Override PartName=\"/${sh.path}\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/></Types>")
            }
            relXml?.let { out[rels] = it.toByteArray() }
            types?.let { out["[Content_Types].xml"] = it.toByteArray() }
        }
        if (d.ops.isNotEmpty()) shapeParts(out)
        return out
    }

    /** The parts that follow a sheet's cells around after rows or columns were inserted or deleted. */
    private fun shapeParts(out: MutableMap<String, ByteArray>) {
        fun xml(root: Element) = ("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\r\n" + Xml.string(root)).toByteArray()
        for (si in d.ops.map { it.sheet }.distinct()) {
            val sh = d.book.sheets[si]
            val ops = d.ops.filter { it.sheet == si }
            val dir = sh.path.substringBeforeLast('/') + "/"
            val rels = d.book.pkg.read("${dir}_rels/${sh.path.substringAfterLast('/')}.rels") ?: continue
            for (r in Xml.parse(rels).documentElement.kids()) {
                val path = DocxReader.resolve(dir, r.getAttribute("Target"))
                val bytes = d.book.pkg.read(path) ?: continue
                when (r.getAttribute("Type").substringAfterLast('/')) {
                    "drawing" -> out[path] = Xml.parse(bytes).documentElement.also { e -> ops.forEach { XShift.drawing(e, it) } }.let(::xml)
                    "comments" -> out[path] = Xml.parse(bytes).documentElement.also { e -> ops.forEach { XShift.comments(e, it) } }.let(::xml)
                    "table" -> out[path] = Xml.parse(bytes).documentElement.also { e -> ops.forEach { XShift.table(e, it) } }.let(::xml)
                    "vmlDrawing" -> out[path] = ops.fold(String(bytes)) { x, op -> XShift.vml(x, op) }.toByteArray()
                }
            }
        }
        // Charts anywhere may read the moved cells.
        for (path in d.book.pkg.names().filter { it.contains("/charts/chart") && it.endsWith(".xml") && !it.contains("_rels") }) {
            val bytes = d.book.pkg.read(path) ?: continue
            if (d.ops.none { op -> String(bytes).contains(d.book.sheets[op.sheet].name) }) continue
            out[path] = Xml.parse(bytes).documentElement.also { e -> d.ops.forEach { op -> XShift.chart(e, d.book.sheets[op.sheet].name, op) } }.let(::xml)
        }
    }

    /** An id for the [i]th added sheet's relationship that the workbook doesn't use. */
    private fun newRelId(i: Int): String {
        val used = d.book.pkg.read(relsPath())?.let { Regex("Id=\"([^\"]+)\"").findAll(String(it)).map { m -> m.groupValues[1] }.toSet() }.orEmpty()
        var n = 1; var k = -1
        while (true) { if ("rId$n" !in used) { k++; if (k == i) return "rId$n" }; n++ }
    }

    private fun relsPath() = d.book.workbookPath.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" } + "_rels/" + d.book.workbookPath.substringAfterLast('/') + ".rels"

    private fun calcChain(): String? = d.book.pkg.read(relsPath())?.let { b ->
        Xml.parse(b).documentElement.kids().firstOrNull { it.getAttribute("Type").endsWith("/calcChain") }
            ?.let { DocxReader.resolve(d.book.workbookPath.substringBeforeLast('/', "") + "/", it.getAttribute("Target")) }
    }

    /** Parts to leave out of the saved file. */
    fun removed(): Set<String> = if (d.edited.isEmpty() && d.computed.isEmpty() && d.added.isEmpty() && d.ops.isEmpty()) emptySet() else setOfNotNull(calcChain())

    private fun workbook(bytes: ByteArray): String {
        val dom = Xml.parse(bytes)
        val root = dom.documentElement
        val prefix = root.tagName.substringBefore(':', "").let { if (it.isEmpty()) "" else "$it:" }
        var calc = root.kids().firstOrNull { local(it) == "calcPr" }
        if (calc == null) {
            calc = dom.createElement("${prefix}calcPr")
            val after = listOf("definedNames", "externalReferences", "functionGroups", "sheets").firstNotNullOfOrNull { n -> root.kids().firstOrNull { local(it) == n } }
            val next = after?.nextSibling
            if (next != null) root.insertBefore(calc, next) else root.appendChild(calc)
        }
        calc!!.setAttribute("fullCalcOnLoad", "1")
        // Defined names ("Totals" = Sheet1!$B$9) follow inserted and deleted rows and columns.
        root.kids().firstOrNull { local(it) == "definedNames" }?.kids()?.forEach { n ->
            n.textContent = d.ops.fold(n.textContent) { f, op -> XShift.formula(f, false, d.book.sheets[op.sheet].name, op) }
        }
        if (d.added.isNotEmpty()) {
            val sheets = root.kids().first { local(it) == "sheets" }
            var id = sheets.kids().maxOfOrNull { it.getAttribute("sheetId").toIntOrNull() ?: 0 } ?: 0
            val r = root.attributes.let { a -> (0 until a.length).map { a.item(it) }.firstOrNull { it.nodeValue == "http://schemas.openxmlformats.org/officeDocument/2006/relationships" }?.nodeName?.substringAfter("xmlns:") }
                ?: "r".also { root.setAttribute("xmlns:r", "http://schemas.openxmlformats.org/officeDocument/2006/relationships") }
            for ((i, sh) in d.added.withIndex()) sheets.appendChild(dom.createElement("${prefix}sheet").apply {
                setAttribute("name", sh.name); setAttribute("sheetId", "${++id}"); setAttribute("$r:id", newRelId(i))
            })
        }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\r\n" + Xml.string(root)
    }

    private fun sheet(sh: XSheet, si: Int, keys: Set<Long>): String {
        val dom = Xml.parse(d.book.pkg.read(sh.path) ?: """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData/></worksheet>""".toByteArray())
        val root = dom.documentElement
        for (op in d.ops) if (op.sheet == si) XShift.sheet(root, sh.name, op)
        val prefix = root.tagName.substringBefore(':', "").let { if (it.isEmpty()) "" else "$it:" }
        val data = root.kids().firstOrNull { local(it) == "sheetData" } ?: dom.createElement("${prefix}sheetData").also { root.appendChild(it) }
        val rows = HashMap<Int, Element>()
        data.kids().filter { local(it) == "row" }.forEach { r -> r.getAttribute("r").toIntOrNull()?.let { rows[it - 1] = r } }
        // Shared formulas whose master changes: write every member out in full first.
        val sharedMasters = HashMap<String, Element>()
        data.kids().forEach { r -> r.kids().forEach { c -> c.kids().firstOrNull { local(it) == "f" }?.takeIf { it.getAttribute("t") == "shared" && it.textContent.isNotBlank() }?.let { f -> sharedMasters[f.getAttribute("si")] = c } } }
        val brokenGroups = keys.mapNotNull { k ->
            val c = cellEl(rows, k) ?: return@mapNotNull null
            c.kids().firstOrNull { local(it) == "f" }?.takeIf { it.getAttribute("t") == "shared" }?.getAttribute("si")
        }.toSet()
        val all = keys.toMutableSet()
        if (brokenGroups.isNotEmpty()) data.kids().forEach { r -> r.kids().forEach { c ->
            val f = c.kids().firstOrNull { local(it) == "f" } ?: return@forEach
            if (f.getAttribute("t") == "shared" && f.getAttribute("si") in brokenGroups) Addr.parse(c.getAttribute("r"))?.let { (rr, cc) -> all += Addr.key(rr, cc) }
        } }
        for (k in all.sortedWith(compareBy({ Addr.row(it) }, { Addr.col(it) }))) {
            val cell = sh.cells[k]
            val r = Addr.row(k); val c = Addr.col(k)
            val existing = cellEl(rows, k)
            val explicit = brokenGroups.isNotEmpty() && existing?.kids()?.firstOrNull { local(it) == "f" }?.getAttribute("si") in brokenGroups
            if (k !in d.edited[si].orEmpty() && !explicit && existing != null && cell?.formula != null) {
                // Only the result changed: update the saved value.
                setValue(dom, prefix, existing, d.value(si, k), keepFormula = true)
                continue
            }
            if (cell == null || (cell.value == CellValue.Empty && cell.formula == null && cell.style == 0)) { existing?.parentNode?.removeChild(existing); continue }
            val el = existing ?: run {
                val row = rows[r] ?: dom.createElement("${prefix}row").also { nr ->
                    nr.setAttribute("r", "${r + 1}")
                    val after = data.kids().firstOrNull { local(it) == "row" && (it.getAttribute("r").toIntOrNull() ?: 0) > r + 1 }
                    if (after != null) data.insertBefore(nr, after) else data.appendChild(nr)
                    rows[r] = nr
                }
                row.removeAttribute("spans")
                val ne = dom.createElement("${prefix}c").apply { setAttribute("r", Addr.name(r, c)) }
                val after = row.kids().firstOrNull { local(it) == "c" && (Addr.parse(it.getAttribute("r"))?.second ?: -1) > c }
                if (after != null) row.insertBefore(ne, after) else row.appendChild(ne)
                ne
            }
            while (el.firstChild != null) el.removeChild(el.firstChild)
            el.removeAttribute("t"); el.removeAttribute("cm"); el.removeAttribute("vm")
            if (cell.style != 0) el.setAttribute("s", "${cell.style}") else el.removeAttribute("s")
            if (cell.formula != null) {
                el.appendChild(dom.createElement("${prefix}f").apply { appendChild(dom.createTextNode(cell.formula)) })
                setValue(dom, prefix, el, d.value(si, k), keepFormula = true)
            } else setValue(dom, prefix, el, cell.value, keepFormula = false)
        }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\r\n" + Xml.string(root)
    }

    private fun cellEl(rows: Map<Int, Element>, k: Long): Element? =
        rows[Addr.row(k)]?.kids()?.firstOrNull { local(it) == "c" && Addr.parse(it.getAttribute("r"))?.let { p -> Addr.key(p.first, p.second) } == k }

    private fun setValue(dom: org.w3c.dom.Document, prefix: String, el: Element, v: CellValue, keepFormula: Boolean) {
        el.kids().filter { local(it) == "v" || local(it) == "is" }.forEach { el.removeChild(it) }
        if (!keepFormula) el.kids().filter { local(it) == "f" }.forEach { el.removeChild(it) }
        el.removeAttribute("t")
        fun v(text: String) = el.appendChild(dom.createElement("${prefix}v").apply { appendChild(dom.createTextNode(text)) })
        when (v) {
            is CellValue.Num -> v(if (v.v == floor(v.v) && abs(v.v) < 1e15) v.v.toLong().toString() else v.v.toString())
            is CellValue.Bool -> { el.setAttribute("t", "b"); v(if (v.b) "1" else "0") }
            is CellValue.Err -> if (v.code != "#CALC") { el.setAttribute("t", "e"); v(v.code) }
            is CellValue.Text -> if (keepFormula) { el.setAttribute("t", "str"); v(v.s) } else {
                el.setAttribute("t", "inlineStr")
                el.appendChild(dom.createElement("${prefix}is").apply { appendChild(dom.createElement("${prefix}t").apply { setAttribute("xml:space", "preserve"); appendChild(dom.createTextNode(v.s)) }) })
            }
            CellValue.Empty -> {}
        }
    }
}

package app.folio

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sqrt

/** A cell's value, as a spreadsheet sees it. */
sealed interface CellValue {
    data class Num(val v: Double) : CellValue
    data class Text(val s: String) : CellValue
    data class Bool(val b: Boolean) : CellValue
    data class Err(val code: String) : CellValue
    data object Empty : CellValue
}

/** Cell addresses: row and column from 0. Keys pack both into one Long. */
object Addr {
    fun key(r: Int, c: Int): Long = (r.toLong() shl 20) or c.toLong()
    fun row(k: Long): Int = (k shr 20).toInt()
    fun col(k: Long): Int = (k and 0xFFFFF).toInt()

    fun colIndex(letters: String): Int { var n = 0; for (ch in letters.uppercase()) n = n * 26 + (ch - 'A' + 1); return n - 1 }

    /** "D6" to (5, 3), or null. */
    fun parse(a: String): Pair<Int, Int>? {
        val m = Regex("^\\$?([A-Za-z]{1,3})\\$?([0-9]{1,7})$").find(a) ?: return null
        return (m.groupValues[2].toInt() - 1) to colIndex(m.groupValues[1])
    }

    fun name(r: Int, c: Int) = Csv.column(c) + (r + 1)
}

/**
 * Spreadsheet formulas: the common functions and operators, worked out the way Excel does for ordinary
 * sheets. A function MockOpen doesn't know raises [Unsupported]; the cell then keeps the value Excel saved.
 */
object Formula {
    class Unsupported(name: String) : Exception(name)
    class Mistake(msg: String) : Exception(msg)

    // ---------------------------------------------------------------- tokens

    enum class T { Num, Str, Bool, Err, Ref, Func, Op, Open, Close, Comma, Space }
    data class Tok(val t: T, val text: String)

    private val refRe = Regex("^((?:'(?:[^']|'')+'|[A-Za-z_][A-Za-z0-9_.]*)!)?(\\$?[A-Za-z]{1,3}\\$?[0-9]{1,7}(?::\\$?[A-Za-z]{1,3}\\$?[0-9]{1,7})?|\\$?[A-Za-z]{1,3}:\\$?[A-Za-z]{1,3}|\\$?[0-9]{1,7}:\\$?[0-9]{1,7})")
    private val errs = listOf("#DIV/0!", "#N/A", "#NAME?", "#NULL!", "#NUM!", "#REF!", "#VALUE!")

    fun tokens(src: String): List<Tok> {
        val out = ArrayList<Tok>()
        var i = 0
        while (i < src.length) {
            val ch = src[i]
            val rest = src.substring(i)
            when {
                ch.isWhitespace() -> { var j = i; while (j < src.length && src[j].isWhitespace()) j++; out += Tok(T.Space, src.substring(i, j)); i = j }
                ch == '"' -> {
                    var j = i + 1
                    while (j < src.length) { if (src[j] == '"') { if (src.getOrNull(j + 1) == '"') j += 2 else break } else j++ }
                    if (j >= src.length) throw Mistake("A quote isn't closed")
                    out += Tok(T.Str, src.substring(i, j + 1)); i = j + 1
                }
                ch == '#' -> {
                    val e = errs.firstOrNull { rest.startsWith(it, true) } ?: throw Mistake("Unknown error value")
                    out += Tok(T.Err, e); i += e.length
                }
                ch.isDigit() || (ch == '.' && src.getOrNull(i + 1)?.isDigit() == true) -> {
                    val ref = refRe.find(rest)
                    if (ref != null && ref.value.contains(':') && ref.value[0].isDigit()) { out += Tok(T.Ref, ref.value); i += ref.value.length }
                    else {
                        val m = Regex("^[0-9]*\\.?[0-9]+([eE][+-]?[0-9]+)?").find(rest)!!
                        out += Tok(T.Num, m.value); i += m.value.length
                    }
                }
                ch == '(' -> { out += Tok(T.Open, "("); i++ }
                ch == ')' -> { out += Tok(T.Close, ")"); i++ }
                ch == ',' || ch == ';' -> { out += Tok(T.Comma, ch.toString()); i++ }
                rest.startsWith("<=") || rest.startsWith(">=") || rest.startsWith("<>") -> { out += Tok(T.Op, rest.take(2)); i += 2 }
                ch in "+-*/^&=<>%" -> { out += Tok(T.Op, ch.toString()); i++ }
                ch.isLetter() || ch == '_' || ch == '\'' || ch == '$' -> {
                    val fn = Regex("^[A-Za-z_][A-Za-z0-9_.]*(?=\\s*\\()").find(rest)
                    val ref = refRe.find(rest)
                    when {
                        fn != null && (ref == null || ref.value.length <= fn.value.length) -> { out += Tok(T.Func, fn.value.uppercase()); i += fn.value.length }
                        ref != null -> { out += Tok(T.Ref, ref.value); i += ref.value.length }
                        rest.startsWith("TRUE", true) -> { out += Tok(T.Bool, "TRUE"); i += 4 }
                        rest.startsWith("FALSE", true) -> { out += Tok(T.Bool, "FALSE"); i += 5 }
                        else -> {
                            val name = Regex("^[A-Za-z_][A-Za-z0-9_.]*").find(rest)?.value ?: throw Mistake("Unexpected '$ch'")
                            throw Unsupported(name) // a defined name: MockOpen doesn't read those yet
                        }
                    }
                }
                ch == '{' || ch == '[' || ch == '@' -> throw Unsupported(ch.toString())
                else -> throw Mistake("Unexpected '$ch'")
            }
        }
        return out
    }

    /** [src] with relative references moved by [dr] rows and [dc] columns (for shared formulas). */
    fun shift(src: String, dr: Int, dc: Int): String = try {
        tokens(src).joinToString("") { tok -> if (tok.t == T.Ref) shiftRef(tok.text, dr, dc) else tok.text }
    } catch (e: Exception) { src }

    private fun shiftRef(ref: String, dr: Int, dc: Int): String {
        val bang = ref.lastIndexOf('!')
        val sheet = if (bang >= 0) ref.substring(0, bang + 1) else ""
        val body = ref.substring(bang + 1)
        return sheet + body.split(':').joinToString(":") { part ->
            Regex("^(\\$?)([A-Za-z]*)(\\$?)([0-9]*)$").find(part)?.let { m ->
                val (ca, col, ra, row) = m.destructured
                val c = if (col.isEmpty()) "" else if (ca.isNotEmpty()) "$ca$col" else Csv.column(Addr.colIndex(col) + dc)
                val r = if (row.isEmpty()) "" else if (ra.isNotEmpty()) "$ra$row" else "${row.toInt() + dr}"
                c + r
            } ?: part
        }
    }

    // ---------------------------------------------------------------- syntax tree

    sealed interface Node
    data class Lit(val v: CellValue) : Node
    /** A cell or range. Rows/columns of -1 mean "the whole column/row". [sheet] null is the formula's own sheet. */
    data class RefN(val sheet: String?, val r1: Int, val c1: Int, val r2: Int, val c2: Int) : Node
    data class Un(val op: String, val e: Node) : Node
    data class Bin(val op: String, val l: Node, val r: Node) : Node
    data class Call(val name: String, val args: List<Node>) : Node

    fun parse(src: String): Node {
        val toks = tokens(src).filter { it.t != T.Space }
        var i = 0
        fun peek() = toks.getOrNull(i)
        fun next() = toks.getOrNull(i++) ?: throw Mistake("The formula ends too early")
        fun prec(op: String) = when (op) { "=", "<>", "<", ">", "<=", ">=" -> 1; "&" -> 2; "+", "-" -> 3; "*", "/" -> 4; "^" -> 5; else -> -1 }
        lateinit var expr: (Int) -> Node
        fun primary(): Node {
            val t = next()
            return when (t.t) {
                T.Num -> Lit(CellValue.Num(t.text.toDouble()))
                T.Str -> Lit(CellValue.Text(t.text.substring(1, t.text.length - 1).replace("\"\"", "\"")))
                T.Bool -> Lit(CellValue.Bool(t.text == "TRUE"))
                T.Err -> Lit(CellValue.Err(t.text))
                T.Ref -> ref(t.text)
                T.Op -> when (t.text) { "-", "+" -> Un(t.text, expr(5)); else -> throw Mistake("Unexpected '${t.text}'") }
                T.Open -> expr(0).also { if (next().t != T.Close) throw Mistake("A bracket isn't closed") }
                T.Func -> {
                    if (next().t != T.Open) throw Mistake("Expected (")
                    val args = ArrayList<Node>()
                    if (peek()?.t == T.Close) next() else while (true) {
                        args += if (peek()?.t == T.Comma || peek()?.t == T.Close) Lit(CellValue.Empty) else expr(0)
                        val s = next()
                        if (s.t == T.Close) break
                        if (s.t != T.Comma) throw Mistake("Expected , or )")
                    }
                    Call(t.text.removePrefix("_XLFN."), args)
                }
                else -> throw Mistake("Unexpected '${t.text}'")
            }
        }
        expr = { min ->
            var l = primary()
            while (true) {
                val t = peek() ?: break
                if (t.t == T.Op && t.text == "%") { next(); l = Bin("/", l, Lit(CellValue.Num(100.0))); continue }
                if (t.t != T.Op) break
                val p = prec(t.text)
                if (p < min || p < 0) break
                next()
                val r = expr(if (t.text == "^") p else p + 1)
                l = Bin(t.text, l, r)
            }
            l
        }
        val n = expr(0)
        if (i < toks.size) throw Mistake("Unexpected '${toks[i].text}'")
        return n
    }

    private fun ref(text: String): RefN {
        val bang = text.lastIndexOf('!')
        val sheet = if (bang >= 0) text.substring(0, bang).let { if (it.startsWith("'")) it.substring(1, it.length - 1).replace("''", "'") else it } else null
        val body = text.substring(bang + 1).replace("$", "")
        val parts = body.split(':')
        fun one(p: String): Pair<Int, Int> = when {
            p.all { it.isLetter() } -> -1 to Addr.colIndex(p)
            p.all { it.isDigit() } -> p.toInt() - 1 to -1
            else -> Addr.parse(p) ?: throw Mistake("Bad reference $p")
        }
        val a = one(parts[0]); val b = if (parts.size > 1) one(parts[1]) else a
        return RefN(sheet, minOf(a.first, b.first).let { if (a.first < 0 || b.first < 0) -1 else it }, minOf(a.second, b.second).let { if (a.second < 0 || b.second < 0) -1 else it },
            if (a.first < 0 || b.first < 0) -1 else maxOf(a.first, b.first), if (a.second < 0 || b.second < 0) -1 else maxOf(a.second, b.second))
    }

    /** Every reference in [n], for knowing which formulas an edit affects. */
    fun refs(n: Node, out: MutableList<RefN> = ArrayList()): List<RefN> {
        when (n) {
            is RefN -> out += n
            is Un -> refs(n.e, out)
            is Bin -> { refs(n.l, out); refs(n.r, out) }
            is Call -> n.args.forEach { refs(it, out) }
            is Lit -> {}
        }
        return out
    }

    // ---------------------------------------------------------------- working it out

    /** Where values come from: a cell of a sheet ([sheet] null: the formula's own), and a sheet's used size. */
    interface Context {
        fun cell(sheet: String?, r: Int, c: Int): CellValue
        fun size(sheet: String?): Pair<Int, Int>
    }

    private class RangeV(val values: List<CellValue>, val rows: Int, val cols: Int)

    fun eval(n: Node, ctx: Context): CellValue = value(n, ctx).let { if (it is RangeV) it.values.firstOrNull()?.let { v -> if (it.values.size == 1) v else CellValue.Err("#VALUE!") } ?: CellValue.Empty else it as CellValue }

    private fun value(n: Node, ctx: Context): Any = when (n) {
        is Lit -> n.v
        is RefN -> {
            val (rows, cols) = ctx.size(n.sheet)
            val r1 = if (n.r1 < 0) 0 else n.r1; val r2 = if (n.r2 < 0) rows - 1 else n.r2
            val c1 = if (n.c1 < 0) 0 else n.c1; val c2 = if (n.c2 < 0) cols - 1 else n.c2
            if (r1 == r2 && c1 == c2 && n.r1 >= 0 && n.c1 >= 0) ctx.cell(n.sheet, r1, c1)
            else {
                if ((r2 - r1 + 1).toLong() * (c2 - c1 + 1) > 2_000_000) throw Unsupported("huge range")
                val vs = ArrayList<CellValue>()
                for (r in r1..r2) for (c in c1..c2) vs += ctx.cell(n.sheet, r, c)
                RangeV(vs, r2 - r1 + 1, c2 - c1 + 1)
            }
        }
        is Un -> { val v = num(eval(n.e, ctx)); if (v is CellValue.Err) v else CellValue.Num(if (n.op == "-") -(v as CellValue.Num).v else v.let { (it as CellValue.Num).v }) }
        is Bin -> binary(n.op, eval(n.l, ctx), eval(n.r, ctx))
        is Call -> call(n.name, n.args, ctx)
    }

    private fun num(v: CellValue): CellValue = when (v) {
        is CellValue.Num -> v
        is CellValue.Bool -> CellValue.Num(if (v.b) 1.0 else 0.0)
        CellValue.Empty -> CellValue.Num(0.0)
        is CellValue.Text -> v.s.trim().replace(",", "").let { s ->
            (if (s.endsWith("%")) s.dropLast(1).toDoubleOrNull()?.div(100) else s.toDoubleOrNull())?.let { CellValue.Num(it) } ?: CellValue.Err("#VALUE!")
        }
        is CellValue.Err -> v
    }

    private fun text(v: CellValue): String = when (v) {
        is CellValue.Num -> general(v.v)
        is CellValue.Text -> v.s
        is CellValue.Bool -> if (v.b) "TRUE" else "FALSE"
        CellValue.Empty -> ""
        is CellValue.Err -> v.code
    }

    private fun truth(v: CellValue): CellValue = when (v) {
        is CellValue.Bool -> v
        is CellValue.Num -> CellValue.Bool(v.v != 0.0)
        CellValue.Empty -> CellValue.Bool(false)
        is CellValue.Text -> when (v.s.uppercase()) { "TRUE" -> CellValue.Bool(true); "FALSE" -> CellValue.Bool(false); else -> CellValue.Err("#VALUE!") }
        is CellValue.Err -> v
    }

    /** Excel's General format: up to 10 significant digits, no trailing zeros. */
    fun general(d: Double): String {
        if (d.isNaN() || d.isInfinite()) return "#NUM!"
        if (d == floor(d) && abs(d) < 1e15) return d.toLong().toString()
        val a = abs(d)
        if (a >= 1e11 || a < 1e-9) return String.format(java.util.Locale.US, "%.5E", d).replace(Regex("\\.?0+E"), "E")
        val digits = (10 - (kotlin.math.log10(a).toInt() + 1)).coerceIn(0, 10)
        return java.math.BigDecimal(d).setScale(digits, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    }

    private fun compare(a: CellValue, b: CellValue): Int {
        fun rank(v: CellValue) = when (v) { is CellValue.Num, CellValue.Empty -> 0; is CellValue.Text -> 1; is CellValue.Bool -> 2; else -> 3 }
        val x = if (a == CellValue.Empty) (if (b is CellValue.Text) CellValue.Text("") else if (b is CellValue.Bool) CellValue.Bool(false) else CellValue.Num(0.0)) else a
        val y = if (b == CellValue.Empty) (if (x is CellValue.Text) CellValue.Text("") else if (x is CellValue.Bool) CellValue.Bool(false) else CellValue.Num(0.0)) else b
        if (rank(x) != rank(y)) return rank(x).compareTo(rank(y))
        return when (x) {
            is CellValue.Num -> x.v.compareTo((y as CellValue.Num).v)
            is CellValue.Text -> x.s.compareTo((y as CellValue.Text).s, ignoreCase = true)
            is CellValue.Bool -> x.b.compareTo((y as CellValue.Bool).b)
            else -> 0
        }
    }

    private fun binary(op: String, a: CellValue, b: CellValue): CellValue {
        if (a is CellValue.Err) return a
        if (b is CellValue.Err) return b
        when (op) {
            "&" -> return CellValue.Text(text(a) + text(b))
            "=", "<>", "<", ">", "<=", ">=" -> {
                val c = compare(a, b)
                return CellValue.Bool(when (op) { "=" -> c == 0; "<>" -> c != 0; "<" -> c < 0; ">" -> c > 0; "<=" -> c <= 0; else -> c >= 0 })
            }
        }
        val x = num(a); if (x is CellValue.Err) return x
        val y = num(b); if (y is CellValue.Err) return y
        val p = (x as CellValue.Num).v; val q = (y as CellValue.Num).v
        val r = when (op) {
            "+" -> p + q; "-" -> p - q; "*" -> p * q
            "/" -> if (q == 0.0) return CellValue.Err("#DIV/0!") else p / q
            "^" -> p.pow(q)
            else -> throw Mistake("Unknown operator $op")
        }
        return if (r.isNaN() || r.isInfinite()) CellValue.Err("#NUM!") else CellValue.Num(r)
    }

    /** The numbers among [args]: in ranges only real numbers count; typed-in values are converted. */
    private fun numbers(args: List<Node>, ctx: Context): Any {
        val out = ArrayList<Double>()
        for (a in args) when (val v = value(a, ctx)) {
            is RangeV -> for (x in v.values) when (x) { is CellValue.Num -> out += x.v; is CellValue.Err -> return x; else -> {} }
            is CellValue -> when (val n = num(v)) { is CellValue.Num -> out += n.v; is CellValue.Err -> if (v !is CellValue.Empty) return n; else -> {} }
        }
        return out
    }

    private fun flat(n: Node, ctx: Context): List<CellValue> = when (val v = value(n, ctx)) { is RangeV -> v.values; else -> listOf(v as CellValue) }

    /** A COUNTIF-style test: ">5", "<>x", "apple", 3. */
    private fun criterion(c: CellValue): (CellValue) -> Boolean {
        val s = text(c)
        val m = Regex("^(<=|>=|<>|<|>|=)?(.*)$").find(s)!!
        val op = m.groupValues[1].ifEmpty { "=" }
        val rhsText = m.groupValues[2]
        val rhs: CellValue = rhsText.toDoubleOrNull()?.let { CellValue.Num(it) }
            ?: when { rhsText.isEmpty() -> CellValue.Empty; rhsText.equals("TRUE", true) -> CellValue.Bool(true); rhsText.equals("FALSE", true) -> CellValue.Bool(false); else -> CellValue.Text(rhsText) }
        val wild = rhs is CellValue.Text && (rhsText.contains('*') || rhsText.contains('?'))
        val pattern = if (wild) Regex(rhsText.split('*').joinToString(".*") { p -> p.split('?').joinToString(".") { Regex.escape(it) } }, RegexOption.IGNORE_CASE) else null
        return { v ->
            if (pattern != null && (op == "=" || op == "<>")) (v is CellValue.Text && pattern.matches(v.s)) == (op == "=")
            else if ((rhs is CellValue.Num && v !is CellValue.Num) || (rhs is CellValue.Bool && v !is CellValue.Bool)) op == "<>"
            else if (rhs is CellValue.Empty) (v == CellValue.Empty || v == CellValue.Text("")) == (op == "=")
            else {
                val c2 = compare(v, rhs)
                when (op) { "=" -> c2 == 0; "<>" -> c2 != 0; "<" -> c2 < 0; ">" -> c2 > 0; "<=" -> c2 <= 0; else -> c2 >= 0 }
            }
        }
    }

    private fun round(x: Double, digits: Int, mode: java.math.RoundingMode) =
        java.math.BigDecimal(x.toString()).setScale(digits, mode).toDouble()

    private fun call(name: String, a: List<Node>, ctx: Context): CellValue {
        fun arg(i: Int) = if (i < a.size) eval(a[i], ctx) else CellValue.Empty
        fun n(i: Int): Double = when (val v = num(arg(i))) { is CellValue.Num -> v.v; is CellValue.Err -> throw ErrorOut(v); else -> 0.0 }
        fun need(k: Int) { if (a.size < k) throw Mistake("$name needs more arguments") }
        try {
            return when (name) {
                "SUM", "AVERAGE", "MIN", "MAX", "COUNT", "PRODUCT", "MEDIAN" -> {
                    if (name == "COUNT") return CellValue.Num(a.sumOf { x -> flat(x, ctx).count { it is CellValue.Num }.toDouble() })
                    val ns = numbers(a, ctx)
                    if (ns is CellValue.Err) return ns
                    @Suppress("UNCHECKED_CAST") val l = ns as List<Double>
                    CellValue.Num(when (name) {
                        "SUM" -> l.sum()
                        "AVERAGE" -> if (l.isEmpty()) return CellValue.Err("#DIV/0!") else l.average()
                        "MIN" -> l.minOrNull() ?: 0.0
                        "MAX" -> l.maxOrNull() ?: 0.0
                        "PRODUCT" -> if (l.isEmpty()) 0.0 else l.fold(1.0) { p, x -> p * x }
                        else -> if (l.isEmpty()) return CellValue.Err("#NUM!") else l.sorted().let { s -> if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2 }
                    })
                }
                "COUNTA" -> CellValue.Num(a.sumOf { x -> flat(x, ctx).count { it != CellValue.Empty }.toDouble() })
                "COUNTBLANK" -> CellValue.Num(a.sumOf { x -> flat(x, ctx).count { it == CellValue.Empty || it == CellValue.Text("") }.toDouble() })
                "IF" -> { need(1); when (val t = truth(arg(0))) { is CellValue.Err -> t; else -> if ((t as CellValue.Bool).b) (if (a.size > 1) arg(1) else CellValue.Bool(true)) else (if (a.size > 2) arg(2) else CellValue.Bool(false)) } }
                "IFERROR" -> { need(2); arg(0).let { if (it is CellValue.Err) arg(1) else it } }
                "IFNA" -> { need(2); arg(0).let { if (it == CellValue.Err("#N/A")) arg(1) else it } }
                "AND", "OR" -> {
                    val vs = a.flatMap { flat(it, ctx) }.filter { it !is CellValue.Text && it != CellValue.Empty }.map { truth(it) }
                    vs.firstOrNull { it is CellValue.Err }?.let { return it }
                    val bs = vs.map { (it as CellValue.Bool).b }
                    CellValue.Bool(if (name == "AND") bs.all { it } else bs.any { it })
                }
                "NOT" -> when (val t = truth(arg(0))) { is CellValue.Bool -> CellValue.Bool(!t.b); else -> t }
                "ROUND", "ROUNDUP", "ROUNDDOWN" -> CellValue.Num(round(n(0), if (a.size > 1) n(1).toInt() else 0, when (name) {
                    "ROUND" -> java.math.RoundingMode.HALF_UP; "ROUNDUP" -> java.math.RoundingMode.UP; else -> java.math.RoundingMode.DOWN
                }))
                "INT" -> CellValue.Num(floor(n(0)))
                "ABS" -> CellValue.Num(abs(n(0)))
                "SQRT" -> n(0).let { if (it < 0) CellValue.Err("#NUM!") else CellValue.Num(sqrt(it)) }
                "POWER" -> binary("^", arg(0), arg(1))
                "MOD" -> { val d = n(1); if (d == 0.0) CellValue.Err("#DIV/0!") else CellValue.Num(n(0) - d * floor(n(0) / d)) }
                "PI" -> CellValue.Num(Math.PI)
                "CONCATENATE", "CONCAT" -> CellValue.Text(a.joinToString("") { x -> flat(x, ctx).joinToString("") { text(it) } })
                "LEN" -> CellValue.Num(text(arg(0)).length.toDouble())
                "UPPER" -> CellValue.Text(text(arg(0)).uppercase())
                "LOWER" -> CellValue.Text(text(arg(0)).lowercase())
                "TRIM" -> CellValue.Text(text(arg(0)).trim().replace(Regex(" +"), " "))
                "LEFT" -> CellValue.Text(text(arg(0)).take(if (a.size > 1) n(1).toInt() else 1))
                "RIGHT" -> CellValue.Text(text(arg(0)).takeLast(if (a.size > 1) n(1).toInt() else 1))
                "MID" -> { val s = text(arg(0)); val st = n(1).toInt() - 1; if (st < 0) CellValue.Err("#VALUE!") else CellValue.Text(s.drop(st).take(n(2).toInt())) }
                "SUMIF", "COUNTIF", "AVERAGEIF" -> {
                    need(2)
                    val range = flat(a[0], ctx)
                    val test = criterion(arg(1))
                    val sums = if (name != "COUNTIF" && a.size > 2) flat(a[2], ctx) else range
                    val picked = range.indices.filter { test(range[it]) }
                    when (name) {
                        "COUNTIF" -> CellValue.Num(picked.size.toDouble())
                        else -> {
                            val ns = picked.mapNotNull { (sums.getOrNull(it) as? CellValue.Num)?.v }
                            if (name == "SUMIF") CellValue.Num(ns.sum()) else if (ns.isEmpty()) CellValue.Err("#DIV/0!") else CellValue.Num(ns.average())
                        }
                    }
                }
                "VLOOKUP", "HLOOKUP" -> {
                    need(3)
                    val key = arg(0)
                    val t = value(a[1], ctx) as? RangeV ?: return CellValue.Err("#N/A")
                    val idx = n(2).toInt() - 1
                    val exact = a.size > 3 && !((truth(arg(3)) as? CellValue.Bool)?.b ?: true)
                    val v = name == "VLOOKUP"
                    val count = if (v) t.rows else t.cols
                    if (idx < 0 || idx >= (if (v) t.cols else t.rows)) return CellValue.Err("#REF!")
                    fun at(i: Int, j: Int) = if (v) t.values[i * t.cols + j] else t.values[j * t.cols + i]
                    var found = -1
                    for (i in 0 until count) {
                        val c = compare(at(i, 0), key)
                        if (c == 0) { found = i; break }
                        if (!exact && c < 0) found = i
                        if (!exact && c > 0) break
                    }
                    if (found < 0) CellValue.Err("#N/A") else at(found, idx)
                }
                else -> throw Unsupported(name)
            }
        } catch (e: ErrorOut) { return e.v }
    }

    private class ErrorOut(val v: CellValue.Err) : Exception()
}

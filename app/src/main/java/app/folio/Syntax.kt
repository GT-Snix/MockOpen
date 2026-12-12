package app.folio

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString

/**
 * What a code file is written in, enough to colour it: keywords, comments and strings. Not a parser;
 * a single pass that gets ordinary code right and never fails on odd code.
 */
enum class Language(
    val label: String,
    val extensions: Set<String>,
    val keywords: Set<String> = emptySet(),
    val line: String? = null,
    val block: Pair<String, String>? = null,
    val quotes: String = "\"'",
) {
    Python("Python", setOf("py"), words("False None True and as assert async await break class continue def del elif else except finally for from global if import in is lambda nonlocal not or pass raise return try while with yield self print len range open"), "#", quotes = "\"'"),
    Kotlin("Kotlin", setOf("kt", "kts", "gradle"), words("as break class continue do else false for fun if in interface is null object package return super this throw true try typealias val var when while by catch constructor data enum get import init internal lateinit open override private protected public sealed set suspend companion const"), "//", "/*" to "*/"),
    Java("Java", setOf("java"), words("abstract boolean break byte case catch char class const continue default do double else enum extends final finally float for if implements import instanceof int interface long new null package private protected public return short static super switch this throw throws try void volatile while true false var record"), "//", "/*" to "*/"),
    JavaScript("JavaScript", setOf("js", "jsx", "ts", "tsx", "mjs"), words("async await break case catch class const continue default delete do else export extends false finally for function if import in instanceof let new null return super switch this throw true try typeof undefined var void while yield interface type enum implements from of as"), "//", "/*" to "*/", "\"'`"),
    C("C / C++", setOf("c", "h", "cpp", "hpp", "cc", "cs"), words("auto break case char class const continue default do double else enum extern float for goto if include define inline int long namespace new nullptr private public protected return short signed sizeof static struct switch template this typedef union unsigned using virtual void volatile while bool true false string var"), "//", "/*" to "*/"),
    Go("Go", setOf("go"), words("break case chan const continue default defer else fallthrough for func go goto if import interface map package range return select struct switch type var nil true false"), "//", "/*" to "*/", "\"'`"),
    Rust("Rust", setOf("rs"), words("as async await break const continue crate dyn else enum extern false fn for if impl in let loop match mod move mut pub ref return self Self static struct super trait true type unsafe use where while"), "//", "/*" to "*/"),
    Swift("Swift", setOf("swift"), words("class deinit enum extension func import init let protocol struct var break case continue default defer do else fallthrough for guard if in repeat return switch where while as catch false is nil self super throw throws true try"), "//", "/*" to "*/"),
    Ruby("Ruby", setOf("rb"), words("alias and begin break case class def do else elsif end ensure false for if in module next nil not or redo rescue retry return self super then true undef unless until when while yield require"), "#"),
    Php("PHP", setOf("php"), words("abstract and array as break case catch class const continue declare default do echo else elseif empty endif extends false final for foreach function global if implements include interface isset namespace new null private protected public require return static switch this throw true try use var while"), "//", "/*" to "*/"),
    Shell("Shell", setOf("sh", "bash", "zsh"), words("if then else elif fi case esac for while until do done in function return local export echo exit"), "#"),
    Sql("SQL", setOf("sql"), words("select from where insert into values update set delete create table drop alter add join left right inner outer on group by order having limit and or not null primary key foreign references as distinct union index view").let { k -> k + k.map { it.uppercase() } }, "--", "/*" to "*/"),
    Html("HTML", setOf("html", "htm", "xml", "svg"), emptySet(), null, "<!--" to "-->"),
    Css("CSS", setOf("css"), emptySet(), null, "/*" to "*/"),
    Json("JSON", setOf("json"), setOf("true", "false", "null"), quotes = "\""),
    Yaml("YAML", setOf("yaml", "yml", "toml", "ini"), setOf("true", "false", "null", "yes", "no"), "#"),
    Markdown("Markdown", setOf("md", "markdown")),
    Plain("Plain text", setOf("txt", "log", "csv", "tsv"));

    companion object {
        fun of(name: String): Language {
            val ext = name.substringAfterLast('.', "").lowercase()
            return entries.firstOrNull { ext in it.extensions } ?: Plain
        }
    }
}

private fun words(s: String) = s.split(' ').filter { it.isNotBlank() }.toSet()

/** The design's code colours on the dark editor. */
object CodeColors {
    val Keyword = Color(0xFFC792EA)
    val Function = Color(0xFFFFCB6B)
    val Str = Color(0xFFC3E88D)
    val Comment = Color(0xFF7A8294)
    val Number = Color(0xFFF78C6C)
    val Tag = Color(0xFF82AAFF)
    val Text = Color(0xFFE6E6E6)
}

object Highlighter {
    /** Above this many characters, colouring every keystroke costs more than it helps. */
    const val LIMIT = 300_000

    fun highlight(text: String, lang: Language): AnnotatedString = buildAnnotatedString {
        append(text)
        if (text.length > LIMIT || lang == Language.Plain || lang == Language.Markdown) return@buildAnnotatedString
        fun style(c: Color, a: Int, b: Int) { if (b > a) addStyle(SpanStyle(color = c), a, b) }
        var i = 0
        val n = text.length
        while (i < n) {
            val ch = text[i]
            // comments
            if (lang.line != null && text.startsWith(lang.line, i)) {
                val end = text.indexOf('\n', i).let { if (it < 0) n else it }
                style(CodeColors.Comment, i, end); i = end; continue
            }
            val blk = lang.block
            if (blk != null && text.startsWith(blk.first, i)) {
                val end = text.indexOf(blk.second, i + blk.first.length).let { if (it < 0) n else it + blk.second.length }
                style(CodeColors.Comment, i, end); i = end; continue
            }
            // strings
            if (ch in lang.quotes) {
                var j = i + 1
                while (j < n && text[j] != ch && (text[j] != '\n' || ch == '`')) { if (text[j] == '\\') j++; j++ }
                val end = minOf(n, j + 1)
                style(CodeColors.Str, i, end); i = end; continue
            }
            // tags in markup
            if (lang == Language.Html && ch == '<') {
                var j = i + 1
                if (j < n && (text[j] == '/' || text[j] == '!' || text[j] == '?')) j++
                val s = j
                while (j < n && (text[j].isLetterOrDigit() || text[j] == '-' || text[j] == ':')) j++
                style(CodeColors.Tag, s, j); i = j; continue
            }
            if (ch.isDigit() && (i == 0 || !text[i - 1].isLetterOrDigit() && text[i - 1] != '_')) {
                var j = i
                while (j < n && (text[j].isLetterOrDigit() || text[j] == '.' || text[j] == '_')) j++
                style(CodeColors.Number, i, j); i = j; continue
            }
            if (ch.isLetter() || ch == '_' || ch == '$' || ch == '@') {
                var j = i + 1
                while (j < n && (text[j].isLetterOrDigit() || text[j] == '_')) j++
                val w = text.substring(i, j)
                when {
                    w in lang.keywords -> style(CodeColors.Keyword, i, j)
                    ch == '@' -> style(CodeColors.Keyword, i, j)
                    j < n && text[j] == '(' -> style(CodeColors.Function, i, j)
                    lang == Language.Css && j < n && text[j] == ':' -> style(CodeColors.Tag, i, j)
                }
                i = j; continue
            }
            i++
        }
    }
}

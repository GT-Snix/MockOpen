package app.folio

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.AbsoluteSizeSpan
import android.text.style.BackgroundColorSpan
import android.text.style.BulletSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import java.io.File

/**
 * Text, Markdown and tables written as A4 PDF pages with Android's own text layout, so any script the
 * phone can show comes out right. Pages break between lines.
 */
object TextPdf {
    private const val W = 595; private const val H = 842; private const val M = 56

    /** A plain text or code file: monospace for code, the phone's sans for prose. */
    fun text(text: String, code: Boolean, out: File) {
        val sb = SpannableStringBuilder(text)
        write(sb, if (code) 9f else 11f, if (code) Typeface.MONOSPACE else Typeface.DEFAULT, out)
    }

    fun markdown(blocks: List<Markdown.Block>, out: File) {
        val sb = SpannableStringBuilder()
        fun inline(t: String) {
            for (s in Markdown.spans(t)) {
                val start = sb.length
                when (s) {
                    is Markdown.Plain -> sb.append(s.text)
                    is Markdown.Styled -> {
                        sb.append(s.text)
                        if (s.bold) sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        if (s.italic) sb.setSpan(StyleSpan(Typeface.ITALIC), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        if (s.strike) sb.setSpan(StrikethroughSpan(), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        if (s.code) { sb.setSpan(TypefaceSpan("monospace"), start, sb.length, 0); sb.setSpan(BackgroundColorSpan(0xFFEDEEF1.toInt()), start, sb.length, 0) }
                    }
                    is Markdown.Link -> {
                        sb.append(s.text)
                        sb.setSpan(ForegroundColorSpan(0xFF5B3FC4.toInt()), start, sb.length, 0); sb.setSpan(UnderlineSpan(), start, sb.length, 0)
                    }
                }
            }
        }
        fun block(start: Int, vararg spans: Any) = spans.forEach { sb.setSpan(it, start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        for ((i, b) in blocks.withIndex()) {
            val start = sb.length
            when (b) {
                is Markdown.Heading -> { inline(b.text); block(start, StyleSpan(Typeface.BOLD), AbsoluteSizeSpan(when (b.level) { 1 -> 22; 2 -> 17; 3 -> 14; else -> 12 })) }
                is Markdown.Para -> inline(b.text)
                is Markdown.Item -> {
                    val mark = when { b.task == true -> "☑ "; b.task == false -> "☐ "; b.ordered != null -> "${b.ordered}. "; else -> "" }
                    sb.append(mark); inline(b.text)
                    if (b.ordered == null && b.task == null) block(start, BulletSpan(8, Color.BLACK, 2), LeadingMarginSpan.Standard(14 * b.depth))
                    else block(start, LeadingMarginSpan.Standard(14 * b.depth + 4))
                }
                is Markdown.Quote -> { inline(b.text); block(start, LeadingMarginSpan.Standard(16), ForegroundColorSpan(0xFF555555.toInt()), StyleSpan(Typeface.ITALIC)) }
                is Markdown.Code -> { sb.append(b.text); block(start, TypefaceSpan("monospace"), AbsoluteSizeSpan(9), BackgroundColorSpan(0xFFF1F2F4.toInt())) }
                is Markdown.Table -> { sb.append(grid(listOf(b.head) + b.rows)); block(start, TypefaceSpan("monospace"), AbsoluteSizeSpan(9)) }
                Markdown.Rule -> sb.append("—".repeat(30))
            }
            sb.append(if (b is Markdown.Item && blocks.getOrNull(i + 1) is Markdown.Item) "\n" else "\n\n")
        }
        write(sb, 11f, Typeface.DEFAULT, out)
    }

    /** Rows as aligned monospace text, for tables in Markdown and for CSV export. */
    fun grid(rows: List<List<String>>): String {
        val cols = rows.maxOfOrNull { it.size } ?: 0
        val width = (0 until cols).map { c -> rows.maxOf { it.getOrElse(c) { "" }.length }.coerceIn(1, 40) }
        return rows.joinToString("\n") { r ->
            (0 until cols).joinToString("  ") { c -> r.getOrElse(c) { "" }.take(40).padEnd(width[c]) }.trimEnd()
        }
    }

    /**
     * Rows drawn as a ruled table: numbers right-aligned, the first row shaded and repeated on every page
     * when [header]. Wide tables turn the page sideways and shrink; still wider ones go on across pages,
     * a group of columns at a time.
     */
    fun table(rows: List<List<String>>, out: File, header: Boolean = rows.size > 1 && rows[0].isNotEmpty() && rows[0].none { it.isNotBlank() && Csv.number(it) != null }) {
        val cols = rows.maxOfOrNull { it.size } ?: 0
        val doc = PdfDocument()
        try {
            if (cols == 0) { doc.finishPage(doc.startPage(PdfDocument.PageInfo.Builder(W, H, 1).create())); out.outputStream().use { doc.writeTo(it) }; return }
            val measure = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10f }
            val pad = 4f
            val measureBold = TextPaint(measure).apply { typeface = Typeface.DEFAULT_BOLD }
            val natural = (0 until cols).map { c ->
                (rows.take(2000).withIndex().maxOf { (i, r) -> (if (header && i == 0) measureBold else measure).measureText(r.getOrElse(c) { "" }) } + 2 * pad + 1).coerceIn(24f, 200f)
            }
            val total = natural.sum()
            val land = total > W - 2 * M
            val pw = if (land) H else W; val ph = if (land) W else H
            val room = (pw - 2 * M).toFloat()
            val scale = (room / total).coerceIn(0.7f, 1f)
            val size = 10f * scale
            val widths = natural.map { it * scale }
            // Columns that fit across one page, in groups.
            val groups = ArrayList<IntRange>()
            var from = 0; var used = 0f
            for (c in 0 until cols) {
                if (used + widths[c] > room && c > from) { groups += from until c; from = c; used = 0f }
                used += widths[c]
            }
            groups += from until cols
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; color = Color.BLACK }
            val bold = TextPaint(paint).apply { typeface = Typeface.DEFAULT_BOLD }
            val rule = Paint().apply { color = 0xFFB8BCC6.toInt(); strokeWidth = 0.5f; style = Paint.Style.STROKE }
            val shade = Paint().apply { color = 0xFFE7E9EE.toInt() }
            val rowH = size * 1.9f
            var page = 1
            for (g in groups) {
                val body = if (header) rows.drop(1) else rows
                var i = 0
                do {
                    val p = doc.startPage(PdfDocument.PageInfo.Builder(pw, ph, page++).create())
                    val c: Canvas = p.canvas
                    var y = M.toFloat()
                    fun row(r: List<String>, head: Boolean) {
                        var x = M.toFloat()
                        for (col in g) {
                            val w = widths[col]
                            if (head) c.drawRect(x, y, x + w, y + rowH, shade)
                            c.drawRect(x, y, x + w, y + rowH, rule)
                            val t = r.getOrElse(col) { "" }
                            val tp = if (head) bold else paint
                            val shown = android.text.TextUtils.ellipsize(t, tp, w - 2 * pad, android.text.TextUtils.TruncateAt.END).toString()
                            val right = !head && Csv.number(t) != null
                            val tx = if (right) x + w - pad - tp.measureText(shown) else x + pad
                            c.drawText(shown, tx, y + rowH / 2 - (tp.descent() + tp.ascent()) / 2, tp)
                            x += w
                        }
                        y += rowH
                    }
                    if (header) row(rows[0], true)
                    while (i < body.size && y + rowH <= ph - M) { row(body[i], false); i++ }
                    doc.finishPage(p)
                } while (i < body.size)
            }
            out.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    private fun write(text: CharSequence, size: Float, face: Typeface, out: File) {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; typeface = face; color = Color.BLACK }
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, W - 2 * M)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0f, 1.15f).setIncludePad(false).build()
        val doc = PdfDocument()
        try {
            var line = 0; var page = 1
            do {
                val top = layout.getLineTop(line)
                var last = line
                while (last + 1 < layout.lineCount && layout.getLineBottom(last + 1) - top <= H - 2 * M) last++
                val p = doc.startPage(PdfDocument.PageInfo.Builder(W, H, page).create())
                val c: Canvas = p.canvas
                c.save(); c.translate(M.toFloat(), (M - top).toFloat())
                c.clipRect(0, top, W - 2 * M, layout.getLineBottom(last))
                layout.draw(c)
                c.restore()
                doc.finishPage(p)
                line = last + 1; page++
            } while (line < layout.lineCount)
            out.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }
}

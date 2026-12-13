package app.folio

import java.io.File

/**
 * Any file MockOpen can show, drawn as PDF pages for Quick Preview's card: the same pages its Save as PDF
 * makes. Long files show their start, so the card opens quickly.
 */
object PreviewPdf {
    /** [note] says when the card shows only part of the file. */
    class Made(val note: String?)

    class CantShow(message: String) : Exception(message)

    /** How much of a text file the card draws: about 60 pages. */
    private const val TEXT_CHARS = 150_000
    private const val ROWS = 2_000

    /** The kinds the card can draw, by extension; others (.odt, .xls and the like) aren't read yet. */
    fun canShow(kind: FileKind, name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (kind) {
            FileKind.Pdf, FileKind.Text, FileKind.Code, FileKind.Markdown, FileKind.Csv, FileKind.OldWord -> true
            FileKind.Word -> ext in setOf("docx", "docm", "dotx")
            FileKind.Sheet -> ext in setOf("xlsx", "xlsm")
            FileKind.Slides -> ext in setOf("pptx", "ppsx", "pptm", "potx")
            else -> false
        }
    }

    /** Writes [src] (a [kind] file called [name]) as PDF pages to [out]. */
    fun make(kind: FileKind, src: File, name: String, out: File): Made {
        if (!canShow(kind, name)) throw CantShow("MockOpen can't show .${name.substringAfterLast('.', "").lowercase()} files yet.")
        return when (kind) {
            FileKind.Word -> { DocxPdf.write(DocxDoc(DocxReader.read(DocxPackage(src)), null, name), out); Made(null) }
            FileKind.OldWord -> { TextPdf.text(OldDoc.text(src.readBytes()), code = false, out); Made("Only the text of an old Word file is shown.") }
            FileKind.Sheet -> {
                val d = SheetDoc(XlsxReader.read(DocxPackage(src)), null, name)
                val visible = d.book.sheets.count { !it.hidden }
                val rows = d.shownRows()
                TextPdf.table(rows.take(ROWS), out)
                Made(
                    listOfNotNull(
                        if (visible > 1) "Showing ${d.sheet.name}, the first of $visible sheets." else null,
                        if (rows.size > ROWS) "Showing the first ${ROWS} rows." else null,
                    ).joinToString(" ").ifEmpty { null },
                )
            }
            FileKind.Slides -> { SlidesDoc(PptxReader.read(DocxPackage(src)), null, name).render.pdf(out); Made(null) }
            else -> {
                if (src.length() > TextCodec.OPEN_LIMIT) throw CantShow("This file is too big to show as text.")
                val (body, _) = try { TextCodec.decode(src.readBytes()) } catch (e: TextCodec.NotText) { throw CantShow("This doesn't look like a text file.") }
                val cut = body.length > TEXT_CHARS
                val part = if (cut) body.substring(0, body.lastIndexOf('\n', TEXT_CHARS).takeIf { it > 0 } ?: TEXT_CHARS) else body
                when (kind) {
                    FileKind.Markdown -> TextPdf.markdown(Markdown.parse(part), out)
                    FileKind.Csv -> {
                        val rows = Csv.parse(part, Csv.separator(part, name))
                        TextPdf.table(rows.take(ROWS), out)
                        return Made(if (cut || rows.size > ROWS) "Showing the first part of a long file." else null)
                    }
                    else -> TextPdf.text(part, code = kind == FileKind.Code, out)
                }
                Made(if (cut) "Showing the first part of a long file." else null)
            }
        }
    }
}

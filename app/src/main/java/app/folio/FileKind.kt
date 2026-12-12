package app.folio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** What kind of file something is, by its name or type. Each kind has its badge colour from the design. */
enum class FileKind(val label: String, val badge: String, val color: Color, val extensions: Set<String>) {
    Pdf("PDF", "PDF", Color(0xFFF0544F), setOf("pdf")),
    Word("Word", "DOCX", Color(0xFF3B7CF0), setOf("docx", "docm", "dotx", "odt", "rtf")),
    OldWord("Word", "DOC", Color(0xFF3B6FD0), setOf("doc")),
    Sheet("spreadsheet", "XLSX", Color(0xFF22A45D), setOf("xlsx", "xlsm", "ods", "xls")),
    Csv("CSV", "CSV", Color(0xFF22A45D), setOf("csv", "tsv")),
    Slides("PowerPoint", "PPTX", Color(0xFFF26A2E), setOf("pptx", "ppsx", "odp", "ppt")),
    Markdown("Markdown", "MD", Color(0xFF4B3A8C), setOf("md", "markdown")),
    Text("text", "TXT", Color(0xFF6B7280), setOf("txt", "log")),
    Code("code", "CODE", Color(0xFF8B6CE6), setOf("py", "kt", "kts", "java", "js", "ts", "tsx", "jsx", "c", "h", "cpp", "hpp", "cs", "go", "rs", "rb", "php", "swift", "sh", "json", "xml", "html", "htm", "css", "yaml", "yml", "toml", "ini", "sql", "gradle")),
    Image("picture", "IMG", Color(0xFF14A3B8), setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "gif")),
    Other("other", "FILE", Color(0xFF6B7280), emptySet());

    companion object {
        fun of(name: String, mime: String? = null): FileKind {
            val ext = name.substringAfterLast('.', "").lowercase()
            entries.firstOrNull { ext in it.extensions }?.let { return it }
            return when {
                mime == "application/pdf" -> Pdf
                mime?.startsWith("image/") == true -> Image
                mime?.startsWith("text/") == true -> Text
                else -> Other
            }
        }
    }
}

/** The small coloured label next to a file's name: "PDF", "DOCX". */
@Composable
fun KindBadge(kind: FileKind, modifier: Modifier = Modifier) {
    Text(
        kind.badge,
        modifier.clip(RoundedCornerShape(50)).background(kind.color).padding(horizontal = 9.dp, vertical = 2.dp),
        color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
    )
}

/** The square tile in file lists: the kind's colour with its badge text. */
@Composable
fun KindTile(kind: FileKind, size: Dp = 48.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(10.dp)).background(kind.color), contentAlignment = Alignment.Center) {
        Text(kind.badge, color = Color.White, fontSize = if (kind.badge.length > 3) 11.sp else 13.sp, fontWeight = FontWeight.Bold)
    }
}

/** A page with a folded corner in the kind's colour and its badge across the bottom, as in the Create sheet. */
@Composable
fun KindPage(kind: FileKind, size: Dp = 36.dp) {
    Box(Modifier.size(size * 0.8f, size), contentAlignment = Alignment.BottomCenter) {
        Canvas(Modifier.fillMaxSize()) {
            val w = this.size.width; val h = this.size.height; val fold = w * 0.32f
            val page = Path().apply {
                moveTo(0f, w * 0.12f); lineTo(0f, h - w * 0.12f); quadraticTo(0f, h, w * 0.12f, h)
                lineTo(w - w * 0.12f, h); quadraticTo(w, h, w, h - w * 0.12f); lineTo(w, fold); lineTo(w - fold, 0f)
                lineTo(w * 0.12f, 0f); quadraticTo(0f, 0f, 0f, w * 0.12f); close()
            }
            drawPath(page, kind.color)
            drawPath(Path().apply { moveTo(w - fold, 0f); lineTo(w - fold, fold); lineTo(w, fold); close() }, Color.White.copy(alpha = 0.45f))
            drawPath(page, Color(0xFF111217), style = Stroke(w * 0.05f))
            drawRoundRect(Color.White.copy(alpha = 0.55f), Offset(w * 0.2f, h * 0.36f), Size(w * 0.5f, h * 0.06f), CornerRadius(4f))
            drawRoundRect(Color.White.copy(alpha = 0.55f), Offset(w * 0.2f, h * 0.48f), Size(w * 0.4f, h * 0.06f), CornerRadius(4f))
        }
        Text(
            kind.badge,
            Modifier.padding(bottom = size * 0.08f).clip(RoundedCornerShape(3.dp)).background(Color(0xFFFFC65C)).padding(horizontal = 2.dp),
            color = Color(0xFF111217), fontSize = (size.value / 4.2f).sp, fontWeight = FontWeight.Bold,
        )
    }
}


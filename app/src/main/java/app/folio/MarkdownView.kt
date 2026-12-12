package app.folio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val LinkColor = Color(0xFFB29CFF)

fun mdInline(text: String): AnnotatedString = buildAnnotatedString {
    for (s in Markdown.spans(text)) when (s) {
        is Markdown.Plain -> append(s.text)
        is Markdown.Styled -> withStyle(
            SpanStyle(
                fontWeight = if (s.bold) FontWeight.Bold else null,
                fontStyle = if (s.italic) FontStyle.Italic else null,
                textDecoration = if (s.strike) TextDecoration.LineThrough else null,
                fontFamily = if (s.code) FontFamily.Monospace else null,
                background = if (s.code) Color(0xFF262A33) else Color.Unspecified,
            ),
        ) { append(s.text) }
        is Markdown.Link -> withLink(LinkAnnotation.Url(s.url, TextLinkStyles(SpanStyle(color = LinkColor, textDecoration = TextDecoration.Underline)))) { append(s.text) }
    }
}

/** A Markdown file as it reads, in the design's dark style. Links open in the browser. */
@Composable
fun MarkdownView(blocks: List<Markdown.Block>, modifier: Modifier = Modifier) {
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp)) {
        items(blocks) { b ->
            when (b) {
                is Markdown.Heading -> Column(Modifier.padding(top = if (b.level == 1) 4.dp else 14.dp, bottom = 6.dp)) {
                    Text(mdInline(b.text), color = Palette.Heading, fontWeight = FontWeight.Bold, fontSize = when (b.level) { 1 -> 34.sp; 2 -> 26.sp; 3 -> 21.sp; else -> 18.sp }, lineHeight = when (b.level) { 1 -> 40.sp; 2 -> 32.sp; else -> 26.sp })
                    if (b.level <= 2) { Spacer(Modifier.height(8.dp)); HorizontalDivider(color = Line) }
                }
                is Markdown.Para -> Text(mdInline(b.text), color = Color(0xFFDADCE2), fontSize = 17.sp, lineHeight = 26.sp, modifier = Modifier.padding(vertical = 6.dp))
                is Markdown.Item -> Row(Modifier.padding(start = (8 + 18 * b.depth).dp, top = 3.dp, bottom = 3.dp)) {
                    Text(
                        when { b.task == true -> "[✓]"; b.task == false -> "[  ]"; b.ordered != null -> "${b.ordered}."; else -> "•" },
                        color = Color(0xFFDADCE2), fontSize = 17.sp, modifier = Modifier.widthIn(min = 22.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(mdInline(b.text), color = Color(0xFFDADCE2), fontSize = 17.sp, lineHeight = 25.sp)
                }
                is Markdown.Quote -> Row(Modifier.padding(vertical = 6.dp)) {
                    Box(Modifier.width(4.dp).height(24.dp).background(Purple))
                    Spacer(Modifier.width(12.dp))
                    Text(mdInline(b.text), color = Palette.Subtle, fontSize = 17.sp, lineHeight = 25.sp)
                }
                is Markdown.Code -> Box(Modifier.padding(vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF1E222A)).horizontalScroll(rememberScrollState()).padding(16.dp)) {
                    Text(Highlighter.highlight(b.text, Language.of("x." + b.lang.ifEmpty { "txt" })), style = Mono.copy(color = Color(0xFFC8CCD4)))
                }
                is Markdown.Table -> Box(Modifier.padding(vertical = 8.dp).horizontalScroll(rememberScrollState())) {
                    Column(Modifier.border(1.dp, Color(0xFF3A3F4B))) {
                        val all = listOf(b.head) + b.rows
                        val cols = all.maxOf { it.size }
                        val widths = (0 until cols).map { c -> (all.maxOf { r -> r.getOrElse(c) { "" }.length } * 10 + 30).coerceIn(80, 280).dp }
                        all.forEachIndexed { r, row ->
                            Row(Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min).background(if (r == 0) Color(0xFF1E222A) else Color.Transparent)) {
                                for (c in 0 until cols) Text(
                                    mdInline(row.getOrElse(c) { "" }),
                                    Modifier.width(widths[c]).fillMaxHeight().border(0.5.dp, Color(0xFF3A3F4B)).padding(horizontal = 14.dp, vertical = 12.dp),
                                    color = Palette.Heading, fontSize = 16.sp, fontWeight = if (r == 0) FontWeight.Bold else FontWeight.Normal,
                                )
                            }
                        }
                    }
                }
                Markdown.Rule -> HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Line)
            }
        }
    }
}

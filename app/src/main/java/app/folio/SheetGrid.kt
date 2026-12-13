package app.folio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** How one cell shows: its text, right-aligned for numbers, and the file's own bold, fill and colour. */
data class CellLook(val text: String, val right: Boolean = false, val bold: Boolean = false, val italic: Boolean = false, val fill: Color? = null, val color: Color? = null, val center: Boolean = false)

private val GridLine = Color(0xFF2E323C)
private val Picked = Color(0xFF3A3F2A)

/**
 * The spreadsheet grid from the design: column letters on top, sticky row numbers, the selected cell
 * outlined in lime and its row and column marked. Rows load as they scroll; all rows scroll sideways together.
 * [version] changes when the cells do.
 */
@Composable
fun SheetGrid(
    rows: Int, cols: Int, width: (Int) -> Dp, look: (Int, Int) -> CellLook,
    sel: Pair<Int, Int>, onSelect: (Pair<Int, Int>) -> Unit, hits: Set<Pair<Int, Int>>, modifier: Modifier, version: Any?,
) {
    val h = rememberScrollState()
    val list = rememberLazyListState()
    LaunchedEffect(sel) {
        if (list.layoutInfo.visibleItemsInfo.none { it.index == sel.first + 1 }) list.animateScrollToItem((sel.first - 3).coerceAtLeast(0))
    }
    val shownRows = maxOf(rows, 1) + 20
    val shownCols = maxOf(cols, 1) + 3
    LazyColumn(modifier.fillMaxWidth(), state = list) {
        item(key = "head") {
            Row(Modifier.background(Color(0xFF1B1E25))) {
                Box(Modifier.width(48.dp).height(40.dp).border(0.5.dp, GridLine))
                Row(Modifier.horizontalScroll(h)) {
                    for (c in 0 until shownCols) Box(
                        Modifier.width(width(c)).height(40.dp).background(if (c == sel.second) Picked else Color.Transparent).border(0.5.dp, GridLine),
                        contentAlignment = Alignment.Center,
                    ) { Text(Csv.column(c), color = if (c == sel.second) Palette.Lime else Palette.Subtle, fontSize = 14.sp) }
                }
            }
        }
        items(shownRows, key = { it }) { r ->
            @Suppress("UNUSED_EXPRESSION") version
            Row {
                Box(
                    Modifier.width(48.dp).height(44.dp).background(if (r == sel.first) Picked else Color(0xFF1B1E25)).border(0.5.dp, GridLine),
                    contentAlignment = Alignment.Center,
                ) { Text("${r + 1}", color = if (r == sel.first) Palette.Lime else Palette.Subtle, fontSize = 13.sp) }
                Row(Modifier.horizontalScroll(h)) {
                    for (c in 0 until shownCols) {
                        val l = if (r < rows && c < cols) look(r, c) else CellLook("")
                        val chosen = r == sel.first && c == sel.second
                        val fill = when { (r to c) in hits -> Color(0x55E8A33D); else -> l.fill }
                        Box(
                            Modifier.width(width(c)).height(44.dp).background(fill ?: Color.Transparent)
                                .border(if (chosen) 2.dp else 0.5.dp, if (chosen) Palette.Lime else GridLine)
                                .clickable(onClickLabel = "Cell ${Csv.column(c)}${r + 1}") { onSelect(r to c) }
                                .padding(horizontal = 10.dp),
                            contentAlignment = when { l.center -> Alignment.Center; l.right -> Alignment.CenterEnd; else -> Alignment.CenterStart },
                        ) {
                            if (width(c) > 4.dp) Text(
                                l.text, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp,
                                color = l.color ?: if (l.fill != null) Color(0xFF15171C) else Palette.Heading,
                                fontWeight = if (l.bold) FontWeight.SemiBold else FontWeight.Normal,
                                fontStyle = if (l.italic) FontStyle.Italic else FontStyle.Normal,
                            )
                        }
                    }
                }
            }
        }
    }
}

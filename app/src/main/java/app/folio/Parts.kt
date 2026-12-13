package app.folio

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The purple of the design's hero card, chips and settings icons. */
val Purple = Color(0xFF9B7BE8)
val Line = Color(0xFF2A2D35)
val Shape16 = RoundedCornerShape(16.dp)

/** Back arrow, title, an optional chip, and actions on the right. */
@Composable
fun TopBar(title: String, onBack: () -> Unit, chip: String? = null, small: Boolean = false, actions: @Composable RowScope.() -> Unit = {}) {
    Column {
        Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back", tint = Palette.Heading) }
            Spacer(Modifier.width(4.dp))
            // Title and chip take all the room the actions leave, so the actions sit at the right edge.
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = Palette.Heading, fontSize = if (small) 18.sp else 22.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (chip != null) { Spacer(Modifier.width(10.dp)); Chip(chip) }
            }
            actions()
        }
        HorizontalDivider(color = Line)
    }
}

/** A small purple label: "Page 1 of 3", "4 of 12". */
@Composable
fun Chip(text: String) {
    Text(
        text,
        Modifier.clip(RoundedCornerShape(50)).background(Purple.copy(alpha = 0.22f)).border(1.dp, Purple.copy(alpha = 0.5f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 3.dp),
        color = Color(0xFFC9B6FF), fontSize = 13.sp, fontWeight = FontWeight.Medium,
    )
}

/** The lime button every screen ends with. */
@Composable
fun LimeButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, arrow: Boolean = false, icon: ImageVector? = null, onClick: () -> Unit) {
    Row(
        modifier.heightIn(min = 52.dp).clip(Shape16).background(if (enabled) Palette.Lime else Palette.Lime.copy(alpha = 0.35f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) { Icon(icon, null, tint = Palette.OnLime, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(10.dp)) }
        Text(text, color = Palette.OnLime, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        if (arrow) { Spacer(Modifier.width(10.dp)); Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, tint = Palette.OnLime, modifier = Modifier.size(20.dp)) }
    }
}

@Composable
fun OutlineButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.heightIn(min = 52.dp).clip(Shape16).border(BorderStroke(1.dp, Line), Shape16).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = Palette.Heading, fontSize = 17.sp, fontWeight = FontWeight.Medium) }
}

/** A dashed outline, for "Add page" and "Add file". */
fun Modifier.dashed(color: Color = Color(0xFF4A4E58)) = drawBehind {
    drawRoundRect(color, style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))), cornerRadius = CornerRadius(14.dp.toPx()))
}

/** A rounded group of rows with lines between them, as in Settings. */
@Composable
fun GroupCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth().clip(Shape16).background(Palette.Card).border(1.dp, Line, Shape16)) { content() }
}

@Composable
fun RenameDialog(title: String, current: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var text by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onDone(text.trim()) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** "Today, 10:24 AM", "Yesterday, 4:15 PM", or "Dec 10, 2026". */
fun whenText(ctx: Context, time: Long): String = when {
    time <= 0 -> ""
    DateUtils.isToday(time) -> "Today, " + DateUtils.formatDateTime(ctx, time, DateUtils.FORMAT_SHOW_TIME)
    DateUtils.isToday(time + DateUtils.DAY_IN_MILLIS) -> "Yesterday, " + DateUtils.formatDateTime(ctx, time, DateUtils.FORMAT_SHOW_TIME)
    else -> SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(time))
}

/** Shares or hands [uri] to another app, letting it read the file. */
fun sendFile(ctx: Context, uri: Uri, name: String, openWith: Boolean) {
    val mime = ctx.contentResolver.getType(uri) ?: if (FileKind.of(name) == FileKind.Pdf) "application/pdf" else "*/*"
    val i = if (openWith) Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
    else Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).also { it.clipData = ClipData.newRawUri(name, uri) }
    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching { ctx.startActivity(Intent.createChooser(i, if (openWith) "Open with" else "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
